// AI_UNCERTAIN 원인 분해: AI 자체 certain=false vs 서버 검증 실패의 불확실 전환, 검증 오류 종류, 제안 정답 여부.
// 저장된 응답만 읽는다(네트워크·AI 호출 없음).
// node scripts/analysis/uncertain-analysis.cjs <평가폴더>   (평가 실행 JSON과, 있으면 prod-infer/의 운영 호출 응답)
'use strict';
const fs = require('node:fs'), path = require('node:path');
const dir = process.argv[2];
if (!dir) throw Error('평가폴더가 필요합니다.');
const rows = [];
const prod = path.join(dir, 'prod-infer');
if (fs.existsSync(prod)) for (const f of fs.readdirSync(prod)) {
  const r = JSON.parse(fs.readFileSync(path.join(prod, f), 'utf8'));
  if (r.serverAssessment) rows.push({ response: r, comparisons: null });
}
for (const f of fs.readdirSync(dir).filter(x => /^[0-9a-f-]{36}\.json$/.test(x))) {
  const run = JSON.parse(fs.readFileSync(path.join(dir, f), 'utf8'));
  if (run.response?.serverAssessment) rows.push({ response: run.response, comparisons: run.comparisons });
}
const inc = (m, k, n = 1) => m.set(k, (m.get(k) || 0) + n);
const decisions = new Map(), kinds = new Map(), codes = new Map(), first = new Map(), targets = new Map(), modes = new Map();
let propRows = 0, propRight = 0, propWrong = 0, propUnknown = 0;
const norm = v => String(v ?? '').replace(/\s+/g, '').toLowerCase();
for (const { response: r, comparisons } of rows) {
  inc(decisions, r.serverAssessment.decisionCode);
  if (r.serverAssessment.decisionCode !== 'AI_UNCERTAIN') continue;
  const reason = r.aiAssessment?.reason || r.reason || '';
  const bracket = (reason.match(/^REVIEW_REQUIRED: \[([^\]]*)\]/) || [])[1] || '';
  // 서버 검증 오류가 있으면 어댑터가 certain=false로 바꾼 경우다. 오류 없이 CERTAIN_FALSE만 있으면 AI 자체 판단이다.
  const serverErrors = (r.validationErrors || []).map(e => e.split(':')[0].trim());
  const kind = serverErrors.length ? '서버 검증 실패 → 불확실 전환' : bracket.includes('CERTAIN_FALSE') ? 'AI 자체 certain=false' : '기타(' + bracket + ')';
  inc(kinds, kind);
  for (const c of new Set(serverErrors)) inc(codes, c);
  if (serverErrors.length) inc(first, serverErrors[0]);
  inc(modes, (r.aiUsage || []).map(u => u.mode).join('→') || '-');
  for (const t of new Set((r.aiAssessment?.mappings || []).map(m => m?.targetPurchaseOptionName).filter(Boolean))) inc(targets, t);
  // 확정값이 있는 행만 AI 제안과 비교한다.
  if (comparisons) for (const c of comparisons) {
    if (!c.confirmedValue) continue;
    const p = (r.aiAssessment?.mappings || []).find(m => m && m.optionId === c.optionId && m.targetPurchaseOptionName === c.target);
    propRows++;
    if (!p) propUnknown++; else if (norm(p.value) === norm(c.confirmedValue)) propRight++; else propWrong++;
  }
}
const show = (title, m, limit = 12) => { console.log('\n## ' + title); [...m].sort((a, b) => b[1] - a[1]).slice(0, limit).forEach(([k, v]) => console.log(`${String(v).padStart(4)}  ${k}`)); };
console.log('전체 응답', rows.length);
show('판정 분포', decisions);
show('AI_UNCERTAIN 원인', kinds);
show('검증 오류 코드(응답당 1회)', codes);
show('첫 번째 검증 오류', first);
show('호출 모드', modes);
show('제안에 포함된 구매옵션', targets);
console.log(`\n## AI_UNCERTAIN 제안 vs 확정값(행): ${propRows}행 중 정답 ${propRight}, 오답 ${propWrong}, 제안 없음 ${propUnknown}`);
