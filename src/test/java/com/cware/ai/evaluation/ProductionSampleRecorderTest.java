package com.cware.ai.evaluation;

import com.cware.ai.dto.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static com.cware.ai.evaluation.EvaluationModels.*;
import static org.assertj.core.api.Assertions.*;

class ProductionSampleRecorderTest {
    @TempDir Path dir;

    private InferenceRequest request() {
        return new InferenceRequest("g1", "상품", "분류", List.of("색상", "사이즈"),
                List.of(new SourceOption("001", "블랙/55")), "정보", List.of());
    }
    private InferenceResponse response(boolean success, boolean auto, String decision, String source) {
        var mapping = new OptionMapping("001", "블랙/55", "색상", "블랙", .9, "optionName1", "블랙", null);
        return new InferenceResponse("g1", success, auto, .9, success ? List.of(mapping) : List.of(), List.of(), "이유",
                List.of(), null, "hash", "v45", source)
                .withAssessments(null, new ServerAssessment(decision, "사유", .8));
    }
    private ProductionSampleRecorder recorder(EvaluationStore store, double draw, Clock clock) {
        return new ProductionSampleRecorder(store, true, .10, .05, 90, clock, () -> draw, Runnable::run);
    }
    private static Set<String> allCaseIds(EvaluationStore store) throws Exception {
        Set<String> ids = new HashSet<>();
        for (Dataset dataset : store.datasets()) ids.addAll(store.data(dataset.id()).cases.keySet());
        return ids;
    }
    private static Dataset named(EvaluationStore store, String name) throws Exception {
        return store.datasets().stream().filter(d -> d.filename().equals(name)).findFirst().orElseThrow();
    }
    private static Clock at(String day) { return Clock.fixed(Instant.parse(day + "T03:00:00Z"), ZoneId.of("Asia/Seoul")); }

    @Test void samplesAutoAppliedAndHeldAtTheirRatesOnly() throws Exception {
        var store = new EvaluationStore(dir.toString(), new ObjectMapper());
        // 추첨값 0.07: 자동 적용(10%)은 선택, 보류(5%)는 제외.
        var r = recorder(store, .07, at("2026-10-29"));
        r.offer(request(), response(true, true, "ACCEPTED", "AI"));
        r.offer(request(), response(true, false, "ACCEPTED_REVIEW_POLICY", "AI"));
        r.offer(request(), response(false, false, "RESULT_VALIDATION_FAILED", "AI"));
        r.offer(request(), response(false, false, "TEST_MODE", "TEST"));
        var datasets = store.datasets();
        assertThat(datasets).singleElement().satisfies(d -> assertThat(d.sourceHash()).isEqualTo("production-sample"));
        var data = store.data(datasets.get(0).id());
        assertThat(data.cases).hasSize(1);
        var test = data.cases.values().iterator().next();
        assertThat(test.id()).startsWith("p20261029-");
        assertThat(test.references()).extracting(Reference::target).containsExactly("색상", "사이즈");
        assertThat(test.references()).allMatch(ref -> ref.baseline().isEmpty());
        var run = data.latest.get(test.id());
        assertThat(run.response().autoApplyCandidate()).isTrue();
        assertThat(run.comparisons()).extracting(Comparison::actual).containsExactly("블랙", null);

        // 추첨값 0.03이면 보류 결과도 같은 데이터셋에 쌓인다.
        recorder(store, .03, at("2026-10-29")).offer(request(), response(true, false, "ACCEPTED_REVIEW_POLICY", "AI"));
        assertThat(store.datasets()).hasSize(1);
        assertThat(store.data(datasets.get(0).id()).cases).hasSize(2);
    }

    @Test void prunesSamplesOlderThanRetentionAndKeepsDatasetAfterRestoreIdChange() throws Exception {
        var store = new EvaluationStore(dir.toString(), new ObjectMapper());
        recorder(store, 0, at("2026-07-01")).offer(request(), response(true, true, "ACCEPTED", "AI"));
        recorder(store, 0, at("2026-09-30")).offer(request(), response(true, true, "ACCEPTED", "AI"));
        // 당일 포함 90일 보관: 2026-10-29 기준 2026-08-01 이전 표본은 지운다.
        recorder(store, 0, at("2026-10-29")).offer(request(), response(true, true, "ACCEPTED", "AI"));
        assertThat(allCaseIds(store)).noneMatch(c -> c.startsWith("p20260701"))
                .anyMatch(c -> c.startsWith("p20260930")).anyMatch(c -> c.startsWith("p20261029"));
        assertThat(ProductionSampleRecorder.day("c00001")).isEqualTo(LocalDate.MAX);
    }

    @Test void keepsAllSamplesWhenRetentionIsUnlimited() throws Exception {
        var store = new EvaluationStore(dir.toString(), new ObjectMapper());
        for (String day : List.of("2026-07-01", "2026-10-29"))
            new ProductionSampleRecorder(store, true, .10, .05, 0, at(day), () -> 0, Runnable::run).offer(request(), response(true, true, "ACCEPTED", "AI"));
        assertThat(allCaseIds(store))
                .anyMatch(c -> c.startsWith("p20260701")).anyMatch(c -> c.startsWith("p20261029"));
        assertThatThrownBy(() -> new ProductionSampleRecorder(store, true, .10, .05, -1, at("2026-10-29"), () -> 0, Runnable::run))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void storageFailureDoesNotThrow() throws Exception {
        var store = new EvaluationStore(dir.toString(), new ObjectMapper()) {
            @Override synchronized void appendCase(Dataset dataset, Case test, Run run) { throw new IllegalStateException("디스크"); }
        };
        assertThatCode(() -> recorder(store, 0, at("2026-10-29")).offer(request(), response(true, true, "ACCEPTED", "AI")))
                .doesNotThrowAnyException();
    }

    @Test void updatesDatasetCountsAfterAppendAndPrune() throws Exception {
        var store = new EvaluationStore(dir.toString(), new ObjectMapper());
        recorder(store, 0, at("2026-07-01")).offer(request(), response(true, true, "ACCEPTED", "AI"));
        recorder(store, 0, at("2026-10-29")).offer(request(), response(true, true, "ACCEPTED", "AI"));
        assertThat(named(store, "운영 표본 2026-07").products()).isZero(); // 90일이 지나 다른 달에서도 정리된다.
        var dataset = named(store, "운영 표본 2026-10");
        assertThat(dataset.products()).isEqualTo(1);
        assertThat(dataset.rows()).isEqualTo(2);
        assertThat(dataset.options()).isEqualTo(1);
        assertThat(store.gitSnapshot(dataset.id()).source()).isEqualTo(dataset);
        store.prune(dataset.id(), ignored -> false);
        assertThat(named(store, "운영 표본 2026-10").products()).isZero();
        assertThat(named(store, "운영 표본 2026-10").rows()).isZero();
    }

    /** 예전 이름의 데이터셋은 그대로 두고, 월과 최대 건수에 따라 새 데이터셋으로 나눈다. */
    @Test void splitsDatasetsByMonthAndSize() throws Exception {
        var store = new EvaluationStore(dir.toString(), new ObjectMapper());
        store.save(new Imported(new Dataset(UUID.randomUUID().toString(), "운영 표본", "production-sample", "2026-10-01T00:00:00Z", 0, 0, 0, 0), List.of()));
        List<Case> full = new ArrayList<>();
        for (int i = 0; i < ProductionSampleRecorder.MAX_CASES; i++)
            full.add(new Case("p20261101-" + String.format("%08x", i), request(), List.of(), List.of()));
        store.save(new Imported(new Dataset(UUID.randomUUID().toString(), "운영 표본 2026-11", "production-sample", "2026-11-01T00:00:00Z",
                0, full.size(), full.size(), 0), full));
        for (String day : List.of("2026-11-30", "2026-11-30", "2026-12-01"))
            recorder(store, 0, at(day)).offer(request(), response(true, true, "ACCEPTED", "AI"));
        assertThat(store.datasets()).extracting(Dataset::filename, Dataset::products).containsExactlyInAnyOrder(
                tuple("운영 표본", 0), tuple("운영 표본 2026-11", ProductionSampleRecorder.MAX_CASES),
                tuple("운영 표본 2026-11 (2)", 2), tuple("운영 표본 2026-12", 1));
        assertThat(store.datasets()).allMatch(d -> d.sourceHash().equals("production-sample"));
    }

    /** 저장소가 잠겨 있어도 추론 요청 스레드는 기다리지 않고, 종료할 때 받은 표본을 저장한다. */
    @Test void offerDoesNotWaitForStore() throws Exception {
        var store = new EvaluationStore(dir.toString(), new ObjectMapper());
        var recorder = new ProductionSampleRecorder(store, true, 1, 1, 0);
        synchronized (store) {
            // 같은 스레드의 재진입 잠금으로 가려지지 않도록 다른 스레드에서 호출한다.
            CompletableFuture.runAsync(() -> recorder.offer(request(), response(true, true, "ACCEPTED", "AI"))).get(5, TimeUnit.SECONDS);
            assertThat(store.datasets()).isEmpty();
        }
        recorder.close();
        assertThat(allCaseIds(store)).hasSize(1);
        assertThatCode(() -> recorder.offer(request(), response(true, true, "ACCEPTED", "AI"))).doesNotThrowAnyException();
    }

    /** 백업을 천천히 받는 동안에도 다른 스레드가 표본을 저장할 수 있다. */
    @Test void slowBackupDownloadDoesNotBlockStore() throws Exception {
        var store = new EvaluationStore(dir.toString(), new ObjectMapper());
        var recorder = recorder(store, 0, at("2026-12-22"));
        recorder.offer(request(), response(true, true, "ACCEPTED", "AI"));
        String id = store.datasets().get(0).id();
        var sending = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var received = new java.io.ByteArrayOutputStream();
        var download = CompletableFuture.runAsync(() -> {
            try {
                store.backup(id, new java.io.OutputStream() {
                    @Override public void write(int b) { write(new byte[]{(byte) b}, 0, 1); }
                    @Override public void write(byte[] bytes, int offset, int length) {
                        sending.countDown();
                        try { release.await(20, TimeUnit.SECONDS); } catch (InterruptedException e) { throw new IllegalStateException(e); }
                        received.write(bytes, offset, length);
                    }
                });
            } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        });
        try {
            assertThat(sending.await(5, TimeUnit.SECONDS)).isTrue();
            CompletableFuture.runAsync(() -> recorder.offer(request(), response(true, true, "ACCEPTED", "AI"))).get(5, TimeUnit.SECONDS);
            assertThat(allCaseIds(store)).hasSize(2);
        } finally { release.countDown(); }
        download.get(5, TimeUnit.SECONDS);
        assertThat(EvaluationArchive.read(received.toByteArray(), new ObjectMapper(), UUID.randomUUID().toString(),
                Instant.now().toString()).cases()).hasSize(1);
    }

    /** 목록을 순회하는 도중 사례가 추가돼도 실패하지 않는다. */
    @Test void caseListIsStableWhileSamplesAreAdded() throws Exception {
        var store = new EvaluationStore(dir.toString(), new ObjectMapper());
        var recorder = recorder(store, 0, at("2026-12-22"));
        recorder.offer(request(), response(true, true, "ACCEPTED", "AI"));
        recorder.offer(request(), response(true, true, "ACCEPTED", "AI"));
        var data = store.data(store.datasets().get(0).id());
        int seen = 0;
        for (Case ignored : data.caseList()) { recorder.offer(request(), response(true, true, "ACCEPTED", "AI")); seen++; }
        assertThat(seen).isEqualTo(2);
        assertThat(data.cases).hasSize(4);
        assertThat(new EvaluationService(store, null).page(data.metadata.id(), "", "", "", 1, 30).counts()).containsEntry("TOTAL", 4L);
    }

    @Test void restoresSampleReviewsAndContinuesRecordingUnderNewDatasetId() throws Exception {
        var mapper = new ObjectMapper();
        var store = new EvaluationStore(dir.resolve("original").toString(), mapper);
        recorder(store, 0, at("2026-10-29")).offer(request(), response(true, true, "ACCEPTED", "AI"));
        var dataset = store.datasets().get(0);
        var data = store.data(dataset.id());
        var caseId = data.cases.keySet().iterator().next();
        var run = data.latest.get(caseId);
        new EvaluationService(store, null).review(dataset.id(), caseId, 1,
                new ReviewRequest("SUCCESS", "fixture", "", run.id()));
        var bytes = new java.io.ByteArrayOutputStream();
        store.backup(dataset.id(), bytes);
        var restored = new EvaluationStore(dir.resolve("restored").toString(), mapper);
        String newId = UUID.randomUUID().toString();
        restored.restore(EvaluationArchive.read(bytes.toByteArray(), mapper, newId, Instant.now().toString()));
        assertThat(restored.gitSnapshot(newId).cases()).isEqualTo(store.gitSnapshot(dataset.id()).cases());
        recorder(restored, 0, at("2026-10-29")).offer(request(), response(true, false, "ACCEPTED_REVIEW_POLICY", "AI"));
        assertThat(restored.datasets()).singleElement().satisfies(d -> {
            assertThat(d.id()).isEqualTo(newId);
            assertThat(d.products()).isEqualTo(2);
        });
        restored.prune(newId, ignored -> false);
        bytes.reset();
        restored.backup(newId, bytes);
        assertThat(EvaluationArchive.read(bytes.toByteArray(), mapper, UUID.randomUUID().toString(),
                Instant.now().toString()).cases()).isEmpty();
    }
}
