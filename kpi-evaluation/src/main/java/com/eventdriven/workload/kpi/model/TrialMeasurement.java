package com.eventdriven.workload.kpi.model;

import java.time.Instant;

/**
 * Explicit trial-level observation record. Missing measurements remain {@code null} and are never coerced to 0.
 */
public record TrialMeasurement(
        String trialId,
        ExperimentPhase phase,
        String condition,
        int trialIndex,
        TrialStatus status,
        Instant startedAt,
        Instant finishedAt,
        Double requestLatencyMs,
        Double scalingResponsivenessMs,
        Long httpRequestsTotal,
        Long httpRequestsFailed,
        Boolean recovered,
        Boolean safetyViolated,
        Double workerCpuPct,
        Double workerMemMb,
        Integer workerReplicasObserved,
        Long redisQueueDepthPeak,
        Long unseenAccumulatedWork,
        String evidenceSource,
        String notes,
        boolean syntheticFixture
) {
}
