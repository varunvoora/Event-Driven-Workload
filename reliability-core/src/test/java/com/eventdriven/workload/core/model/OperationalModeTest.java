package com.eventdriven.workload.core.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OperationalModeTest {

    @Test
    void mapsDetailedReliabilityStatesToNormalDegradedAndRecovering() {
        assertThat(ReliabilityState.HEALTHY.operationalMode()).isEqualTo(OperationalMode.NORMAL);
        assertThat(ReliabilityState.DEGRADED_STALE.operationalMode()).isEqualTo(OperationalMode.DEGRADED);
        assertThat(ReliabilityState.SAFE_DEGRADED.operationalMode()).isEqualTo(OperationalMode.DEGRADED);
        assertThat(ReliabilityState.RECOVERING.operationalMode()).isEqualTo(OperationalMode.RECOVERING);
    }
}
