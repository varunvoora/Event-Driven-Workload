package com.eventdriven.workload.metricsource.controller;

import com.eventdriven.workload.core.model.MetricSample;
import com.eventdriven.workload.metricsource.config.MetricSourceProperties;
import com.eventdriven.workload.metricsource.dto.HealthResponse;
import com.eventdriven.workload.metricsource.service.MetricSourceService;
import com.eventdriven.workload.metricsource.service.MetricSourceState;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class MetricSourceController {

    private final MetricSourceService metricSourceService;
    private final MetricSourceState state;
    private final MetricSourceProperties properties;

    public MetricSourceController(
            MetricSourceService metricSourceService,
            MetricSourceState state,
            MetricSourceProperties properties
    ) {
        this.metricSourceService = metricSourceService;
        this.state = state;
        this.properties = properties;
    }

    @GetMapping("/")
    public Map<String, Object> root() {
        return Map.of(
                "service", "metric-source",
                "project", "Event-Driven Workload",
                "status", state.isFailureMode() ? "degraded" : "running",
                "faultState", state.snapshot(),
                "timestamp", state.now().toString()
        );
    }

    @GetMapping("/health")
    public ResponseEntity<HealthResponse> health() {
        HealthResponse health = metricSourceService.checkHealth();
        HttpStatus status = "UP".equals(health.status())
                ? HttpStatus.OK
                : HttpStatus.SERVICE_UNAVAILABLE;
        return ResponseEntity.status(status).body(health);
    }

    @GetMapping({"/api/v1/stats", "/metrics/queue-depth"})
    public ResponseEntity<?> getQueueDepth() {
        if (state.isMalformedMode()) {
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"queueDepth\":\"malformed-nan\",\"timestamp\":");
        }
        return ResponseEntity.ok(metricSourceService.readQueueDepth());
    }

    @PostMapping({"/api/fault/enable", "/failure/enable"})
    public MetricSourceState.FaultInjectionSnapshot enableFailure() {
        return state.enableFailure();
    }

    @PostMapping({"/api/fault/disable", "/failure/disable"})
    public MetricSourceState.FaultInjectionSnapshot disableFailure() {
        return state.disableFailure();
    }

    @GetMapping({"/api/fault/status", "/failure/status"})
    public MetricSourceState.FaultInjectionSnapshot failureStatus() {
        return state.snapshot();
    }

    @PostMapping("/failure/latency")
    public MetricSourceState.FaultInjectionSnapshot setLatency(@RequestBody(required = false) LatencyRequest request) {
        return state.setLatencyMs(request != null ? request.latencyMs() : 3000L);
    }

    @PostMapping("/failure/latency/reset")
    public MetricSourceState.FaultInjectionSnapshot resetLatency() {
        return state.setLatencyMs(0L);
    }

    @PostMapping("/failure/stale/enable")
    public MetricSourceState.FaultInjectionSnapshot enableStale(@RequestBody(required = false) StaleRequest request) {
        long ageSeconds = request != null && request.staleAgeSeconds() > 0
                ? request.staleAgeSeconds()
                : properties.getDefaultStaleAgeSeconds();
        return state.enableStale(ageSeconds);
    }

    @PostMapping("/failure/stale/disable")
    public MetricSourceState.FaultInjectionSnapshot disableStale() {
        return state.disableStale();
    }

    @PostMapping("/failure/false-zero/enable")
    public MetricSourceState.FaultInjectionSnapshot enableFalseZero() {
        return state.enableFalseZero();
    }

    @PostMapping("/failure/false-zero/disable")
    public MetricSourceState.FaultInjectionSnapshot disableFalseZero() {
        return state.disableFalseZero();
    }

    @PostMapping("/failure/malformed/enable")
    public MetricSourceState.FaultInjectionSnapshot enableMalformed() {
        return state.enableMalformed();
    }

    @PostMapping("/failure/malformed/disable")
    public MetricSourceState.FaultInjectionSnapshot disableMalformed() {
        return state.disableMalformed();
    }

    @PostMapping({"/api/fault/reset", "/failure/reset"})
    public MetricSourceState.FaultInjectionSnapshot resetAll() {
        return state.resetAll();
    }

    public record LatencyRequest(long latencyMs) {
    }

    public record StaleRequest(long staleAgeSeconds) {
    }
}
