package com.eventdriven.workload.adapter;

import com.eventdriven.workload.adapter.client.MetricSourceClient;
import com.eventdriven.workload.core.model.FailureReason;
import com.eventdriven.workload.core.model.MetricSample;
import com.eventdriven.workload.core.model.ReliabilityState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "reliability.adapter.scheduling-enabled=false",
        "reliability.adapter.failure-threshold=2",
        "reliability.adapter.recovery-success-threshold=2",
        "reliability.adapter.propagate-outage-as-http503=true"
})
@AutoConfigureMockMvc
class ReliabilityAdapterIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MetricSourceClient metricSourceClient;

    @Test
    void fullLifecycleNormalFailureSafeDegradedRecoveryAndIdempotentReconciliation() throws Exception {
        Instant now = Instant.now();

        when(metricSourceClient.checkHealth())
                .thenReturn(new MetricSourceClient.HealthCheckResult(true, "UP", "ok"))
                .thenReturn(new MetricSourceClient.HealthCheckResult(false, "DOWN", "503"))
                .thenReturn(new MetricSourceClient.HealthCheckResult(false, "DOWN", "503"))
                .thenReturn(new MetricSourceClient.HealthCheckResult(true, "UP", "ok"))
                .thenReturn(new MetricSourceClient.HealthCheckResult(true, "UP", "ok"))
                .thenReturn(new MetricSourceClient.HealthCheckResult(true, "UP", "ok"))
                .thenReturn(new MetricSourceClient.HealthCheckResult(true, "UP", "ok"));

        // 1. Normal workload + queue burst (32 jobs -> 4 replicas), plus idempotent retry check
        when(metricSourceClient.fetchQueueDepth()).thenReturn(
                MetricSourceClient.FetchResult.ok(new MetricSample(32L, now, "available", 1L, false, false))
        );
        mockMvc.perform(post("/api/reliability/reconcile").header("Idempotency-Key", "step-normal-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("NORMAL"))
                .andExpect(jsonPath("$.observedReplicas").value(4))
                .andExpect(jsonPath("$.desiredReplicas").value(4))
                .andExpect(jsonPath("$.reconciled").value(true));

        // Duplicate retry with same Idempotency-Key must NOT re-poll metric-source
        mockMvc.perform(post("/api/reliability/reconcile").header("Idempotency-Key", "step-normal-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.desiredReplicas").value(4));
        verify(metricSourceClient, times(1)).fetchQueueDepth();

        mockMvc.perform(get("/api/v1/keda/queue-depth"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectiveQueueDepth").value(32));

        // 2. HTTP 503 then Timeout -> DEGRADED (DEGRADED_STALE -> SAFE_DEGRADED), never reports 0
        when(metricSourceClient.fetchQueueDepth())
                .thenReturn(MetricSourceClient.FetchResult.failure(FailureReason.HTTP_ERROR, "HTTP 503"))
                .thenReturn(MetricSourceClient.FetchResult.failure(FailureReason.TIMEOUT, "Read timeout"));

        mockMvc.perform(post("/reconcile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("DEGRADED_STALE"));

        mockMvc.perform(post("/api/reliability/reconcile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("DEGRADED"))
                .andExpect(jsonPath("$.state").value("SAFE_DEGRADED"))
                .andExpect(jsonPath("$.effectiveQueueDepth").value(32))
                .andExpect(jsonPath("$.observedReplicas").value(4));

        mockMvc.perform(get("/api/reliability/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("DEGRADED"))
                .andExpect(jsonPath("$.metricSourceHealthy").value(false))
                .andExpect(jsonPath("$.observedReplicas").value(4));

        mockMvc.perform(get("/api/v1/keda/queue-depth"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.protectedFloorDepth").value(32));

        mockMvc.perform(get("/api/v1/keda/safe-queue-depth"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectiveQueueDepth").value(32));

        // 3. Recovery with accumulated backlog (45 jobs -> 5 replicas) -> RECOVERING -> NORMAL -> drain to 1
        when(metricSourceClient.fetchQueueDepth())
                .thenReturn(MetricSourceClient.FetchResult.ok(new MetricSample(45L, Instant.now(), "available", 2L, false, false)))
                .thenReturn(MetricSourceClient.FetchResult.ok(new MetricSample(12L, Instant.now(), "available", 3L, false, false)))
                .thenReturn(MetricSourceClient.FetchResult.ok(new MetricSample(2L, Instant.now(), "available", 4L, false, false)))
                .thenReturn(MetricSourceClient.FetchResult.ok(new MetricSample(0L, Instant.now(), "available", 5L, false, false)));

        mockMvc.perform(post("/api/reliability/reconcile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("RECOVERING"))
                .andExpect(jsonPath("$.desiredReplicas").value(5))
                .andExpect(jsonPath("$.observedReplicas").value(5));

        mockMvc.perform(get("/api/v1/keda/queue-depth"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectiveQueueDepth").value(45));

        mockMvc.perform(post("/api/reliability/reconcile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("NORMAL"))
                .andExpect(jsonPath("$.desiredReplicas").value(2))
                .andExpect(jsonPath("$.observedReplicas").value(2));

        mockMvc.perform(post("/reconcile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recommendedReplicas").value(1));

        mockMvc.perform(post("/reconcile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectiveQueueDepth").value(0))
                .andExpect(jsonPath("$.recommendedReplicas").value(1));

        mockMvc.perform(get("/api/reliability/transitions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].fromMode").value("NORMAL"))
                .andExpect(jsonPath("$[0].toMode").value("DEGRADED"))
                .andExpect(jsonPath("$[1].toState").value(ReliabilityState.SAFE_DEGRADED.name()));

        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.mode").value("NORMAL"));
    }
}
