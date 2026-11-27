package com.eventdriven.workload.adapter.service;

import com.eventdriven.workload.adapter.client.MetricSourceClient;
import com.eventdriven.workload.adapter.config.AdapterProperties;
import com.eventdriven.workload.adapter.dto.ReliabilityStatusResponse;
import com.eventdriven.workload.adapter.dto.StateTransitionRecord;
import com.eventdriven.workload.core.model.AuditEvent;
import com.eventdriven.workload.core.model.FailureReason;
import com.eventdriven.workload.core.model.OperationalMode;
import com.eventdriven.workload.core.model.ReliabilityDecision;
import com.eventdriven.workload.core.policy.ReliabilityStateMachine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ReliabilityMonitorService {

    private static final Logger log = LoggerFactory.getLogger(ReliabilityMonitorService.class);
    private static final int MAX_IDEMPOTENCY_CACHE = 256;

    private final MetricSourceClient metricSourceClient;
    private final AdapterProperties properties;
    private final ScalingTargetGateway scalingTargetGateway;
    private final ReliabilityStateMachine stateMachine;
    private final Clock clock;
    private final Map<String, ReliabilityStatusResponse> idempotentReconcileCache =
            Collections.synchronizedMap(new LinkedHashMap<>(MAX_IDEMPOTENCY_CACHE, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, ReliabilityStatusResponse> eldest) {
                    return size() > MAX_IDEMPOTENCY_CACHE;
                }
            });

    private volatile boolean metricSourceHealthy = true;
    private volatile Instant lastHealthyAt;
    private volatile ScalingTargetGateway.ReconciliationResult lastReconciliation;

    @Autowired
    public ReliabilityMonitorService(
            MetricSourceClient metricSourceClient,
            AdapterProperties properties,
            ScalingTargetGateway scalingTargetGateway
    ) {
        this(metricSourceClient, properties, scalingTargetGateway, Clock.systemUTC());
    }

    public ReliabilityMonitorService(
            MetricSourceClient metricSourceClient,
            AdapterProperties properties,
            Clock clock
    ) {
        this(metricSourceClient, properties, new ManagedScalingTargetGateway(properties), clock);
    }

    public ReliabilityMonitorService(
            MetricSourceClient metricSourceClient,
            AdapterProperties properties,
            ScalingTargetGateway scalingTargetGateway,
            Clock clock
    ) {
        this.metricSourceClient = metricSourceClient;
        this.properties = properties;
        this.scalingTargetGateway = scalingTargetGateway;
        this.clock = clock;
        this.stateMachine = new ReliabilityStateMachine(properties.toPolicyConfig(), clock);
        this.lastHealthyAt = clock.instant();
        this.lastReconciliation = new ScalingTargetGateway.ReconciliationResult(
                properties.getMinReplicas(),
                properties.getMinReplicas(),
                properties.getMinReplicas(),
                true,
                ScalingTargetGateway.ReconciliationAction.NO_OP
        );
    }

    @Scheduled(fixedDelayString = "${reliability.adapter.poll-interval-ms:2000}")
    public void scheduledPoll() {
        if (!properties.isSchedulingEnabled()) {
            return;
        }
        pollAndEvaluate();
    }

    public synchronized ReliabilityDecision pollAndEvaluate() {
        return pollAndEvaluateInternal(null).decision();
    }

    /**
     * Executes an idempotent reliability reconciliation cycle.
     * Retries supplying the same idempotencyKey return the cached result without duplicating work.
     */
    public synchronized ReliabilityStatusResponse reconcile(String idempotencyKey, Integer observedReplicasOverride) {
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            ReliabilityStatusResponse cached = idempotentReconcileCache.get(idempotencyKey);
            if (cached != null) {
                log.info("event=reconcile_retry_deduplicated idempotencyKey={} mode={} desiredReplicas={}",
                        idempotencyKey, cached.mode(), cached.desiredReplicas());
                return cached;
            }
        }

        if (observedReplicasOverride != null) {
            scalingTargetGateway.setObservedReplicas(observedReplicasOverride);
        }

        EvaluationOutcome outcome = pollAndEvaluateInternal(idempotencyKey);
        ReliabilityStatusResponse response = toStatusResponse(outcome.decision(), outcome.reconciliation());

        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            idempotentReconcileCache.put(idempotencyKey, response);
        }
        return response;
    }

    private EvaluationOutcome pollAndEvaluateInternal(String idempotencyKey) {
        int observedReplicas = scalingTargetGateway.getObservedReplicas();

        MetricSourceClient.HealthCheckResult health = metricSourceClient.checkHealth();
        MetricSourceClient.FetchResult result = metricSourceClient.fetchQueueDepth();

        ReliabilityDecision decision;
        if (!result.success()) {
            metricSourceHealthy = false;
            decision = stateMachine.onFailure(result.failureReason(), result.errorDetail(), observedReplicas);
        } else if (!health.healthy()) {
            metricSourceHealthy = false;
            decision = stateMachine.onFailure(FailureReason.HTTP_ERROR, health.detail(), observedReplicas);
        } else {
            decision = stateMachine.onSample(result.sample(), observedReplicas);
            metricSourceHealthy = decision.state().operationalMode() != OperationalMode.DEGRADED;
            if (metricSourceHealthy) {
                lastHealthyAt = clock.instant();
            }
        }

        ScalingTargetGateway.ReconciliationResult reconciliation =
                scalingTargetGateway.reconcile(decision.recommendedReplicas(), decision.state().operationalMode());
        this.lastReconciliation = reconciliation;

        try (MDC.MDCCloseable ignored = MDC.putCloseable("mode", decision.state().operationalMode().name())) {
            if (decision.transitioned()) {
                log.warn("event=state_transition mode={} state={} reason={} rawDepth={} effectiveDepth={} observed={} desired={} action={} idempotencyKey={}",
                        decision.state().operationalMode(), decision.state(), decision.failureReason(),
                        decision.rawQueueDepth(), decision.effectiveQueueDepth(),
                        reconciliation.currentObservedReplicas(), reconciliation.desiredReplicas(),
                        reconciliation.action(), idempotencyKey);
            } else {
                log.debug("event=poll_evaluated mode={} state={} effectiveDepth={} action={}",
                        decision.state().operationalMode(), decision.state(),
                        decision.effectiveQueueDepth(), reconciliation.action());
            }
        }

        return new EvaluationOutcome(decision, reconciliation);
    }

    public ReliabilityDecision currentDecision() {
        return stateMachine.snapshot();
    }

    public ReliabilityStatusResponse currentStatus() {
        return toStatusResponse(stateMachine.snapshot(), lastReconciliation);
    }

    public List<AuditEvent> auditHistory() {
        return stateMachine.getAuditHistory();
    }

    public List<StateTransitionRecord> transitionHistory() {
        return stateMachine.getAuditHistory().stream()
                .map(event -> new StateTransitionRecord(
                        event.timestamp(),
                        event.fromState().operationalMode(),
                        event.toState().operationalMode(),
                        event.fromState(),
                        event.toState(),
                        event.failureReason(),
                        event.rawQueueDepth(),
                        event.effectiveQueueDepth(),
                        event.recommendedReplicas(),
                        event.message()
                ))
                .toList();
    }

    private ReliabilityStatusResponse toStatusResponse(
            ReliabilityDecision decision,
            ScalingTargetGateway.ReconciliationResult reconciliation
    ) {
        return new ReliabilityStatusResponse(
                decision.state().operationalMode(),
                decision.state(),
                metricSourceHealthy,
                decision.failureReason(),
                decision.rawQueueDepth(),
                decision.effectiveQueueDepth(),
                decision.lastHealthyQueueDepth(),
                reconciliation.currentObservedReplicas(),
                reconciliation.desiredReplicas(),
                reconciliation.reconciled(),
                reconciliation.action().name(),
                decision.consecutiveFailures(),
                decision.consecutiveSuccesses(),
                stateMachine.getAuditHistory().size(),
                lastHealthyAt,
                decision.evaluatedAt(),
                decision.message()
        );
    }

    private record EvaluationOutcome(
            ReliabilityDecision decision,
            ScalingTargetGateway.ReconciliationResult reconciliation
    ) {
    }
}
