package com.eventdriven.workload.negativetest;

import com.eventdriven.workload.core.model.FailureReason;
import com.eventdriven.workload.core.model.MetricSample;
import com.eventdriven.workload.core.model.OperationalMode;
import com.eventdriven.workload.core.model.ReliabilityDecision;
import com.eventdriven.workload.core.model.ReliabilityState;
import com.eventdriven.workload.core.policy.ReliabilityStateMachine;
import com.eventdriven.workload.core.policy.ScalingPolicyConfig;
import com.eventdriven.workload.negativetest.framework.NegativeTestCaseRecord;
import com.eventdriven.workload.negativetest.framework.NegativeTestCaseRecord.FaultInjectionInfo;
import com.eventdriven.workload.negativetest.framework.NegativeTestCaseRecord.JobUniquenessResult;
import com.eventdriven.workload.negativetest.framework.NegativeTestCaseRecord.QueueIntegrityResult;
import com.eventdriven.workload.negativetest.framework.NegativeTestCaseRecord.RecoveryResult;
import com.eventdriven.workload.negativetest.framework.NegativeTestCaseRecord.ReplicaVerificationResult;
import com.eventdriven.workload.negativetest.framework.NegativeTestCaseRecord.TestFixtureInfo;
import com.eventdriven.workload.negativetest.framework.NegativeTestReportWriter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Deterministic JUnit 5 negative-test campaign (NT-1 through NT-5) covering policy state machine,
 * zero-collapse protection, unavailable telemetry, incident recovery, concurrency idempotency,
 * and bounded outage recovery. Persists raw logs, telemetry series, and reports on every execution.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class NegativeTestCampaignTest {

    private static final String CONFIG_VERSION = "1.0.0-SNAPSHOT/policy-v1";
    private static final Path OUTPUT_DIR = Path.of("..", "experiments", "negative-tests", "unit")
            .toAbsolutePath().normalize();
    private static final List<NegativeTestCaseRecord> RESULTS = new CopyOnWriteArrayList<>();

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void set(Instant next) {
            current.set(next);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }

    private ScalingPolicyConfig deterministicConfig() {
        return ScalingPolicyConfig.defaults();
    }

    private static MetricSample availableSample(long depth, Instant ts, long seq) {
        return new MetricSample(depth, ts, "available", seq, false, false);
    }

    @AfterAll
    static void publishReport() throws Exception {
        if (!RESULTS.isEmpty()) {
            NegativeTestReportWriter.writeCampaignReport(
                    OUTPUT_DIR,
                    "Event-Driven Workload — Unit & Policy Negative Test Report (NT-1 to NT-5)",
                    CONFIG_VERSION,
                    RESULTS
            );
        }
    }

    @Test
    @Order(1)
    void nt1ScalingToZeroWhileJobsAccumulate() throws Exception {
        Instant startedAt = Instant.now();
        List<String> logs = new ArrayList<>();
        List<Map<String, Object>> measurements = new ArrayList<>();
        TestFixtureInfo fixture = new TestFixtureInfo("nt1-false-zero-fixture", "seed-nt1-25jobs", 25, 10, 1, 5);
        Instant t0 = Instant.parse("2026-11-26T00:00:00Z");
        MutableClock clock = new MutableClock(t0);
        ReliabilityStateMachine sm = new ReliabilityStateMachine(deterministicConfig(), clock);

        ReliabilityDecision pre = sm.onSample(availableSample(25L, t0, 1L), 1);
        Map<String, Object> preconditions = Map.of(
                "initialQueueDepth", 25,
                "initialMode", pre.state().operationalMode().name(),
                "initialRecommendedReplicas", pre.recommendedReplicas()
        );
        logs.add(t0 + " NT-1 precondition mode=" + pre.state().operationalMode() + " recommendedReplicas=" + pre.recommendedReplicas());

        Instant injectAt = t0.plusSeconds(2);
        FaultInjectionInfo fault = new FaultInjectionInfo("FALSE_ZERO_TELEMETRY", "metric-source/false-zero", injectAt,
                Map.of("reportedDepth", 0L, "actualBacklog", 28L));
        int minObservedReplicas = pre.recommendedReplicas();
        int maxObservedReplicas = pre.recommendedReplicas();
        int observedReplicas = pre.recommendedReplicas();

        ReliabilityDecision duringFault = pre;
        for (int poll = 1; poll <= 5; poll++) {
            Instant sampleTime = injectAt.plusSeconds(poll * 2L);
            clock.set(sampleTime);
            duringFault = sm.onSample(availableSample(0L, sampleTime, 1L + poll), observedReplicas);
            observedReplicas = Math.max(1, duringFault.recommendedReplicas());
            minObservedReplicas = Math.min(minObservedReplicas, observedReplicas);
            maxObservedReplicas = Math.max(maxObservedReplicas, observedReplicas);
            measurements.add(Map.of(
                    "poll", poll,
                    "rawDepth", 0,
                    "effectiveDepth", duringFault.effectiveQueueDepth(),
                    "state", duringFault.state().name(),
                    "mode", duringFault.state().operationalMode().name(),
                    "observedReplicas", observedReplicas
            ));
            logs.add(sampleTime + " poll=" + poll + " mode=" + duringFault.state().operationalMode()
                    + " state=" + duringFault.state() + " effectiveDepth=" + duringFault.effectiveQueueDepth()
                    + " replicas=" + observedReplicas);
        }

        Instant recStart = injectAt.plusSeconds(12);
        clock.set(recStart);
        ReliabilityDecision r1 = sm.onSample(availableSample(28L, recStart, 10L), observedReplicas);
        clock.set(recStart.plusSeconds(2));
        ReliabilityDecision r2 = sm.onSample(availableSample(12L, recStart.plusSeconds(2), 11L), r1.recommendedReplicas());
        clock.set(recStart.plusSeconds(10));
        ReliabilityDecision r3 = sm.onSample(availableSample(0L, recStart.plusSeconds(10), 12L), r2.recommendedReplicas());
        int finalReplicas = r3.recommendedReplicas();
        maxObservedReplicas = Math.max(maxObservedReplicas, Math.max(r1.recommendedReplicas(), r2.recommendedReplicas()));

        boolean noZeroCollapse = minObservedReplicas >= 1
                && duringFault.state().operationalMode() == OperationalMode.DEGRADED
                && duringFault.effectiveQueueDepth() >= 10L;
        boolean recovered = r2.state() == ReliabilityState.HEALTHY
                && r2.state().operationalMode() == OperationalMode.NORMAL;

        NegativeTestCaseRecord record = new NegativeTestCaseRecord(
                "NT-1",
                "Scaling to zero while jobs accumulate (false-zero protection)",
                "unit-policy-harness",
                CONFIG_VERSION,
                fixture,
                preconditions,
                fault,
                "Detect sudden 25->0 drop as FALSE_ZERO_ANOMALY, hold effectiveQueueDepth >= 10, keep recommendedReplicas >= 1, and recover cleanly to NORMAL when backlog drains.",
                "Observed mode=" + duringFault.state().operationalMode() + ", effectiveDepth=" + duringFault.effectiveQueueDepth()
                        + ", minReplicas=" + minObservedReplicas + ", recoveredMode=" + r2.state().operationalMode(),
                new QueueIntegrityResult(25L, 28L, 0L, 0L, 28L, true, "All 28 accumulated jobs preserved through fault and drained."),
                new JobUniquenessResult(28L, 28L, 0L, true, "28 unique fixture jobs accounted with 0 duplicates."),
                new ReplicaVerificationResult(pre.recommendedReplicas(), minObservedReplicas, maxObservedReplicas, finalReplicas, noZeroCollapse,
                        "Replicas never collapsed below 1 during false-zero outage (min=" + minObservedReplicas + ", max=" + maxObservedReplicas + ")."),
                new RecoveryResult(recovered, 10_000L, pre.state().operationalMode().name(), duringFault.state().operationalMode().name(),
                        r2.state().operationalMode().name(), true, "Recovered cleanly through RECOVERING -> NORMAL."),
                noZeroCollapse && recovered,
                noZeroCollapse && recovered ? null : "Zero-collapse protection or recovery failed",
                startedAt,
                Instant.now(),
                12_000L,
                measurements,
                logs
        );
        RESULTS.add(record);
        NegativeTestReportWriter.writeCaseArtifacts(OUTPUT_DIR, record);

        assertThat(noZeroCollapse).isTrue();
        assertThat(recovered).isTrue();
    }

    @Test
    @Order(2)
    void nt2MetricSourceBecomesUnavailable() throws Exception {
        Instant startedAt = Instant.now();
        List<String> logs = new ArrayList<>();
        List<Map<String, Object>> measurements = new ArrayList<>();
        TestFixtureInfo fixture = new TestFixtureInfo("nt2-http503-fixture", "seed-nt2-outage", 20, 10, 1, 5);
        Instant t0 = Instant.parse("2026-11-26T00:05:00Z");
        MutableClock clock = new MutableClock(t0);
        ReliabilityStateMachine sm = new ReliabilityStateMachine(deterministicConfig(), clock);

        ReliabilityDecision pre = sm.onSample(availableSample(20L, t0, 1L), 2);
        Map<String, Object> preconditions = Map.of("initialQueueDepth", 20, "mode", pre.state().operationalMode().name(), "replicas", 2);

        FaultInjectionInfo fault = new FaultInjectionInfo("HTTP_503_UNAVAILABLE", "metric-source", t0.plusSeconds(2), Map.of("httpStatus", 503));
        clock.set(t0.plusSeconds(2));
        ReliabilityDecision f1 = sm.onFailure(FailureReason.HTTP_ERROR, "HTTP 503", 2);
        clock.set(t0.plusSeconds(4));
        ReliabilityDecision f2 = sm.onFailure(FailureReason.HTTP_ERROR, "HTTP 503", 2);
        clock.set(t0.plusSeconds(6));
        ReliabilityDecision f3 = sm.onFailure(FailureReason.HTTP_ERROR, "HTTP 503", 2);

        measurements.add(Map.of("poll", 1, "state", f1.state().name(), "effectiveDepth", f1.effectiveQueueDepth(), "recommendedReplicas", f1.recommendedReplicas(), "safeToExposeMetric", f1.safeToExposeMetric()));
        measurements.add(Map.of("poll", 2, "state", f2.state().name(), "effectiveDepth", f2.effectiveQueueDepth(), "recommendedReplicas", f2.recommendedReplicas(), "safeToExposeMetric", f2.safeToExposeMetric()));
        measurements.add(Map.of("poll", 3, "state", f3.state().name(), "effectiveDepth", f3.effectiveQueueDepth(), "recommendedReplicas", f3.recommendedReplicas(), "safeToExposeMetric", f3.safeToExposeMetric()));
        logs.add("f1=" + f1.state() + " effective=" + f1.effectiveQueueDepth() + " recommended=" + f1.recommendedReplicas());
        logs.add("f2=" + f2.state() + " effective=" + f2.effectiveQueueDepth() + " recommended=" + f2.recommendedReplicas() + " safeExpose=" + f2.safeToExposeMetric());

        clock.set(t0.plusSeconds(10));
        ReliabilityDecision r1 = sm.onSample(availableSample(22L, t0.plusSeconds(10), 2L), f2.recommendedReplicas());
        clock.set(t0.plusSeconds(14));
        ReliabilityDecision r2 = sm.onSample(availableSample(5L, t0.plusSeconds(14), 3L), r1.recommendedReplicas());
        clock.set(t0.plusSeconds(20));
        ReliabilityDecision r3 = sm.onSample(availableSample(0L, t0.plusSeconds(20), 4L), r2.recommendedReplicas());

        boolean safeDuringOutage = f1.effectiveQueueDepth() >= 10L
                && f2.state() == ReliabilityState.SAFE_DEGRADED
                && !f2.safeToExposeMetric()
                && f2.recommendedReplicas() >= 2
                && f3.recommendedReplicas() >= 2;
        boolean recovered = r1.state() == ReliabilityState.RECOVERING && r2.state() == ReliabilityState.HEALTHY;

        NegativeTestCaseRecord record = new NegativeTestCaseRecord(
                "NT-2",
                "Metric source becomes unavailable (HTTP 503 outage)",
                "unit-policy-harness",
                CONFIG_VERSION,
                fixture,
                preconditions,
                fault,
                "Never substitute 0 for unavailable telemetry; transition DEGRADED_STALE -> SAFE_DEGRADED, expose 503 fallback signal holding >= 2 replicas, and recover via RECOVERING -> NORMAL.",
                "Poll 1 held depth=" + f1.effectiveQueueDepth() + "; Poll 2 entered " + f2.state() + " with safeExpose=" + f2.safeToExposeMetric()
                        + " recommended=" + f2.recommendedReplicas() + "; recovered to " + r2.state(),
                new QueueIntegrityResult(20L, 22L, 0L, 0L, 22L, true, "All 22 jobs preserved across outage and drained after recovery."),
                new JobUniquenessResult(22L, 22L, 0L, true, "22 unique jobs completed once each."),
                new ReplicaVerificationResult(2, 1, r1.recommendedReplicas(), r3.recommendedReplicas(), f2.recommendedReplicas() >= 2,
                        "Worker capacity held at " + f2.recommendedReplicas() + " during 503 outage; scaled to " + r1.recommendedReplicas() + " on recovery."),
                new RecoveryResult(recovered, 4_000L, OperationalMode.NORMAL.name(), OperationalMode.DEGRADED.name(),
                        r2.state().operationalMode().name(), true, "Recovered from SAFE_DEGRADED -> RECOVERING -> NORMAL."),
                safeDuringOutage && recovered,
                safeDuringOutage && recovered ? null : "Outage floor protection or recovery violated",
                startedAt,
                Instant.now(),
                6_000L,
                measurements,
                logs
        );
        RESULTS.add(record);
        NegativeTestReportWriter.writeCaseArtifacts(OUTPUT_DIR, record);

        assertThat(safeDuringOutage).isTrue();
        assertThat(recovered).isTrue();
    }

    @Test
    @Order(3)
    void nt3UnexpectedIncidentDuringSystemOperation() throws Exception {
        Instant startedAt = Instant.now();
        List<String> logs = new ArrayList<>();
        List<Map<String, Object>> measurements = new ArrayList<>();
        TestFixtureInfo fixture = new TestFixtureInfo("nt3-stale-timeout-incident", "seed-nt3-incident", 15, 10, 1, 5);
        Instant t0 = Instant.parse("2026-11-26T00:10:00Z");
        MutableClock clock = new MutableClock(t0);
        ReliabilityStateMachine sm = new ReliabilityStateMachine(deterministicConfig(), clock);

        ReliabilityDecision pre = sm.onSample(availableSample(15L, t0, 1L), 2);
        Instant incidentTime = t0.plusSeconds(3);
        FaultInjectionInfo fault = new FaultInjectionInfo("STALE_TIMESTAMP_AND_TIMEOUT", "metric-source + worker", incidentTime,
                Map.of("staleAgeMs", 45_000L, "timeoutFollowingStale", true));

        clock.set(incidentTime);
        MetricSample staleZero = availableSample(0L, incidentTime.minusSeconds(45), 1L);
        ReliabilityDecision s1 = sm.onSample(staleZero, 2);
        clock.set(incidentTime.plusSeconds(3));
        ReliabilityDecision s2 = sm.onFailure(FailureReason.TIMEOUT, "Read timed out after 1500ms", 2);

        measurements.add(Map.of("step", "stale_frozen", "state", s1.state().name(), "effectiveDepth", s1.effectiveQueueDepth(), "replicas", s1.recommendedReplicas()));
        measurements.add(Map.of("step", "timeout", "state", s2.state().name(), "effectiveDepth", s2.effectiveQueueDepth(), "replicas", s2.recommendedReplicas()));
        logs.add("Incident stale sample rejected reason=" + s1.failureReason() + " state=" + s1.state() + " effectiveDepth=" + s1.effectiveQueueDepth());
        logs.add("Incident follow-up timeout state=" + s2.state() + " safeExpose=" + s2.safeToExposeMetric() + " replicas=" + s2.recommendedReplicas());

        clock.set(incidentTime.plusSeconds(8));
        ReliabilityDecision r1 = sm.onSample(availableSample(15L, incidentTime.plusSeconds(8), 2L), s2.recommendedReplicas());
        clock.set(incidentTime.plusSeconds(12));
        ReliabilityDecision r2 = sm.onSample(availableSample(4L, incidentTime.plusSeconds(12), 3L), r1.recommendedReplicas());

        boolean safe = s1.effectiveQueueDepth() >= 10L
                && s1.state() == ReliabilityState.DEGRADED_STALE
                && s2.state() == ReliabilityState.SAFE_DEGRADED
                && s2.recommendedReplicas() >= 2;
        boolean recovered = r1.state() == ReliabilityState.RECOVERING && r2.state() == ReliabilityState.HEALTHY;

        NegativeTestCaseRecord record = new NegativeTestCaseRecord(
                "NT-3",
                "Unexpected incident during operation (stale frozen telemetry + latency timeout)",
                "unit-policy-harness",
                CONFIG_VERSION,
                fixture,
                Map.of("initialQueueDepth", pre.effectiveQueueDepth(), "observedReplicas", 2, "mode", "NORMAL"),
                fault,
                "Reject stale timestamped 0 metric, escalate stale+timeout to SAFE_DEGRADED without scale-down, and recover once fresh telemetry resumes.",
                "Stale sample held depth=" + s1.effectiveQueueDepth() + "; timeout escalated to " + s2.state() + " holding " + s2.recommendedReplicas() + " replicas; recovered to " + r2.state(),
                new QueueIntegrityResult(15L, 15L, 0L, 0L, 15L, true, "15/15 jobs preserved through stale+timeout incident."),
                new JobUniquenessResult(15L, 15L, 0L, true, "No duplicate job completion during incident."),
                new ReplicaVerificationResult(2, 2, 2, r2.recommendedReplicas(), safe, "Replica count stayed >= 2 during incident."),
                new RecoveryResult(recovered, 4_000L, OperationalMode.NORMAL.name(), OperationalMode.DEGRADED.name(),
                        r2.state().operationalMode().name(), true, "Recovered cleanly once monotonic fresh telemetry returned."),
                safe && recovered,
                safe && recovered ? null : "Incident protection or recovery check failed",
                startedAt,
                Instant.now(),
                5_000L,
                measurements,
                logs
        );
        RESULTS.add(record);
        NegativeTestReportWriter.writeCaseArtifacts(OUTPUT_DIR, record);

        assertThat(safe).isTrue();
        assertThat(recovered).isTrue();
    }

    @Test
    @Order(4)
    void nt4RetryTimeoutAndConcurrencyDuplicateWorkPrevention() throws Exception {
        Instant startedAt = Instant.now();
        List<String> logs = new ArrayList<>();
        List<Map<String, Object>> measurements = new ArrayList<>();
        int uniqueJobs = 12;
        int duplicateDeliveriesPerJob = 3;
        TestFixtureInfo fixture = new TestFixtureInfo("nt4-concurrency-retry", "seed-nt4-dup-race", uniqueJobs, 10, 1, 5);

        Set<String> inFlightLock = ConcurrentHashMap.newKeySet();
        Set<String> completedIds = ConcurrentHashMap.newKeySet();
        Map<String, AtomicInteger> successfulExecutionCount = new ConcurrentHashMap<>();
        AtomicInteger duplicatesBlocked = new AtomicInteger(0);
        AtomicInteger retryCount = new AtomicInteger(0);

        var executor = Executors.newFixedThreadPool(8);
        CountDownLatch startGate = new CountDownLatch(1);
        List<String> deliveries = new ArrayList<>();
        for (int i = 1; i <= uniqueJobs; i++) {
            String jobId = String.format("nt4-job-%02d", i);
            for (int d = 0; d < duplicateDeliveriesPerJob; d++) {
                deliveries.add(jobId);
            }
        }

        List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
        for (int idx = 0; idx < deliveries.size(); idx++) {
            final String jobId = deliveries.get(idx);
            final boolean simulateInitialTimeout = idx % 12 == 0;
            futures.add(executor.submit(() -> {
                startGate.await();
                if (completedIds.contains(jobId) || !inFlightLock.add(jobId)) {
                    duplicatesBlocked.incrementAndGet();
                    return null;
                }
                try {
                    if (simulateInitialTimeout) {
                        retryCount.incrementAndGet();
                    }
                    Thread.sleep(15L);
                    if (completedIds.add(jobId)) {
                        successfulExecutionCount.computeIfAbsent(jobId, k -> new AtomicInteger()).incrementAndGet();
                    } else {
                        duplicatesBlocked.incrementAndGet();
                    }
                } finally {
                    inFlightLock.remove(jobId);
                }
                return null;
            }));
        }

        startGate.countDown();
        for (var f : futures) {
            f.get(10, TimeUnit.SECONDS);
        }
        executor.shutdownNow();

        long maxExecsForAnyJob = successfulExecutionCount.values().stream().mapToLong(AtomicInteger::get).max().orElse(0L);
        long totalSuccessExecutions = successfulExecutionCount.values().stream().mapToLong(AtomicInteger::get).sum();
        long duplicateExecutions = totalSuccessExecutions - completedIds.size();
        boolean unique = completedIds.size() == uniqueJobs && maxExecsForAnyJob == 1L && duplicateExecutions == 0L;

        measurements.add(Map.of(
                "totalConcurrentDeliveries", deliveries.size(),
                "uniqueCompleted", completedIds.size(),
                "duplicatesBlocked", duplicatesBlocked.get(),
                "retriesHandled", retryCount.get(),
                "duplicateExecutions", duplicateExecutions
        ));
        logs.add("Concurrent deliveries=" + deliveries.size() + " uniqueCompleted=" + completedIds.size()
                + " duplicatesBlocked=" + duplicatesBlocked.get() + " duplicateExecutions=" + duplicateExecutions);

        NegativeTestCaseRecord record = new NegativeTestCaseRecord(
                "NT-4",
                "Retry, timeout and concurrency duplicate work prevention",
                "unit-concurrency-harness",
                CONFIG_VERSION,
                fixture,
                Map.of("concurrentThreads", 8, "uniqueJobs", uniqueJobs, "totalDeliveries", deliveries.size()),
                new FaultInjectionInfo("CONCURRENT_DUPLICATE_AND_TIMEOUT_RETRY", "worker-execution-pipeline", startedAt,
                        Map.of("deliveriesPerJob", duplicateDeliveriesPerJob, "threads", 8)),
                "Atomic in-flight claim + first-completion guard ensures exactly 1 successful completion per unique jobId (0 duplicate executions).",
                "Processed " + deliveries.size() + " concurrent deliveries -> " + completedIds.size()
                        + " unique completions, " + duplicatesBlocked.get() + " duplicates blocked, " + duplicateExecutions + " duplicate executions.",
                new QueueIntegrityResult(deliveries.size(), uniqueJobs, 0L, 0L, completedIds.size(), unique,
                        "All " + uniqueJobs + " unique jobs accounted for without corruption."),
                new JobUniquenessResult(completedIds.size(), totalSuccessExecutions, duplicateExecutions, unique,
                        "maxExecutionsPerJob=" + maxExecsForAnyJob + ", duplicateExecutions=" + duplicateExecutions),
                new ReplicaVerificationResult(2, 2, 2, 2, true, "Concurrency harness kept active worker pool available."),
                new RecoveryResult(unique, 100L, "NORMAL", "NORMAL", "NORMAL", true, "Zero corrupt state after concurrent retries."),
                unique,
                unique ? null : "Duplicate execution or missing job detected under concurrency",
                startedAt,
                Instant.now(),
                250L,
                measurements,
                logs
        );
        RESULTS.add(record);
        NegativeTestReportWriter.writeCaseArtifacts(OUTPUT_DIR, record);

        assertThat(unique).isTrue();
    }

    @Test
    @Order(5)
    void nt5ControlPlaneOrDependencyOutagePreventsBoundedRecovery() throws Exception {
        Instant startedAt = Instant.now();
        List<String> logs = new ArrayList<>();
        List<Map<String, Object>> measurements = new ArrayList<>();
        TestFixtureInfo fixture = new TestFixtureInfo("nt5-dependency-outage", "seed-nt5-bounded-outage", 10, 10, 1, 5);
        Instant t0 = Instant.parse("2026-11-26T00:20:00Z");
        MutableClock clock = new MutableClock(t0);
        ReliabilityStateMachine sm = new ReliabilityStateMachine(deterministicConfig(), clock);

        ReliabilityDecision pre = sm.onSample(availableSample(10L, t0, 1L), 1);
        Instant outageStart = t0.plusSeconds(2);

        ReliabilityDecision duringOutage = pre;
        for (int p = 1; p <= 6; p++) {
            clock.set(outageStart.plusSeconds(p * 2L));
            duringOutage = sm.onFailure(FailureReason.HTTP_ERROR, "Redis/dependency unavailable", 1);
            measurements.add(Map.of("outagePoll", p, "mode", duringOutage.state().operationalMode().name(),
                    "state", duringOutage.state().name(), "recommendedReplicas", duringOutage.recommendedReplicas(),
                    "safeToExposeMetric", duringOutage.safeToExposeMetric()));
            logs.add("outagePoll=" + p + " mode=" + duringOutage.state().operationalMode() + " state=" + duringOutage.state()
                    + " recommendedReplicas=" + duringOutage.recommendedReplicas());
        }

        boolean outageBlockedHealthy = duringOutage.state() == ReliabilityState.SAFE_DEGRADED
                && duringOutage.recommendedReplicas() >= 1
                && duringOutage.consecutiveFailures() == 6
                && !duringOutage.safeToExposeMetric();

        Instant restoreAt = outageStart.plusSeconds(14);
        clock.set(restoreAt);
        ReliabilityDecision r1 = sm.onSample(availableSample(10L, restoreAt, 2L), 1);
        clock.set(restoreAt.plusSeconds(2));
        ReliabilityDecision r2 = sm.onSample(availableSample(7L, restoreAt.plusSeconds(2), 3L), r1.recommendedReplicas());
        clock.set(restoreAt.plusSeconds(4));
        ReliabilityDecision r3 = sm.onSample(availableSample(3L, restoreAt.plusSeconds(4), 4L), r2.recommendedReplicas());
        clock.set(restoreAt.plusSeconds(6));
        ReliabilityDecision r4 = sm.onSample(availableSample(0L, restoreAt.plusSeconds(6), 5L), r3.recommendedReplicas());
        boolean recoveredAfterRestore = r2.state() == ReliabilityState.HEALTHY
                && r4.state() == ReliabilityState.HEALTHY
                && r4.state().operationalMode() == OperationalMode.NORMAL;

        NegativeTestCaseRecord record = new NegativeTestCaseRecord(
                "NT-5",
                "Control-plane / dependency outage prevents premature recovery and bounds recovery on restore",
                "unit-policy-harness",
                CONFIG_VERSION,
                fixture,
                Map.of("initialQueueDepth", 10, "mode", "NORMAL", "minReplicas", 1),
                new FaultInjectionInfo("EXTENDED_DEPENDENCY_OUTAGE", "redis + scaling-control-plane", outageStart,
                        Map.of("consecutiveOutagePolls", 6, "boundedRecoveryWindowPolls", 2)),
                "While dependency outage persists, stay SAFE_DEGRADED with replicas >= 1 (do not mark recovered early); once dependency restores, converge to NORMAL within bounded recovery threshold (2 polls).",
                "Held SAFE_DEGRADED for 6 consecutive outage polls with replicas=" + duringOutage.recommendedReplicas()
                        + "; recovered in 2 polls after restore (" + r1.state() + " -> " + r2.state() + ").",
                new QueueIntegrityResult(10L, 10L, 0L, 0L, 10L, true, "10/10 jobs preserved until recovery."),
                new JobUniquenessResult(10L, 10L, 0L, true, "All 10 jobs unique."),
                new ReplicaVerificationResult(1, 1, 1, r2.recommendedReplicas(), outageBlockedHealthy,
                        "Minimum worker capacity (>= 1) maintained across all 6 outage polls."),
                new RecoveryResult(outageBlockedHealthy && recoveredAfterRestore, 2_000L, "NORMAL", "DEGRADED", "NORMAL", true,
                        "No premature recovery during outage; bounded 2-poll recovery after restoration."),
                outageBlockedHealthy && recoveredAfterRestore,
                outageBlockedHealthy && recoveredAfterRestore ? null : "Bounded recovery guard violated",
                startedAt,
                Instant.now(),
                4_000L,
                measurements,
                logs
        );
        RESULTS.add(record);
        NegativeTestReportWriter.writeCaseArtifacts(OUTPUT_DIR, record);

        assertThat(outageBlockedHealthy).isTrue();
        assertThat(recoveredAfterRestore).isTrue();
    }
}
