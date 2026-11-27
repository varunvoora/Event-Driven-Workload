package com.eventdriven.workload.adapter.service;

import com.eventdriven.workload.core.model.OperationalMode;

/**
 * Reconciles observed worker replicas against the Reliability Controller's desired replica target.
 */
public interface ScalingTargetGateway {

    int getObservedReplicas();

    void setObservedReplicas(int replicas);

    ReconciliationResult reconcile(int desiredReplicas, OperationalMode mode);

    enum ReconciliationAction {
        NO_OP,
        SCALE_UP,
        SCALE_DOWN,
        HOLD_PROTECTED_FLOOR
    }

    record ReconciliationResult(
            int previousObservedReplicas,
            int currentObservedReplicas,
            int desiredReplicas,
            boolean reconciled,
            ReconciliationAction action
    ) {
    }
}
