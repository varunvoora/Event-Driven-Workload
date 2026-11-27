package com.eventdriven.workload.producer.dto;

import java.time.Instant;

public record QueueStatsResponse(
        String service,
        String queueKey,
        long totalJobsSubmitted,
        long currentQueueDepth,
        String redisStatus,
        Instant timestamp
) {
}
