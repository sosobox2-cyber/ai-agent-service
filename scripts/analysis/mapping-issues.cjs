// 계획별(trialId 접두어) 저장 응답에서 빈 값 매핑·수량 계층 불일치·근거 없는 수량 1개·검증 오류를 센다.
// 저장된 응답만 읽는다(네트워크·AI 호출 없음).
// node scripts/analysis/mapping-issues.cjs <평가폴더> <trialId 접두어...>   예: gold150-v45 gold150-v46
'use strict';
const fs = require('node:fs'), path = require('node:path');
const [dir, ...prefixes] = process.argv.slice(2);
if (!dir || !prefixes.length) throw Error('평가폴더와 trialId 접두어가 필요합니다.');
const stats = Object.fromEntries(prefixes.map(p => [p, { runs: 0, approved: 0, emptyResp: 0, emptyRows: 0, qtyFromPack: 0, qtyNoOps1: 0, codes: {} }]));
// 실행 JSON에는 trialId가 없으므로 원장의 runId로 연결한다.
const trialOf = new Map(fs.readFileSync(path.join(dir, 'ledger.jsonl'), 'utf8').trim().split(/\r?\n/).map(JSON.parse)
  .filter(e => e.event === 'completed' && e.runId).map(e => [e.runId, e.trialId]));
for (const f of fs.readdirSync(dir).filter(x => /^[0-9a-f-]{36}\.json$/.test(x))) {
  const run = JSON.parse(fs.readFileSync(path.join(dir, f), 'utf8'));
  const trial = run.trialId || trialOf.get(run.runId || run.id || f.slice(0, 36)) || '';
  const p = prefixes.find(x => trial.startsWith(x + '-'));
  if (!p) continue;
  const s = stats[p], r = run.response || {};
  s.runs++; if (r.success) s.approved++;
  const maps = r.aiAssessment?.mappings || [], facts = r.aiAssessment?.quantityEvidence?.facts || [];
  const empty = maps.filter(m => m && String(m.value ?? '').trim() === '');
  if (empty.length) { s.emptyResp++; s.emptyRows += empty.length; }
  for (const m of maps) {
    if (m?.targetPurchaseOptionName !== '수량') continue;
    const ops = m.calculation?.operands || [];
    if (!ops.length && /^1개$/.test(m.value || '')) s.qtyNoOps1++;
    for (const op of ops) {
      const same = facts.filter(x => String(x.amount) === String(op.amount) && x.unit === op.unit);
      if (same.length && !same.some(x => x.measure === 'COUNT' && x.scope === 'TOTAL') && same.some(x => x.scope === 'PACK')) s.qtyFromPack++;
    }
  }
  for (const c of new Set((r.validationErrors || []).map(e => e.split(':')[0].trim().slice(0, 40)))) s.codes[c] = (s.codes[c] || 0) + 1;
}
for (const [p, s] of Object.entries(stats)) {
  const top = Object.entries(s.codes).sort((a, b) => b[1] - a[1]).slice(0, 6).map(([k, v]) => `${k} ${v}`).join(', ');
  console.log(`${p}: 응답 ${s.runs}, 승인 ${s.approved}, 빈값 응답 ${s.emptyResp}(${s.emptyRows}행), 수량←PACK 피연산자 ${s.qtyFromPack}, 근거없는 수량1개 ${s.qtyNoOps1}\n   오류: ${top}`);
}
