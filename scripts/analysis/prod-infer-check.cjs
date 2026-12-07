// 운영 /infer 실제 AI 호출 검증. <평가폴더>/ledger.jsonl에 예약→완료를 남기고 eval-diverse.cjs의 BUDGET_USD 상한을 지킨다.
// 실제 OpenAI 비용이 발생한다. 사용자 승인과 예산 확인 후에만 실행한다.
// node scripts/analysis/prod-infer-check.cjs <평가폴더> <건수> <promptVersion>
// 고정 평가셋(fixed-gold150.json, fixed-holdout150.json)과 겹치지 않고 사람 확인 대상이 없는 사례를 해시 순서로 고른다.
// 시간 초과·오류·버전 불일치·예약금 초과 비용이 나오면 즉시 멈추며 자동 재호출하지 않는다. 응답은 <평가폴더>/prod-infer/에 저장한다.
'use strict';
const fs = require('node:fs'), path = require('node:path'), crypto = require('node:crypto');
const { costOf, accounting, BUDGET_USD } = require('../eval-diverse.cjs');
const [dirArg, countArg, VERSION] = process.argv.slice(2);
if (!dirArg || !countArg || !VERSION) throw Error('평가폴더, 건수, promptVersion이 필요합니다.');
const dir = path.resolve(dirArg), count = Number(countArg), out = path.join(dir, 'prod-infer');
const ledger = path.join(dir, 'ledger.jsonl'), RESERVE = 0.08;
const URL_ = 'https://ai-agent-service-production-7624.up.railway.app/api/v1/coupang/purchase-options/infer';
const HELD = new Set(['사이즈', '모델명/품번', '개당 캡슐/정', '침구류사이즈']);
const lines = f => fs.existsSync(f) ? fs.readFileSync(f, 'utf8').trim().split(/\r?\n/).filter(Boolean).map(JSON.parse) : [];
const json = f => JSON.parse(fs.readFileSync(f, 'utf8').replace(/^﻿/, ''));
const hash = v => crypto.createHash('sha256').update(v).digest('hex');
const append = e => fs.appendFileSync(ledger, JSON.stringify(e) + '\n', { flush: true });
const seed = 'prod-infer-' + path.basename(dir);

(async () => {
  fs.mkdirSync(out, { recursive: true });
  const fixed = new Set([...json(path.join(dir, 'fixed-gold150.json')).selected, ...json(path.join(dir, 'fixed-holdout150.json')).selected].map(s => s.caseId));
  const pool = lines(path.join(dir, 'cases.jsonl')).filter(c => !c.issues.length && !fixed.has(c.id) && c.request.options.length <= 8
    && Buffer.byteLength(JSON.stringify(c.request)) <= 8192 && !c.request.allowedPurchaseOptions.some(t => HELD.has(t)))
    .sort((a, b) => hash(seed + a.id).localeCompare(hash(seed + b.id)));
  let state = accounting(lines(ledger));
  if (state.pending.length) throw Error('미완료 예약이 있습니다.');
  const done = new Set(state.requests.map(e => e.trialId));
  const tally = {};
  let n = 0;
  for (const c of pool) {
    if (n >= count) break;
    const trialId = 'prod-infer-' + c.id;
    if (done.has(trialId)) continue;
    if (state.spent + RESERVE > BUDGET_USD + 1e-10) { console.log('예산 상한 도달'); break; }
    const id = crypto.randomUUID();
    append({ id, event: 'reserved', caseId: c.id, trialId, startedAt: new Date().toISOString(), reserveUsd: RESERVE });
    let body = null, status = null, error = null;
    try {
      const r = await fetch(URL_, { method: 'POST', redirect: 'error', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(c.request), signal: AbortSignal.timeout(90000) });
      status = r.status; body = await r.json();
      fs.writeFileSync(path.join(out, id + '.json'), JSON.stringify(body, null, 2), { flag: 'wx' });
      if (!r.ok) error = `HTTP ${status} ${body?.errorCode}`;
    } catch (e) { error = e.name === 'TimeoutError' ? '응답 시간 초과: 자동 재호출하지 않음' : e.message; }
    const costUsd = costOf({ response: body });
    append({ id, event: 'completed', caseId: c.id, trialId, finishedAt: new Date().toISOString(), status, runId: null,
      costUsd, reserveUsd: RESERVE, error, success: body?.success === true });
    state = accounting(lines(ledger)); n++;
    const decision = body?.serverAssessment?.decisionCode || body?.errorCode || 'NONE';
    tally[decision] = (tally[decision] || 0) + 1;
    console.log(JSON.stringify({ n, caseId: c.id, status, decision, version: body?.promptVersion, calls: body?.aiUsage?.length, costUsd, spent: Number(state.spent.toFixed(6)), error }));
    if (costUsd === null || error || costUsd > RESERVE || body?.promptVersion !== VERSION) { console.log('중단: 비용·버전·오류 확인 필요'); break; }
    await new Promise(r => setTimeout(r, 2500));
  }
  console.log(JSON.stringify({ calls: n, tally, spent: Number(state.spent.toFixed(6)), budget: BUDGET_USD }));
})().catch(e => { console.error(e.message); process.exitCode = 1; });
