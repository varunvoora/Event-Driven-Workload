package com.eventdriven.workload.metricsource;

import com.eventdriven.workload.metricsource.config.MetricSourceProperties;
import com.eventdriven.workload.metricsource.service.MetricSourceState;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class MetricSourceStateTest {

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant initial) {
            this.instant = initial;
        }

        void advance(Duration duration) {
            this.instant = this.instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    @Test
    void recordsDeterministicFailureStartRecoveryTimeAndDuration() {
        Instant t0 = Instant.parse("2026-11-25T18:00:00Z");
        MutableClock clock = new MutableClock(t0);
        MetricSourceState state = new MetricSourceState(new MetricSourceProperties(), clock);

        assertThat(state.isFailureMode()).isFalse();
        assertThat(state.getFailureStartedAt()).isNull();
        assertThat(state.getLastRecoveredAt()).isNull();

        clock.advance(Duration.ofSeconds(10));
        MetricSourceState.FaultInjectionSnapshot enabled = state.enableFailure();
        assertThat(enabled.failureMode()).isTrue();
        assertThat(enabled.failureStartedAt()).isEqualTo(t0.plusSeconds(10));
        assertThat(enabled.failureActivationCount()).isEqualTo(1L);

        // Idempotent re-enable preserves original failureStartedAt
        clock.advance(Duration.ofSeconds(5));
        MetricSourceState.FaultInjectionSnapshot stillFailing = state.enableFailure();
        assertThat(stillFailing.failureStartedAt()).isEqualTo(t0.plusSeconds(10));
        assertThat(stillFailing.failureActivationCount()).isEqualTo(1L);

        // Recovery records recovery timestamp and outage duration (20s)
        clock.advance(Duration.ofSeconds(15));
        MetricSourceState.FaultInjectionSnapshot recovered = state.disableFailure();
        assertThat(recovered.failureMode()).isFalse();
        assertThat(recovered.failureStartedAt()).isEqualTo(t0.plusSeconds(10));
        assertThat(recovered.lastRecoveredAt()).isEqualTo(t0.plusSeconds(30));
        assertThat(recovered.lastOutageDurationMs()).isEqualTo(20_000L);
    }
}
