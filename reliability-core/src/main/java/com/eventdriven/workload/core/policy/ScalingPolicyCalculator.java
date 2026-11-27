package com.eventdriven.workload.core.policy;

import com.eventdriven.workload.core.model.ReliabilityState;

/**
 * Deterministic replica calculator aligned with KEDA queue-depth scaling and minimum floor protection.
 */
public final class ScalingPolicyCalculator {

    private final ScalingPolicyConfig config;

    public ScalingPolicyCalculator(ScalingPolicyConfig config) {
        this.config = config;
    }

    /**
     * Computes desired worker replicas for a given queue depth bounded by [minReplicas, maxReplicas].
     * Mirrors KEDA HPA math: ceil(queueDepth / targetQueuePerReplica), clamped to [minReplicas, maxReplicas].
     */
    public int calculateDesiredReplicas(long queueDepth) {
        if (queueDepth <= 0) {
            return config.minReplicas();
        }
        long scaled = (queueDepth + config.targetQueuePerReplica() - 1) / config.targetQueuePerReplica();
        int bounded = (int) Math.min(config.maxReplicas(), scaled);
        return Math.max(config.minReplicas(), bounded);
    }

    /**
     * Computes protected worker replicas for the current reliability state.
     * In degraded states, never scales below minReplicas and never shrinks below currentReplicas.
     */
    public int calculateProtectedReplicas(ReliabilityState state, long effectiveQueueDepth, int currentReplicas) {
        int desired = calculateDesiredReplicas(effectiveQueueDepth);
        if (state == ReliabilityState.DEGRADED_STALE || state == ReliabilityState.SAFE_DEGRADED) {
            return Math.min(config.maxReplicas(), Math.max(config.minReplicas(), Math.max(currentReplicas, desired)));
        }
        return desired;
    }
}
