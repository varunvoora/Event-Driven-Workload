package com.eventdriven.workload.core.model;

import java.time.Instant;
import java.util.Map;

/**
 * Canonical job message serialized to and consumed from Redis.
 */
public record WorkloadJob(
        String jobId,
        Instant createdAt,
        Map<String, Object> payload,
        int attempt
) {
    public WorkloadJob {
        if (attempt < 1) {
            attempt = 1;
        }
        payload = payload == null ? Map.of() : Map.copyOf(payload);
    }
}
