package com.eventdriven.workload.core.model;

import java.time.Instant;

/**
 * Output of a single reliability evaluation cycle.
 */
public record ReliabilityDecision(
        ReliabilityState state,
        FailureReason failureReason,
        Long rawQueueDepth,
        long effectiveQueueDepth,
        long lastHealthyQueueDepth,
        int recommendedReplicas,
        int consecutiveFailures,
        int consecutiveSuccesses,
        boolean safeToExposeMetric,
        boolean transitioned,
        String message,
        Instant evaluatedAt
) {
}
