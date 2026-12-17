package com.cware.ai.trace;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.encoder.PatternLayoutEncoder;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.rolling.RollingFileAppender;
import ch.qos.logback.core.rolling.TimeBasedRollingPolicy;
import ch.qos.logback.core.util.FileSize;
import com.cware.ai.security.ApiRequestIdentity;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.ContentCachingResponseWrapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 추론 API가 실제로 받은 요청과 돌려준 응답을 호출당 한 줄로 파일에 남긴다. 기본은 꺼짐이다.
 * 파싱 전 본문을 보려고 필터에서 기록하며, 인증·호출 제한 필터(-100)를 통과한 요청만 대상이다.
 * 상품 본문이 남으므로 원인 확인이 필요한 환경에서만 켠다. 헤더는 기록하지 않는다.
 */
@Component
@Order(-90)
@ConditionalOnProperty(name = "AI_TRACE_LOG_ENABLED", havingValue = "true")
public class InferenceTraceFilter extends OncePerRequestFilter {
    private static final Logger LOG = LoggerFactory.getLogger(InferenceTraceFilter.class);
    private static final String PATH = "/api/v1/coupang/purchase-options/infer";
    /** 기록할 요청 본문의 최대 크기. 넘는 부분은 로그에서만 잘리고 처리에는 영향이 없다. */
    private static final int MAX_REQUEST_BYTES = 1024 * 1024;
    private static final int KEEP_DAYS = 14;
    private static final String TOTAL_SIZE = "1GB";
    /** PurchaseOptionAiService가 검토 결과의 reason 앞에 붙이는 사유 코드 목록 형식이다. */
    private static final Pattern REASON_CODES = Pattern.compile("REVIEW_REQUIRED: (\\[[A-Z_, ]*])");

    private final ObjectMapper mapper;
    private final ch.qos.logback.classic.Logger fileLogger;
    private final RollingFileAppender<ILoggingEvent> appender;

    public InferenceTraceFilter(@Value("${AI_TRACE_LOG_PATH:logs/ai-trace.jsonl}") String path, ObjectMapper mapper) {
        this.mapper = mapper.copy().disable(SerializationFeature.INDENT_OUTPUT)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        fileLogger = context.getLogger("AI_INFERENCE_TRACE." + UUID.randomUUID());
        // 본문이 일반 서비스 로그로 전달되지 않게 한다.
        fileLogger.setAdditive(false);
        fileLogger.setLevel(Level.INFO);
        appender = open(context, path);
        if (appender != null) fileLogger.addAppender(appender);
    }

    private static RollingFileAppender<ILoggingEvent> open(LoggerContext context, String path) {
        RollingFileAppender<ILoggingEvent> sink = new RollingFileAppender<>();
        try {
            String file = Path.of(path).toAbsolutePath().toString();
            sink.setContext(context);
            sink.setName("AI_INFERENCE_TRACE");
            sink.setFile(file);
            PatternLayoutEncoder encoder = new PatternLayoutEncoder();
            encoder.setContext(context);
            encoder.setCharset(StandardCharsets.UTF_8);
            encoder.setPattern("%msg%n");
            encoder.start();
            sink.setEncoder(encoder);
            TimeBasedRollingPolicy<ILoggingEvent> rolling = new TimeBasedRollingPolicy<>();
            rolling.setContext(context);
            rolling.setParent(sink);
            String stem = file.endsWith(".jsonl") ? file.substring(0, file.length() - 6) : file;
            rolling.setFileNamePattern(stem + ".%d{yyyy-MM-dd}.jsonl.gz");
            rolling.setMaxHistory(KEEP_DAYS);
            rolling.setTotalSizeCap(FileSize.valueOf(TOTAL_SIZE));
            rolling.setCleanHistoryOnStart(true);
            rolling.start();
            sink.setRollingPolicy(rolling);
            sink.start();
            return sink;
        } catch (RuntimeException e) {
            sink.stop();
            reportFailure(e);
            return null;
        }
    }

    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        return !PATH.equals(request.getRequestURI().substring(request.getContextPath().length()));
    }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var in = new ContentCachingRequestWrapper(request, MAX_REQUEST_BYTES);
        var out = new ContentCachingResponseWrapper(response);
        long started = System.nanoTime();
        try {
            chain.doFilter(in, out);
        } finally {
            record(in, out, (System.nanoTime() - started) / 1_000_000);
            // 가로챈 응답 본문을 실제 응답으로 내보낸다. 기록 성공 여부와 관계없이 항상 실행한다.
            out.copyBodyToResponse();
        }
    }

    private void record(ContentCachingRequestWrapper in, ContentCachingResponseWrapper out, long elapsedMs) {
        try {
            // JSON 오류로 파싱이 중간에 멈춘 요청도 나머지 본문까지 남긴다.
            in.getInputStream().readNBytes(MAX_REQUEST_BYTES);
            JsonNode request = body(in.getContentAsByteArray());
            JsonNode response = body(out.getContentAsByteArray());
            // 본문 없는 요약은 일반 로그에 남긴다. 값은 JSON으로 출력해 줄바꿈이 로그 줄을 나누지 못하게 한다.
            LOG.info("inference_result goods_id={} result={} decision={} reasons={} http={} elapsed_ms={}",
                    request.path("goodsId"), response.path("resultStatus"),
                    response.path("serverAssessment").path("decisionCode"), reasonCodes(response), out.getStatus(), elapsedMs);
            ObjectNode row = mapper.createObjectNode();
            row.put("timestamp", OffsetDateTime.now().toString());
            row.put("httpStatus", out.getStatus());
            row.put("elapsedMs", elapsedMs);
            row.put("query", in.getQueryString());
            row.put("apiKeyId", (String) in.getAttribute(ApiRequestIdentity.ATTRIBUTE));
            row.set("request", request);
            row.set("response", response);
            if (appender == null || !appender.isStarted()) { reportFailure(null); return; }
            fileLogger.info(mapper.writeValueAsString(row));
        } catch (Exception e) { reportFailure(e); }
    }

    /**
     * 최종 검증 실패 사유 코드. AI_UNCERTAIN은 AI의 불확실 판단과 서버 검증 실패를 함께 나타내므로 이 값으로 구분한다.
     * reason의 설명 문구에는 상품 내용이 섞일 수 있어 앞부분의 코드 목록만 꺼낸다.
     */
    private static String reasonCodes(JsonNode response) {
        var codes = REASON_CODES.matcher(response.path("reason").asText());
        return codes.lookingAt() ? codes.group(1) : "[]";
    }

    private JsonNode body(byte[] bytes) throws IOException {
        try {
            return mapper.readTree(bytes);
        } catch (JsonProcessingException e) {
            return TextNode.valueOf(new String(bytes, StandardCharsets.UTF_8));
        }
    }

    private static void reportFailure(Exception error) {
        // 예외 메시지에는 상품 본문이나 경로가 섞일 수 있어 종류만 남긴다.
        LOG.warn("요청·응답 로그 기록 실패; 추론 처리는 계속합니다 ({})",
                error == null ? "appender unavailable" : error.getClass().getSimpleName());
    }

    @Override public void destroy() {
        if (appender != null) {
            fileLogger.detachAppender(appender);
            appender.stop();
        }
    }
}
