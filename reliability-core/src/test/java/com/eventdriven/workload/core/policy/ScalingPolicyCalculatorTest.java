package com.eventdriven.workload.core.policy;

import com.eventdriven.workload.core.model.ReliabilityState;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ScalingPolicyCalculatorTest {

    private final ScalingPolicyCalculator calculator =
            new ScalingPolicyCalculator(ScalingPolicyConfig.defaults());

    @Test
    void normalAndBurstQueueDepthsScaleWithinBounds() {
        assertThat(calculator.calculateDesiredReplicas(0)).isEqualTo(1);
        assertThat(calculator.calculateDesiredReplicas(5)).isEqualTo(1);
        assertThat(calculator.calculateDesiredReplicas(15)).isEqualTo(2);
        assertThat(calculator.calculateDesiredReplicas(25)).isEqualTo(3);
        assertThat(calculator.calculateDesiredReplicas(40)).isEqualTo(4);
        assertThat(calculator.calculateDesiredReplicas(50)).isEqualTo(5);
        assertThat(calculator.calculateDesiredReplicas(120)).isEqualTo(5);
    }

    @Test
    void degradedStatesNeverScaleDownBelowCurrentOrMinimumFloor() {
        assertThat(calculator.calculateProtectedReplicas(ReliabilityState.SAFE_DEGRADED, 10, 0)).isEqualTo(1);
        assertThat(calculator.calculateProtectedReplicas(ReliabilityState.SAFE_DEGRADED, 10, 3)).isEqualTo(3);
        assertThat(calculator.calculateProtectedReplicas(ReliabilityState.DEGRADED_STALE, 20, 4)).isEqualTo(4);
    }
}
