package com.eventdriven.workload.worker.dto;

import java.time.Instant;

public record HealthResponse(
        String status,
        String service,
        String workerId,
        String redisStatus,
        boolean consumerRunning,
        long completedJobs,
        long pendingJobs,
        long failedJobs,
        Instant timestamp
) {
}
