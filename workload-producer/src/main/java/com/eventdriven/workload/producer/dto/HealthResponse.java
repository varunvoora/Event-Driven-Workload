package com.eventdriven.workload.producer.dto;

import java.time.Instant;

public record HealthResponse(
        String status,
        String service,
        String redisStatus,
        String queueKey,
        Instant timestamp
) {
}
