package com.eventdriven.workload.core.model;

/**
 * High-level operational modes exposed by the Reliability Controller.
 */
public enum OperationalMode {
    /** Metric telemetry is healthy and normal event-driven scaling applies. */
    NORMAL,
    /** Metric source is unavailable, stale, or anomalous; minimum capacity is protected. */
    DEGRADED,
    /** Metric source has recovered and accumulated backlog is being reconciled. */
    RECOVERING
}
