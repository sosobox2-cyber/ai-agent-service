// V46BlankOmissionReplayTest 입력을 만든다: 저장된 request + 어댑터 변환 전 AI 제안.
// scripts/replay-proposals.cjs prepare와 달리, 어댑터가 서버 검증 실패로 certain=false로 바꾼 제안을
// 사유 접두어 `REVIEW_REQUIRED: [...]`에 CERTAIN_FALSE가 없으면 certain=true로 복원한다. 네트워크·AI 호출 없음.
// node scripts/analysis/replay-input.cjs <평가폴더> <출력.json> <trialId 접두어...>
// 재생: mvn -o test -Dtest=V46BlankOmissionReplayTest -Dv46.replay.input=<출력.json> [-Dv46.replay.baseline=true] -Dv46.replay.output=<결과.json>
'use strict';
const fs = require('node:fs'), path = require('node:path');
const [dir, out, ...prefixes] = process.argv.slice(2);
if (!dir || !out || !prefixes.length) throw Error('평가폴더, 출력 경로, trialId 접두어가 필요합니다.');
const trialOf = new Map(fs.readFileSync(path.join(dir, 'ledger.jsonl'), 'utf8').trim().split(/\r?\n/).map(JSON.parse)
  .filter(e => e.event === 'completed' && e.runId).map(e => [e.runId, e.trialId]));
const rows = [];
let restored = 0;
for (const f of fs.readdirSync(dir).filter(x => /^[0-9a-f-]{36}\.json$/.test(x))) {
  const run = JSON.parse(fs.readFileSync(path.join(dir, f), 'utf8'));
  const key = run.trialId || trialOf.get(run.runId || run.id || f.slice(0, 36)) || '';
  if (!prefixes.some(p => key.startsWith(p + '-'))) continue;
  const ai = run.response?.aiAssessment;
  if (!ai) continue;
  let certain = ai.certain, reason = ai.reason;
  const m = /^REVIEW_REQUIRED: \[([^\]]*)\]/.exec(reason || '');
  if (m && certain === false) {
    certain = !m[1].split(',').map(s => s.trim()).includes('CERTAIN_FALSE');
    const i = reason.indexOf('; AI: ');
    reason = i >= 0 ? reason.slice(i + 6) : reason;
    if (certain) restored++;
  }
  const mappings = (ai.mappings || []).map(x => x && ({ optionId: x.optionId, targetPurchaseOptionName: x.targetPurchaseOptionName,
    value: x.value, confidence: x.confidence, evidenceSource: x.evidenceSource, evidenceText: x.evidenceText,
    calculation: x.calculation, serverNormalization: x.serverNormalization }));
  const proposal = { certain, confidence: ai.confidence, mappings, reason };
  if (ai.quantityEvidence) proposal.quantityEvidence = ai.quantityEvidence;
  rows.push({ key, before: run.response.success === true, request: run.request, proposal });
}
fs.writeFileSync(out, JSON.stringify(rows));
console.log(JSON.stringify({ rows: rows.length, restoredCertain: restored }));
