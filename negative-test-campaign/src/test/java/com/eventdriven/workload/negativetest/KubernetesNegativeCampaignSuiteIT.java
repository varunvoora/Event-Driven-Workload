package com.eventdriven.workload.negativetest;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prompt 12 Negative Test Campaign (NT-1 through NT-5) executed against the live
 * Docker Desktop Kubernetes cluster ({@code event-driven-workload} + KEDA 2.21.0).
 *
 * <p>Activated with {@code -Dnt.suite=true}. Every test runs independently with strict
 * baseline reset, bounded HTTP and poll timeouts, port-forward pipe discard (preventing
 * Windows OS pipe deadlock), guaranteed cleanup in {@code finally}, and explicit PASS/FAIL
 * output persisted to {@code reports/negative-test-results.csv},
 * {@code reports/nt-1-to-nt-5-execution.log}, and {@code reports/negative-test-summary.md}.
 */
@EnabledIfSystemProperty(named = "nt.suite", matches = "true")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class KubernetesNegativeCampaignSuiteIT {

    private static final String NAMESPACE = "event-driven-workload";
    private static final Path REPORTS_DIR = Path.of("..", "reports").toAbsolutePath().normalize();

    private static final int PRODUCER_PORT = 18181;
    private static final int METRIC_SOURCE_PORT = 18182;
    private static final int ADAPTER_PORT = 18183;
    private static final int WORKER_PORT = 18184;

    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    private static final List<Process> PORT_FORWARDS = new ArrayList<>();
    private static final List<String> EXEC_LOGS = new CopyOnWriteArrayList<>();
    private static final List<NegativeOutcome> OUTCOMES = new CopyOnWriteArrayList<>();
    private static final int CONFIGURED_ADAPTER_FAILURE_THRESHOLD = 2;
    private static final int CONFIGURED_KEDA_FAILURE_THRESHOLD = 3;

    @BeforeAll
    static void initClusterAndTunnels() throws Exception {
        Files.createDirectories(REPORTS_DIR);
        String ctx = runKubectl(15, "config", "current-context").trim();
        assertThat(ctx).isEqualTo("docker-desktop");
        log("SUITE_INIT context=" + ctx + " namespace=" + NAMESPACE);

        PORT_FORWARDS.add(startPortForward("svc/workload-producer", PRODUCER_PORT, 8080));
        PORT_FORWARDS.add(startPortForward("svc/metric-source", METRIC_SOURCE_PORT, 8080));
        PORT_FORWARDS.add(startPortForward("svc/metric-reliability-adapter", ADAPTER_PORT, 8080));
        PORT_FORWARDS.add(startPortForward("svc/worker-service", WORKER_PORT, 8080));

        waitUntilHttp200("http://localhost:" + PRODUCER_PORT + "/health", 30);
        waitUntilHttp200("http://localhost:" + METRIC_SOURCE_PORT + "/health", 30);
        waitUntilHttp200("http://localhost:" + ADAPTER_PORT + "/health", 30);
        waitUntilHttp200("http://localhost:" + WORKER_PORT + "/health", 30);
        log("SUITE_INIT all 4 port-forwards healthy");
    }

    @AfterAll
    static void cleanupAndWriteReports() throws Exception {
        try {
            try {
                httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/api/fault/reset", "");
            } catch (Exception ignored) {
            }
            writeReports();
        } finally {
            for (Process p : PORT_FORWARDS) {
                if (p != null) {
                    p.descendants().forEach(ProcessHandle::destroyForcibly);
                    p.destroyForcibly();
                }
            }
        }
    }

    @Test
    @Order(1)
    @Timeout(value = 240, unit = TimeUnit.SECONDS)
    void nt1MetricSourceHttp503Failure() throws Exception {
        runIsolatedFaultScenario(
                "NT-1",
                "Metric-source HTTP 503 failure",
                45,
                false,
                "POST /api/fault/enable -> HTTP 503",
                () -> httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/api/fault/enable", ""),
                obs -> obs.sawMetricHttp503()
                        && obs.sawDegraded()
                        && obs.sawFallbackTrue()
                        && obs.minWorkerSpec() >= 1
                        && obs.minHpaDesired() >= 1
                        && !obs.treatedAsValidZero()
        );
    }

    @Test
    @Order(2)
    @Timeout(value = 240, unit = TimeUnit.SECONDS)
    void nt2MetricSourceTimeout() throws Exception {
        runIsolatedFaultScenario(
                "NT-2",
                "Metric-source timeout (3500ms > 1500ms)",
                45,
                false,
                "POST /failure/latency {latencyMs:3500}",
                () -> httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/failure/latency", "{\"latencyMs\":3500}"),
                obs -> obs.sawMetricTimeout()
                        && obs.sawDegraded()
                        && obs.sawFallbackTrue()
                        && obs.minWorkerSpec() >= 1
                        && obs.minHpaDesired() >= 1
                        && !obs.treatedAsValidZero()
        );
    }

    @Test
    @Order(3)
    @Timeout(value = 240, unit = TimeUnit.SECONDS)
    void nt3MalformedMetricResponse() throws Exception {
        runIsolatedFaultScenario(
                "NT-3",
                "Invalid or malformed metric response",
                45,
                false,
                "POST /failure/malformed/enable -> truncated JSON",
                () -> httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/failure/malformed/enable", ""),
                obs -> obs.sawMalformedPayload()
                        && obs.sawDegraded()
                        && obs.sawFallbackTrue()
                        && obs.minWorkerSpec() >= 1
                        && obs.minHpaDesired() >= 1
                        && !obs.treatedAsValidZero()
        );
    }

    @Test
    @Order(4)
    @Timeout(value = 300, unit = TimeUnit.SECONDS)
    void nt4ConsecutiveMetricFailuresFollowedByRecovery() throws Exception {
        Instant startedAt = Instant.now();
        String testId = "NT-4";
        String name = "Consecutive metric failures followed by recovery";
        boolean passed = false;
        String initialConditions = "";
        String testInput = "75 jobs (sleepMs=2500); consecutive HTTP 503 via /api/fault/enable -> threshold check -> Fallback=True -> /api/fault/reset -> recovery & Fallback=False";
        String actualOutput = "";

        try {
            Snapshot base = ensureHealthyBaseline(testId);
            initialConditions = base.summary();
            log(testId + " INITIAL: " + initialConditions);

            // 1. Create active backlog and let adapter capture healthy sample
            List<String> jobIds = submitBatch(testId, 75, 2500);
            Thread.sleep(4000L);
            Snapshot preFault = captureSnapshot(testId, "pre_fault", jobIds);
            log(testId + " PRE_FAULT: " + preFault.summary());

            // 2. Inject consecutive metric failures (HTTP 503)
            HttpResponse<String> faultResp = httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/api/fault/enable", "");
            assertThat(faultResp.statusCode()).isEqualTo(200);
            log(testId + " FAULT_INJECTED status=200 body=" + faultResp.body());

            int maxAdapterConsecFailures = 0;
            int maxKedaFailures = 0;
            boolean sawFallbackTrue = false;
            boolean sawDegraded = false;
            boolean treatedAsValidZero = false;
            int minWorkerSpec = preFault.workerSpec();
            int minHpaCurrent = preFault.hpaCurrent();

            long faultDeadline = System.currentTimeMillis() + 50_000L;
            while (System.currentTimeMillis() < faultDeadline) {
                Thread.sleep(3500L);
                Snapshot s = captureSnapshot(testId, "consecutive_failures", jobIds);
                maxAdapterConsecFailures = Math.max(maxAdapterConsecFailures, s.adapterConsecutiveFailures());
                maxKedaFailures = Math.max(maxKedaFailures, s.kedaFailureCount());
                if ("DEGRADED".equals(s.adapterMode())) {
                    sawDegraded = true;
                }
                if ("True".equalsIgnoreCase(s.kedaFallback())) {
                    sawFallbackTrue = true;
                }
                if (s.redisDepth() > 0 && s.kedaHttp() == 200 && s.adapterEffectiveDepth() == 0) {
                    treatedAsValidZero = true;
                }
                minWorkerSpec = Math.min(minWorkerSpec, s.workerSpec());
                minHpaCurrent = Math.min(minHpaCurrent, s.hpaCurrent());
                log(testId + " FAULT_SAMPLE: " + s.summary());

                if (maxAdapterConsecFailures >= CONFIGURED_ADAPTER_FAILURE_THRESHOLD
                        && maxKedaFailures >= CONFIGURED_KEDA_FAILURE_THRESHOLD
                        && sawFallbackTrue) {
                    break;
                }
            }

            // 5. Restore metric source
            HttpResponse<String> restoreResp = httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/api/fault/reset", "");
            assertThat(restoreResp.statusCode()).isEqualTo(200);
            log(testId + " METRIC_RESTORED body=" + restoreResp.body());

            // 6-8. Verify recovery, fallback deactivation, worker replica floor, and backlog drain
            boolean sawRecoveredNormal = false;
            boolean sawFallbackFalse = false;
            boolean sawMetricRestored200 = false;
            long drainDoneDepth = -1L;

            long recDeadline = System.currentTimeMillis() + 140_000L;
            Snapshot finalSnap = preFault;
            while (System.currentTimeMillis() < recDeadline) {
                Thread.sleep(4000L);
                finalSnap = captureSnapshot(testId, "recovery", jobIds);
                minWorkerSpec = Math.min(minWorkerSpec, finalSnap.workerSpec());
                minHpaCurrent = Math.min(minHpaCurrent, finalSnap.hpaCurrent());

                if (finalSnap.msHttp() == 200) {
                    sawMetricRestored200 = true;
                }
                if ("NORMAL".equals(finalSnap.adapterMode()) && "HEALTHY".equals(finalSnap.adapterState())) {
                    sawRecoveredNormal = true;
                }
                if ("False".equalsIgnoreCase(finalSnap.kedaFallback())) {
                    sawFallbackFalse = true;
                }
                drainDoneDepth = finalSnap.redisDepth();
                log(testId + " RECOVERY_SAMPLE: " + finalSnap.summary());

                if (sawMetricRestored200 && sawRecoveredNormal && sawFallbackFalse && drainDoneDepth == 0L) {
                    break;
                }
            }

            int processedUnique = countProcessedKeys(jobIds);
            long dlqCount = redisDlqLen();
            boolean thresholdsOk = maxAdapterConsecFailures >= CONFIGURED_ADAPTER_FAILURE_THRESHOLD
                    && maxKedaFailures >= CONFIGURED_KEDA_FAILURE_THRESHOLD;
            boolean floorOk = minWorkerSpec >= 1 && minHpaCurrent >= 1;
            boolean recoveredOk = sawMetricRestored200 && sawRecoveredNormal && sawFallbackFalse
                    && drainDoneDepth == 0L && processedUnique == jobIds.size() && dlqCount == 0L;

            passed = thresholdsOk && sawDegraded && sawFallbackTrue && floorOk && !treatedAsValidZero && recoveredOk;
            actualOutput = String.format(
                    "maxAdapterConsecFailures=%d (cfg=%d), maxKedaFailures=%d (cfg=%d), sawFallbackTrue=%s, recoveredNormal=%s, sawFallbackFalse=%s, minWorkerSpec=%d, processed=%d/%d, dlq=%d",
                    maxAdapterConsecFailures, CONFIGURED_ADAPTER_FAILURE_THRESHOLD,
                    maxKedaFailures, CONFIGURED_KEDA_FAILURE_THRESHOLD,
                    sawFallbackTrue, sawRecoveredNormal, sawFallbackFalse, minWorkerSpec, processedUnique, jobIds.size(), dlqCount
            );
            log(testId + " RESULT=" + (passed ? "PASS" : "FAIL") + " " + actualOutput);

            assertThat(thresholdsOk).as("NT-4 configured failure thresholds reached").isTrue();
            assertThat(sawFallbackTrue).as("NT-4 KEDA Fallback=True activated").isTrue();
            assertThat(floorOk).as("NT-4 worker replica floor >= 1 preserved").isTrue();
            assertThat(treatedAsValidZero).as("NT-4 unavailable metric never treated as valid zero").isFalse();
            assertThat(recoveredOk).as("NT-4 full recovery + fallback deactivation + backlog drain").isTrue();
        } catch (Throwable t) {
            if (actualOutput.isEmpty()) {
                actualOutput = "FAILED: " + t.getMessage();
            }
            log(testId + " ERROR=" + t.getMessage());
            throw t;
        } finally {
            long durationMs = Duration.between(startedAt, Instant.now()).toMillis();
            OUTCOMES.add(new NegativeOutcome(
                    testId, name, initialConditions, testInput, actualOutput,
                    passed ? "PASS" : "FAIL", durationMs, startedAt, Instant.now()
            ));
            safeRestoreAndDrain();
        }
    }

    @Test
    @Order(5)
    @Timeout(value = 240, unit = TimeUnit.SECONDS)
    void nt5HighQueueBacklogWhileMetricSourceUnavailable() throws Exception {
        runIsolatedFaultScenario(
                "NT-5",
                "High queue backlog (100 jobs) while metric source is unavailable",
                100,
                true,
                "POST /api/fault/enable BEFORE 100-job batch (unseen backlog)",
                () -> httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/api/fault/enable", ""),
                obs -> obs.sawMetricHttp503()
                        && obs.sawDegraded()
                        && obs.sawFallbackTrue()
                        && obs.maxObservedRedisDepth() >= 80L
                        && obs.minWorkerSpec() >= 1
                        && obs.minHpaDesired() >= 1
                        && !obs.treatedAsValidZero()
                        && obs.drainedAfterRestore()
                        && obs.uniqueProcessed() == 100
                        && obs.dlqCount() == 0L
        );
    }

    @FunctionalInterface
    private interface FaultInjector {
        HttpResponse<String> inject() throws Exception;
    }

    @FunctionalInterface
    private interface ScenarioPredicate {
        boolean test(FaultObservation obs);
    }

    private void runIsolatedFaultScenario(
            String testId,
            String name,
            int jobCount,
            boolean injectBeforeSubmit,
            String faultDescription,
            FaultInjector injector,
            ScenarioPredicate verifier
    ) throws Exception {
        Instant startedAt = Instant.now();
        boolean passed = false;
        String initialConditions = "";
        String testInput = String.format("backlog=%d (sleepMs=2500); injectBeforeSubmit=%s; fault=%s", jobCount, injectBeforeSubmit, faultDescription);
        String actualOutput = "";

        try {
            Snapshot base = ensureHealthyBaseline(testId);
            initialConditions = base.summary();
            log(testId + " INITIAL: " + initialConditions);

            List<String> jobIds;
            if (injectBeforeSubmit) {
                HttpResponse<String> injResp = injector.inject();
                assertThat(injResp.statusCode()).isEqualTo(200);
                log(testId + " FAULT_INJECTED_PRE_SUBMIT body=" + injResp.body());
                jobIds = submitBatch(testId, jobCount, 2500);
                Thread.sleep(3000L);
            } else {
                jobIds = submitBatch(testId, jobCount, 2500);
                Thread.sleep(4000L);
                Snapshot preFault = captureSnapshot(testId, "pre_fault", jobIds);
                log(testId + " PRE_FAULT: " + preFault.summary());
                HttpResponse<String> injResp = injector.inject();
                assertThat(injResp.statusCode()).isEqualTo(200);
                log(testId + " FAULT_INJECTED body=" + injResp.body());
            }

            boolean saw503 = false;
            boolean sawTimeout = false;
            boolean sawMalformed = false;
            boolean sawDegraded = false;
            boolean sawFallbackTrue = false;
            boolean treatedAsValidZero = false;
            long maxRedisDepth = 0L;
            int minWorkerSpec = getWorkerSpecReplicas();
            int minHpaDesired = getHpaDesiredReplicas();

            long faultDeadline = System.currentTimeMillis() + 50_000L;
            while (System.currentTimeMillis() < faultDeadline) {
                Thread.sleep(4000L);
                Snapshot s = captureSnapshot(testId, "fault", jobIds);
                maxRedisDepth = Math.max(maxRedisDepth, s.redisDepth());
                minWorkerSpec = Math.min(minWorkerSpec, s.workerSpec());
                minHpaDesired = Math.min(minHpaDesired, s.hpaDesired());

                if (s.msHttp() == 503) { saw503 = true; }
                if (s.msTimedOut() || "TIMEOUT".equals(s.adapterFailureReason())) { sawTimeout = true; }
                if ("INVALID_PAYLOAD".equals(s.adapterFailureReason())) { sawMalformed = true; }
                if ("DEGRADED".equals(s.adapterMode())) { sawDegraded = true; }
                if ("True".equalsIgnoreCase(s.kedaFallback())) { sawFallbackTrue = true; }
                if (s.redisDepth() > 0 && s.kedaHttp() == 200 && s.adapterEffectiveDepth() == 0) {
                    treatedAsValidZero = true;
                }
                log(testId + " FAULT_SAMPLE: " + s.summary());

                if (sawDegraded && sawFallbackTrue && System.currentTimeMillis() > (startedAt.toEpochMilli() + 22_000L)) {
                    break;
                }
            }

            // Restore and verify clean recovery & full job processing
            httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/api/fault/reset", "");
            boolean drained = waitForCleanRecovery(testId, jobIds, 120);
            int processedUnique = countProcessedKeys(jobIds);
            long dlqCount = redisDlqLen();

            FaultObservation obs = new FaultObservation(
                    saw503, sawTimeout, sawMalformed, sawDegraded, sawFallbackTrue,
                    treatedAsValidZero, maxRedisDepth, minWorkerSpec, minHpaDesired,
                    drained, processedUnique, dlqCount
            );
            passed = verifier.test(obs);
            actualOutput = String.format(
                    "maxRedisDepth=%d, saw503=%s, sawTimeout=%s, sawMalformed=%s, sawDegraded=%s, sawFallbackTrue=%s, minWorkerSpec=%d, minHpaDesired=%d, treatedAsValidZero=%s, drained=%s, processed=%d/%d, dlq=%d",
                    maxRedisDepth, saw503, sawTimeout, sawMalformed, sawDegraded, sawFallbackTrue,
                    minWorkerSpec, minHpaDesired, treatedAsValidZero, drained, processedUnique, jobIds.size(), dlqCount
            );
            log(testId + " RESULT=" + (passed ? "PASS" : "FAIL") + " " + actualOutput);
            assertThat(passed).as(testId + " failed: " + actualOutput).isTrue();
        } catch (Throwable t) {
            if (actualOutput.isEmpty()) {
                actualOutput = "FAILED: " + t.getMessage();
            }
            log(testId + " ERROR=" + t.getMessage());
            throw t;
        } finally {
            long durationMs = Duration.between(startedAt, Instant.now()).toMillis();
            OUTCOMES.add(new NegativeOutcome(
                    testId, name, initialConditions, testInput, actualOutput,
                    passed ? "PASS" : "FAIL", durationMs, startedAt, Instant.now()
            ));
            safeRestoreAndDrain();
        }
    }

    private static Snapshot ensureHealthyBaseline(String testId) throws Exception {
        httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/api/fault/reset", "");
        runRedisCli("FLUSHDB");
        long deadline = System.currentTimeMillis() + 90_000L;
        Snapshot snap = null;
        while (System.currentTimeMillis() < deadline) {
            snap = captureSnapshot(testId, "baseline_wait", List.of());
            if (snap.msHttp() == 200
                    && "NORMAL".equals(snap.adapterMode())
                    && "HEALTHY".equals(snap.adapterState())
                    && "True".equalsIgnoreCase(snap.kedaReady())
                    && "False".equalsIgnoreCase(snap.kedaFallback())
                    && snap.workerSpec() == 1
                    && snap.workerReady() == 1
                    && snap.redisDepth() == 0L) {
                return snap;
            }
            Thread.sleep(3500L);
        }
        throw new IllegalStateException(testId + " baseline did not become clean/healthy within 90s: " + (snap != null ? snap.summary() : "none"));
    }

    private static boolean waitForCleanRecovery(String testId, List<String> jobIds, int timeoutSec) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutSec * 1000L;
        while (System.currentTimeMillis() < deadline) {
            Snapshot s = captureSnapshot(testId, "post_restore", jobIds);
            log(testId + " RECOVERY_SAMPLE: " + s.summary());
            if ("NORMAL".equals(s.adapterMode())
                    && "False".equalsIgnoreCase(s.kedaFallback())
                    && s.redisDepth() == 0L) {
                return true;
            }
            Thread.sleep(4000L);
        }
        return false;
    }

    private static void safeRestoreAndDrain() {
        try {
            httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/api/fault/reset", "");
            long deadline = System.currentTimeMillis() + 90_000L;
            while (System.currentTimeMillis() < deadline) {
                if (redisQueueLen() == 0L) {
                    break;
                }
                Thread.sleep(3000L);
            }
            runRedisCli("FLUSHDB");
        } catch (Exception ignored) {
        }
    }

    private static List<String> submitBatch(String testId, int count, int sleepMs) throws Exception {
        String body = MAPPER.writeValueAsString(Map.of(
                "count", count,
                "jobType", "prompt12-" + testId.toLowerCase(),
                "payload", Map.of("testId", testId, "sleepMs", sleepMs)
        ));
        HttpResponse<String> resp = httpPost("http://localhost:" + PRODUCER_PORT + "/api/jobs/batch", body);
        assertThat(resp.statusCode()).isEqualTo(201);
        JsonNode root = MAPPER.readTree(resp.body());
        return MAPPER.convertValue(root.path("jobIds"), new TypeReference<>() {});
    }

    private static Snapshot captureSnapshot(String testId, String phase, List<String> trackedJobIds) throws Exception {
        long redisDepth = redisQueueLen();
        RawHttp ms = httpGetRaw("http://localhost:" + METRIC_SOURCE_PORT + "/api/v1/stats");
        JsonNode adp = MAPPER.readTree(httpGetRaw("http://localhost:" + ADAPTER_PORT + "/api/reliability/status").body());
        RawHttp keda = httpGetRaw("http://localhost:" + ADAPTER_PORT + "/api/v1/keda/queue-depth");
        JsonNode so = MAPPER.readTree(runKubectl(20, "get", "scaledobject", "worker-scaledobject", "-n", NAMESPACE, "-o", "json"));
        JsonNode hpa = MAPPER.readTree(runKubectl(20, "get", "hpa", "keda-hpa-worker-scaledobject", "-n", NAMESPACE, "-o", "json"));
        JsonNode dep = MAPPER.readTree(runKubectl(20, "get", "deployment", "worker-deployment", "-n", NAMESPACE, "-o", "json"));

        String kedaReady = extractCondition(so, "Ready");
        String kedaActive = extractCondition(so, "Active");
        String kedaFallback = extractCondition(so, "Fallback");
        int kedaFailCount = so.path("status").path("health").path("s0-metric-api-effectiveQueueDepth").path("numberOfFailures").asInt(0);

        int hpaCurrent = hpa.path("status").path("currentReplicas").asInt(0);
        int hpaDesired = hpa.path("status").path("desiredReplicas").asInt(0);
        int workerSpec = dep.path("spec").path("replicas").asInt(0);
        int workerReady = dep.path("status").path("readyReplicas").asInt(0);

        return new Snapshot(
                testId, phase, Instant.now(), redisDepth,
                ms.status(), ms.timedOut(),
                adp.path("mode").asText(), adp.path("state").asText(), adp.path("failureReason").asText(),
                adp.path("effectiveQueueDepth").asLong(-1L), adp.path("consecutiveFailures").asInt(0),
                keda.status(), kedaReady, kedaActive, kedaFallback, kedaFailCount,
                hpaCurrent, hpaDesired, workerSpec, workerReady
        );
    }

    private static String extractCondition(JsonNode so, String type) {
        for (JsonNode c : so.path("status").path("conditions")) {
            if (type.equals(c.path("type").asText())) {
                return c.path("status").asText("Unknown");
            }
        }
        return "Unknown";
    }

    private static void writeReports() throws IOException {
        List<String> expectedIds = List.of("NT-1", "NT-2", "NT-3", "NT-4", "NT-5");
        Map<String, NegativeOutcome> byId = new LinkedHashMap<>();
        for (NegativeOutcome o : OUTCOMES) {
            byId.put(o.testId(), o);
        }
        for (String id : expectedIds) {
            if (!byId.containsKey(id)) {
                byId.put(id, new NegativeOutcome(
                        id, "Unexecuted test", "N/A", "N/A", "Test did not complete",
                        "FAIL", 0L, Instant.now(), Instant.now()
                ));
            }
        }

        // 1. CSV
        StringBuilder csv = new StringBuilder();
        csv.append("TestId,Scenario,InitialConditions,TestInput,ActualOutput,Result,DurationMs,StartedAt,FinishedAt\n");
        for (NegativeOutcome o : byId.values()) {
            csv.append(csvCell(o.testId())).append(",")
                    .append(csvCell(o.scenario())).append(",")
                    .append(csvCell(o.initialConditions())).append(",")
                    .append(csvCell(o.testInput())).append(",")
                    .append(csvCell(o.actualOutput())).append(",")
                    .append(csvCell(o.result())).append(",")
                    .append(o.durationMs()).append(",")
                    .append(csvCell(o.startedAt().toString())).append(",")
                    .append(csvCell(o.finishedAt().toString())).append("\n");
        }
        Files.writeString(REPORTS_DIR.resolve("negative-test-results.csv"), csv.toString(), StandardCharsets.UTF_8);

        // 2. Execution log
        Files.write(REPORTS_DIR.resolve("nt-1-to-nt-5-execution.log"), EXEC_LOGS, StandardCharsets.UTF_8);

        // 3. Markdown summary
        long passed = byId.values().stream().filter(o -> "PASS".equals(o.result())).count();
        long failed = byId.size() - passed;
        StringBuilder md = new StringBuilder();
        md.append("# Negative Test Campaign Summary (NT-1 to NT-5)\n\n");
        md.append("- **Cluster:** `docker-desktop` (`event-driven-workload`, KEDA `2.21.0`)\n");
        md.append("- **Runner Class:** `KubernetesNegativeCampaignSuiteIT`\n");
        md.append("- **Generated At:** `").append(Instant.now()).append("`\n");
        md.append("- **Overall Result:** `").append(passed).append("/").append(byId.size()).append("` PASS, `").append(failed).append("` FAIL\n\n");
        md.append("| Test ID | Scenario | Result | Duration (ms) | Actual Output |\n");
        md.append("|---|---|---|---:|---|\n");
        for (NegativeOutcome o : byId.values()) {
            md.append("| ").append(o.testId())
                    .append(" | ").append(o.scenario())
                    .append(" | **").append(o.result()).append("**")
                    .append(" | ").append(o.durationMs())
                    .append(" | ").append(o.actualOutput().replace("|", "\\|"))
                    .append(" |\n");
        }
        md.append("\n## Detailed Records\n\n");
        for (NegativeOutcome o : byId.values()) {
            md.append("### ").append(o.testId()).append(": ").append(o.scenario()).append(" (").append(o.result()).append(")\n");
            md.append("- **Initial Conditions:** `").append(o.initialConditions()).append("`\n");
            md.append("- **Test Input:** `").append(o.testInput()).append("`\n");
            md.append("- **Actual Output:** ").append(o.actualOutput()).append("\n");
            md.append("- **Duration:** `").append(o.durationMs()).append(" ms`\n\n");
        }
        Files.writeString(REPORTS_DIR.resolve("negative-test-summary.md"), md.toString(), StandardCharsets.UTF_8);
    }

    private static String csvCell(String v) {
        if (v == null) return "\"\"";
        return "\"" + v.replace("\"", "\"\"").replace("\r", " ").replace("\n", " ") + "\"";
    }

    private static Process startPortForward(String target, int localPort, int remotePort) throws IOException {
        ProcessBuilder pb = new ProcessBuilder("kubectl", "port-forward", "-n", NAMESPACE, target, localPort + ":" + remotePort);
        pb.redirectErrorStream(true);
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        return pb.start();
    }

    private static void waitUntilHttp200(String url, int timeoutSec) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutSec * 1000L;
        while (System.currentTimeMillis() < deadline) {
            RawHttp r = httpGetRaw(url);
            if (r.status() == 200) return;
            Thread.sleep(500L);
        }
        throw new IllegalStateException("Port-forward health check failed for " + url);
    }

    private static RawHttp httpGetRaw(String url) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
            return new RawHttp(r.statusCode(), r.body(), false);
        } catch (HttpTimeoutException te) {
            return new RawHttp(408, te.getMessage(), true);
        } catch (Exception ex) {
            boolean timeout = ex.getMessage() != null && ex.getMessage().toLowerCase().contains("timed out");
            return new RawHttp(timeout ? 408 : 0, String.valueOf(ex.getMessage()), timeout);
        }
    }

    private static HttpResponse<String> httpPost(String url, String body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(6))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return HTTP.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private static int getWorkerSpecReplicas() throws Exception {
        String s = runKubectl(15, "get", "deployment", "worker-deployment", "-n", NAMESPACE, "-o", "jsonpath={.spec.replicas}").trim();
        return s.isEmpty() ? 0 : Integer.parseInt(s);
    }

    private static int getHpaDesiredReplicas() throws Exception {
        String s = runKubectl(15, "get", "hpa", "keda-hpa-worker-scaledobject", "-n", NAMESPACE, "-o", "jsonpath={.status.desiredReplicas}").trim();
        return s.isEmpty() ? 0 : Integer.parseInt(s);
    }

    private static long redisQueueLen() throws Exception {
        return Long.parseLong(runRedisCli("LLEN", "jobs").trim());
    }

    private static long redisDlqLen() throws Exception {
        return Long.parseLong(runRedisCli("LLEN", "jobs:dlq").trim());
    }

    private static int countProcessedKeys(List<String> jobIds) throws Exception {
        if (jobIds.isEmpty()) return 0;
        List<String> args = new ArrayList<>();
        args.add("EXISTS");
        for (String id : jobIds) {
            args.add("jobs:processed:" + id);
        }
        return Integer.parseInt(runRedisCli(args.toArray(String[]::new)).trim());
    }

    private static String runRedisCli(String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of("exec", "-n", NAMESPACE, "deploy/redis", "--", "redis-cli"));
        cmd.addAll(List.of(args));
        return runKubectl(20, cmd.toArray(String[]::new));
    }

    private static String runKubectl(int timeoutSec, String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add("kubectl");
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String output;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            output = br.lines().reduce((a, b) -> a + "\n" + b).orElse("");
        }
        if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IllegalStateException("kubectl timed out: " + String.join(" ", cmd));
        }
        if (p.exitValue() != 0) {
            throw new IllegalStateException("kubectl failed (" + String.join(" ", cmd) + "): " + output);
        }
        return output;
    }

    private static void log(String line) {
        String entry = Instant.now() + " " + line;
        EXEC_LOGS.add(entry);
        System.out.println(entry);
    }

    private record RawHttp(int status, String body, boolean timedOut) {
    }

    private record Snapshot(
            String testId, String phase, Instant ts, long redisDepth,
            int msHttp, boolean msTimedOut,
            String adapterMode, String adapterState, String adapterFailureReason,
            long adapterEffectiveDepth, int adapterConsecutiveFailures,
            int kedaHttp, String kedaReady, String kedaActive, String kedaFallback, int kedaFailureCount,
            int hpaCurrent, int hpaDesired, int workerSpec, int workerReady
    ) {
        String summary() {
            return String.format(
                    "phase=%s redis=%d msHttp=%d timeout=%s adapter=%s/%s reason=%s consecFail=%d eff=%d kedaHttp=%d ready=%s fb=%s kedaFails=%d hpaCur=%d hpaDes=%d workerSpec=%d workerReady=%d",
                    phase, redisDepth, msHttp, msTimedOut, adapterMode, adapterState, adapterFailureReason,
                    adapterConsecutiveFailures, adapterEffectiveDepth, kedaHttp, kedaReady, kedaFallback,
                    kedaFailureCount, hpaCurrent, hpaDesired, workerSpec, workerReady
            );
        }
    }

    private record FaultObservation(
            boolean sawMetricHttp503,
            boolean sawMetricTimeout,
            boolean sawMalformedPayload,
            boolean sawDegraded,
            boolean sawFallbackTrue,
            boolean treatedAsValidZero,
            long maxObservedRedisDepth,
            int minWorkerSpec,
            int minHpaDesired,
            boolean drainedAfterRestore,
            int uniqueProcessed,
            long dlqCount
    ) {
    }

    private record NegativeOutcome(
            String testId,
            String scenario,
            String initialConditions,
            String testInput,
            String actualOutput,
            String result,
            long durationMs,
            Instant startedAt,
            Instant finishedAt
    ) {
    }
}
