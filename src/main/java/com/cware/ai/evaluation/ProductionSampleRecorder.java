package com.cware.ai.evaluation;

import com.cware.ai.dto.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.DoubleSupplier;
import jakarta.annotation.PreDestroy;
import static com.cware.ai.evaluation.EvaluationModels.*;

/**
 * 운영 추론 결과 일부를 평가 데이터셋 "운영 표본"에 쌓는다. 사람이 기존 검토 화면에서 정답을 확정하면
 * 자동 적용 결과의 실제 오승인율을 비용 없이 잴 수 있다(2026-10-29 사용자 결정: 자동 적용 10%, 보류 5%, 보관 기한 없음. retention-days를 양수로 두면 그 일수만 보관).
 * 저장은 별도 스레드에서 하므로 저장 지연·실패가 API 응답에 영향을 주지 않는다. 파일 저장소에서만 동작한다.
 * 데이터셋은 월별로 나누고 한 데이터셋은 MAX_CASES건까지만 담는다. 하나에 계속 쌓으면 메모리와 백업 복원 한도를 넘기 때문이다.
 */
@Component
@ConditionalOnProperty(name = "app.evaluation.enabled", havingValue = "true")
@ConditionalOnExpression("'${app.evaluation.storage:file}' == 'file'")
public class ProductionSampleRecorder {
    private static final Logger LOG = LoggerFactory.getLogger(ProductionSampleRecorder.class);
    /** 배포 복원 후 ID가 바뀌어도 같은 데이터셋을 찾도록 sourceHash로 구분한다. */
    static final String SOURCE = "production-sample";
    static final int MAX_CASES = 1000;
    /** 저장이 밀릴 때 메모리에 쌓아 둘 최대 건수. 넘으면 그 표본만 버린다. */
    private static final int MAX_PENDING = 100;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");
    private final EvaluationStore store;
    private final Executor executor;
    private final boolean enabled;
    private final double autoRate, heldRate;
    private final int retentionDays;
    private final Clock clock;
    private final DoubleSupplier random;
    private LocalDate prunedOn;

    @org.springframework.beans.factory.annotation.Autowired
    public ProductionSampleRecorder(EvaluationStore store,
            @Value("${app.evaluation.production-sample.enabled:true}") boolean enabled,
            @Value("${app.evaluation.production-sample.auto-apply-rate:0.10}") double autoRate,
            @Value("${app.evaluation.production-sample.review-policy-rate:0.05}") double heldRate,
            @Value("${app.evaluation.production-sample.retention-days:0}") int retentionDays) {
        this(store, enabled, autoRate, heldRate, retentionDays, Clock.system(ZoneId.of("Asia/Seoul")),
                () -> ThreadLocalRandom.current().nextDouble(),
                new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(MAX_PENDING), task -> {
                    Thread thread = new Thread(task, "production-sample");
                    thread.setDaemon(true);
                    return thread;
                }));
    }

    ProductionSampleRecorder(EvaluationStore store, boolean enabled, double autoRate, double heldRate,
            int retentionDays, Clock clock, DoubleSupplier random, Executor executor) {
        if (!(autoRate >= 0 && autoRate <= 1 && heldRate >= 0 && heldRate <= 1) || retentionDays < 0)
            throw new IllegalArgumentException("운영 표본 비율은 0~1, 보관 기간은 0(기한 없음) 이상이어야 합니다.");
        this.store = store; this.enabled = enabled; this.autoRate = autoRate; this.heldRate = heldRate;
        this.retentionDays = retentionDays; this.clock = clock; this.random = random; this.executor = executor;
    }

    /** 종료할 때 이미 받은 표본은 잠시 기다려 저장한다. */
    @PreDestroy
    void close() throws InterruptedException {
        if (!(executor instanceof ExecutorService service)) return;
        service.shutdown();
        if (!service.awaitTermination(5, TimeUnit.SECONDS))
            LOG.warn("production_sample_dropped count={}", service.shutdownNow().size());
    }

    /** 실제 AI의 승인 결과만 표본 후보다. 자동 적용과 정책 보류를 다른 비율로 고른다. */
    public void offer(InferenceRequest request, InferenceResponse response) {
        if (!enabled || request == null || response == null || !"AI".equals(response.inferenceSource()) || !response.success()) return;
        double rate = response.autoApplyCandidate() ? autoRate
                : response.serverAssessment() != null && "ACCEPTED_REVIEW_POLICY".equals(response.serverAssessment().decisionCode()) ? heldRate : 0;
        if (rate <= 0 || random.getAsDouble() >= rate) return;
        try {
            executor.execute(() -> {
                try { record(request, response); }
                catch (Exception e) { failed(request, e); }
            });
        } catch (RejectedExecutionException e) { failed(request, e); }
    }

    private static void failed(InferenceRequest request, Exception e) {
        LOG.warn("production_sample_failed goods_id={} reason={}", request.goodsId(),
                e instanceof RejectedExecutionException ? "저장 대기열이 가득 찼거나 종료 중입니다." : e.toString());
    }

    synchronized void record(InferenceRequest request, InferenceResponse response) throws Exception {
        LocalDate today = LocalDate.now(clock);
        // 보관 기간 0은 기한 없음이다. 양수로 설정하면 그 일수가 지난 표본을 모든 월에서 하루 한 번 지운다.
        if (retentionDays > 0 && !today.equals(prunedOn)) {
            LocalDate oldest = today.minusDays(retentionDays - 1L);
            int removed = 0;
            for (Dataset sample : store.datasets())
                if (SOURCE.equals(sample.sourceHash()) && sample.products() > 0)
                    removed += store.prune(sample.id(), id -> !day(id).isBefore(oldest));
            if (removed > 0) LOG.info("production_sample_pruned count={} before={}", removed, oldest);
            prunedOn = today;
        }
        String caseId = "p" + today.format(DAY) + "-" + UUID.randomUUID().toString().substring(0, 8);
        // 허용 구매옵션 × 단품마다 기준 행을 만든다. 기준값은 비워 두고 사람이 검토에서 확정값을 넣는다.
        List<Reference> references = new ArrayList<>();
        int row = 1;
        for (SourceOption option : request.options())
            for (String target : request.allowedPurchaseOptions())
                references.add(new Reference(row++, option.optionId(), target, "", option.optionName1(), "운영 표본", List.of()));
        Case test = new Case(caseId, request, references, List.of());
        String now = Instant.now(clock).toString();
        Run run = new Run(UUID.randomUUID().toString(), caseId, now, now, "AI", null, response,
                EvaluationService.compare(test, response, Map.of()), request);
        store.appendCase(dataset(today), test, run);
    }

    /** 이번 달 데이터셋 중 자리가 남은 것을 고르고, 없으면 "운영 표본 2026-12", 가득 차면 "운영 표본 2026-12 (2)"를 만든다. */
    private Dataset dataset(LocalDate today) throws Exception {
        String name = "운영 표본 " + today.format(MONTH);
        List<Dataset> month = store.datasets().stream().filter(d -> SOURCE.equals(d.sourceHash())
                && (name.equals(d.filename()) || d.filename().startsWith(name + " ("))).toList();
        return month.stream().filter(d -> d.products() < MAX_CASES).findFirst()
                .orElseGet(() -> new Dataset(UUID.randomUUID().toString(), month.isEmpty() ? name : name + " (" + (month.size() + 1) + ")",
                        SOURCE, Instant.now(clock).toString(), 0, 0, 0, 0));
    }

    /** 사례 ID p20261029-xxxx의 날짜. 형식이 다르면 지우지 않도록 먼 미래로 본다. */
    static LocalDate day(String caseId) {
        try { return LocalDate.parse(caseId.substring(1, 9), DAY); }
        catch (RuntimeException e) { return LocalDate.MAX; }
    }
}
