package com.cware.ai.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * 서버가 적용·보류한 이유와 최종 적용 신뢰도 기준을 AI 판단과 구분해 전달한다.
 * reviewTargets: ACCEPTED_REVIEW_POLICY일 때 사람 확인이 필요한 허용 구매옵션. 그 밖의 판정에서는 응답에 나오지 않는다.
 */
public record ServerAssessment(String decisionCode, String reason, Double confidenceThreshold,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> reviewTargets) {
    public ServerAssessment {
        reviewTargets = reviewTargets == null ? List.of() : List.copyOf(reviewTargets);
    }
    public ServerAssessment(String decisionCode, String reason, Double confidenceThreshold) {
        this(decisionCode, reason, confidenceThreshold, List.of());
    }
}
