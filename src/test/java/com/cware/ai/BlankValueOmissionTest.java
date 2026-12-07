package com.cware.ai;

import com.cware.ai.inference.*;
import com.cware.ai.service.PurchaseOptionInferenceService;
import com.cware.ai.util.InputHashService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

/** 값만 비운 매핑은 생략으로 취급하고, 값이 있는 매핑·키 누락 항목은 기존대로 검증한다. */
class BlankValueOmissionTest {
    private static com.cware.ai.dto.InferenceResponse assess(MappingProposal proposal) {
        return new PurchaseOptionInferenceService(new RequestValidator(), ignored -> proposal, new ResultValidator(),
                new InputHashService(new ObjectMapper()), Fixtures.properties(List.of())).infer(Fixtures.request());
    }

    /** 1번 단품의 핏 매핑을 지정한 항목으로 바꾼 기본 제안. */
    private static MappingProposal replacingFit(MappingProposal.Entry fit) {
        var entries = new ArrayList<MappingProposal.Entry>();
        for (var e : Fixtures.proposal().mappings())
            entries.add("1".equals(e.optionId()) && "핏".equals(e.targetPurchaseOptionName()) ? fit : e);
        return new MappingProposal(true, .99, entries, "사유");
    }

    @Test void blankValueWithZeroConfidenceIsTreatedAsOmission() {
        assertThat(assess(Fixtures.proposal()).success()).isTrue();
        for (String blank : Arrays.asList("", "  ", null)) {
            var result = assess(replacingFit(new MappingProposal.Entry("1", "핏", blank, 0.0)));
            assertThat(result.success()).as("value=%s", blank).isTrue();
            assertThat(result.autoApplyCandidate()).isTrue();
            assertThat(result.validationErrors()).isEmpty();
            assertThat(result.optionMappings()).noneMatch(m -> "1".equals(m.optionId()) && "핏".equals(m.targetPurchaseOptionName()));
        }
    }

    @Test void lowConfidenceValueIsKeptAndStillHeld() {
        var result = assess(replacingFit(new MappingProposal.Entry("1", "핏", "배기핏", 0.0)));
        assertThat(result.success()).isFalse();
        assertThat(result.serverAssessment().decisionCode()).isEqualTo("LOW_CONFIDENCE");
    }

    @Test void entriesMissingKeysRemainFormatErrors() {
        var missingTarget = new MappingProposal.Entry("1", " ", "", 0.0);
        assertThat(BlankValueOmission.normalize(replacingFit(missingTarget)).mappings()).contains(missingTarget);
        assertThat(assess(replacingFit(missingTarget)).validationErrors()).anyMatch(e -> e.contains("누락"));
    }

    @Test void optionWithOnlyBlankValuesIsStillMissing() {
        var onlyBlank = new MappingProposal(true, .99, List.of(new MappingProposal.Entry("1", "색상", "", 0.0)), "사유");
        var result = assess(onlyBlank);
        assertThat(result.success()).isFalse();
        assertThat(result.validationErrors()).contains("단품의 구매옵션 매핑이 누락되었습니다.");
    }

    @Test void unchangedProposalIsReturnedAsIs() {
        var proposal = Fixtures.proposal();
        assertThat(BlankValueOmission.normalize(proposal)).isSameAs(proposal);
        assertThat(BlankValueOmission.normalize(null)).isNull();
    }
}
