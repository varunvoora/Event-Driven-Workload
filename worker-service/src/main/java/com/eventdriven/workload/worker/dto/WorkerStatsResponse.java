package com.eventdriven.workload.worker.dto;

import java.time.Instant;

public record WorkerStatsResponse(
        String workerId,
        String queueKey,
        boolean running,
        boolean redisConnected,
        long completedJobs,
        long pendingJobs,
        long failedJobs,
        long retriedJobs,
        long duplicatesSkipped,
        int inFlightJobs,
        String lastJobId,
        long processingDelayMs,
        long jobTimeoutMs,
        int maxRetries,
        Instant timestamp
) {
}
