// QUANTITY_BINDING_REQUIRED 응답에서 수량 계열 매핑의 피연산자와 AI 사실(facts)의 측정·계층 관계를 분류한다.
// 저장된 응답만 읽는다(네트워크·AI 호출 없음).
// node scripts/analysis/binding-analysis.cjs <평가폴더>
'use strict';
const fs = require('node:fs'), path = require('node:path');
const dir = process.argv[2];
if (!dir) throw Error('평가폴더가 필요합니다.');
const prod = path.join(dir, 'prod-infer');
const files = [...(fs.existsSync(prod) ? fs.readdirSync(prod).map(f => path.join(prod, f)) : []),
  ...fs.readdirSync(dir).filter(x => /^[0-9a-f-]{36}\.json$/.test(x)).map(f => path.join(dir, f))];
// 구매옵션별로 기대하는 측정·계층 (api-reference.md quantityEvidence 절)
const EXPECT = { '수량': ['COUNT', 'TOTAL'], '개당 수량': ['COUNT', 'PACK'], '개당 중량': ['WEIGHT', 'ITEM'], '개당 용량': ['VOLUME', 'ITEM'] };
const tally = new Map(), pairs = new Map();
const inc = (m, k) => m.set(k, (m.get(k) || 0) + 1);
for (const f of files) {
  const j = JSON.parse(fs.readFileSync(f, 'utf8')), r = j.response || j;
  if (!(r.validationErrors || []).some(e => e.startsWith('QUANTITY_BINDING_REQUIRED'))) continue;
  const facts = r.aiAssessment?.quantityEvidence?.facts || [];
  for (const m of r.aiAssessment?.mappings || []) {
    const want = m && EXPECT[m.targetPurchaseOptionName];
    if (!want) continue;
    const ops = m.calculation?.operands || [];
    if (!ops.length) { inc(tally, '피연산자 없음'); continue; }
    for (const op of ops) {
      const same = facts.filter(x => String(x.amount) === String(op.amount) && x.unit === op.unit);
      if (!same.length) { inc(tally, '같은 숫자·단위의 사실 없음'); continue; }
      if (same.some(x => x.measure === want[0] && x.scope === want[1])) { inc(tally, '기대 측정·계층 사실 있음'); continue; }
      inc(tally, '숫자·단위는 같고 측정·계층만 다름');
      for (const x of same) inc(pairs, `${m.targetPurchaseOptionName}(기대 ${want.join('/')}) ← 사실 ${x.measure}/${x.scope}`);
    }
  }
}
const show = (t, m) => { console.log('\n## ' + t); [...m].sort((a, b) => b[1] - a[1]).forEach(([k, v]) => console.log(String(v).padStart(4), k)); };
show('수량 계열 피연산자와 AI 사실의 관계', tally);
show('측정·계층 불일치 조합', pairs);
