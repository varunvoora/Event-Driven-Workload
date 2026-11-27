package com.eventdriven.workload.core.model;

import java.time.Instant;

/**
 * Immutable audit record emitted when the reliability state changes or a protective action occurs.
 */
public record AuditEvent(
        Instant timestamp,
        ReliabilityState fromState,
        ReliabilityState toState,
        FailureReason failureReason,
        Long rawQueueDepth,
        long effectiveQueueDepth,
        int recommendedReplicas,
        String message
) {
}
