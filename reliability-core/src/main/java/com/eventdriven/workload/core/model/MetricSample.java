package com.eventdriven.workload.core.model;

import java.time.Instant;

/**
 * Raw metric sample produced by the Metric Source service.
 */
public record MetricSample(
        long queueDepth,
        Instant timestamp,
        String status,
        long sequenceNumber,
        boolean simulatedStale,
        boolean simulatedFalseZero
) {
}
