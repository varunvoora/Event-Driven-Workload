package com.eventdriven.workload.adapter;

import com.eventdriven.workload.adapter.config.AdapterProperties;
import com.eventdriven.workload.adapter.service.ManagedScalingTargetGateway;
import com.eventdriven.workload.adapter.service.ScalingTargetGateway;
import com.eventdriven.workload.core.model.OperationalMode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ManagedScalingTargetGatewayTest {

    @Test
    void reconcilesObservedAndDesiredIdempotentlyAndProtectsFloorInDegradedMode() {
        AdapterProperties properties = new AdapterProperties();
        properties.setMinReplicas(1);
        properties.setMaxReplicas(5);
        ManagedScalingTargetGateway gateway = new ManagedScalingTargetGateway(properties);

        // Scale up 1 -> 4
        ScalingTargetGateway.ReconciliationResult up = gateway.reconcile(4, OperationalMode.NORMAL);
        assertThat(up.action()).isEqualTo(ScalingTargetGateway.ReconciliationAction.SCALE_UP);
        assertThat(up.currentObservedReplicas()).isEqualTo(4);

        // Retry with same desired=4 -> NO_OP (does not duplicate scale work)
        ScalingTargetGateway.ReconciliationResult noop = gateway.reconcile(4, OperationalMode.NORMAL);
        assertThat(noop.action()).isEqualTo(ScalingTargetGateway.ReconciliationAction.NO_OP);
        assertThat(noop.currentObservedReplicas()).isEqualTo(4);

        // Degraded mode blocks scale-down from 4 -> 1
        ScalingTargetGateway.ReconciliationResult held = gateway.reconcile(1, OperationalMode.DEGRADED);
        assertThat(held.action()).isEqualTo(ScalingTargetGateway.ReconciliationAction.HOLD_PROTECTED_FLOOR);
        assertThat(held.currentObservedReplicas()).isEqualTo(4);

        // Normal mode allows safe scale-down 4 -> 1
        ScalingTargetGateway.ReconciliationResult down = gateway.reconcile(1, OperationalMode.NORMAL);
        assertThat(down.action()).isEqualTo(ScalingTargetGateway.ReconciliationAction.SCALE_DOWN);
        assertThat(down.currentObservedReplicas()).isEqualTo(1);
    }
}
