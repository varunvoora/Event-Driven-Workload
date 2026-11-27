package com.eventdriven.workload.producer.dto;

import java.time.Instant;

public record JobSubmissionResponse(
        String jobId,
        String queueKey,
        long queueDepth,
        Instant submittedAt
) {
}
