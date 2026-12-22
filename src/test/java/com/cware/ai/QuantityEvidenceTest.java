package com.cware.ai;

import com.cware.ai.dto.*;
import com.cware.ai.dto.QuantityEvidence.*;
import com.cware.ai.inference.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class QuantityEvidenceTest {
    @Test void rejectsTruncatedDurationQuote() {
        for (String amount : List.of("36", "24", "12")) {
            var r = request(List.of("수량"), "판매 상품", "사용기한 " + amount + "개월");
            var f = fact("count", "main", Measure.COUNT, Scope.TOTAL, amount, "개",
                    "productCompositionText", amount + "개");
            assertThat(AiValueContractTest.assess(r, proposal(r, List.of(f), "수량", amount + "개",
                    Calculation.Operation.DIRECT, "개", "count")).success()).isFalse();
        }
    }
    @Test void rejectsDurationFactsAndOperandsButKeepsPureCounts() {
        for (String suffix : List.of("개월", "월", "년", "일", "주", "시간", "분", "초", "개월분", "일분")) {
            var r = request(List.of("수량"), "판매 상품", "기간 30" + suffix);
            var f = fact("count", "main", Measure.COUNT, Scope.TOTAL, "30", "개",
                    "productCompositionText", "30" + suffix);
            assertThat(errors(r, proposal(r, List.of(f), "수량", "30개",
                    Calculation.Operation.DIRECT, "개", "count"))).as(suffix)
                    .anyMatch(e -> e.startsWith("QUANTITY_EVIDENCE_INVALID"));
        }
        for (String text : List.of("30개입", "12개", "3개", "3개월분 30개입")) {
            String amount = text.contains("30개") ? "30" : text.contains("12개") ? "12" : "3";
            var r = request(List.of("수량"), "판매 상품", text);
            var f = fact("count", "main", Measure.COUNT, Scope.TOTAL, amount, "개",
                    "productCompositionText", amount + "개");
            assertThat(AiValueContractTest.assess(r, proposal(r, List.of(f), "수량", amount + "개",
                    Calculation.Operation.DIRECT, "개", "count")).success()).as(text).isTrue();
        }
    }
    @Test void checksOriginalOccurrenceAndOperandEvenWhenFactContainsOtherValidCount() {
        var r = request(List.of("수량"), "판매 상품", "36개월 36개");
        var f = fact("count", "main", Measure.COUNT, Scope.TOTAL, "36", "개",
                "productCompositionText", "36개월 36개");
        var p = proposal(r, List.of(f), "수량", "36개", Calculation.Operation.DIRECT, "개", "count");
        var badOperand = new MappingProposal.Entry("1", "수량", "36개", .95,
                "productCompositionText", "36개월", new Calculation(Calculation.Operation.DIRECT, "개",
                List.of(new Calculation.Operand("36", "개", new Calculation.Evidence("productCompositionText", "36개월"))), null));
        assertThat(errors(r, new MappingProposal(true, .95, List.of(badOperand), p.reason(), p.quantityEvidence())))
                .anyMatch(e -> e.startsWith("QUANTITY_EVIDENCE_INVALID"));
        assertThat(errors(r, p)).isEmpty();
    }
    @Test void unusedDurationFactDoesNotInvalidateIndependentPackagingCount() {
        var r = request(List.of("수량"), "6개월분", "30정 * 6박스");
        var duration = fact("duration", "main", Measure.COUNT, Scope.TOTAL, "6", "개", "goodsName", "6개");
        var packaging = fact("pack", "main", Measure.COUNT, Scope.TOTAL, "6", "박스", "productCompositionText", "6박스");
        assertThat(AiValueContractTest.assess(r, proposal(r, List.of(duration, packaging), "수량", "6박스",
                Calculation.Operation.PACK_COUNT, "박스", "pack")).success()).isTrue();
    }
    @Test void fullPromptExampleIncludesValidQuantityEvidence() throws Exception {
        String prompt;
        try (var stream = getClass().getResourceAsStream("/prompts/coupang-purchase-option-system.txt")) {
            prompt = new String(Objects.requireNonNull(stream).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        String json = prompt.lines().filter(line -> line.startsWith("{\"quantityEvidence\":")).findFirst().orElseThrow();
        var proposal = new ObjectMapper().readValue(json, MappingProposal.class);
        var request = new InferenceRequest("example", "[해즈픽]시그니처 케어 칫솔 10개", null,
                List.of("개당 수량", "수량"), List.of(new SourceOption("1", "단일상품")),
                "[해즈픽] 시그니처 케어 칫솔 10개 세트", List.of(), null);
        assertThat(proposal.quantityEvidence()).isNotNull();
        assertThat(errors(request, proposal)).isEmpty();
    }
    static InferenceRequest request(List<String> targets, String name, String composition) {
        return new InferenceRequest("quantity-fixture", name, null, targets,
                List.of(new SourceOption("1", "단일상품")), "검증용 정보", List.of(), composition);
    }
    static Fact fact(String id, String component, Measure measure, Scope scope, String amount, String unit, String source, String quote) {
        return new Fact(id, "1", component, Role.MAIN, measure, scope, amount, unit, source, quote);
    }
    static QuantityEvidence context(InferenceRequest request, List<Fact> facts, List<Binding> bindings) {
        List<SourceReview> reviews = new ArrayList<>();
        for (var option : request.options()) for (String source : List.of("goodsName", "productNoticeText", "productCompositionText", "optionName1")) {
            if (source.equals("productCompositionText") && (request.productCompositionText() == null || request.productCompositionText().isBlank())) continue;
            reviews.add(new SourceReview(option.optionId(), source, facts.stream().anyMatch(f -> f.optionId().equals(option.optionId()) && f.source().equals(source))
                    ? Status.EXTRACTED : Status.NO_RELEVANT_FACT));
        }
        return new QuantityEvidence(facts, bindings, reviews);
    }
    static MappingProposal proposal(InferenceRequest request, List<Fact> facts, String target, String value, Calculation.Operation operation, String outputUnit, String... ids) {
        var used = facts.stream().filter(f -> Arrays.asList(ids).contains(f.id())).toList();
        var first = used.get(0);
        var calc = new Calculation(operation, outputUnit, used.stream().filter(f -> f.amount() != null)
                .map(f -> new Calculation.Operand(f.amount(), f.unit(), new Calculation.Evidence(f.source(), f.quote()))).toList(), null);
        var entry = new MappingProposal.Entry("1", target, value, .95, first.source(), first.quote(), calc);
        return new MappingProposal(true, .95, List.of(entry), "원문 사실 확인", context(request, facts,
                List.of(new Binding("1", target, first.componentId(), first.scope(), List.of(ids)))));
    }
    static List<String> errors(InferenceRequest r, MappingProposal p) { return new ResultValidator().validateAiProposal(r, p); }

    @Test void requiresEvidenceOnlyForQuantityAndKeepsLightSchema() throws Exception {
        var r = request(List.of("수량"), "판매 4팩", "4팩");
        var p = new MappingProposal(true, .95, List.of(new MappingProposal.Entry("1", "수량", "4개", .95)), "수량 추출");
        assertThat(errors(r, p)).anyMatch(e -> e.startsWith("QUANTITY_EVIDENCE_REQUIRED"));
        var mapper = new ObjectMapper();
        var schema = mapper.valueToTree(PurchaseOptionAiService.schema(r));
        assertThat(schema.at("/properties/quantityEvidence/properties/bindings").isMissingNode()).isTrue();
        assertThat(schema.at("/properties/quantityEvidence/properties/facts/items/anyOf/0/properties/scope/enum").size()).isEqualTo(2);
        assertThat(schema.at("/properties/quantityEvidence/properties/facts/items/anyOf/1/properties/unit/enum").toString()).doesNotContain("\"m\"");
        assertThat(mapper.valueToTree(PurchaseOptionAiService.schema(Fixtures.request(), PurchaseOptionPromptMode.LIGHT))
                .at("/properties/quantityEvidence").isMissingNode()).isTrue();
        assertThat(mapper.readValue(mapper.writeValueAsString(p), MappingProposal.class).quantityEvidence()).isNull();
    }
    @Test void derivesLinksFromOperandsWithoutAcceptingMissingOrAmbiguousFacts() {
        var r = request(List.of("수량"), "판매 4팩", "판매 4팩");
        var f = fact("a", "main", Measure.COUNT, Scope.TOTAL, "4", "팩", "goodsName", "판매 4팩");
        var old = proposal(r, List.of(f), "수량", "4개", Calculation.Operation.PACK_COUNT, "개", "a");
        var q = old.quantityEvidence();
        var linked = new MappingProposal(true, .95, old.mappings(), old.reason(), new QuantityEvidence(q.facts(), null, q.sourceReviews()));
        assertThat(errors(r, linked)).isEmpty();
        var wrong = new MappingProposal(true, .95, old.mappings(), old.reason(),
                new QuantityEvidence(List.of(fact("b", "main", Measure.COUNT, Scope.TOTAL, "6", "팩", "goodsName", "판매 4팩")), null, q.sourceReviews()));
        assertThat(errors(r, wrong)).anyMatch(e -> e.startsWith("QUANTITY_BINDING_REQUIRED"));
        var ambiguous = new MappingProposal(true, .95, old.mappings(), old.reason(),
                new QuantityEvidence(List.of(f, fact("b", "other", Measure.COUNT, Scope.TOTAL, "4", "팩", "goodsName", "판매 4팩")), null, q.sourceReviews()));
        assertThat(errors(r, ambiguous)).anyMatch(e -> e.startsWith("QUANTITY_BINDING_REQUIRED"));
    }
    @Test void checksPackConflictEvenWhenAiOmitsTheConflictingSourceFact() {
        for (String[] pair : List.of(new String[]{"9매x4팩", "9매x3팩"},
                new String[]{"생리대 16x6", "생리대 17매 6팩"})) {
            var r = request(List.of("수량", "개당 수량"), pair[0], pair[1]);
            var f = fact("a", "main", Measure.COUNT, Scope.TOTAL, "3", "팩", "productCompositionText", "9매x3팩");
            var p = new MappingProposal(false, .9, List.of(), "충돌 검토",
                    new QuantityEvidence(List.of(f), null, context(r, List.of(f), List.of()).sourceReviews()));
            assertThat(errors(r, p)).anyMatch(e -> e.startsWith("QUANTITY_SOURCE_CONFLICT"));
        }
    }
    @Test void differentCountUnitsDoNotCreateFalseConflictAndConfiguredOriginalUnitWins() {
        var r = request(List.of("개당 수량"), "70매X10팩", "70매X10팩");
        var sheet = fact("sheet", "main", Measure.COUNT, Scope.PACK, "70", "매", "goodsName", "70매X10팩");
        var pack = fact("pack", "main", Measure.COUNT, Scope.PACK, "10", "팩", "goodsName", "70매X10팩");
        assertThat(errors(r, proposal(r, List.of(sheet, pack), "개당 수량", "70매입",
                Calculation.Operation.PACK_CONTENT, "매입", "sheet"))).isEmpty();

        r = new InferenceRequest("box", "2박스", null, List.of("수량"), List.of(new SourceOption("1", "단일상품")),
                "상품 정보", List.of(new PurchaseOptionUnit("수량", "개", List.of("개", "박스", "세트"))), null);
        var box = fact("box", "main", Measure.COUNT, Scope.TOTAL, "2", "박스", "goodsName", "2박스");
        assertThat(errors(r, proposal(r, List.of(box), "수량", "2개", Calculation.Operation.PACK_COUNT, "개", "box")))
                .anyMatch(e -> e.startsWith("QUANTITY_UNIT_PREFERENCE"));
        assertThat(errors(r, proposal(r, List.of(box), "수량", "2박스", Calculation.Operation.PACK_COUNT, "박스", "box"))).isEmpty();
    }
    @Test void acceptsSheetPackagingSuffixButStillRejectsOtherCountUnitChanges() {
        var r = new InferenceRequest("sheet", "70매X10팩", null, List.of("개당 수량"),
                List.of(new SourceOption("1", "단일상품")), "70매X10팩",
                List.of(new PurchaseOptionUnit("개당 수량", "개", List.of("개", "매", "매입", "팩"))));
        var sheet = fact("sheet", "main", Measure.COUNT, Scope.PACK, "70", "매", "goodsName", "70매X10팩");
        assertThat(errors(r, proposal(r, List.of(sheet), "개당 수량", "70매입",
                Calculation.Operation.PACK_CONTENT, "매입", "sheet"))).isEmpty();
        assertThat(errors(r, proposal(r, List.of(sheet), "개당 수량", "70팩",
                Calculation.Operation.PACK_CONTENT, "팩", "sheet")))
                .anyMatch(e -> e.startsWith("QUANTITY_UNIT_PREFERENCE"));
    }
    @Test void blocksConflictsEvenWhenMappingIsOmittedAndPreservesEvidence() {
        var r = request(List.of("개당 수량", "색상"), "16매", "17매");
        var facts = List.of(fact("a", "main", Measure.COUNT, Scope.PACK, "16", "매", "goodsName", "16매"),
                fact("b", "main", Measure.COUNT, Scope.PACK, "17", "매", "productCompositionText", "17매"));
        var p = new MappingProposal(true, .95, List.of(new MappingProposal.Entry("1", "색상", "흰색", .95)), "색상만 추출",
                context(r, facts, List.of()));
        var response = AiValueContractTest.assess(r, p);
        assertThat(response.success()).isFalse();
        assertThat(response.validationErrors()).anyMatch(e -> e.startsWith("QUANTITY_SOURCE_CONFLICT"));
        assertThat(response.items()).isEmpty();
        assertThat(response.aiAssessment().quantityEvidence()).isEqualTo(p.quantityEvidence());
    }
    @Test void normalizesPhysicalUnitsButDoesNotTreatDifferentLevelsAsConflict() {
        var r = request(List.of("개당 중량"), "1kg", "1000g");
        var facts = List.of(fact("a", "main", Measure.WEIGHT, Scope.ITEM, "1", "kg", "goodsName", "1kg"),
                fact("b", "main", Measure.WEIGHT, Scope.ITEM, "1000", "g", "productCompositionText", "1000g"));
        assertThat(errors(r, proposal(r, facts, "개당 중량", "1000g", Calculation.Operation.CONVERT, "g", "a"))).isEmpty();
        assertThat(errors(r, proposal(r, facts, "개당 중량", "1000g", Calculation.Operation.DIRECT, "g", "a")))
                .anyMatch(e -> e.startsWith("QUANTITY_OPERATION_MISMATCH"));
        r = request(List.of("수량"), "17매 6팩", "17매 6팩");
        facts = List.of(fact("a", "main", Measure.COUNT, Scope.PACK, "17", "매", "goodsName", "17매"),
                fact("b", "main", Measure.COUNT, Scope.TOTAL, "6", "팩", "goodsName", "6팩"));
        assertThat(errors(r, proposal(r, facts, "수량", "6개", Calculation.Operation.PACK_COUNT, "개", "b"))).isEmpty();
    }
    @Test void rejectsMixedItemWeightAndSelectingRepresentativeButAllowsExplicitGift() {
        var r = request(List.of("개당 중량"), "160g 200g", "160g 200g");
        var a = fact("a", "main-a", Measure.WEIGHT, Scope.ITEM, "160", "g", "goodsName", "160g");
        var b = fact("b", "main-b", Measure.WEIGHT, Scope.ITEM, "200", "g", "goodsName", "200g");
        assertThat(errors(r, proposal(r, List.of(a, b), "개당 중량", "360g", Calculation.Operation.SUM, "g", "a", "b")))
                .anyMatch(e -> e.startsWith("QUANTITY_MIXED_ITEMS"));
        assertThat(errors(r, proposal(r, List.of(a, b), "개당 중량", "160g", Calculation.Operation.DIRECT, "g", "a")))
                .anyMatch(e -> e.startsWith("QUANTITY_MIXED_ITEMS"));
        r = request(List.of("개당 중량"), "160g + 사은품 200g", "160g + 사은품 200g");
        var gift = new Fact(b.id(), b.optionId(), b.componentId(), Role.EXTRA, b.measure(), b.scope(), b.amount(), b.unit(), b.source(), "사은품 200g");
        assertThat(errors(r, proposal(r, List.of(a, gift), "개당 중량", "160g", Calculation.Operation.DIRECT, "g", "a"))).isEmpty();
    }
    @Test void rejectsInventedQuoteNumberWrongSourceAndMissingSourceReview() {
        var r = request(List.of("수량"), "4팩", "6팩");
        for (var f : List.of(fact("a", "main", Measure.COUNT, Scope.TOTAL, "4", "팩", "productNoticeText", "4팩"),
                fact("a", "main", Measure.COUNT, Scope.TOTAL, "6", "팩", "goodsName", "4팩"),
                fact("a", "main", Measure.COUNT, Scope.TOTAL, "4", "팩", "goodsName", "4팩과6팩")))
            assertThat(errors(r, proposal(r, List.of(f), "수량", "4개", Calculation.Operation.DIRECT, "개", "a"))).isNotEmpty();
        var p = proposal(r, List.of(fact("a", "main", Measure.COUNT, Scope.TOTAL, "4", "팩", "goodsName", "4팩")),
                "수량", "4개", Calculation.Operation.DIRECT, "개", "a");
        p = new MappingProposal(true, .95, p.mappings(), p.reason(), new QuantityEvidence(p.quantityEvidence().facts(), p.quantityEvidence().bindings(), List.of()));
        assertThat(errors(r, p)).anyMatch(e -> e.startsWith("QUANTITY_SOURCE_COVERAGE"));
    }
    @Test void ignoresOnlyNoRelevantFactReviewOfSourceMissingFromRequest() {
        var r = request(List.of("수량"), "4팩", null);
        var f = fact("a", "main", Measure.COUNT, Scope.TOTAL, "4", "팩", "goodsName", "4팩");
        var p = proposal(r, List.of(f), "수량", "4개", Calculation.Operation.DIRECT, "개", "a");
        var absent = new SourceReview("1", "productCompositionText", Status.NO_RELEVANT_FACT);
        assertThat(errors(r, p)).isEmpty();
        assertThat(errors(r, withReviews(p, List.of(f), absent))).isEmpty();
        assertThat(AiValueContractTest.assess(r, withReviews(p, List.of(f), absent)).success()).isTrue();

        // 없는 출처의 추출·모호 표시, 중복, 모르는 단품·출처는 계속 반려한다.
        for (var reviews : List.of(
                List.of(new SourceReview("1", "productCompositionText", Status.EXTRACTED)),
                List.of(new SourceReview("1", "productCompositionText", Status.AMBIGUOUS)),
                List.of(absent, absent),
                List.of(new SourceReview("1", "goodsName", Status.EXTRACTED)),
                List.of(new SourceReview("999", "productCompositionText", Status.NO_RELEVANT_FACT)),
                List.of(new SourceReview("1", "unknownText", Status.NO_RELEVANT_FACT)),
                List.of(new SourceReview("1", null, Status.NO_RELEVANT_FACT))))
            assertThat(errors(r, withReviews(p, List.of(f), reviews.toArray(SourceReview[]::new)))).as(reviews.toString())
                    .anyMatch(e -> e.startsWith("QUANTITY_SOURCE_COVERAGE"));
        // 없는 출처에서 사실을 뽑았다고 하면 '관련 사실 없음'으로 적어도 반려한다.
        var invented = fact("b", "main", Measure.COUNT, Scope.TOTAL, "4", "팩", "productCompositionText", "4팩");
        assertThat(errors(r, withReviews(p, List.of(f, invented), absent)))
                .anyMatch(e -> e.startsWith("QUANTITY_SOURCE_COVERAGE"))
                .anyMatch(e -> e.startsWith("QUANTITY_SOURCE_MISMATCH"));
    }
    @Test void allowsExtractedReviewOnlyWhenSourceRepeatsTheSameCountForQuantityOnlyRequest() {
        var f = fact("a", "main", Measure.COUNT, Scope.TOTAL, "40", "개", "goodsName", "40구");
        var r = request(List.of("수량"), "무항생제 유정란 40구", "유정란 40구");
        assertThat(errors(r, extractedComposition(r, f))).isEmpty();
        var result = AiValueContractTest.assess(r, extractedComposition(r, f));
        assertThat(result.success()).isTrue();
        assertThat(result.aiAssessment().quantityEvidence()).isEqualTo(extractedComposition(r, f).quantityEvidence());
        var gift = request(List.of("수량"), "무항생제 유정란 40구", "유정란 40구 + 보관함 증정");
        assertThat(errors(gift, extractedComposition(gift, f))).isEmpty();

        // 같은 문구가 없거나, 다른 개수·곱셈·합산이 있으면 계속 반려한다.
        for (String composition : List.of("유정란", "유정란 140구", "유정란 40구 2판 10개", "유정란 40구 x 2", "유정란 40구 + 10구", "유정란 40구 두 박스")) {
            var other = request(List.of("수량"), "무항생제 유정란 40구", composition);
            assertThat(errors(other, extractedComposition(other, f))).as(composition)
                    .anyMatch(e -> e.startsWith("QUANTITY_SOURCE_COVERAGE"));
        }
        // 개당 값도 묻는 상품은 같은 문구가 있어도 완화하지 않는다.
        for (String target : List.of("개당 수량", "개당 중량", "개당 용량")) {
            var both = request(List.of("수량", target), "무항생제 유정란 40구", "유정란 40구");
            assertThat(errors(both, extractedComposition(both, f))).as(target)
                    .anyMatch(e -> e.startsWith("QUANTITY_SOURCE_COVERAGE"));
        }
    }
    @Test void treatsCountRightAfterPhysicalAmountAsSaleCountEvenWhenAiMarksItAsPackContent() {
        for (String name : List.of("캔김 30g 6개", "어묵바 280gx6팩", "세제 1,000ml x 6병")) {
            var r = request(List.of("수량"), name, name);
            var p = packScoped(r, "6");
            var result = AiValueContractTest.assess(r, p);
            assertThat(result.validationErrors()).as(name).isEmpty();
            assertThat(result.success()).as(name).isTrue();
            // AI가 낸 근거는 그대로 남긴다.
            assertThat(result.aiAssessment().quantityEvidence()).isEqualTo(p.quantityEvidence());
        }
        // 물리량 뒤가 아니거나, 세트·마스크·시트류이거나, 다른 개수·곱셈·합산이 있으면 계속 반려한다.
        for (String name : List.of("캡슐세제 6개", "선물세트 30g 6개", "마스크 25ml x 6개", "팩 시트 25ml x 6개", "새우까스 1kg (6개입)",
                "캔김 30g 6개 2박스", "캔김 30g 6개 x 2", "캔김 30g 6개 + 김자반")) {
            var r = request(List.of("수량"), name, null);
            assertThat(errors(r, packScoped(r, "6"))).as(name).isNotEmpty();
        }
        // 구성의 개수가 다르거나 AI가 다른 숫자를 수량으로 냈을 때도 반려한다.
        var other = request(List.of("수량"), "캔김 30g 6개", "캔김 30g 9개");
        assertThat(errors(other, packScoped(other, "6"))).isNotEmpty();
        var wrong = request(List.of("수량"), "캔김 30g 6개", null);
        assertThat(errors(wrong, packScoped(wrong, "30"))).isNotEmpty();
    }
    /** 상품명의 개수를 PACK으로 분류하고 수량으로 낸 제안. 연결은 서버가 만든다. */
    private static MappingProposal packScoped(InferenceRequest r, String amount) {
        var f = fact("a", "main", Measure.COUNT, Scope.PACK, amount, "개", "goodsName", r.goodsName());
        var p = proposal(r, List.of(f), "수량", amount + "개", Calculation.Operation.DIRECT, "개", "a");
        return new MappingProposal(p.certain(), p.confidence(), p.mappings(), p.reason(),
                new QuantityEvidence(p.quantityEvidence().facts(), null, p.quantityEvidence().sourceReviews()));
    }
    /** 사실은 상품명에서만 뽑고 구성도 EXTRACTED로 표시한 제안. */
    private static MappingProposal extractedComposition(InferenceRequest r, Fact f) {
        var p = proposal(r, List.of(f), "수량", "40개", Calculation.Operation.DIRECT, "개", "a");
        var reviews = p.quantityEvidence().sourceReviews().stream().map(s -> s.source().equals("productCompositionText")
                ? new SourceReview(s.optionId(), s.source(), Status.EXTRACTED) : s).toList();
        return new MappingProposal(p.certain(), p.confidence(), p.mappings(), p.reason(),
                new QuantityEvidence(p.quantityEvidence().facts(), p.quantityEvidence().bindings(), reviews));
    }
    private static MappingProposal withReviews(MappingProposal p, List<Fact> facts, SourceReview... added) {
        List<SourceReview> reviews = new ArrayList<>(p.quantityEvidence().sourceReviews());
        reviews.addAll(Arrays.asList(added));
        return new MappingProposal(p.certain(), p.confidence(), p.mappings(), p.reason(),
                new QuantityEvidence(facts, p.quantityEvidence().bindings(), reviews));
    }
    @Test void acceptsExplicitSingleSetWithoutFabricatingNumericQuote() {
        var r = request(List.of("수량"), "칫솔 세트", "칫솔 세트");
        var fact = fact("a", "main", Measure.COUNT, Scope.TOTAL, null, "세트", "goodsName", "칫솔 세트");
        assertThat(errors(r, proposal(r, List.of(fact), "수량", "1세트", Calculation.Operation.PACK_COUNT, "세트", "a"))).isEmpty();
    }

    @Test void rejectsCountUnitSpoofingNegativeClaimsAndCrossOptionEvidence() {
        for (String quote : List.of("70ml", "70g", "-70개")) {
            var r = request(List.of("수량"), quote, quote);
            var f = fact("a", "main", Measure.COUNT, Scope.TOTAL, "70", "개", "goodsName", quote);
            assertThat(errors(r, proposal(r, List.of(f), "수량", "70개", Calculation.Operation.DIRECT, "개", "a")))
                    .anyMatch(e -> e.startsWith("QUANTITY_EVIDENCE_INVALID"));
        }
        var r = new InferenceRequest("cross-option", "상품", null, List.of("수량"),
                List.of(new SourceOption("1", "4팩"), new SourceOption("2", "6팩")), "상품 정보");
        var f = fact("a", "main", Measure.COUNT, Scope.TOTAL, "6", "팩", "optionName1", "6팩");
        assertThat(errors(r, proposal(r, List.of(f), "수량", "6개", Calculation.Operation.DIRECT, "개", "a")))
                .anyMatch(e -> e.startsWith("QUANTITY_SOURCE_MISMATCH"));
    }

    @Test void rejectsDanglingLinksDuplicateFactsAndScopeSubstitution() {
        var r = request(List.of("수량"), "4팩", "4팩");
        var f = fact("a", "main", Measure.COUNT, Scope.TOTAL, "4", "팩", "goodsName", "4팩");
        var p = proposal(r, List.of(f), "수량", "4개", Calculation.Operation.DIRECT, "개", "a");
        for (var b : List.of(new Binding("1", "수량", "main", Scope.TOTAL, List.of("missing")),
                new Binding("1", "수량", "main", Scope.PACK, List.of("a")),
                new Binding("1", "수량", "main", Scope.TOTAL, List.of("a", "a")))) {
            var changed = new MappingProposal(true, .95, p.mappings(), p.reason(), context(r, List.of(f), List.of(b)));
            assertThat(errors(r, changed)).isNotEmpty();
        }
        assertThat(errors(r, new MappingProposal(true, .95, p.mappings(), p.reason(), context(r, List.of(f, f), p.quantityEvidence().bindings()))))
                .anyMatch(e -> e.startsWith("QUANTITY_EVIDENCE_INVALID"));
    }

    @Test void acceptsTotalCountAcrossComponentsButRejectsDuplicateObservationSum() {
        var r = request(List.of("수량"), "A 15팩 B 3팩", "A 15팩 B 3팩");
        var facts = List.of(fact("a", "A", Measure.COUNT, Scope.TOTAL, "15", "팩", "goodsName", "A 15팩"),
                fact("b", "B", Measure.COUNT, Scope.TOTAL, "3", "팩", "goodsName", "B 3팩"));
        var p = proposal(r, facts, "수량", "18개", Calculation.Operation.SUM, "개", "a", "b");
        var context = context(r, facts, List.of(new Binding("1", "수량", "*", Scope.TOTAL, List.of("a", "b"))));
        assertThat(errors(r, new MappingProposal(true, .95, p.mappings(), p.reason(), context))).isEmpty();
        var duplicate = fact("b", "A", Measure.COUNT, Scope.TOTAL, "15", "팩", "productCompositionText", "A 15팩");
        assertThat(errors(r, proposal(r, List.of(facts.get(0), duplicate), "수량", "30개", Calculation.Operation.SUM, "개", "a", "b")))
                .anyMatch(e -> e.startsWith("QUANTITY_OPERAND_MISMATCH"));
    }

    @Test void rejectsMalformedContextsWithoutThrowingAndAllowsCommaNumbers() {
        var r = request(List.of("개당 중량"), "1,000g", "1,000g");
        var f = fact("a", "main", Measure.WEIGHT, Scope.ITEM, "1,000", "g", "goodsName", "1,000g");
        var p = proposal(r, List.of(f), "개당 중량", "1kg", Calculation.Operation.CONVERT, "kg", "a");
        assertThat(errors(r, p)).isEmpty();
        var broken = new QuantityEvidence(Arrays.asList((Fact) null), Arrays.asList((Binding) null), Arrays.asList((SourceReview) null));
        assertThat(errors(r, new MappingProposal(true, .95, p.mappings(), p.reason(), broken))).isNotEmpty();
    }

    @Test void fullRejectionPreservesContextWithoutAdditionalAiCall() throws Exception {
        var r = request(List.of("수량"), "4팩", "3팩");
        var facts = List.of(fact("a", "main", Measure.COUNT, Scope.TOTAL, "4", "팩", "goodsName", "4팩"),
                fact("b", "main", Measure.COUNT, Scope.TOTAL, "3", "팩", "productCompositionText", "3팩"));
        var p = proposal(r, facts, "수량", "3개", Calculation.Operation.PACK_COUNT, "개", "b");
        var model = org.mockito.Mockito.mock(org.springframework.ai.chat.model.ChatModel.class);
        var generation = new org.springframework.ai.chat.model.Generation(
                new org.springframework.ai.chat.messages.AssistantMessage(new ObjectMapper().writeValueAsString(p)),
                org.springframework.ai.chat.metadata.ChatGenerationMetadata.builder().finishReason("stop").build());
        org.mockito.Mockito.when(model.call(org.mockito.ArgumentMatchers.any(org.springframework.ai.chat.prompt.Prompt.class)))
                .thenReturn(new org.springframework.ai.chat.model.ChatResponse(List.of(generation)));
        var result = new PurchaseOptionAiService(model, new ObjectMapper()).infer(r);
        assertThat(result.certain()).isFalse();
        assertThat(result.quantityEvidence()).isEqualTo(p.quantityEvidence());
        assertThat(result.reason()).contains("QUANTITY_SOURCE_CONFLICT");
        org.mockito.Mockito.verify(model, org.mockito.Mockito.times(1)).call(org.mockito.ArgumentMatchers.any(org.springframework.ai.chat.prompt.Prompt.class));
    }
}
