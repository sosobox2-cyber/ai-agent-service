package com.cware.ai;

import com.cware.ai.dto.*;
import com.cware.ai.inference.*;
import com.cware.ai.service.PurchaseOptionInferenceService;
import com.cware.ai.util.InputHashService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

/** 오답률이 높은 구매옵션이 허용된 상품은 검증을 통과해도 자동 적용 후보에서 뺀다(2026-10-29 결정). */
class AutoApplyPolicyTest {
    private static final List<String> HELD = List.of("사이즈", "모델명/품번", "개당 캡슐/정", "침구류사이즈");
    // 생략된 채 승인된 행이 확정값 평가에서 모두 오답이었던 대상(2026-12-08 결정). 운영 기본값과 같다.
    private static final List<String> OMISSION = List.of("수량", "패션의류/잡화 사이즈", "여성위생용품 사이즈");

    private InferenceResponse infer(List<String> allowed, MappingProposal proposal) {
        return infer(allowed, proposal, List.of(new SourceOption("1", "단일상품")));
    }

    private InferenceResponse infer(List<String> allowed, MappingProposal proposal, List<SourceOption> options) {
        var request = new InferenceRequest("policy", "평가 상품", null, allowed, options, "검증용 상품 정보", List.of());
        return new PurchaseOptionInferenceService(new RequestValidator(), ignored -> proposal, new ResultValidator(),
                new InputHashService(new ObjectMapper()), Fixtures.properties(HELD, OMISSION)).infer(request);
    }

    @Test void defaultsMatchDecidedTargets() {
        // 설정 파일에 값이 없을 때 쓰는 기본 목록이 결정한 목록과 같아야 한다.
        var defaults = org.springframework.boot.context.properties.bind.DefaultValue.class;
        // @DefaultValue는 레코드 생성자 매개변수에 붙는다. 마지막 매개변수가 omissionReviewTargets다.
        var params = com.cware.ai.config.InferenceProperties.class.getDeclaredConstructors()[0].getParameters();
        assertThat(params[params.length - 1].getAnnotation(defaults).value()).containsExactlyElementsOf(OMISSION);
        assertThat(params[params.length - 2].getAnnotation(defaults).value()).containsExactlyElementsOf(HELD);
    }

    @Test void holdsValidatedResultWhenReviewOnlyTargetIsAllowed() {
        var proposal = new MappingProposal(true, .95, List.of(new MappingProposal.Entry("1", "색상", "블랙", .95)), "색상만 판단");
        // 모델명이 허용됐지만 AI가 생략했다. 생략은 승인하되 모델명 대상 상품이므로 자동 적용하지 않는다.
        var held = infer(List.of("색상", "모델명/품번"), proposal);
        assertThat(held.success()).isTrue();
        assertThat(held.autoApplyCandidate()).isFalse();
        assertThat(held.errorCode()).isNull();
        assertThat(held.optionMappings()).extracting(OptionMapping::value).containsExactly("블랙");
        assertThat(held.items()).isNotEmpty();
        assertThat(held.serverAssessment().decisionCode()).isEqualTo("ACCEPTED_REVIEW_POLICY");
        assertThat(held.serverAssessment().reason()).contains("모델명/품번");
        assertThat(held.serverAssessment().reviewTargets()).containsExactly("모델명/품번");
        assertThat(held.resultStatus()).isEqualTo("CONFIRM_REQUIRED");
    }

    @Test void resultStatusSurvivesSerializationAndIsIgnoredWhenStoredRunsAreRead() throws Exception {
        var proposal = new MappingProposal(true, .95, List.of(new MappingProposal.Entry("1", "색상", "블랙", .95)), "색상만 판단");
        var held = infer(List.of("색상", "모델명/품번"), proposal);
        var mapper = new ObjectMapper();
        var json = mapper.readTree(mapper.writeValueAsString(held));
        assertThat(json.get("resultStatus").asText()).isEqualTo("CONFIRM_REQUIRED");
        assertThat(json.at("/serverAssessment/reviewTargets/0").asText()).isEqualTo("모델명/품번");
        // 평가 저장소는 응답을 다시 읽는다. 출력 전용 resultStatus가 있어도, 이전 기록에 새 필드가 없어도 읽혀야 한다.
        var strict = new ObjectMapper().enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        assertThat(strict.treeToValue(json, InferenceResponse.class).serverAssessment().reviewTargets()).containsExactly("모델명/품번");
        ((com.fasterxml.jackson.databind.node.ObjectNode) json.get("serverAssessment")).remove("reviewTargets");
        assertThat(strict.treeToValue(json, InferenceResponse.class).serverAssessment().reviewTargets()).isEmpty();
    }

    @Test void compactKeepsRejectedProposalsForReview() {
        var proposal = new MappingProposal(true, .50, List.of(new MappingProposal.Entry("1", "색상", "블랙", .50)), "낮은 신뢰도");
        var rejected = infer(List.of("색상"), proposal).compact();
        assertThat(rejected.resultStatus()).isEqualTo("REVIEW_REQUIRED");
        assertThat(rejected.aiAssessment().mappings()).hasSize(1);
    }

    @Test void keepsAutoApplyForOtherTargetsAndOmittedOptions() {
        var proposal = new MappingProposal(true, .95, List.of(new MappingProposal.Entry("1", "색상", "블랙", .95)), "색상만 판단");
        // 위험 대상이 없는 상품은 생략 보류 대상이 아닌 허용 옵션(신발사이즈)을 생략해도 기존처럼 자동 적용 후보다.
        var applied = infer(List.of("색상", "신발사이즈"), proposal);
        assertThat(applied.success()).isTrue();
        assertThat(applied.autoApplyCandidate()).isTrue();
        assertThat(applied.serverAssessment().decisionCode()).isEqualTo("ACCEPTED");
        assertThat(applied.serverAssessment().reviewTargets()).isEmpty();
        assertThat(applied.resultStatus()).isEqualTo("AUTO_APPLY");
        // 반대로 색상을 생략하고 사이즈를 낸 상품도 자동 적용 후보다(색상 생략은 대부분 정답이었다).
        var sizeOnly = new MappingProposal(true, .95, List.of(new MappingProposal.Entry("1", "패션의류/잡화 사이즈", "95", .95)), "사이즈만 판단");
        assertThat(infer(List.of("색상", "패션의류/잡화 사이즈"), sizeOnly).autoApplyCandidate()).isTrue();
    }

    @Test void holdsWhenOmissionReviewTargetIsMissing() {
        var proposal = new MappingProposal(true, .95, List.of(new MappingProposal.Entry("1", "색상", "블랙", .95)), "색상만 판단");
        // 패션의류/잡화 사이즈가 허용됐는데 AI가 생략했다. 검증은 통과하지만 사람 확인 후 적용한다.
        var held = infer(List.of("색상", "패션의류/잡화 사이즈"), proposal);
        assertThat(held.success()).isTrue();
        assertThat(held.autoApplyCandidate()).isFalse();
        assertThat(held.serverAssessment().decisionCode()).isEqualTo("ACCEPTED_REVIEW_POLICY");
        assertThat(held.serverAssessment().reason()).contains("생략된 구매옵션(패션의류/잡화 사이즈)");
        assertThat(held.serverAssessment().reviewTargets()).containsExactly("패션의류/잡화 사이즈");
        assertThat(held.resultStatus()).isEqualTo("CONFIRM_REQUIRED");
        assertThat(held.optionMappings()).extracting(OptionMapping::value).containsExactly("블랙");
    }

    @Test void quantityFilledByImplicitSinglePolicyIsNotOmission() {
        // 단일상품이고 원문에 판매 개수가 없으면 서버가 수량=1개를 채운다. 이 수량은 생략이 아니므로 자동 적용 후보다.
        var proposal = new MappingProposal(true, .95, List.of(new MappingProposal.Entry("1", "색상", "블랙", .95)), "색상만 판단");
        var applied = infer(List.of("색상", "수량"), proposal);
        assertThat(applied.optionMappings()).extracting(OptionMapping::targetPurchaseOptionName).contains("수량");
        assertThat(applied.success()).isTrue();
        assertThat(applied.autoApplyCandidate()).isTrue();
    }

    @Test void holdsWhenQuantityIsOmittedWithoutServerPolicy() {
        // 단일상품이 아니어서 서버 1개 정책이 적용되지 않는 상품이 수량 없이 승인되면 사람 확인 후 적용한다.
        // AI는 모든 출처를 검토했지만 수량 사실을 찾지 못했다며 수량을 생략했다. 구조 검증은 통과한다.
        var reviews = List.of("goodsName", "productNoticeText", "optionName1").stream()
                .map(s -> new QuantityEvidence.SourceReview("1", s, QuantityEvidence.Status.NO_RELEVANT_FACT)).toList();
        var proposal = new MappingProposal(true, .95, List.of(new MappingProposal.Entry("1", "색상", "블랙", .95)), "색상만 판단",
                new QuantityEvidence(List.of(), null, reviews));
        var held = infer(List.of("색상", "수량"), proposal, List.of(new SourceOption("1", "블랙")));
        assertThat(held.validationErrors()).isEmpty();
        assertThat(held.success()).isTrue();
        assertThat(held.autoApplyCandidate()).isFalse();
        assertThat(held.serverAssessment().reviewTargets()).containsExactly("수량");
    }

    @Test void holdsWhenAnyOptionMissesTheTargetAndCombinesWithReviewOnlyTargets() {
        // 단품 둘 중 하나만 사이즈가 있으면 생략이다. 모델명/품번(사람 확인 대상)과 함께 이유를 모두 남긴다.
        var proposal = new MappingProposal(true, .95, List.of(
                new MappingProposal.Entry("1", "패션의류/잡화 사이즈", "90", .95),
                new MappingProposal.Entry("2", "패션의류/잡화 사이즈", "95", .95)), "둘 다 사이즈");
        var options = List.of(new SourceOption("1", "90"), new SourceOption("2", "95"));
        assertThat(infer(List.of("패션의류/잡화 사이즈"), proposal, options).autoApplyCandidate()).isTrue();
        var partial = new MappingProposal(true, .95, List.of(new MappingProposal.Entry("1", "패션의류/잡화 사이즈", "90", .95),
                new MappingProposal.Entry("2", "색상", "블랙", .95)), "한 단품만 사이즈");
        var held = infer(List.of("패션의류/잡화 사이즈", "색상", "모델명/품번"), partial, options);
        assertThat(held.autoApplyCandidate()).isFalse();
        assertThat(held.serverAssessment().reviewTargets()).containsExactly("모델명/품번", "패션의류/잡화 사이즈");
        assertThat(held.serverAssessment().reason()).contains("사람 확인 대상 구매옵션(모델명/품번)", "생략된 구매옵션(패션의류/잡화 사이즈)");
    }

    private InferenceResponse inferQuantity(String goodsName, String quantity) {
        var request = new InferenceRequest("policy", goodsName, null, List.of("색상", "수량"),
                List.of(new SourceOption("1", "블랙")), "검증용 상품 정보", List.of());
        var proposal = Fixtures.grounded(request, new MappingProposal(true, .95, List.of(
                new MappingProposal.Entry("1", "색상", "블랙", .95), new MappingProposal.Entry("1", "수량", quantity, .95)), "수량 판단"));
        return new PurchaseOptionInferenceService(new RequestValidator(), ignored -> proposal, new ResultValidator(),
                new InputHashService(new ObjectMapper()), Fixtures.properties(HELD, OMISSION)).infer(request);
    }

    @Test void holdsQuantityWhenSourceSumsTwoMultipliedComponents() {
        // 두 구성을 더해야 판매 수량이다(정답 10개). AI가 한 구성(5개)만 냈다. 값은 그대로 두고 사람 확인으로 보낸다.
        var held = inferQuantity("숯불구이맛 70g x5개 + 불닭 70g x5개", "5개");
        assertThat(held.validationErrors()).isEmpty();
        assertThat(held.success()).isTrue();
        assertThat(held.autoApplyCandidate()).isFalse();
        assertThat(held.serverAssessment().decisionCode()).isEqualTo("ACCEPTED_REVIEW_POLICY");
        assertThat(held.serverAssessment().reviewTargets()).containsExactly("수량");
        assertThat(held.serverAssessment().reason()).contains("합산·포장 단위");
        assertThat(held.items().get(0).purchaseOptions()).containsEntry("수량", "5개");
    }

    @Test void holdsQuantityOtherThanOneWhenSourceSellsOnePackage() {
        // 한 봉지로 판매한다(정답 1개). AI가 안에 든 개수(50개)를 냈다.
        var held = inferQuantity("기타 피크(50개) 한봉지", "50개");
        assertThat(held.validationErrors()).isEmpty();
        assertThat(held.autoApplyCandidate()).isFalse();
        assertThat(held.serverAssessment().reviewTargets()).containsExactly("수량");
        // 같은 패턴이 없는 일반 수량은 그대로 자동 적용 후보다.
        assertThat(inferQuantity("기타 피크 50개", "50개").autoApplyCandidate()).isTrue();
    }

    @Test void ambiguousQuantityPatterns() {
        var request = (java.util.function.Function<String, InferenceRequest>) name -> new InferenceRequest("p", name, null,
                List.of("수량"), List.of(new SourceOption("1", "블랙")), "정보", List.of());
        java.util.function.Function<String, List<OptionMapping>> qty = v -> List.of(
                new OptionMapping("1", "블랙", "수량", v, .95, null, null, null));
        // 한 포장 표기: 수량이 1이면 이미 포장 단위로 낸 것이므로 보류하지 않는다.
        assertThat(AmbiguousQuantityPolicy.ambiguous(request.apply("머그 4P세트"), qty.apply("4개"))).isTrue();
        assertThat(AmbiguousQuantityPolicy.ambiguous(request.apply("머그 4P세트"), qty.apply("1세트"))).isFalse();
        assertThat(AmbiguousQuantityPolicy.ambiguous(request.apply("김 30봉(1박스)"), qty.apply("30개"))).isTrue();
        // 합산 표기는 값과 관계없이 보류한다.
        assertThat(AmbiguousQuantityPolicy.ambiguous(request.apply("참치 100g x8개 +마요참치 100g x8개"), qty.apply("16개"))).isTrue();
        // 곱셈 하나, 수량 매핑 없음은 보류하지 않는다.
        assertThat(AmbiguousQuantityPolicy.ambiguous(request.apply("참치 100g x8개"), qty.apply("8개"))).isFalse();
        assertThat(AmbiguousQuantityPolicy.ambiguous(request.apply("머그 4P세트"), List.of())).isFalse();
    }

    @Test void holdsPerPackCountWhenItIsTheTotalOfSeveralPacks() {
        // 90롤이 3팩에 나뉜 상품이다(정답 30롤). AI가 전체 개수를 팩당 개수로 냈다. 값은 그대로 두고 사람 확인으로 보낸다.
        var request = new InferenceRequest("policy", "녹차 화장지 25m 90롤(3팩)", null, List.of("개당 수량", "수량"),
                List.of(new SourceOption("1", "단일상품")), "검증용 상품 정보", List.of());
        var proposal = Fixtures.grounded(request, new MappingProposal(true, .95, List.of(
                new MappingProposal.Entry("1", "개당 수량", "90롤", .95), new MappingProposal.Entry("1", "수량", "3개", .95)), "수량 판단"));
        var held = new PurchaseOptionInferenceService(new RequestValidator(), ignored -> proposal, new ResultValidator(),
                new InputHashService(new ObjectMapper()), Fixtures.properties(HELD, OMISSION)).infer(request);
        assertThat(held.validationErrors()).isEmpty();
        assertThat(held.success()).isTrue();
        assertThat(held.autoApplyCandidate()).isFalse();
        assertThat(held.serverAssessment().decisionCode()).isEqualTo("ACCEPTED_REVIEW_POLICY");
        assertThat(held.serverAssessment().reviewTargets()).containsExactly("개당 수량");
        assertThat(held.serverAssessment().reason()).contains("개당 값(개당 수량)");
        assertThat(held.items().get(0).purchaseOptions()).containsEntry("개당 수량", "90롤");
    }

    @Test void ambiguousPerUnitPatterns() {
        // 전체 개수를 팩당 개수로 낸 경우만 보류한다. 나눈 값이거나 포장이 하나면 보류하지 않는다.
        assertThat(perUnit("화장지 90롤(3팩)", "수량", "3개", "개당 수량", "90롤")).containsExactly("개당 수량");
        assertThat(perUnit("화장지 90롤(3팩)", "수량", "3개", "개당 수량", "30롤")).isEmpty();
        assertThat(perUnit("화장지 30롤(1팩)", "수량", "1개", "개당 수량", "30롤")).isEmpty();
        assertThat(perUnit("화장지 30롤 3팩", "수량", "3개", "개당 수량", "30롤")).isEmpty();
        // 박스로 팔면서 한 봉의 무게를 낸 경우만 보류한다. 박스 전체 무게나 봉 단위 판매는 보류하지 않는다.
        assertThat(perUnit("견과 30봉(1박스) 1봉당 16g", "수량", "1박스", "개당 중량", "16g")).containsExactly("개당 중량");
        assertThat(perUnit("음료 24병(2박스) 500ml", "수량", "2박스", "개당 용량", "500ml")).containsExactly("개당 용량");
        assertThat(perUnit("견과 30봉(1박스) 1봉당 16g", "수량", "1박스", "개당 중량", "480g")).isEmpty();
        assertThat(perUnit("견과 30봉(1박스) 1봉당 16g", "수량", "30개", "개당 중량", "16g")).isEmpty();
        assertThat(perUnit("견과 30봉 1봉당 16g", "수량", "1박스", "개당 중량", "16g")).isEmpty();
        // 수량이 없거나 단품이 여러 개면 이 규칙을 쓰지 않는다.
        assertThat(perUnit("화장지 90롤(3팩)", "색상", "흰색", "개당 수량", "90롤")).isEmpty();
        var two = new InferenceRequest("p", "화장지 90롤(3팩)", null, List.of("수량", "개당 수량"),
                List.of(new SourceOption("1", "흰색"), new SourceOption("2", "녹색")), "정보", List.of());
        assertThat(AmbiguousQuantityPolicy.ambiguousPerUnit(two, List.of(mapping("수량", "3개"), mapping("개당 수량", "90롤")))).isEmpty();
    }
    private static List<String> perUnit(String name, String target1, String value1, String target2, String value2) {
        var request = new InferenceRequest("p", name, null, List.of(target1, target2), List.of(new SourceOption("1", "단일상품")), "정보", List.of());
        return AmbiguousQuantityPolicy.ambiguousPerUnit(request, List.of(mapping(target1, value1), mapping(target2, value2)));
    }
    private static OptionMapping mapping(String target, String value) {
        return new OptionMapping("1", "단일상품", target, value, .95, null, null, null);
    }

    @Test void rejectionStaysRejection() {
        var proposal = new MappingProposal(true, .50, List.of(new MappingProposal.Entry("1", "색상", "블랙", .50)), "낮은 신뢰도");
        var rejected = infer(List.of("색상", "사이즈"), proposal);
        assertThat(rejected.success()).isFalse();
        assertThat(rejected.autoApplyCandidate()).isFalse();
        assertThat(rejected.serverAssessment().decisionCode()).isEqualTo("LOW_CONFIDENCE");
    }
}
