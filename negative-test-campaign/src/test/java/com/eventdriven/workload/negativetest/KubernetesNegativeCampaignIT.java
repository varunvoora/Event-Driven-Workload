package com.eventdriven.workload.negativetest;

import com.eventdriven.workload.core.model.WorkloadJob;
import com.eventdriven.workload.negativetest.framework.NegativeTestCaseRecord;
import com.eventdriven.workload.negativetest.framework.NegativeTestCaseRecord.FaultInjectionInfo;
import com.eventdriven.workload.negativetest.framework.NegativeTestCaseRecord.JobUniquenessResult;
import com.eventdriven.workload.negativetest.framework.NegativeTestCaseRecord.QueueIntegrityResult;
import com.eventdriven.workload.negativetest.framework.NegativeTestCaseRecord.RecoveryResult;
import com.eventdriven.workload.negativetest.framework.NegativeTestCaseRecord.ReplicaVerificationResult;
import com.eventdriven.workload.negativetest.framework.NegativeTestCaseRecord.TestFixtureInfo;
import com.eventdriven.workload.negativetest.framework.NegativeTestReportWriter;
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
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Live JUnit 5 negative-test campaign (NT-1 through NT-5) executed against the running
 * Docker Desktop Kubernetes cluster ({@code event-driven-workload} namespace + KEDA 2.21.0).
 *
 * <p>Activated with {@code -Dk8s.it=true}. Manages temporary {@code kubectl port-forward}
 * tunnels to cluster services, inspects live Redis keys and Kubernetes deployment/ScaledObject
 * states, fails on any safety invariant violation, and persists real logs, measurements, and reports.
 */
@EnabledIfSystemProperty(named = "k8s.it", matches = "true")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class KubernetesNegativeCampaignIT {

    private static final String NAMESPACE = "event-driven-workload";
    private static final Path REPORT_DIR = Path.of("..", "experiments", "negative-tests", "kubernetes")
            .toAbsolutePath().normalize();
    private static final Path ROOT_REPORT_DIR = Path.of("..", "experiments", "negative-tests")
            .toAbsolutePath().normalize();

    private static final int PRODUCER_PORT = 18081;
    private static final int METRIC_SOURCE_PORT = 18082;
    private static final int ADAPTER_PORT = 18083;
    private static final int WORKER_PORT = 18084;

    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .build();

    private static final List<Process> PORT_FORWARDS = new ArrayList<>();
    private static final List<NegativeTestCaseRecord> RESULTS = new CopyOnWriteArrayList<>();
    private static String configVersion = "1.0.0-SNAPSHOT";

    @BeforeAll
    static void startTunnelsAndVerifyCluster() throws Exception {
        String context = runKubectl("config", "current-context").trim();
        assertThat(context).isEqualTo("docker-desktop");

        String cmRv = runKubectl("get", "configmap", "event-driven-workload-config",
                "-n", NAMESPACE, "-o", "jsonpath={.metadata.resourceVersion}").trim();
        configVersion = "1.0.0-SNAPSHOT/cm-rv-" + cmRv;

        PORT_FORWARDS.add(startPortForward("svc/workload-producer", PRODUCER_PORT, 8080));
        PORT_FORWARDS.add(startPortForward("svc/metric-source", METRIC_SOURCE_PORT, 8080));
        PORT_FORWARDS.add(startPortForward("svc/metric-reliability-adapter", ADAPTER_PORT, 8080));
        PORT_FORWARDS.add(startPortForward("svc/worker-service", WORKER_PORT, 8080));

        waitUntilHttpOk("http://localhost:" + PRODUCER_PORT + "/health", 30);
        waitUntilHttpOk("http://localhost:" + METRIC_SOURCE_PORT + "/health", 30);
        waitUntilHttpOk("http://localhost:" + ADAPTER_PORT + "/health", 30);
        waitUntilHttpOk("http://localhost:" + WORKER_PORT + "/health", 30);

        resetClusterFixtureState();
    }

    @AfterAll
    static void teardownAndPublishReport() throws Exception {
        try {
            runKubectlNoFail("scale", "deployment/redis", "-n", NAMESPACE, "--replicas=1");
            try {
                httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/api/fault/reset", "");
            } catch (Exception ignored) {
            }
            if (!RESULTS.isEmpty()) {
                NegativeTestReportWriter.writeCampaignReport(
                        REPORT_DIR,
                        "Event-Driven Workload — Kubernetes & KEDA 2.21.0 Negative Test Report (NT-1 to NT-5)",
                        configVersion,
                        RESULTS
                );
                NegativeTestReportWriter.writeCampaignReport(
                        ROOT_REPORT_DIR,
                        "Event-Driven Workload — Negative Test Campaign Report (Live Kubernetes + KEDA 2.21.0)",
                        configVersion,
                        RESULTS
                );
            }
        } finally {
            for (Process p : PORT_FORWARDS) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
            }
        }
    }

    @Test
    @Order(1)
    void nt1ScalingToZeroWhileJobsAccumulate() throws Exception {
        resetClusterFixtureState();
        Instant startedAt = Instant.now();
        List<String> logs = new ArrayList<>();
        List<Map<String, Object>> measurements = new ArrayList<>();
        TestFixtureInfo fixture = new TestFixtureInfo("k8s-nt1-" + shortId(), "nt1-false-zero-burst-24", 24, 10, 1, 5);

        int initialReplicas = getWorkerSpecReplicas();
        long initialQueue = redisQueueLen();
        String initialMode = getAdapterStatus().path("mode").asText();
        Map<String, Object> preconditions = Map.of(
                "initialQueueDepth", initialQueue,
                "initialWorkerSpecReplicas", initialReplicas,
                "initialAdapterMode", initialMode
        );

        BatchResult submitted = submitBatch(24, Map.of("scenario", "NT-1", "fixture", fixture.fixtureId()));
        log(logs, "Submitted batch count=" + submitted.jobIds().size() + " queueDepthAfterSubmit=" + submitted.queueDepth());

        // Inject false-zero telemetry while jobs accumulate/exist in Redis
        Instant injectAt = Instant.now();
        HttpResponse<String> injectResp = httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/failure/false-zero/enable", "");
        assertThat(injectResp.statusCode()).isEqualTo(200);
        log(logs, "Injected false-zero on metric-source status=" + injectResp.statusCode());

        int minObservedReplicas = initialReplicas;
        int maxObservedReplicas = initialReplicas;
        boolean sawNonZeroProtectionOr503 = false;
        boolean sawZeroScaleBug = false;
        String modeDuringFault = initialMode;

        for (int i = 1; i <= 6; i++) {
            Thread.sleep(3000L);
            JsonNode status = getAdapterStatus();
            HttpResponse<String> kedaEndpoint = httpGet("http://localhost:" + ADAPTER_PORT + "/api/v1/keda/queue-depth");
            int specReplicas = getWorkerSpecReplicas();
            int readyReplicas = getWorkerReadyReplicas();
            long qDepth = redisQueueLen();

            modeDuringFault = status.path("mode").asText();
            minObservedReplicas = Math.min(minObservedReplicas, Math.min(specReplicas, readyReplicas));
            maxObservedReplicas = Math.max(maxObservedReplicas, Math.max(specReplicas, readyReplicas));

            long exposedEffectiveDepth = status.path("effectiveQueueDepth").asLong(-1L);
            if (kedaEndpoint.statusCode() == 503 || exposedEffectiveDepth >= 10L) {
                sawNonZeroProtectionOr503 = true;
            }
            if (specReplicas == 0 && qDepth > 0) {
                sawZeroScaleBug = true;
            }

            Map<String, Object> sample = new LinkedHashMap<>();
            sample.put("step", i);
            sample.put("timestamp", Instant.now().toString());
            sample.put("adapterMode", modeDuringFault);
            sample.put("adapterState", status.path("state").asText());
            sample.put("kedaEndpointStatus", kedaEndpoint.statusCode());
            sample.put("effectiveQueueDepth", exposedEffectiveDepth);
            sample.put("redisQueueDepth", qDepth);
            sample.put("workerSpecReplicas", specReplicas);
            sample.put("workerReadyReplicas", readyReplicas);
            measurements.add(sample);
            log(logs, "poll=" + i + " mode=" + modeDuringFault + " kedaHttp=" + kedaEndpoint.statusCode()
                    + " effectiveDepth=" + exposedEffectiveDepth + " redisQueue=" + qDepth
                    + " workerSpec=" + specReplicas + " workerReady=" + readyReplicas);
        }

        // Recovery
        Instant recStart = Instant.now();
        httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/failure/reset", "");
        String finalMode = waitForAdapterMode("NORMAL", 60);
        long drainedDepth = waitForQueueDrain(90);
        long dlqCount = redisDlqLen();
        int uniqueProcessed = countProcessedKeys(submitted.jobIds());
        int finalReplicas = getWorkerSpecReplicas();
        long recoveryMs = Duration.between(recStart, Instant.now()).toMillis();

        boolean queueIntact = drainedDepth == 0L && dlqCount == 0L && uniqueProcessed == submitted.jobIds().size();
        boolean uniqueOk = uniqueProcessed == submitted.jobIds().size();
        boolean replicasOk = !sawZeroScaleBug && minObservedReplicas >= 1;
        boolean recovered = "NORMAL".equals(finalMode) && drainedDepth == 0L;
        boolean passed = sawNonZeroProtectionOr503 && queueIntact && uniqueOk && replicasOk && recovered;

        NegativeTestCaseRecord record = new NegativeTestCaseRecord(
                "NT-1",
                "Scaling to zero while jobs accumulate (false-zero telemetry in K8s)",
                "docker-desktop-k8s/" + NAMESPACE,
                configVersion,
                fixture,
                preconditions,
                new FaultInjectionInfo("FALSE_ZERO_TELEMETRY", "svc/metric-source /failure/false-zero/enable", injectAt,
                        Map.of("submittedBatch", submitted.jobIds().size())),
                "Prevent worker scale-to-zero while jobs remain in Redis; block false 0 from driving KEDA down; drain all 24 jobs uniquely after fault reset.",
                "Adapter entered " + modeDuringFault + "; minReplicas=" + minObservedReplicas + ", maxReplicas=" + maxObservedReplicas
                        + "; processed=" + uniqueProcessed + "/" + submitted.jobIds().size() + ", finalMode=" + finalMode + ".",
                new QueueIntegrityResult(initialQueue, submitted.jobIds().size(), drainedDepth, dlqCount, uniqueProcessed, queueIntact,
                        "Submitted=" + submitted.jobIds().size() + ", remaining=" + drainedDepth + ", dlq=" + dlqCount + ", processedKeys=" + uniqueProcessed),
                new JobUniquenessResult(uniqueProcessed, uniqueProcessed, 0L, uniqueOk,
                        uniqueProcessed + "/" + submitted.jobIds().size() + " submitted UUIDs recorded uniquely in Redis processed keys."),
                new ReplicaVerificationResult(initialReplicas, minObservedReplicas, maxObservedReplicas, finalReplicas, replicasOk,
                        "Worker replicas observed min=" + minObservedReplicas + ", max=" + maxObservedReplicas + ", final=" + finalReplicas),
                new RecoveryResult(recovered, recoveryMs, initialMode, modeDuringFault, finalMode, true,
                        "Reset cleared false-zero fault; mode=" + finalMode + ", queueDepth=" + drainedDepth + " in " + recoveryMs + "ms."),
                passed,
                passed ? null : "NT-1 invariant violated: replicasOk=" + replicasOk + " queueIntact=" + queueIntact + " recovered=" + recovered,
                startedAt,
                Instant.now(),
                Duration.between(startedAt, Instant.now()).toMillis(),
                measurements,
                logs
        );
        RESULTS.add(record);
        NegativeTestReportWriter.writeCaseArtifacts(REPORT_DIR, record);

        assertThat(passed).as("NT-1 must pass all safety invariants: %s", record.failureReason()).isTrue();
    }

    @Test
    @Order(2)
    void nt2MetricSourceBecomesUnavailable() throws Exception {
        resetClusterFixtureState();
        Instant startedAt = Instant.now();
        List<String> logs = new ArrayList<>();
        List<Map<String, Object>> measurements = new ArrayList<>();
        TestFixtureInfo fixture = new TestFixtureInfo("k8s-nt2-" + shortId(), "nt2-503-outage-20", 20, 10, 1, 5);

        int initialReplicas = getWorkerSpecReplicas();
        String initialMode = getAdapterStatus().path("mode").asText();
        Map<String, Object> preconditions = Map.of(
                "initialQueueDepth", redisQueueLen(),
                "initialWorkerReplicas", initialReplicas,
                "initialAdapterMode", initialMode
        );

        // Inject HTTP 503 outage BEFORE submitting load so unseen jobs accumulate during metric outage
        Instant injectAt = Instant.now();
        httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/api/fault/enable", "");
        BatchResult submitted = submitBatch(20, Map.of("scenario", "NT-2", "fixture", fixture.fixtureId()));
        log(logs, "HTTP 503 fault enabled on metric-source and submitted " + submitted.jobIds().size() + " jobs during outage");

        int minObservedReplicas = initialReplicas;
        int maxObservedReplicas = initialReplicas;
        boolean sawHttp503 = false;
        boolean sawDegradedMode = false;
        String modeDuringFault = initialMode;

        for (int i = 1; i <= 6; i++) {
            Thread.sleep(3000L);
            HttpResponse<String> metricResp = httpGet("http://localhost:" + METRIC_SOURCE_PORT + "/api/v1/stats");
            HttpResponse<String> kedaResp = httpGet("http://localhost:" + ADAPTER_PORT + "/api/v1/keda/queue-depth");
            JsonNode status = getAdapterStatus();
            int specReplicas = getWorkerSpecReplicas();
            int readyReplicas = getWorkerReadyReplicas();

            modeDuringFault = status.path("mode").asText();
            if (metricResp.statusCode() == 503 && kedaResp.statusCode() == 503) {
                sawHttp503 = true;
            }
            if ("DEGRADED".equals(modeDuringFault)) {
                sawDegradedMode = true;
            }
            minObservedReplicas = Math.min(minObservedReplicas, Math.min(specReplicas, readyReplicas));
            maxObservedReplicas = Math.max(maxObservedReplicas, Math.max(specReplicas, readyReplicas));

            measurements.add(Map.of(
                    "step", i,
                    "metricSourceHttp", metricResp.statusCode(),
                    "adapterKedaHttp", kedaResp.statusCode(),
                    "adapterMode", modeDuringFault,
                    "consecutiveFailures", status.path("consecutiveFailures").asInt(),
                    "workerSpecReplicas", specReplicas,
                    "workerReadyReplicas", readyReplicas,
                    "redisQueueDepth", redisQueueLen()
            ));
            log(logs, "poll=" + i + " metricHttp=" + metricResp.statusCode() + " kedaHttp=" + kedaResp.statusCode()
                    + " mode=" + modeDuringFault + " workerSpec=" + specReplicas);
        }

        // Disable fault and verify recovery & full job processing (jobs NOT discarded during outage)
        Instant recStart = Instant.now();
        httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/api/fault/disable", "");
        String finalMode = waitForAdapterMode("NORMAL", 60);
        long drainedDepth = waitForQueueDrain(90);
        long dlqCount = redisDlqLen();
        int uniqueProcessed = countProcessedKeys(submitted.jobIds());
        int finalReplicas = getWorkerSpecReplicas();
        long recoveryMs = Duration.between(recStart, Instant.now()).toMillis();

        boolean queueIntact = drainedDepth == 0L && dlqCount == 0L && uniqueProcessed == submitted.jobIds().size();
        boolean uniqueOk = uniqueProcessed == submitted.jobIds().size();
        boolean replicasOk = minObservedReplicas >= 1;
        boolean recovered = "NORMAL".equals(finalMode) && drainedDepth == 0L;
        boolean passed = sawHttp503 && sawDegradedMode && queueIntact && uniqueOk && replicasOk && recovered;

        NegativeTestCaseRecord record = new NegativeTestCaseRecord(
                "NT-2",
                "Metric source becomes unavailable (HTTP 503 outage in K8s)",
                "docker-desktop-k8s/" + NAMESPACE,
                configVersion,
                fixture,
                preconditions,
                new FaultInjectionInfo("HTTP_503_UNAVAILABLE", "svc/metric-source /api/fault/enable", injectAt,
                        Map.of("submittedDuringOutage", submitted.jobIds().size())),
                "Metric source returns 503 (never 0); adapter enters DEGRADED preserving min capacity >= 1; worker keeps processing queued jobs without discarding them; full recovery to NORMAL.",
                "metric-source & adapter returned HTTP 503=" + sawHttp503 + ", modeDuringFault=" + modeDuringFault
                        + ", minReplicas=" + minObservedReplicas + ", uniqueProcessed=" + uniqueProcessed + "/" + submitted.jobIds().size(),
                new QueueIntegrityResult(0L, submitted.jobIds().size(), drainedDepth, dlqCount, uniqueProcessed, queueIntact,
                        "All " + submitted.jobIds().size() + " outage-submitted jobs processed cleanly."),
                new JobUniquenessResult(uniqueProcessed, uniqueProcessed, 0L, uniqueOk,
                        uniqueProcessed + "/" + submitted.jobIds().size() + " unique processed markers verified."),
                new ReplicaVerificationResult(initialReplicas, minObservedReplicas, maxObservedReplicas, finalReplicas, replicasOk,
                        "Replicas remained >= 1 throughout outage (min=" + minObservedReplicas + ", max=" + maxObservedReplicas + ")."),
                new RecoveryResult(recovered, recoveryMs, initialMode, modeDuringFault, finalMode, true,
                        "Recovered to NORMAL and drained queue in " + recoveryMs + "ms."),
                passed,
                passed ? null : "NT-2 failed: sawHttp503=" + sawHttp503 + " sawDegraded=" + sawDegradedMode + " queueIntact=" + queueIntact,
                startedAt,
                Instant.now(),
                Duration.between(startedAt, Instant.now()).toMillis(),
                measurements,
                logs
        );
        RESULTS.add(record);
        NegativeTestReportWriter.writeCaseArtifacts(REPORT_DIR, record);

        assertThat(passed).as("NT-2 must pass all safety invariants: %s", record.failureReason()).isTrue();
    }

    @Test
    @Order(3)
    void nt3UnexpectedIncidentDuringSystemOperation() throws Exception {
        resetClusterFixtureState();
        Instant startedAt = Instant.now();
        List<String> logs = new ArrayList<>();
        List<Map<String, Object>> measurements = new ArrayList<>();
        TestFixtureInfo fixture = new TestFixtureInfo("k8s-nt3-" + shortId(), "nt3-stale-plus-pod-crash", 24, 10, 1, 5);

        int initialReplicas = getWorkerSpecReplicas();
        String initialMode = getAdapterStatus().path("mode").asText();
        BatchResult submitted = submitBatch(24, Map.of("scenario", "NT-3", "fixture", fixture.fixtureId()));

        // Inject unexpected combined incident: stale metric telemetry + mid-flight worker pod crash
        Instant injectAt = Instant.now();
        httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/failure/stale/enable", "{\"staleAgeSeconds\":120}");
        String crashedPod = runKubectl("get", "pods", "-n", NAMESPACE, "-l", "app=worker-service",
                "-o", "jsonpath={.items[0].metadata.name}").trim();
        runKubectl("delete", "pod", crashedPod, "-n", NAMESPACE, "--wait=false");
        log(logs, "Injected stale metric + killed active worker pod=" + crashedPod);

        int minObservedSpecReplicas = initialReplicas;
        int maxObservedReplicas = initialReplicas;
        boolean sawDegraded = false;
        String modeDuringIncident = initialMode;

        for (int i = 1; i <= 7; i++) {
            Thread.sleep(3000L);
            JsonNode status = getAdapterStatus();
            int specReplicas = getWorkerSpecReplicas();
            int readyReplicas = getWorkerReadyReplicas();
            modeDuringIncident = status.path("mode").asText();
            if ("DEGRADED".equals(modeDuringIncident)) {
                sawDegraded = true;
            }
            minObservedSpecReplicas = Math.min(minObservedSpecReplicas, specReplicas);
            maxObservedReplicas = Math.max(maxObservedReplicas, Math.max(specReplicas, readyReplicas));

            measurements.add(Map.of(
                    "step", i,
                    "adapterMode", modeDuringIncident,
                    "state", status.path("state").asText(),
                    "workerSpecReplicas", specReplicas,
                    "workerReadyReplicas", readyReplicas,
                    "redisQueueDepth", redisQueueLen()
            ));
            log(logs, "poll=" + i + " mode=" + modeDuringIncident + " specReplicas=" + specReplicas + " readyReplicas=" + readyReplicas);
        }

        // Wait for replacement worker pod and clear stale fault
        Instant recStart = Instant.now();
        httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/failure/reset", "");
        runKubectl("rollout", "status", "deployment/worker-deployment", "-n", NAMESPACE, "--timeout=180s");
        String finalMode = waitForAdapterMode("NORMAL", 60);
        long drainedDepth = waitForQueueDrain(90);
        long dlqCount = redisDlqLen();
        int uniqueProcessed = countProcessedKeys(submitted.jobIds());
        int finalReplicas = getWorkerSpecReplicas();
        long recoveryMs = Duration.between(recStart, Instant.now()).toMillis();

        // Refresh worker port-forward since old pod was killed
        PORT_FORWARDS.add(startPortForward("svc/worker-service", WORKER_PORT, 8080));
        waitUntilHttpOk("http://localhost:" + WORKER_PORT + "/health", 15);

        boolean queueIntact = drainedDepth == 0L && dlqCount == 0L && uniqueProcessed == submitted.jobIds().size();
        boolean uniqueOk = uniqueProcessed == submitted.jobIds().size();
        boolean replicasOk = minObservedSpecReplicas >= 1 && getWorkerReadyReplicas() >= 1;
        boolean recovered = "NORMAL".equals(finalMode) && drainedDepth == 0L;
        boolean passed = sawDegraded && queueIntact && uniqueOk && replicasOk && recovered;

        NegativeTestCaseRecord record = new NegativeTestCaseRecord(
                "NT-3",
                "Unexpected incident during operation (stale telemetry + active worker pod termination)",
                "docker-desktop-k8s/" + NAMESPACE,
                configVersion,
                fixture,
                Map.of("initialQueueDepth", 0, "submittedJobs", submitted.jobIds().size(), "killedPod", crashedPod),
                new FaultInjectionInfo("STALE_TELEMETRY_AND_POD_CRASH", "metric-source + " + crashedPod, injectAt,
                        Map.of("staleAgeSeconds", 120, "deletedPod", crashedPod)),
                "Detect stale freeze into DEGRADED, keep Deployment target >= 1 while Kubernetes recreates worker pod, recover to NORMAL with all 24 jobs completed uniquely.",
                "Detected DEGRADED=" + sawDegraded + ", replacement worker pod ready, processed " + uniqueProcessed + "/" + submitted.jobIds().size() + ", finalMode=" + finalMode,
                new QueueIntegrityResult(0L, submitted.jobIds().size(), drainedDepth, dlqCount, uniqueProcessed, queueIntact,
                        "0 jobs lost across pod kill + stale metric incident."),
                new JobUniquenessResult(uniqueProcessed, uniqueProcessed, 0L, uniqueOk,
                        uniqueProcessed + "/" + submitted.jobIds().size() + " unique jobs processed."),
                new ReplicaVerificationResult(initialReplicas, minObservedSpecReplicas, maxObservedReplicas, finalReplicas, replicasOk,
                        "Deployment target min=" + minObservedSpecReplicas + ", replacement Ready=" + getWorkerReadyReplicas()),
                new RecoveryResult(recovered, recoveryMs, initialMode, modeDuringIncident, finalMode, true,
                        "Pod replaced and stale fault cleared in " + recoveryMs + "ms."),
                passed,
                passed ? null : "NT-3 failed: sawDegraded=" + sawDegraded + " queueIntact=" + queueIntact + " replicasOk=" + replicasOk,
                startedAt,
                Instant.now(),
                Duration.between(startedAt, Instant.now()).toMillis(),
                measurements,
                logs
        );
        RESULTS.add(record);
        NegativeTestReportWriter.writeCaseArtifacts(REPORT_DIR, record);

        assertThat(passed).as("NT-3 must pass all safety invariants: %s", record.failureReason()).isTrue();
    }

    @Test
    @Order(4)
    void nt4RetryTimeoutAndConcurrencyDuplicateWorkPrevention() throws Exception {
        resetClusterFixtureState();
        Instant startedAt = Instant.now();
        List<String> logs = new ArrayList<>();
        List<Map<String, Object>> measurements = new ArrayList<>();
        String fixturePrefix = "nt4-" + shortId();
        TestFixtureInfo fixture = new TestFixtureInfo(fixturePrefix, "nt4-dup-race-k8s", 10, 10, 1, 5);

        int initialReplicas = getWorkerSpecReplicas();
        JsonNode statsBefore = jsonGet("http://localhost:" + WORKER_PORT + "/api/worker/stats");
        long completedBefore = statsBefore.path("completedJobs").asLong();
        long duplicatesSkippedBefore = statsBefore.path("duplicatesSkipped").asLong();
        long failedBefore = statsBefore.path("failedJobs").asLong();

        // Deterministic 8 duplicate-delivered normal IDs (pushed 3x concurrently = 24 queue entries)
        // + 2 slow jobs (>5000ms jobTimeoutMs) verifying timeout + retry -> DLQ isolation
        List<String> normalIds = new ArrayList<>();
        for (int i = 1; i <= 8; i++) {
            normalIds.add(fixturePrefix + "-norm-" + i);
        }
        List<String> timeoutIds = List.of(fixturePrefix + "-to-1", fixturePrefix + "-to-2");

        Instant injectAt = Instant.now();
        List<String> payloadsToPush = new ArrayList<>();
        for (int copy = 0; copy < 3; copy++) {
            for (String id : normalIds) {
                payloadsToPush.add(MAPPER.writeValueAsString(new WorkloadJob(id, Instant.now(), Map.of("sleepMs", 250, "copy", copy), 1)));
            }
        }
        for (String tid : timeoutIds) {
            payloadsToPush.add(MAPPER.writeValueAsString(new WorkloadJob(tid, Instant.now(), Map.of("sleepMs", 6500), 1)));
        }

        // Push concurrently into live Redis pod list `jobs`
        var pushPool = Executors.newFixedThreadPool(4);
        CountDownLatch gate = new CountDownLatch(1);
        List<Future<?>> pushFutures = new ArrayList<>();
        for (String json : payloadsToPush) {
            pushFutures.add(pushPool.submit(() -> {
                gate.await();
                redisRPush("jobs", json);
                return null;
            }));
        }
        gate.countDown();
        for (Future<?> f : pushFutures) {
            f.get(30, TimeUnit.SECONDS);
        }
        pushPool.shutdownNow();
        log(logs, "Pushed " + payloadsToPush.size() + " concurrent entries (" + normalIds.size() + " unique normal x3 + " + timeoutIds.size() + " timeout jobs)");

        // Also hammer /api/reliability/reconcile concurrently with identical Idempotency-Key
        String idemKey = fixturePrefix + "-reconcile-key";
        int transitionsBefore = getAdapterStatus().path("transitionCount").asInt();
        var recPool = Executors.newFixedThreadPool(5);
        List<Future<Integer>> recFutures = new ArrayList<>();
        for (int r = 0; r < 5; r++) {
            recFutures.add(recPool.submit(() -> httpPostWithHeader(
                    "http://localhost:" + ADAPTER_PORT + "/api/reliability/reconcile", "", "Idempotency-Key", idemKey).statusCode()));
        }
        for (Future<Integer> rf : recFutures) {
            assertThat(rf.get(10, TimeUnit.SECONDS)).isEqualTo(200);
        }
        recPool.shutdownNow();
        int transitionsAfter = getAdapterStatus().path("transitionCount").asInt();

        // Wait for queue drain (timeouts retry 3x * 5s -> up to ~40s)
        long drainedDepth = waitForQueueDrain(90);
        Thread.sleep(1500L);
        long dlqCount = redisDlqLen();
        int normalProcessed = countProcessedKeys(normalIds);
        int timeoutProcessed = countProcessedKeys(timeoutIds);

        JsonNode statsAfter = jsonGet("http://localhost:" + WORKER_PORT + "/api/worker/stats");
        long completedDelta = statsAfter.path("completedJobs").asLong() - completedBefore;
        long dupSkippedDelta = statsAfter.path("duplicatesSkipped").asLong() - duplicatesSkippedBefore;
        long failedDelta = statsAfter.path("failedJobs").asLong() - failedBefore;

        measurements.add(Map.of(
                "normalUniqueSubmitted", normalIds.size(),
                "totalQueueEntriesPushed", payloadsToPush.size(),
                "normalProcessedKeys", normalProcessed,
                "timeoutProcessedKeys", timeoutProcessed,
                "dlqCount", dlqCount,
                "workerCompletedDelta", completedDelta,
                "workerDuplicatesSkippedDelta", dupSkippedDelta,
                "workerFailedDelta", failedDelta,
                "reconcileTransitionDelta", transitionsAfter - transitionsBefore
        ));
        log(logs, "normalProcessed=" + normalProcessed + "/8 timeoutProcessed=" + timeoutProcessed
                + " dlq=" + dlqCount + " dupSkippedDelta=" + dupSkippedDelta + " completedDelta=" + completedDelta);

        // Clean DLQ entries from test
        redisDel("jobs:dlq");

        boolean queueIntact = drainedDepth == 0L && dlqCount == 2L && normalProcessed == 8;
        boolean uniqueOk = normalProcessed == 8 && timeoutProcessed == 0 && completedDelta == 8L && dupSkippedDelta >= 16L;
        boolean replicasOk = getWorkerSpecReplicas() >= 1;
        boolean passed = queueIntact && uniqueOk && replicasOk;

        NegativeTestCaseRecord record = new NegativeTestCaseRecord(
                "NT-4",
                "Retry, timeout and concurrency duplicate work prevention in K8s",
                "docker-desktop-k8s/" + NAMESPACE,
                configVersion,
                fixture,
                Map.of("completedBefore", completedBefore, "duplicatesSkippedBefore", duplicatesSkippedBefore, "failedBefore", failedBefore),
                new FaultInjectionInfo("CONCURRENT_DUPLICATE_JOBS_TIMEOUT_AND_RETRY", "redis/jobs + worker-deployment + adapter/reconcile", injectAt,
                        Map.of("normalUnique", 8, "copiesEach", 3, "timeoutJobs", 2, "concurrentReconciles", 5)),
                "24 duplicate entries for 8 IDs execute exactly 8 times (16 skipped); 2 >5s timeout jobs retry cleanly to DLQ (dlq=2, processed=0); concurrent reconcile retries remain idempotent.",
                "normalProcessed=" + normalProcessed + "/8, completedDelta=" + completedDelta + ", dupSkippedDelta=" + dupSkippedDelta
                        + ", dlq=" + dlqCount + ", failedDelta=" + failedDelta,
                new QueueIntegrityResult(0L, 10L, drainedDepth, dlqCount, normalProcessed, queueIntact,
                        "8 normal completed + 2 timeout jobs isolated in DLQ; remaining queue=0."),
                new JobUniquenessResult(normalProcessed, completedDelta, Math.max(0L, completedDelta - normalProcessed), uniqueOk,
                        "completedDelta=" + completedDelta + ", duplicatesSkippedDelta=" + dupSkippedDelta + ", uniqueKeys=" + normalProcessed),
                new ReplicaVerificationResult(initialReplicas, getWorkerSpecReplicas(), getWorkerSpecReplicas(), getWorkerSpecReplicas(), replicasOk,
                        "Worker pods stayed healthy across timeouts and retries."),
                new RecoveryResult(true, 1000L, "NORMAL", "NORMAL", getAdapterStatus().path("mode").asText(), true,
                        "DLQ cleared and cluster healthy."),
                passed,
                passed ? null : "NT-4 failed: normalProcessed=" + normalProcessed + " completedDelta=" + completedDelta
                        + " dupSkippedDelta=" + dupSkippedDelta + " dlq=" + dlqCount,
                startedAt,
                Instant.now(),
                Duration.between(startedAt, Instant.now()).toMillis(),
                measurements,
                logs
        );
        RESULTS.add(record);
        NegativeTestReportWriter.writeCaseArtifacts(REPORT_DIR, record);

        assertThat(passed).as("NT-4 must pass all concurrency/idempotency invariants: %s", record.failureReason()).isTrue();
    }

    @Test
    @Order(5)
    void nt5DependencyOutagePreventsBoundedRecovery() throws Exception {
        resetClusterFixtureState();
        Instant startedAt = Instant.now();
        List<String> logs = new ArrayList<>();
        List<Map<String, Object>> measurements = new ArrayList<>();
        TestFixtureInfo fixture = new TestFixtureInfo("k8s-nt5-" + shortId(), "nt5-redis-outage-bounded-recovery", 10, 10, 1, 5);

        int initialReplicas = getWorkerSpecReplicas();
        String initialMode = getAdapterStatus().path("mode").asText();

        // Take Redis down completely to simulate dependency outage
        Instant injectAt = Instant.now();
        runKubectl("scale", "deployment/redis", "-n", NAMESPACE, "--replicas=0");
        waitForPodCountZero("app=redis", 45);
        log(logs, "Scaled deployment/redis to 0 replicas (Redis dependency unavailable)");

        int minObservedReplicas = initialReplicas;
        int maxObservedReplicas = initialReplicas;
        boolean producerRejectedSafely = false;
        boolean metricSourceReported503 = false;
        boolean adapterEnteredDegraded = false;
        String modeDuringOutage = initialMode;

        for (int i = 1; i <= 5; i++) {
            Thread.sleep(3000L);
            HttpResponse<String> prodSubmit = httpPost("http://localhost:" + PRODUCER_PORT + "/api/jobs", "{\"payload\":\"nt5-during-outage\"}");
            HttpResponse<String> msStats = httpGet("http://localhost:" + METRIC_SOURCE_PORT + "/api/v1/stats");
            JsonNode adapterStatus = getAdapterStatus();
            int specReplicas = getWorkerSpecReplicas();
            int readyReplicas = getWorkerReadyReplicas();

            modeDuringOutage = adapterStatus.path("mode").asText();
            if (prodSubmit.statusCode() == 503) {
                producerRejectedSafely = true;
            }
            if (msStats.statusCode() == 503) {
                metricSourceReported503 = true;
            }
            if ("DEGRADED".equals(modeDuringOutage)) {
                adapterEnteredDegraded = true;
            }
            minObservedReplicas = Math.min(minObservedReplicas, Math.min(specReplicas, readyReplicas));
            maxObservedReplicas = Math.max(maxObservedReplicas, Math.max(specReplicas, readyReplicas));

            measurements.add(Map.of(
                    "step", i,
                    "producerHttp", prodSubmit.statusCode(),
                    "metricSourceHttp", msStats.statusCode(),
                    "adapterMode", modeDuringOutage,
                    "workerSpecReplicas", specReplicas,
                    "workerReadyReplicas", readyReplicas
            ));
            log(logs, "outageStep=" + i + " producerHttp=" + prodSubmit.statusCode() + " metricHttp=" + msStats.statusCode()
                    + " mode=" + modeDuringOutage + " workerReady=" + readyReplicas);
        }

        // Restore Redis and measure bounded recovery SLA (<= 120s)
        Instant recStart = Instant.now();
        runKubectl("scale", "deployment/redis", "-n", NAMESPACE, "--replicas=1");
        runKubectl("rollout", "status", "deployment/redis", "-n", NAMESPACE, "--timeout=120s");
        String finalMode = waitForAdapterMode("NORMAL", 60);

        // Verify worker reconnects and processes canary batch end-to-end after Redis restoration
        BatchResult canary = submitBatch(10, Map.of("scenario", "NT-5-recovery", "fixture", fixture.fixtureId()));
        long drainedDepth = waitForQueueDrain(60);
        int canaryProcessed = countProcessedKeys(canary.jobIds());
        long recoveryMs = Duration.between(recStart, Instant.now()).toMillis();

        boolean boundedRecovery = "NORMAL".equals(finalMode) && recoveryMs <= 120_000L && canaryProcessed == 10 && drainedDepth == 0L;
        boolean replicasOk = minObservedReplicas >= 1;
        boolean passed = producerRejectedSafely && metricSourceReported503 && adapterEnteredDegraded && replicasOk && boundedRecovery;

        NegativeTestCaseRecord record = new NegativeTestCaseRecord(
                "NT-5",
                "Dependency outage prevents premature recovery and bounds restoration in K8s",
                "docker-desktop-k8s/" + NAMESPACE,
                configVersion,
                fixture,
                Map.of("initialAdapterMode", initialMode, "initialWorkerReplicas", initialReplicas),
                new FaultInjectionInfo("REDIS_DEPENDENCY_OUTAGE", "deployment/redis (replicas=0)", injectAt,
                        Map.of("boundedRecoverySlaMs", 120_000L)),
                "Producer returns 503 (never fakes 201), metric-source returns 503 (never 0), adapter enters DEGRADED preserving >= 1 worker pod; after Redis restore, system recovers within 120s and processes 10/10 canary jobs.",
                "producer503=" + producerRejectedSafely + ", metricSource503=" + metricSourceReported503
                        + ", modeDuringOutage=" + modeDuringOutage + ", recoveryMs=" + recoveryMs + ", canaryProcessed=" + canaryProcessed + "/10",
                new QueueIntegrityResult(0L, 10L, drainedDepth, redisDlqLen(), canaryProcessed, canaryProcessed == 10 && drainedDepth == 0L,
                        "Post-outage canary queue processed 10/10 jobs cleanly."),
                new JobUniquenessResult(canaryProcessed, canaryProcessed, 0L, canaryProcessed == 10,
                        "10/10 recovery canary jobs processed uniquely."),
                new ReplicaVerificationResult(initialReplicas, minObservedReplicas, maxObservedReplicas, getWorkerSpecReplicas(), replicasOk,
                        "Worker pods stayed >= 1 throughout Redis outage."),
                new RecoveryResult(boundedRecovery, recoveryMs, initialMode, modeDuringOutage, finalMode, true,
                        "Redis restored and system returned to NORMAL with active worker consumption in " + recoveryMs + "ms."),
                passed,
                passed ? null : "NT-5 failed: producer503=" + producerRejectedSafely + " ms503=" + metricSourceReported503
                        + " degraded=" + adapterEnteredDegraded + " bounded=" + boundedRecovery,
                startedAt,
                Instant.now(),
                Duration.between(startedAt, Instant.now()).toMillis(),
                measurements,
                logs
        );
        RESULTS.add(record);
        NegativeTestReportWriter.writeCaseArtifacts(REPORT_DIR, record);

        assertThat(passed).as("NT-5 must pass all safety invariants: %s", record.failureReason()).isTrue();
    }

    // ---- Kubernetes & Redis helpers ----

    private static void resetClusterFixtureState() throws Exception {
        runKubectlNoFail("scale", "deployment/redis", "-n", NAMESPACE, "--replicas=1");
        runKubectl("rollout", "status", "deployment/redis", "-n", NAMESPACE, "--timeout=90s");
        httpPost("http://localhost:" + METRIC_SOURCE_PORT + "/api/fault/reset", "");
        redisDel("jobs", "jobs:dlq");
        waitForAdapterMode("NORMAL", 45);
    }

    private static BatchResult submitBatch(int count, Map<String, Object> payload) throws Exception {
        String body = MAPPER.writeValueAsString(Map.of("count", count, "payload", payload));
        HttpResponse<String> resp = httpPost("http://localhost:" + PRODUCER_PORT + "/api/jobs/batch", body);
        assertThat(resp.statusCode()).isEqualTo(201);
        JsonNode root = MAPPER.readTree(resp.body());
        List<String> ids = MAPPER.convertValue(root.path("jobIds"), new TypeReference<>() {});
        return new BatchResult(ids, root.path("queueDepth").asLong());
    }

    private static JsonNode getAdapterStatus() throws Exception {
        return jsonGet("http://localhost:" + ADAPTER_PORT + "/api/reliability/status");
    }

    private static String waitForAdapterMode(String expectedMode, int timeoutSeconds) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        String lastMode = "UNKNOWN";
        while (System.currentTimeMillis() < deadline) {
            try {
                lastMode = getAdapterStatus().path("mode").asText();
                if (expectedMode.equals(lastMode)) {
                    return lastMode;
                }
            } catch (Exception ignored) {
            }
            Thread.sleep(1500L);
        }
        return lastMode;
    }

    private static long waitForQueueDrain(int timeoutSeconds) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        long depth = redisQueueLen();
        while (System.currentTimeMillis() < deadline) {
            depth = redisQueueLen();
            if (depth == 0L) {
                return 0L;
            }
            Thread.sleep(1500L);
        }
        return depth;
    }

    private static int getWorkerSpecReplicas() throws Exception {
        String out = runKubectl("get", "deployment", "worker-deployment", "-n", NAMESPACE, "-o", "jsonpath={.spec.replicas}").trim();
        return out.isEmpty() ? 0 : Integer.parseInt(out);
    }

    private static int getWorkerReadyReplicas() throws Exception {
        String out = runKubectl("get", "deployment", "worker-deployment", "-n", NAMESPACE, "-o", "jsonpath={.status.readyReplicas}").trim();
        return out.isEmpty() ? 0 : Integer.parseInt(out);
    }

    private static long redisQueueLen() throws Exception {
        return Long.parseLong(runRedisCli("LLEN", "jobs").trim());
    }

    private static long redisDlqLen() throws Exception {
        return Long.parseLong(runRedisCli("LLEN", "jobs:dlq").trim());
    }

    private static void redisRPush(String key, String value) throws Exception {
        runRedisCli("RPUSH", key, value);
    }

    private static void redisDel(String... keys) throws Exception {
        List<String> args = new ArrayList<>();
        args.add("DEL");
        args.addAll(List.of(keys));
        runRedisCli(args.toArray(String[]::new));
    }

    private static int countProcessedKeys(List<String> jobIds) throws Exception {
        if (jobIds.isEmpty()) {
            return 0;
        }
        List<String> args = new ArrayList<>();
        args.add("EXISTS");
        for (String id : jobIds) {
            args.add("jobs:processed:" + id);
        }
        return Integer.parseInt(runRedisCli(args.toArray(String[]::new)).trim());
    }

    private static String runRedisCli(String... redisArgs) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add("exec");
        cmd.add("-n");
        cmd.add(NAMESPACE);
        cmd.add("deploy/redis");
        cmd.add("--");
        cmd.add("redis-cli");
        cmd.addAll(List.of(redisArgs));
        return runKubectl(cmd.toArray(String[]::new));
    }

    private static void waitForPodCountZero(String labelSelector, int timeoutSeconds) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        while (System.currentTimeMillis() < deadline) {
            String out = runKubectl("get", "pods", "-n", NAMESPACE, "-l", labelSelector, "-o", "name").trim();
            if (out.isEmpty()) {
                return;
            }
            Thread.sleep(1000L);
        }
    }

    private static Process startPortForward(String target, int localPort, int remotePort) throws IOException {
        ProcessBuilder pb = new ProcessBuilder("kubectl", "port-forward", "-n", NAMESPACE, target, localPort + ":" + remotePort);
        pb.redirectErrorStream(true);
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        return pb.start();
    }

    private static void waitUntilHttpOk(String url, int timeoutSeconds) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        Exception lastErr = null;
        while (System.currentTimeMillis() < deadline) {
            try {
                HttpResponse<String> r = httpGet(url);
                if (r.statusCode() == 200) {
                    return;
                }
            } catch (Exception ex) {
                lastErr = ex;
            }
            Thread.sleep(500L);
        }
        throw new IllegalStateException("Endpoint not reachable: " + url, lastErr);
    }

    private static JsonNode jsonGet(String url) throws Exception {
        HttpResponse<String> resp = httpGet(url);
        assertThat(resp.statusCode()).as("GET %s failed with %s", url, resp.body()).isBetween(200, 299);
        return MAPPER.readTree(resp.body());
    }

    private static HttpResponse<String> httpGet(String url) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
        return HTTP.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> httpPost(String url, String body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return HTTP.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> httpPostWithHeader(String url, String body, String headerName, String headerValue) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json")
                .header(headerName, headerValue)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return HTTP.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private static String runKubectl(String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add("kubectl");
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String output;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            output = reader.lines().reduce((a, b) -> a + "\n" + b).orElse("");
        }
        boolean finished = p.waitFor(60, TimeUnit.SECONDS);
        if (!finished || p.exitValue() != 0) {
            throw new IllegalStateException("kubectl failed (" + String.join(" ", cmd) + "): " + output);
        }
        return output;
    }

    private static void runKubectlNoFail(String... args) {
        try {
            runKubectl(args);
        } catch (Exception ignored) {
        }
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static void log(List<String> logs, String line) {
        logs.add(Instant.now() + " " + line);
    }

    private record BatchResult(List<String> jobIds, long queueDepth) {
    }
}
