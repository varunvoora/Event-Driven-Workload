package com.eventdriven.workload.core.model;

/**
 * Categorizes why a metric sample was rejected or marked unreliable.
 */
public enum FailureReason {
    NONE,
    HTTP_ERROR,
    TIMEOUT,
    CONNECTION_ERROR,
    INVALID_PAYLOAD,
    STALE_METRIC,
    FALSE_ZERO_ANOMALY
}
