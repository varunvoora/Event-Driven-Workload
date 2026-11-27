package com.eventdriven.workload.adapter.service;

import com.eventdriven.workload.adapter.config.AdapterProperties;
import com.eventdriven.workload.core.model.OperationalMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Thread-safe idempotent reconciler enforcing minimum worker floor during DEGRADED mode.
 */
@Component
public class ManagedScalingTargetGateway implements ScalingTargetGateway {

    private static final Logger log = LoggerFactory.getLogger(ManagedScalingTargetGateway.class);

    private final AdapterProperties properties;
    private final AtomicInteger observedReplicas;

    public ManagedScalingTargetGateway(AdapterProperties properties) {
        this.properties = properties;
        this.observedReplicas = new AtomicInteger(properties.getMinReplicas());
    }

    @Override
    public int getObservedReplicas() {
        return observedReplicas.get();
    }

    @Override
    public void setObservedReplicas(int replicas) {
        observedReplicas.set(Math.max(0, replicas));
    }

    @Override
    public synchronized ReconciliationResult reconcile(int desiredReplicas, OperationalMode mode) {
        int current = observedReplicas.get();
        int clampedDesired = Math.max(properties.getMinReplicas(), Math.min(properties.getMaxReplicas(), desiredReplicas));

        if (mode == OperationalMode.DEGRADED && clampedDesired < current) {
            int protectedFloor = Math.max(properties.getMinReplicas(), current);
            log.warn("event=scale_down_blocked mode=DEGRADED observed={} desired={} held={}",
                    current, clampedDesired, protectedFloor);
            return new ReconciliationResult(
                    current,
                    current,
                    protectedFloor,
                    true,
                    ReconciliationAction.HOLD_PROTECTED_FLOOR
            );
        }

        if (current == clampedDesired) {
            return new ReconciliationResult(
                    current,
                    current,
                    clampedDesired,
                    true,
                    ReconciliationAction.NO_OP
            );
        }

        ReconciliationAction action = clampedDesired > current
                ? ReconciliationAction.SCALE_UP
                : ReconciliationAction.SCALE_DOWN;

        observedReplicas.set(clampedDesired);
        log.info("event=reconciled action={} previousObserved={} newObserved={} desired={} mode={}",
                action, current, clampedDesired, clampedDesired, mode);
        return new ReconciliationResult(
                current,
                clampedDesired,
                clampedDesired,
                true,
                action
        );
    }
}
