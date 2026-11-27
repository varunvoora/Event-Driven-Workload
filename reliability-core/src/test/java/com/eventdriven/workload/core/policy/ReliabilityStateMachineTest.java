package com.eventdriven.workload.core.policy;

import com.eventdriven.workload.core.model.AuditEvent;
import com.eventdriven.workload.core.model.FailureReason;
import com.eventdriven.workload.core.model.MetricSample;
import com.eventdriven.workload.core.model.ReliabilityDecision;
import com.eventdriven.workload.core.model.ReliabilityState;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ReliabilityStateMachineTest {

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        void advance(Duration duration) {
            this.current = this.current.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }

    @Test
    void normalLoadBurstFailureProtectionAndRecoveryReconciliation() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-25T18:00:00Z"));
        ReliabilityStateMachine sm = new ReliabilityStateMachine(ScalingPolicyConfig.defaults(), clock);

        // 1. Normal load & queue burst scale-up
        ReliabilityDecision d1 = sm.onSample(new MetricSample(35L, clock.instant(), "available", 1L, false, false), 1);
        assertThat(d1.state()).isEqualTo(ReliabilityState.HEALTHY);
        assertThat(d1.effectiveQueueDepth()).isEqualTo(35L);
        assertThat(d1.recommendedReplicas()).isEqualTo(4);

        // 2. First HTTP 503 failure -> DEGRADED_STALE, preserves last healthy depth
        clock.advance(Duration.ofSeconds(2));
        ReliabilityDecision d2 = sm.onFailure(FailureReason.HTTP_ERROR, "HTTP 503", 4);
        assertThat(d2.state()).isEqualTo(ReliabilityState.DEGRADED_STALE);
        assertThat(d2.effectiveQueueDepth()).isEqualTo(35L);
        assertThat(d2.recommendedReplicas()).isEqualTo(4);

        // 3. Second failure -> SAFE_DEGRADED, protects worker floor >= 1 and holds replicas >= 4
        clock.advance(Duration.ofSeconds(2));
        ReliabilityDecision d3 = sm.onFailure(FailureReason.HTTP_ERROR, "HTTP 503", 4);
        assertThat(d3.state()).isEqualTo(ReliabilityState.SAFE_DEGRADED);
        assertThat(d3.effectiveQueueDepth()).isEqualTo(35L);
        assertThat(d3.recommendedReplicas()).isEqualTo(4);
        assertThat(d3.safeToExposeMetric()).isFalse();

        // 4. Recovery with accumulated backlog (48 jobs) -> RECOVERING -> scale up to 5
        clock.advance(Duration.ofSeconds(2));
        ReliabilityDecision d4 = sm.onSample(new MetricSample(48L, clock.instant(), "available", 2L, false, false), 4);
        assertThat(d4.state()).isEqualTo(ReliabilityState.RECOVERING);
        assertThat(d4.effectiveQueueDepth()).isEqualTo(48L);
        assertThat(d4.recommendedReplicas()).isEqualTo(5);

        // 5. Second healthy sample stabilizes back to HEALTHY
        clock.advance(Duration.ofSeconds(2));
        ReliabilityDecision d5 = sm.onSample(new MetricSample(20L, clock.instant(), "available", 3L, false, false), 5);
        assertThat(d5.state()).isEqualTo(ReliabilityState.HEALTHY);
        assertThat(d5.recommendedReplicas()).isEqualTo(2);

        // 6. Gradual drain to zero (3 -> 0) passes cleanly and scales down to minReplicas=1
        clock.advance(Duration.ofSeconds(2));
        sm.onSample(new MetricSample(3L, clock.instant(), "available", 4L, false, false), 2);
        clock.advance(Duration.ofSeconds(2));
        ReliabilityDecision d6 = sm.onSample(new MetricSample(0L, clock.instant(), "available", 5L, false, false), 1);
        assertThat(d6.state()).isEqualTo(ReliabilityState.HEALTHY);
        assertThat(d6.effectiveQueueDepth()).isEqualTo(0L);
        assertThat(d6.recommendedReplicas()).isEqualTo(1);

        List<AuditEvent> audit = sm.getAuditHistory();
        assertThat(audit).extracting(AuditEvent::toState).containsExactly(
                ReliabilityState.DEGRADED_STALE,
                ReliabilityState.SAFE_DEGRADED,
                ReliabilityState.RECOVERING,
                ReliabilityState.HEALTHY
        );
    }

    @Test
    void detectsStaleTimestampAndFrozenSequence() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-25T18:00:00Z"));
        ReliabilityStateMachine sm = new ReliabilityStateMachine(ScalingPolicyConfig.defaults(), clock);

        Instant sampleTime = clock.instant();
        sm.onSample(new MetricSample(18L, sampleTime, "available", 10L, false, false), 2);

        // Same timestamp and sequence repeated -> STALE_METRIC -> DEGRADED_STALE
        clock.advance(Duration.ofSeconds(2));
        ReliabilityDecision frozen = sm.onSample(new MetricSample(18L, sampleTime, "available", 10L, true, false), 2);
        assertThat(frozen.state()).isEqualTo(ReliabilityState.DEGRADED_STALE);
        assertThat(frozen.failureReason()).isEqualTo(FailureReason.STALE_METRIC);
        assertThat(frozen.effectiveQueueDepth()).isEqualTo(18L);

        // Old timestamp exceeding 10s -> STALE_METRIC -> SAFE_DEGRADED
        clock.advance(Duration.ofSeconds(15));
        ReliabilityDecision aged = sm.onSample(new MetricSample(18L, sampleTime, "available", 11L, true, false), 2);
        assertThat(aged.state()).isEqualTo(ReliabilityState.SAFE_DEGRADED);
        assertThat(aged.failureReason()).isEqualTo(FailureReason.STALE_METRIC);
        assertThat(aged.recommendedReplicas()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void blocksSuddenFalseZeroCollapseAndProtectsMinimumReplicaFloor() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-25T18:00:00Z"));
        ReliabilityStateMachine sm = new ReliabilityStateMachine(ScalingPolicyConfig.defaults(), clock);

        sm.onSample(new MetricSample(25L, clock.instant(), "available", 1L, false, false), 3);

        // Sudden false zero on poll 1 and poll 2 -> SAFE_DEGRADED without ever exposing 0
        clock.advance(Duration.ofSeconds(2));
        ReliabilityDecision p1 = sm.onSample(new MetricSample(0L, clock.instant(), "available", 2L, false, true), 3);
        assertThat(p1.state()).isEqualTo(ReliabilityState.DEGRADED_STALE);
        assertThat(p1.failureReason()).isEqualTo(FailureReason.FALSE_ZERO_ANOMALY);
        assertThat(p1.effectiveQueueDepth()).isEqualTo(25L);

        clock.advance(Duration.ofSeconds(2));
        ReliabilityDecision p2 = sm.onSample(new MetricSample(0L, clock.instant(), "available", 3L, false, true), 3);
        assertThat(p2.state()).isEqualTo(ReliabilityState.SAFE_DEGRADED);
        assertThat(p2.failureReason()).isEqualTo(FailureReason.FALSE_ZERO_ANOMALY);
        assertThat(p2.effectiveQueueDepth()).isEqualTo(25L);
        assertThat(p2.recommendedReplicas()).isEqualTo(3);

        // Even if observedWorkerReplicas were 0, protected floor is >= 1
        clock.advance(Duration.ofSeconds(2));
        ReliabilityDecision p3 = sm.onFailure(FailureReason.TIMEOUT, "read timeout", 0);
        assertThat(p3.recommendedReplicas()).isEqualTo(3);
    }
}
