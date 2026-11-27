package com.eventdriven.workload.producer.dto;

import java.time.Instant;
import java.util.List;

public record BatchJobSubmissionResponse(
        int jobsCreated,
        List<String> jobIds,
        String queueKey,
        long queueDepth,
        Instant submittedAt
) {
}
