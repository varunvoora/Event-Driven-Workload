package com.eventdriven.workload.kpi.model;

import java.time.Instant;
import java.util.Map;

/**
 * Immutable configuration, workload profile, and resource envelope manifest shared across O2 and O3.
 */
public record ExperimentManifest(
        ExperimentPhase phase,
        String datasetId,
        String configurationVersion,
        String clusterContext,
        String namespace,
        String authoritativeManifestDir,
        WorkloadProfile workloadProfile,
        ResourceEnvelope resourceEnvelope,
        StatisticalRequirements statisticalRequirements,
        Instant capturedAt,
        boolean syntheticFixture,
        String notes
) {
    public record WorkloadProfile(
            String normalSweepDepths,
            int faultBacklogJobs,
            int highBacklogJobs,
            int declaredLoadBatchSize,
            int jobProcessingSleepMs,
            int warmupTrialsPerLatencyCondition
    ) {
    }

    public record ResourceEnvelope(
            int minReplicas,
            int maxReplicas,
            int targetQueuePerReplica,
            int adapterFailureThreshold,
            int kedaFallbackFailureThreshold,
            int kedaFallbackReplicas,
            String workerCpuRequest,
            String workerCpuLimit,
            String workerMemoryRequest,
            String workerMemoryLimit
    ) {
    }

    public record StatisticalRequirements(
            int minStochasticTrialsPerCondition,
            int minMeasuredLatencyTrialsPerCondition,
            boolean excludeWarmupMeasurements,
            boolean neverSubstituteMissingWithZero
    ) {
    }

    public Map<String, Object> toSummaryMap() {
        return Map.of(
                "phase", phase.slug(),
                "datasetId", datasetId,
                "configurationVersion", configurationVersion,
                "syntheticFixture", syntheticFixture,
                "capturedAt", capturedAt.toString()
        );
    }
}
