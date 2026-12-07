package com.cware.ai.dto;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Objects;
/** 적용 가능한 매핑과 AI 제안·서버 판정·호출 사용량을 함께 전달하는 API 응답이다. */
// resultStatus는 다른 필드에서 계산하는 출력 전용 값이다. 저장된 평가 실행 기록을 다시 읽을 때는 무시한다.
@JsonIgnoreProperties(value = "resultStatus", allowGetters = true)
public record InferenceResponse(String goodsId, boolean success, boolean autoApplyCandidate, double confidence,
    List<OptionMapping> optionMappings, List<PurchaseOptionItem> items, String reason,
    List<String> validationErrors, String errorCode, String inputHash, String promptVersion, String inferenceSource,
    AiAssessment aiAssessment, ServerAssessment serverAssessment, List<AiCallUsage> aiUsage) {
    public InferenceResponse {
        // 사용량 목록은 항상 배열로 반환하고 외부에서 원본 목록을 변경해도 응답은 유지한다.
        aiUsage = aiUsage == null ? List.of() : List.copyOf(aiUsage);
    }
    public InferenceResponse(String goodsId, boolean success, boolean autoApplyCandidate, double confidence,
            List<OptionMapping> optionMappings, List<PurchaseOptionItem> items, String reason,
            List<String> validationErrors, String errorCode, String inputHash, String promptVersion, String inferenceSource) {
        this(goodsId, success, autoApplyCandidate, confidence, optionMappings, items, reason, validationErrors,
                errorCode, inputHash, promptVersion, inferenceSource, null, null, List.of());
    }

    /**
     * 호출자가 분기할 처리 상태. 기존 필드에서만 계산하므로 승인 판정을 바꾸지 않는다.
     * AUTO_APPLY: 자동 적용 후보, CONFIRM_REQUIRED: 값은 승인됐지만 사람 확인 대상,
     * REVIEW_REQUIRED: 적용할 최종 값이 없음, TEST_MODE: 모의 결과, ERROR: 요청 오류·AI 호출 실패 등 예외 응답.
     */
    @JsonProperty("resultStatus")
    public String resultStatus() {
        if ("NONE".equals(inferenceSource)) return "ERROR";
        if ("TEST".equals(inferenceSource)) return "TEST_MODE";
        if (success) return autoApplyCandidate ? "AUTO_APPLY" : "CONFIRM_REQUIRED";
        return "REVIEW_REQUIRED";
    }

    /** 기존 결과를 유지한 새 응답에 AI 판단과 서버 판정을 추가한다. */
    public InferenceResponse withAssessments(AiAssessment ai, ServerAssessment server) {
        return new InferenceResponse(goodsId, success, autoApplyCandidate, confidence, optionMappings, items,
                reason, validationErrors, errorCode, inputHash, promptVersion, inferenceSource, ai, server, aiUsage);
    }

    /** 최초 호출과 재시도에서 수집한 호출별 사용량을 새 응답에 추가한다. */
    public InferenceResponse withUsage(List<AiCallUsage> usage) {
        return new InferenceResponse(goodsId, success, autoApplyCandidate, confidence, optionMappings, items,
                reason, validationErrors, errorCode, inputHash, promptVersion, inferenceSource, aiAssessment, serverAssessment, usage);
    }

    /**
     * compact=true 응답. 다른 필드와 내용이 같은 AI 제안만 null로 비운다.
     * 승인 결과의 aiAssessment.mappings는 optionMappings와 같은 매핑이고, aiAssessment.reason은 최상위 reason과 같을 때만 비운다.
     * 반려 결과의 제안·근거와 quantityEvidence는 검토 자료이므로 그대로 둔다.
     */
    public InferenceResponse compact() {
        if (aiAssessment == null) return this;
        AiAssessment ai = new AiAssessment(aiAssessment.certain(), aiAssessment.confidence(),
                success ? null : aiAssessment.mappings(),
                Objects.equals(aiAssessment.reason(), reason) ? null : aiAssessment.reason(),
                aiAssessment.quantityEvidence());
        return withAssessments(ai, serverAssessment);
    }
}
