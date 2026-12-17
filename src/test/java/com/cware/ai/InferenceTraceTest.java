package com.cware.ai;

import com.cware.ai.inference.MappingProposal;
import com.cware.ai.trace.InferenceTraceFilter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.model.*;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 요청·응답 원문 로그가 호출자가 보낸 그대로 남고, 인증 정보와 API 응답에는 영향이 없는지 검증한다. */
@SpringBootTest(properties = {"AI_TRACE_LOG_ENABLED=true", "app.security.enabled=true",
        "app.security.api-key=trace-test-key", "app.security.api-key-id=trace-test",
        "app.security.rate-limit.enabled=false", "app.ai.usage-jsonl-enabled=false"})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class InferenceTraceTest {
    static final String URL = "/api/v1/coupang/purchase-options/infer";
    static final Path FILE;
    static {
        try { FILE = Files.createTempDirectory("ai-trace").resolve("ai-trace.jsonl"); }
        catch (java.io.IOException e) { throw new ExceptionInInitializerError(e); }
    }
    @DynamicPropertySource static void path(DynamicPropertyRegistry registry) {
        registry.add("AI_TRACE_LOG_PATH", FILE::toString);
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @MockitoBean ChatModel model;
    int before;

    @BeforeEach void count() throws Exception { before = lines().size(); }

    @Test void recordsRequestAndResponseAsReceived() throws Exception {
        // 원본 옵션명이 비어 있고 정의되지 않은 필드가 있는 요청: 서버가 바꾸기 전 값이 남아야 한다.
        String body = """
                {"goodsId":"T-1","goodsName":"테스트 니트","allowedPurchaseOptions":["색상"],
                 "productNoticeText":"색상: 블랙","options":[{"optionId":"7","optionName1":""}]}""";
        String returned = mvc.perform(post(URL).queryParam("testMode", "true").header("X-API-Key", "trace-test-key")
                        .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode row = added();
        assertThat(row.path("request")).isEqualTo(mapper.readTree(body));
        assertThat(row.path("response")).isEqualTo(mapper.readTree(returned));
        assertThat(row.path("response").path("resultStatus").asText()).isEqualTo("TEST_MODE");
        assertThat(row.path("httpStatus").asInt()).isEqualTo(200);
        assertThat(row.path("query").asText()).isEqualTo("testMode=true");
        assertThat(row.path("apiKeyId").asText()).isEqualTo("trace-test");
        assertThat(Files.readString(FILE)).contains("테스트 니트").doesNotContain("trace-test-key", "X-API-Key");
    }

    @Test void recordsInvalidFieldsAndMalformedJson() throws Exception {
        mvc.perform(post(URL).header("X-API-Key", "trace-test-key").contentType(MediaType.APPLICATION_JSON)
                .content("{\"goodsId\":\"T-2\"}")).andExpect(status().isBadRequest());
        JsonNode invalid = added();
        assertThat(invalid.path("request").path("goodsId").asText()).isEqualTo("T-2");
        assertThat(invalid.path("response").path("errorCode").asText()).isEqualTo("INVALID_REQUEST");

        before = lines().size();
        // 파싱이 앞에서 멈춰도 뒷부분까지 남아야 한다.
        String malformed = "{오류" + "가".repeat(20000) + "끝";
        mvc.perform(post(URL).header("X-API-Key", "trace-test-key").contentType(MediaType.APPLICATION_JSON)
                .content(malformed)).andExpect(status().isBadRequest());
        assertThat(added().path("request").asText()).isEqualTo(malformed);
    }

    @Test void summaryDistinguishesUncertainAiFromServerValidation(CapturedOutput output) throws Exception {
        var all = Fixtures.proposal();
        // AI가 스스로 불확실하다고 한 경우
        assertThat(summary(output, new MappingProposal(false, .5, all.mappings(), "비공개 판단 문구")))
                .contains("result=\"REVIEW_REQUIRED\"", "decision=\"AI_UNCERTAIN\"", "reasons=[CERTAIN_FALSE]")
                .doesNotContain("비공개 판단 문구", "배기핏");
        // AI는 확신했지만 단품 하나가 빠져 서버 검증에서 걸린 경우: 판정 코드는 같고 사유로 구분된다.
        assertThat(summary(output, new MappingProposal(true, .99, all.mappings().subList(0, 6), "확실")))
                .contains("decision=\"AI_UNCERTAIN\"", "MISSING_OPTION_MAPPING").doesNotContain("CERTAIN_FALSE");
        // 승인된 결과에는 사유가 없다. 사이즈 대상이라 정책상 사람 확인으로 보류된다.
        assertThat(summary(output, all)).contains("decision=\"ACCEPTED_REVIEW_POLICY\"", "reasons=[]");
    }

    private String summary(CapturedOutput output, MappingProposal proposal) throws Exception {
        when(model.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(
                new AssistantMessage(mapper.writeValueAsString(proposal)),
                ChatGenerationMetadata.builder().finishReason("stop").build()))));
        mvc.perform(post(URL).header("X-API-Key", "trace-test-key").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Fixtures.request()))).andExpect(status().isOk());
        return output.getAll().lines().filter(line -> line.contains("inference_result"))
                .reduce((first, last) -> last).orElseThrow();
    }

    @Test void skipsUnauthorizedRequests() throws Exception {
        mvc.perform(post(URL).header("X-API-Key", "wrong").contentType(MediaType.APPLICATION_JSON)
                .content("{\"goodsId\":\"T-3\"}")).andExpect(status().isUnauthorized());
        assertThat(lines()).hasSize(before);
    }

    @Test void keepsResponseWhenFileCannotBeWritten(@TempDir Path temp) throws Exception {
        Path blocked = Files.writeString(temp.resolve("file"), "x");
        var filter = new InferenceTraceFilter(blocked.resolve("trace.jsonl").toString(), mapper);
        try {
            var request = new MockHttpServletRequest("POST", URL);
            request.setContent("{\"goodsId\":\"T-4\"}".getBytes(StandardCharsets.UTF_8));
            var response = new MockHttpServletResponse();
            filter.doFilter(request, response, (in, out) -> out.getOutputStream().write("{\"ok\":true}".getBytes()));
            assertThat(response.getContentAsString()).isEqualTo("{\"ok\":true}");
        } finally { filter.destroy(); }
    }

    private JsonNode added() throws Exception {
        List<String> lines = lines();
        assertThat(lines).hasSize(before + 1);
        return mapper.readTree(lines.get(before));
    }
    private static List<String> lines() throws Exception {
        return Files.exists(FILE) ? Files.readAllLines(FILE) : List.of();
    }
}

/** 설정하지 않으면 필터 자체가 등록되지 않아 본문을 남기지 않는다. */
@SpringBootTest(properties = {"app.security.enabled=false", "app.ai.usage-jsonl-enabled=false"})
class InferenceTraceDisabledTest {
    @Autowired org.springframework.context.ApplicationContext context;
    @Test void isOffByDefault() {
        assertThat(context.getBeansOfType(InferenceTraceFilter.class)).isEmpty();
    }
}
