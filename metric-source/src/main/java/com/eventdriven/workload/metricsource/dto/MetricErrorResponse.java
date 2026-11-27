package com.eventdriven.workload.metricsource.dto;

import java.time.Instant;

public record MetricErrorResponse(
        int status,
        String error,
        String message,
        String path,
        Instant failureStartedAt,
        Instant timestamp
) {
}
