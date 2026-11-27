package com.eventdriven.workload.metricsource.service;

import com.eventdriven.workload.core.model.MetricSample;
import com.eventdriven.workload.metricsource.config.MetricSourceProperties;
import com.eventdriven.workload.metricsource.dto.HealthResponse;
import com.eventdriven.workload.metricsource.exception.InvalidMetricValueException;
import com.eventdriven.workload.metricsource.exception.MetricSourceUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;

@Service
public class MetricSourceService {

    private static final Logger log = LoggerFactory.getLogger(MetricSourceService.class);

    private final StringRedisTemplate redisTemplate;
    private final MetricSourceProperties properties;
    private final MetricSourceState state;

    public MetricSourceService(
            StringRedisTemplate redisTemplate,
            MetricSourceProperties properties,
            MetricSourceState state
    ) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
        this.state = state;
    }

    public MetricSample readQueueDepth() {
        applyLatencyIfConfigured();

        if (state.isFailureMode()) {
            log.warn("event=metric_rejected_503 failureStartedAt={}", state.getFailureStartedAt());
            throw new MetricSourceUnavailableException("Metric source unavailable (failure mode active)");
        }

        if (state.isStaleMode()) {
            Instant frozenAt = state.getFrozenStaleTimestamp();
            long frozenDepth = state.getLastFreshDepth();
            log.warn("event=metric_stale_returned queueDepth={} frozenTimestamp={}", frozenDepth, frozenAt);
            return new MetricSample(
                    frozenDepth,
                    frozenAt,
                    "available",
                    state.getLastFreshSequence(),
                    true,
                    false
            );
        }

        if (state.isFalseZeroMode()) {
            long seq = state.nextSequence();
            log.warn("event=metric_false_zero_returned queueDepth=0 seq={}", seq);
            return new MetricSample(
                    0L,
                    state.now(),
                    "available",
                    seq,
                    false,
                    true
            );
        }

        Long size;
        try {
            size = redisTemplate.opsForList().size(properties.getQueueKey());
        } catch (Exception ex) {
            log.error("event=redis_unavailable queueKey={} error={}", properties.getQueueKey(), ex.getMessage());
            throw new MetricSourceUnavailableException("Redis unavailable while reading queue depth", ex);
        }

        // Never substitute 0 when Redis returns null or an invalid negative value
        if (size == null) {
            log.error("event=invalid_metric_null queueKey={}", properties.getQueueKey());
            throw new InvalidMetricValueException("Redis returned null queue depth; refusing to substitute 0");
        }
        if (size < 0L) {
            log.error("event=invalid_metric_negative queueKey={} rawValue={}", properties.getQueueKey(), size);
            throw new InvalidMetricValueException("Invalid negative queue depth reported by Redis: " + size);
        }

        long depth = size;
        long seq = state.nextSequence();
        state.recordFreshSample(depth, seq);
        Instant now = state.now();

        try (MDC.MDCCloseable ignored = MDC.putCloseable("seq", String.valueOf(seq))) {
            log.info("event=metric_read queueKey={} queueDepth={} timestamp={}",
                    properties.getQueueKey(), depth, now);
        }

        return new MetricSample(
                depth,
                now,
                "available",
                seq,
                false,
                false
        );
    }

    public HealthResponse checkHealth() {
        boolean redisUp = isRedisReachable();
        boolean faultActive = state.isFailureMode();
        String overallStatus = (redisUp && !faultActive) ? "UP" : "DEGRADED";

        return new HealthResponse(
                overallStatus,
                "metric-source",
                redisUp ? "UP" : "DOWN",
                faultActive,
                properties.getQueueKey(),
                state.now()
        );
    }

    private boolean isRedisReachable() {
        try {
            String pong = redisTemplate.execute((RedisCallback<String>) connection -> connection.ping());
            return "PONG".equalsIgnoreCase(pong);
        } catch (Exception ex) {
            log.warn("event=health_redis_unreachable error={}", ex.getMessage());
            return false;
        }
    }

    private void applyLatencyIfConfigured() {
        long latency = state.getLatencyMs();
        if (latency > 0) {
            log.warn("event=artificial_latency_applied latencyMs={}", latency);
            try {
                Thread.sleep(latency);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
