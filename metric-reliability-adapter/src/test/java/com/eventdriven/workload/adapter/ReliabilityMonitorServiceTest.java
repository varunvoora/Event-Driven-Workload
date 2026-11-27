package com.eventdriven.workload.adapter;

import com.eventdriven.workload.adapter.client.MetricSourceClient;
import com.eventdriven.workload.adapter.config.AdapterProperties;
import com.eventdriven.workload.adapter.dto.ReliabilityStatusResponse;
import com.eventdriven.workload.adapter.dto.StateTransitionRecord;
import com.eventdriven.workload.adapter.service.ManagedScalingTargetGateway;
import com.eventdriven.workload.adapter.service.ReliabilityMonitorService;
import com.eventdriven.workload.core.model.FailureReason;
import com.eventdriven.workload.core.model.MetricSample;
import com.eventdriven.workload.core.model.OperationalMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReliabilityMonitorServiceTest {

    @Mock
    private MetricSourceClient metricSourceClient;

    private ReliabilityMonitorService service;
    private Instant fixedNow;

    @BeforeEach
    void setUp() {
        fixedNow = Instant.parse("2026-11-25T19:00:00Z");
        AdapterProperties properties = new AdapterProperties();
        properties.setMinReplicas(1);
        properties.setMaxReplicas(5);
        properties.setFailureThreshold(2);
        properties.setRecoverySuccessThreshold(2);
        properties.setSafeFloorQueueDepth(10L);
        service = new ReliabilityMonitorService(
                metricSourceClient,
                properties,
                new ManagedScalingTargetGateway(properties),
                Clock.fixed(fixedNow, ZoneOffset.UTC)
        );
    }

    @Test
    void detectsConsecutiveFailuresProtectsMinimumCapacityAndReconcilesOnRecovery() {
        when(metricSourceClient.checkHealth())
                .thenReturn(new MetricSourceClient.HealthCheckResult(true, "UP", "ok"))
                .thenReturn(new MetricSourceClient.HealthCheckResult(false, "DOWN", "HTTP 503"))
                .thenReturn(new MetricSourceClient.HealthCheckResult(false, "DOWN", "HTTP 503"))
                .thenReturn(new MetricSourceClient.HealthCheckResult(true, "UP", "ok"))
                .thenReturn(new MetricSourceClient.HealthCheckResult(true, "UP", "ok"));

        when(metricSourceClient.fetchQueueDepth())
                .thenReturn(MetricSourceClient.FetchResult.ok(new MetricSample(28L, fixedNow, "available", 1L, false, false)))
                .thenReturn(MetricSourceClient.FetchResult.failure(FailureReason.HTTP_ERROR, "503"))
                .thenReturn(MetricSourceClient.FetchResult.failure(FailureReason.TIMEOUT, "timeout"))
                .thenReturn(MetricSourceClient.FetchResult.ok(new MetricSample(42L, fixedNow, "available", 2L, false, false)))
                .thenReturn(MetricSourceClient.FetchResult.ok(new MetricSample(12L, fixedNow, "available", 3L, false, false)));

        // 1. NORMAL
        ReliabilityStatusResponse s1 = service.reconcile("req-1", 1);
        assertThat(s1.mode()).isEqualTo(OperationalMode.NORMAL);
        assertThat(s1.observedReplicas()).isEqualTo(3);
        assertThat(s1.desiredReplicas()).isEqualTo(3);

        // 2. First failure -> DEGRADED, never 0, holds >= 3
        ReliabilityStatusResponse s2 = service.reconcile("req-2", null);
        assertThat(s2.mode()).isEqualTo(OperationalMode.DEGRADED);
        assertThat(s2.metricSourceHealthy()).isFalse();
        assertThat(s2.effectiveQueueDepth()).isEqualTo(28L);
        assertThat(s2.observedReplicas()).isEqualTo(3);

        // 3. Second consecutive failure -> SAFE_DEGRADED (still DEGRADED), floor protected
        ReliabilityStatusResponse s3 = service.reconcile("req-3", null);
        assertThat(s3.mode()).isEqualTo(OperationalMode.DEGRADED);
        assertThat(s3.consecutiveFailures()).isEqualTo(2);
        assertThat(s3.observedReplicas()).isEqualTo(3);

        // 4. Metric source recovers with 42 queued jobs -> RECOVERING -> scales up to 5
        ReliabilityStatusResponse s4 = service.reconcile("req-4", null);
        assertThat(s4.mode()).isEqualTo(OperationalMode.RECOVERING);
        assertThat(s4.metricSourceHealthy()).isTrue();
        assertThat(s4.desiredReplicas()).isEqualTo(5);
        assertThat(s4.observedReplicas()).isEqualTo(5);

        // 5. Second healthy sample -> NORMAL
        ReliabilityStatusResponse s5 = service.reconcile("req-5", null);
        assertThat(s5.mode()).isEqualTo(OperationalMode.NORMAL);
        assertThat(s5.observedReplicas()).isEqualTo(2);

        List<StateTransitionRecord> transitions = service.transitionHistory();
        assertThat(transitions).hasSize(4);
    }

    @Test
    void retryWithSameIdempotencyKeyDoesNotDuplicateWork() {
        when(metricSourceClient.checkHealth())
                .thenReturn(new MetricSourceClient.HealthCheckResult(true, "UP", "ok"));
        when(metricSourceClient.fetchQueueDepth())
                .thenReturn(MetricSourceClient.FetchResult.ok(new MetricSample(20L, fixedNow, "available", 1L, false, false)));

        ReliabilityStatusResponse first = service.reconcile("idem-key-123", 1);
        ReliabilityStatusResponse retry = service.reconcile("idem-key-123", 1);

        assertThat(retry).isEqualTo(first);
        verify(metricSourceClient, times(1)).fetchQueueDepth();
        verify(metricSourceClient, times(1)).checkHealth();
    }
}
