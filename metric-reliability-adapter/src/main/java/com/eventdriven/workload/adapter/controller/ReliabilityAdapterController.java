package com.eventdriven.workload.adapter.controller;

import com.eventdriven.workload.adapter.config.AdapterProperties;
import com.eventdriven.workload.adapter.dto.ReliabilityStatusResponse;
import com.eventdriven.workload.adapter.dto.StateTransitionRecord;
import com.eventdriven.workload.adapter.service.ReliabilityMonitorService;
import com.eventdriven.workload.core.model.AuditEvent;
import com.eventdriven.workload.core.model.FailureReason;
import com.eventdriven.workload.core.model.OperationalMode;
import com.eventdriven.workload.core.model.ReliabilityDecision;
import com.eventdriven.workload.core.model.ReliabilityState;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
public class ReliabilityAdapterController {

    private final ReliabilityMonitorService monitorService;
    private final AdapterProperties properties;

    public ReliabilityAdapterController(
            ReliabilityMonitorService monitorService,
            AdapterProperties properties
    ) {
        this.monitorService = monitorService;
        this.properties = properties;
    }

    @GetMapping("/")
    public Map<String, Object> root() {
        ReliabilityStatusResponse status = monitorService.currentStatus();
        return Map.of(
                "service", "metric-reliability-adapter",
                "project", "Event-Driven Workload",
                "mode", status.mode().name(),
                "state", status.state().name(),
                "effectiveQueueDepth", status.effectiveQueueDepth(),
                "recommendedReplicas", status.desiredReplicas(),
                "timestamp", Instant.now().toString()
        );
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        ReliabilityStatusResponse status = monitorService.currentStatus();
        return Map.of(
                "status", "UP",
                "service", "metric-reliability-adapter",
                "mode", status.mode().name(),
                "metricSourceHealthy", status.metricSourceHealthy(),
                "observedReplicas", status.observedReplicas(),
                "desiredReplicas", status.desiredReplicas(),
                "timestamp", Instant.now().toString()
        );
    }

    /**
     * Primary KEDA metrics-api endpoint.
     * During SAFE_DEGRADED (with propagateOutageAsHttp503=true), returns HTTP 503 so KEDA native
     * ScaledObject.spec.fallback activates and protects worker replicas without ever seeing a false 0.
     * During DEGRADED_STALE, RECOVERING, or HEALTHY, returns HTTP 200 with a protected non-zero depth
     * whenever the source is unreliable.
     */
    @GetMapping("/api/v1/keda/queue-depth")
    public ResponseEntity<KedaMetricResponse> getKedaQueueDepth() {
        ReliabilityDecision decision = monitorService.currentDecision();
        if (decision.state() == ReliabilityState.SAFE_DEGRADED && properties.isPropagateOutageAsHttp503()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(
                    new KedaMetricResponse(
                            null,
                            decision.effectiveQueueDepth(),
                            decision.state(),
                            decision.state().operationalMode(),
                            decision.failureReason(),
                            decision.recommendedReplicas(),
                            decision.evaluatedAt()
                    )
            );
        }
        return ResponseEntity.ok(
                new KedaMetricResponse(
                        decision.effectiveQueueDepth(),
                        decision.effectiveQueueDepth(),
                        decision.state(),
                        decision.state().operationalMode(),
                        decision.failureReason(),
                        decision.recommendedReplicas(),
                        decision.evaluatedAt()
                )
        );
    }

    /**
     * Always-200 protected metric endpoint that guarantees effectiveQueueDepth never collapses to 0
     * during source outages, timeouts, stale readings, or false-zero injections.
     */
    @GetMapping("/api/v1/keda/safe-queue-depth")
    public KedaMetricResponse getSafeQueueDepth() {
        ReliabilityDecision decision = monitorService.currentDecision();
        return new KedaMetricResponse(
                decision.effectiveQueueDepth(),
                decision.effectiveQueueDepth(),
                decision.state(),
                decision.state().operationalMode(),
                decision.failureReason(),
                decision.recommendedReplicas(),
                decision.evaluatedAt()
        );
    }

    @GetMapping("/api/reliability/status")
    public ReliabilityStatusResponse reliabilityStatus() {
        return monitorService.currentStatus();
    }

    @GetMapping("/api/reliability/transitions")
    public List<StateTransitionRecord> transitions() {
        return monitorService.transitionHistory();
    }

    @PostMapping("/api/reliability/reconcile")
    public ReliabilityStatusResponse reconcileReliability(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestParam(value = "observedReplicas", required = false) Integer observedReplicas
    ) {
        return monitorService.reconcile(idempotencyKey, observedReplicas);
    }

    @GetMapping("/status")
    public ReliabilityDecision status() {
        return monitorService.currentDecision();
    }

    @GetMapping("/audit")
    public List<AuditEvent> audit() {
        return monitorService.auditHistory();
    }

    @PostMapping("/reconcile")
    public ReliabilityDecision reconcileNow() {
        return monitorService.pollAndEvaluate();
    }

    public record KedaMetricResponse(
            Long effectiveQueueDepth,
            long protectedFloorDepth,
            ReliabilityState state,
            OperationalMode mode,
            FailureReason failureReason,
            int recommendedReplicas,
            Instant evaluatedAt
    ) {
    }
}
