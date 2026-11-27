package com.eventdriven.workload.core.policy;

import com.eventdriven.workload.core.model.AuditEvent;
import com.eventdriven.workload.core.model.FailureReason;
import com.eventdriven.workload.core.model.MetricSample;
import com.eventdriven.workload.core.model.ReliabilityDecision;
import com.eventdriven.workload.core.model.ReliabilityState;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Thread-safe state machine managing metric source reliability, safe degraded fallback,
 * false-zero protection, and recovery reconciliation.
 */
public final class ReliabilityStateMachine {

    private final ScalingPolicyConfig config;
    private final ScalingPolicyCalculator calculator;
    private final MetricFreshnessValidator validator;
    private final Clock clock;
    private final Deque<AuditEvent> auditHistory = new ArrayDeque<>();

    private ReliabilityState state = ReliabilityState.HEALTHY;
    private FailureReason lastFailureReason = FailureReason.NONE;
    private MetricSample lastHealthySample;
    private long lastHealthyQueueDepth = 0L;
    private Long lastRawQueueDepth = 0L;
    private long effectiveQueueDepth = 0L;
    private int currentReplicas = 1;
    private int consecutiveFailures = 0;
    private int consecutiveSuccesses = 0;
    private int consecutiveZeroAfterLoad = 0;
    private Instant lastEvaluatedAt;
    private String lastMessage = "Initialized in HEALTHY state";

    public ReliabilityStateMachine(ScalingPolicyConfig config) {
        this(config, Clock.systemUTC());
    }

    public ReliabilityStateMachine(ScalingPolicyConfig config, Clock clock) {
        this.config = config;
        this.calculator = new ScalingPolicyCalculator(config);
        this.validator = new MetricFreshnessValidator(config);
        this.clock = clock;
        this.currentReplicas = config.minReplicas();
        this.lastEvaluatedAt = clock.instant();
    }

    public synchronized ReliabilityDecision onSample(MetricSample sample, int observedWorkerReplicas) {
        Instant now = clock.instant();
        this.currentReplicas = Math.max(0, observedWorkerReplicas);
        this.lastRawQueueDepth = sample != null ? sample.queueDepth() : null;

        MetricFreshnessValidator.ValidationResult validation =
                validator.validate(sample, now, lastHealthySample, consecutiveZeroAfterLoad);

        if (!validation.valid()) {
            if (validation.failureReason() == FailureReason.FALSE_ZERO_ANOMALY) {
                consecutiveZeroAfterLoad++;
            }
            return handleFailure(validation.failureReason(), lastRawQueueDepth, validation.reasonMessage(), now);
        }

        // Genuine zero after sustained confirmation or gradual drain
        consecutiveZeroAfterLoad = 0;
        consecutiveFailures = 0;
        consecutiveSuccesses++;
        lastFailureReason = FailureReason.NONE;
        lastHealthySample = sample;
        lastHealthyQueueDepth = sample.queueDepth();
        effectiveQueueDepth = sample.queueDepth();

        ReliabilityState previousState = state;
        boolean transitioned = false;
        String msg;

        if (state == ReliabilityState.SAFE_DEGRADED || state == ReliabilityState.DEGRADED_STALE) {
            state = ReliabilityState.RECOVERING;
            transitioned = true;
            msg = "Metric source restored; entering RECOVERING to reconcile queueDepth=" + effectiveQueueDepth;
        } else if (state == ReliabilityState.RECOVERING) {
            if (consecutiveSuccesses >= config.recoverySuccessThreshold()) {
                state = ReliabilityState.HEALTHY;
                transitioned = true;
                msg = "Recovery stabilized after " + consecutiveSuccesses + " healthy polls; returning to HEALTHY";
            } else {
                msg = "RECOVERING (" + consecutiveSuccesses + "/" + config.recoverySuccessThreshold()
                        + " healthy polls), queueDepth=" + effectiveQueueDepth;
            }
        } else {
            msg = "Metric source healthy; queueDepth=" + effectiveQueueDepth;
        }

        // Handle edge case where recovery threshold is 1
        if (state == ReliabilityState.RECOVERING && consecutiveSuccesses >= config.recoverySuccessThreshold()) {
            recordAudit(now, previousState, ReliabilityState.RECOVERING, FailureReason.NONE,
                    lastRawQueueDepth, effectiveQueueDepth, calculator.calculateDesiredReplicas(effectiveQueueDepth), msg);
            previousState = ReliabilityState.RECOVERING;
            state = ReliabilityState.HEALTHY;
            transitioned = true;
            msg = "Recovery stabilized; returned to HEALTHY with queueDepth=" + effectiveQueueDepth;
        }

        int recommendedReplicas = calculator.calculateDesiredReplicas(effectiveQueueDepth);
        lastEvaluatedAt = now;
        lastMessage = msg;

        if (transitioned) {
            recordAudit(now, previousState, state, FailureReason.NONE,
                    lastRawQueueDepth, effectiveQueueDepth, recommendedReplicas, msg);
        }

        return new ReliabilityDecision(
                state,
                FailureReason.NONE,
                lastRawQueueDepth,
                effectiveQueueDepth,
                lastHealthyQueueDepth,
                recommendedReplicas,
                consecutiveFailures,
                consecutiveSuccesses,
                true,
                transitioned,
                msg,
                now
        );
    }

    public synchronized ReliabilityDecision onFailure(FailureReason reason, String detail, int observedWorkerReplicas) {
        Instant now = clock.instant();
        this.currentReplicas = Math.max(0, observedWorkerReplicas);
        this.lastRawQueueDepth = null;
        return handleFailure(reason == null ? FailureReason.CONNECTION_ERROR : reason, null, detail, now);
    }

    private ReliabilityDecision handleFailure(
            FailureReason reason,
            Long rawDepth,
            String detail,
            Instant now
    ) {
        consecutiveFailures++;
        consecutiveSuccesses = 0;
        lastFailureReason = reason;

        ReliabilityState previousState = state;
        boolean transitioned = false;

        if (consecutiveFailures >= config.failureThreshold()) {
            if (state != ReliabilityState.SAFE_DEGRADED) {
                state = ReliabilityState.SAFE_DEGRADED;
                transitioned = true;
            }
        } else {
            if (state != ReliabilityState.DEGRADED_STALE) {
                state = ReliabilityState.DEGRADED_STALE;
                transitioned = true;
            }
        }

        // Never allow effectiveQueueDepth to collapse to 0 while degraded.
        effectiveQueueDepth = Math.max(lastHealthyQueueDepth, config.safeFloorQueueDepth());
        int recommendedReplicas = calculator.calculateProtectedReplicas(state, effectiveQueueDepth, currentReplicas);

        boolean safeToExpose = state == ReliabilityState.DEGRADED_STALE;
        String msg = "[" + state + "] " + reason + ": " + detail
                + " | holding effectiveQueueDepth=" + effectiveQueueDepth
                + ", protectedReplicas>=" + recommendedReplicas;

        lastEvaluatedAt = now;
        lastMessage = msg;

        if (transitioned) {
            recordAudit(now, previousState, state, reason, rawDepth, effectiveQueueDepth, recommendedReplicas, msg);
        }

        return new ReliabilityDecision(
                state,
                reason,
                rawDepth,
                effectiveQueueDepth,
                lastHealthyQueueDepth,
                recommendedReplicas,
                consecutiveFailures,
                consecutiveSuccesses,
                safeToExpose,
                transitioned,
                msg,
                now
        );
    }

    private void recordAudit(
            Instant timestamp,
            ReliabilityState fromState,
            ReliabilityState toState,
            FailureReason reason,
            Long rawDepth,
            long effectiveDepth,
            int recommendedReplicas,
            String message
    ) {
        if (auditHistory.size() >= config.maxAuditEntries()) {
            auditHistory.removeFirst();
        }
        auditHistory.addLast(new AuditEvent(
                timestamp,
                fromState,
                toState,
                reason,
                rawDepth,
                effectiveDepth,
                recommendedReplicas,
                message
        ));
    }

    public synchronized ReliabilityDecision snapshot() {
        int recommendedReplicas = calculator.calculateProtectedReplicas(state, effectiveQueueDepth, currentReplicas);
        boolean safeToExpose = state == ReliabilityState.HEALTHY
                || state == ReliabilityState.RECOVERING
                || state == ReliabilityState.DEGRADED_STALE;
        return new ReliabilityDecision(
                state,
                lastFailureReason,
                lastRawQueueDepth,
                effectiveQueueDepth,
                lastHealthyQueueDepth,
                recommendedReplicas,
                consecutiveFailures,
                consecutiveSuccesses,
                safeToExpose,
                false,
                lastMessage,
                lastEvaluatedAt
        );
    }

    public synchronized List<AuditEvent> getAuditHistory() {
        return List.copyOf(new ArrayList<>(auditHistory));
    }
}
