package com.eventdriven.workload.adapter.dto;

import com.eventdriven.workload.core.model.FailureReason;
import com.eventdriven.workload.core.model.OperationalMode;
import com.eventdriven.workload.core.model.ReliabilityState;

import java.time.Instant;

public record StateTransitionRecord(
        Instant timestamp,
        OperationalMode fromMode,
        OperationalMode toMode,
        ReliabilityState fromState,
        ReliabilityState toState,
        FailureReason failureReason,
        Long rawQueueDepth,
        long effectiveQueueDepth,
        int recommendedReplicas,
        String message
) {
}
