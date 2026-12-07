package com.cware.ai;

import com.cware.ai.config.AiRetryProperties;
import com.cware.ai.dto.InferenceRequest;
import com.cware.ai.inference.*;
import com.cware.ai.service.PurchaseOptionInferenceService;
import com.cware.ai.util.InputHashService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.nio.file.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

/**
 * 저장된 v46 AI 제안을 서버 검증만 다시 거쳐 빈 값 생략 처리의 효과를 잰다. AI 호출은 없다.
 * 입력의 proposal은 어댑터가 certain=false로 바꾸기 전의 AI 판단으로 복원한 것이다.
 * LIGHT 단계에서 빈 값 때문에 FULL로 재시도된 경로의 변화는 재현하지 못한다.
 */
@EnabledIfSystemProperty(named = "v46.replay.input", matches = ".+")
class V46BlankOmissionReplayTest {
    @Test void replayStoredProposals() throws Exception {
        var mapper = new ObjectMapper();
        var aiValidator = new AiInferenceValidator(new ResultValidator(), AiRetryProperties.defaults());
        boolean omit = !Boolean.getBoolean("v46.replay.baseline");
        var rows = new ArrayList<Map<String, Object>>();
        for (var row : mapper.readTree(Files.readString(Path.of(System.getProperty("v46.replay.input"))))) {
            var request = mapper.treeToValue(row.path("request"), InferenceRequest.class);
            var proposal = mapper.treeToValue(row.path("proposal"), MappingProposal.class);
            // 어댑터 경로: 빈 값 생략 → 기존 정규화 → AI 검증. 실패하면 어댑터처럼 certain=false로 바꾼다.
            // 저장된 매핑은 이미 개수 단위 정규화를 거쳤으므로 CountUnitNormalizer(패키지 내부)는 생략한다.
            var normalized = PackCapacityNormalizer.normalize(request, ImplicitSingleQuantityPolicy.normalize(request,
                    omit ? BlankValueOmission.normalize(proposal) : proposal));
            var validation = aiValidator.validate(request, normalized);
            var adapted = validation.valid() ? normalized : new MappingProposal(false, normalized.confidence(),
                    normalized.mappings(), "REVIEW_REQUIRED: " + validation.reasons(), normalized.quantityEvidence());
            var result = new PurchaseOptionInferenceService(new RequestValidator(), ignored -> adapted, new ResultValidator(),
                    new InputHashService(new ObjectMapper()), Fixtures.properties()).infer(request);
            var out = new LinkedHashMap<String, Object>();
            out.put("key", row.path("key").asText());
            out.put("before", row.path("before").asBoolean());
            out.put("after", result.success());
            out.put("auto", result.autoApplyCandidate());
            out.put("decision", result.serverAssessment().decisionCode());
            out.put("errors", validation.valid() ? result.validationErrors()
                    : validation.errors().stream().map(AiInferenceValidationResult.ValidationError::message).toList());
            rows.add(out);
        }
        assertThat(rows).isNotEmpty();
        mapper.writerWithDefaultPrettyPrinter().writeValue(
                Path.of(System.getProperty("v46.replay.output", "target/v46-replay.json")).toFile(), rows);
    }
}
