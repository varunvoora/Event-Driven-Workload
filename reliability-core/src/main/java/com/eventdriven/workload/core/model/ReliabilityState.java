package com.eventdriven.workload.core.model;

/**
 * Operational states of the metric reliability evaluator.
 */
public enum ReliabilityState {
    /** Metric source is responding normally with fresh, consistent queue depth values. */
    HEALTHY(OperationalMode.NORMAL),
    /** Transient failure, stale reading, or anomaly detected below the failure threshold. */
    DEGRADED_STALE(OperationalMode.DEGRADED),
    /** Sustained outage or anomaly confirmed; scale-to-zero is blocked and worker floor is protected. */
    SAFE_DEGRADED(OperationalMode.DEGRADED),
    /** Metric source has resumed healthy responses and backlog reconciliation is underway. */
    RECOVERING(OperationalMode.RECOVERING);

    private final OperationalMode operationalMode;

    ReliabilityState(OperationalMode operationalMode) {
        this.operationalMode = operationalMode;
    }

    public OperationalMode operationalMode() {
        return operationalMode;
    }
}
