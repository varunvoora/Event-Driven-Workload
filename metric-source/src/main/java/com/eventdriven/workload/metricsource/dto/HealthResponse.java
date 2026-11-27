package com.eventdriven.workload.metricsource.dto;

import java.time.Instant;

public record HealthResponse(
        String status,
        String service,
        String redisStatus,
        boolean failureMode,
        String queueKey,
        Instant timestamp
) {
}
