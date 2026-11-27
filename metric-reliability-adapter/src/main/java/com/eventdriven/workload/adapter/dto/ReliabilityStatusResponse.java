package com.eventdriven.workload.adapter.dto;

import com.eventdriven.workload.core.model.FailureReason;
import com.eventdriven.workload.core.model.OperationalMode;
import com.eventdriven.workload.core.model.ReliabilityState;

import java.time.Instant;

public record ReliabilityStatusResponse(
        OperationalMode mode,
        ReliabilityState state,
        boolean metricSourceHealthy,
        FailureReason failureReason,
        Long rawQueueDepth,
        long effectiveQueueDepth,
        long lastHealthyQueueDepth,
        int observedReplicas,
        int desiredReplicas,
        boolean reconciled,
        String reconciliationAction,
        int consecutiveFailures,
        int consecutiveSuccesses,
        int transitionCount,
        Instant lastHealthyAt,
        Instant evaluatedAt,
        String message
) {
}
