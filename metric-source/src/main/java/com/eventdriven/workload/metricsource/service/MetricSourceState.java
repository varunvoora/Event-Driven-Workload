package com.eventdriven.workload.metricsource.service;

import com.eventdriven.workload.metricsource.config.MetricSourceProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class MetricSourceState {

    private static final Logger log = LoggerFactory.getLogger(MetricSourceState.class);

    private final AtomicLong sequenceGenerator = new AtomicLong(0);
    private final Clock clock;

    private volatile boolean failureMode = false;
    private volatile long latencyMs;
    private volatile boolean staleMode = false;
    private volatile long staleAgeSeconds;
    private volatile boolean falseZeroMode = false;
    private volatile boolean malformedMode = false;

    private volatile long lastFreshDepth = 0L;
    private volatile long lastFreshSequence = 0L;
    private volatile Instant frozenStaleTimestamp;

    private volatile Instant failureStartedAt = null;
    private volatile Instant lastRecoveredAt = null;
    private volatile Long lastOutageDurationMs = null;
    private volatile long failureActivationCount = 0L;

    @Autowired
    public MetricSourceState(MetricSourceProperties properties) {
        this(properties, Clock.systemUTC());
    }

    public MetricSourceState(MetricSourceProperties properties, Clock clock) {
        this.clock = clock;
        this.latencyMs = properties.getDefaultLatencyMs();
        this.staleAgeSeconds = properties.getDefaultStaleAgeSeconds();
        this.frozenStaleTimestamp = clock.instant();
    }

    public synchronized FaultInjectionSnapshot enableFailure() {
        if (!this.failureMode) {
            this.failureMode = true;
            this.failureStartedAt = clock.instant();
            this.failureActivationCount++;
            log.warn("event=fault_enabled failureStartedAt={} failureActivationCount={}",
                    this.failureStartedAt, this.failureActivationCount);
        }
        return snapshot();
    }

    public synchronized FaultInjectionSnapshot disableFailure() {
        if (this.failureMode) {
            this.failureMode = false;
            this.lastRecoveredAt = clock.instant();
            if (this.failureStartedAt != null) {
                this.lastOutageDurationMs = Math.max(0L, Duration.between(this.failureStartedAt, this.lastRecoveredAt).toMillis());
            }
            log.info("event=fault_recovered failureStartedAt={} lastRecoveredAt={} outageDurationMs={}",
                    this.failureStartedAt, this.lastRecoveredAt, this.lastOutageDurationMs);
        }
        return snapshot();
    }

    public synchronized FaultInjectionSnapshot setLatencyMs(long latencyMs) {
        this.latencyMs = Math.max(0L, latencyMs);
        log.info("event=latency_configured latencyMs={}", this.latencyMs);
        return snapshot();
    }

    public synchronized FaultInjectionSnapshot enableStale(long ageSeconds) {
        this.staleMode = true;
        this.staleAgeSeconds = Math.max(1L, ageSeconds);
        this.frozenStaleTimestamp = clock.instant().minusSeconds(this.staleAgeSeconds);
        log.warn("event=stale_mode_enabled staleAgeSeconds={} frozenTimestamp={}",
                this.staleAgeSeconds, this.frozenStaleTimestamp);
        return snapshot();
    }

    public synchronized FaultInjectionSnapshot disableStale() {
        this.staleMode = false;
        log.info("event=stale_mode_disabled");
        return snapshot();
    }

    public synchronized FaultInjectionSnapshot enableFalseZero() {
        this.falseZeroMode = true;
        log.warn("event=false_zero_enabled");
        return snapshot();
    }

    public synchronized FaultInjectionSnapshot disableFalseZero() {
        this.falseZeroMode = false;
        log.info("event=false_zero_disabled");
        return snapshot();
    }

    public synchronized FaultInjectionSnapshot enableMalformed() {
        this.malformedMode = true;
        log.warn("event=malformed_mode_enabled");
        return snapshot();
    }

    public synchronized FaultInjectionSnapshot disableMalformed() {
        this.malformedMode = false;
        log.info("event=malformed_mode_disabled");
        return snapshot();
    }

    public synchronized FaultInjectionSnapshot resetAll() {
        boolean wasFailing = this.failureMode;
        this.failureMode = false;
        this.latencyMs = 0L;
        this.staleMode = false;
        this.falseZeroMode = false;
        this.malformedMode = false;
        if (wasFailing) {
            this.lastRecoveredAt = clock.instant();
            if (this.failureStartedAt != null) {
                this.lastOutageDurationMs = Math.max(0L, Duration.between(this.failureStartedAt, this.lastRecoveredAt).toMillis());
            }
        }
        log.info("event=faults_reset wasFailing={} lastRecoveredAt={}", wasFailing, this.lastRecoveredAt);
        return snapshot();
    }

    public long nextSequence() {
        return sequenceGenerator.incrementAndGet();
    }

    public synchronized void recordFreshSample(long depth, long sequence) {
        this.lastFreshDepth = depth;
        this.lastFreshSequence = sequence;
    }

    public Instant now() {
        return clock.instant();
    }

    public boolean isFailureMode() {
        return failureMode;
    }

    public long getLatencyMs() {
        return latencyMs;
    }

    public boolean isStaleMode() {
        return staleMode;
    }

    public long getStaleAgeSeconds() {
        return staleAgeSeconds;
    }

    public boolean isFalseZeroMode() {
        return falseZeroMode;
    }

    public boolean isMalformedMode() {
        return malformedMode;
    }

    public long getLastFreshDepth() {
        return lastFreshDepth;
    }

    public long getLastFreshSequence() {
        return lastFreshSequence;
    }

    public Instant getFrozenStaleTimestamp() {
        return frozenStaleTimestamp;
    }

    public Instant getFailureStartedAt() {
        return failureStartedAt;
    }

    public Instant getLastRecoveredAt() {
        return lastRecoveredAt;
    }

    public Long getLastOutageDurationMs() {
        return lastOutageDurationMs;
    }

    public long getFailureActivationCount() {
        return failureActivationCount;
    }

    public synchronized FaultInjectionSnapshot snapshot() {
        return new FaultInjectionSnapshot(
                failureMode,
                latencyMs,
                staleMode,
                staleAgeSeconds,
                falseZeroMode,
                malformedMode,
                lastFreshDepth,
                failureStartedAt,
                lastRecoveredAt,
                lastOutageDurationMs,
                failureActivationCount,
                clock.instant()
        );
    }

    public record FaultInjectionSnapshot(
            boolean failureMode,
            long latencyMs,
            boolean staleMode,
            long staleAgeSeconds,
            boolean falseZeroMode,
            boolean malformedMode,
            long lastFreshDepth,
            Instant failureStartedAt,
            Instant lastRecoveredAt,
            Long lastOutageDurationMs,
            long failureActivationCount,
            Instant timestamp
    ) {
    }
}
