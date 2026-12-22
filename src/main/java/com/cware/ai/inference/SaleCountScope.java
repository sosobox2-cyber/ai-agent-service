package com.cware.ai.inference;

import com.cware.ai.dto.*;
import com.cware.ai.dto.QuantityEvidence.*;
import java.util.*;
import java.util.regex.Pattern;

/**
 * "30g 6개", "280gx4팩"의 판매 개수를 AI가 포장 내용물(PACK)로 분류한 경우 검증할 때만 판매 전체(TOTAL)로 본다.
 * AI가 낸 근거와 값은 바꾸지 않는다. 근거와 제외 대상은 docs/report/2026-12-22/판매개수-계층보정_구현.md에 있다.
 */
final class SaleCountScope {
    private SaleCountScope() {}

    /** 물리량 바로 뒤의 개수. 속 내용물에 흔한 포·정·매와 '개입'은 넣지 않는다. */
    private static final Pattern AFTER_AMOUNT = Pattern.compile("(?i)[0-9]\\s*(?:kg|g|ml|l|㎏|㎖|ℓ)\\s*[x×*]?\\s*([1-9][0-9]{0,3})\\s*(?:개(?!입|월)|팩|병|통|봉(?!지)|캔|박스)");
    private static final Pattern COUNT = Pattern.compile("(?i)(?<![0-9.,])([1-9][0-9,]{0,8})\\s*(?:개(?!월)|매|장|정|캡슐|포|봉|병|팩|롤|박스|묶음|통|대|마리|미|패치|피스|입|각|캔|족|켤레|환|스틱|티백|단|판|ea|pcs|p(?![a-z])"
            + "|알(?!루|로|칼|코)|구(?!성|매|입|분|간|역)|box)");
    private static final Pattern MULTIPLY = Pattern.compile("[xX×*]\\s*[1-9]");
    /** 세트와 마스크·시트류는 개수가 여러 개여도 1개·1세트로 등록하는 상품이 많다. */
    private static final Pattern EXCLUDED = Pattern.compile("세트|마스크|시트");

    static List<Fact> correct(InferenceRequest request, MappingProposal proposal) {
        List<Fact> facts = proposal.quantityEvidence().facts();
        if (request.options().size() != 1 || proposal.mappings() == null) return facts;
        String amount = saleCount(request);
        if (amount == null) return facts;
        for (var entry : proposal.mappings()) {
            var operand = "수량".equals(entry == null ? null : entry.targetPurchaseOptionName()) ? onlyOperand(entry) : null;
            if (operand == null || !amount.equals(operand.amount()) || operand.evidence() == null) continue;
            var same = facts.stream().filter(f -> matches(f, operand)).toList();
            if (same.stream().anyMatch(f -> f.scope() == Scope.TOTAL)
                    || same.stream().noneMatch(f -> f.scope() == Scope.PACK && Objects.equals(f.source(), operand.evidence().source()))
                    || usedAsPackContent(proposal, operand)) continue;
            return facts.stream().map(f -> matches(f, operand) && f.scope() == Scope.PACK ? new Fact(f.id(), f.optionId(), f.componentId(),
                    f.role(), f.measure(), Scope.TOTAL, f.amount(), f.unit(), f.source(), f.quote()) : f).toList();
        }
        return facts;
    }

    /** 상품명에 물리량 바로 뒤 개수가 하나 있고, 상품명·구성·단품명의 개수가 모두 그 값일 때만 반환한다. */
    private static String saleCount(InferenceRequest request) {
        String name = Objects.toString(request.goodsName(), "");
        String text = String.join(" \n ", name, Objects.toString(request.productCompositionText(), ""),
                Objects.toString(request.options().get(0).optionName1(), ""));
        if (name.contains("+") || EXCLUDED.matcher(text).find()) return null;
        var found = AFTER_AMOUNT.matcher(name).results().toList();
        if (found.size() != 1 || MULTIPLY.matcher(name.substring(found.get(0).end())).find()) return null;
        String amount = found.get(0).group(1);
        return COUNT.matcher(text).results().allMatch(m -> m.group(1).replace(",", "").equals(amount)) ? amount : null;
    }

    private static boolean matches(Fact fact, Calculation.Operand operand) {
        return fact != null && fact.role() == Role.MAIN && fact.measure() == Measure.COUNT
                && Objects.equals(fact.amount(), operand.amount()) && Objects.equals(fact.unit(), operand.unit());
    }

    private static boolean usedAsPackContent(MappingProposal proposal, Calculation.Operand operand) {
        return proposal.mappings().stream().filter(e -> e != null && "개당 수량".equals(e.targetPurchaseOptionName())
                && e.calculation() != null && e.calculation().operands() != null).flatMap(e -> e.calculation().operands().stream())
                .anyMatch(o -> o != null && Objects.equals(o.amount(), operand.amount()) && Objects.equals(o.unit(), operand.unit()));
    }

    private static Calculation.Operand onlyOperand(MappingProposal.Entry entry) {
        var calc = entry.calculation();
        return calc == null || calc.operands() == null || calc.operands().size() != 1 ? null : calc.operands().get(0);
    }
}
