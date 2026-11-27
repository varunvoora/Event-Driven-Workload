package com.eventdriven.workload.core.policy;

/**
 * Configuration parameters governing scaling bounds and metric reliability thresholds.
 */
public record ScalingPolicyConfig(
        int minReplicas,
        int maxReplicas,
        int targetQueuePerReplica,
        int failureThreshold,
        long staleAgeThresholdMillis,
        long falseZeroDropThreshold,
        int falseZeroConfirmationPolls,
        int recoverySuccessThreshold,
        long safeFloorQueueDepth,
        int maxAuditEntries
) {
    public ScalingPolicyConfig {
        if (minReplicas < 1) {
            throw new IllegalArgumentException("minReplicas must be >= 1 to prevent unsafe scale-to-zero");
        }
        if (maxReplicas < minReplicas) {
            throw new IllegalArgumentException("maxReplicas must be >= minReplicas");
        }
        if (targetQueuePerReplica < 1) {
            throw new IllegalArgumentException("targetQueuePerReplica must be >= 1");
        }
        if (failureThreshold < 1) {
            throw new IllegalArgumentException("failureThreshold must be >= 1");
        }
        if (staleAgeThresholdMillis < 1) {
            throw new IllegalArgumentException("staleAgeThresholdMillis must be >= 1");
        }
        if (falseZeroDropThreshold < 1) {
            throw new IllegalArgumentException("falseZeroDropThreshold must be >= 1");
        }
        if (falseZeroConfirmationPolls < 1) {
            throw new IllegalArgumentException("falseZeroConfirmationPolls must be >= 1");
        }
        if (recoverySuccessThreshold < 1) {
            throw new IllegalArgumentException("recoverySuccessThreshold must be >= 1");
        }
        if (safeFloorQueueDepth < 1) {
            throw new IllegalArgumentException("safeFloorQueueDepth must be >= 1");
        }
        if (maxAuditEntries < 1) {
            throw new IllegalArgumentException("maxAuditEntries must be >= 1");
        }
    }

    public static ScalingPolicyConfig defaults() {
        return new ScalingPolicyConfig(
                1,
                5,
                10,
                2,
                10_000L,
                5L,
                15,
                2,
                10L,
                100
        );
    }
}
