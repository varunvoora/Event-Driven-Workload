package com.eventdriven.workload.core.policy;

import com.eventdriven.workload.core.model.FailureReason;
import com.eventdriven.workload.core.model.MetricSample;

import java.time.Duration;
import java.time.Instant;

/**
 * Validates metric sample structural integrity, timestamp freshness, and sudden zero-collapse anomalies.
 */
public final class MetricFreshnessValidator {

    private final ScalingPolicyConfig config;

    public MetricFreshnessValidator(ScalingPolicyConfig config) {
        this.config = config;
    }

    public ValidationResult validate(
            MetricSample sample,
            Instant now,
            MetricSample previousHealthySample,
            int consecutiveZeroAfterLoadCount
    ) {
        if (sample == null || sample.timestamp() == null || sample.queueDepth() < 0) {
            return ValidationResult.invalid(FailureReason.INVALID_PAYLOAD, "Missing timestamp or negative queue depth");
        }
        if (sample.status() != null && !"available".equalsIgnoreCase(sample.status())) {
            return ValidationResult.invalid(FailureReason.HTTP_ERROR, "Metric source reported status: " + sample.status());
        }

        long ageMillis = Duration.between(sample.timestamp(), now).toMillis();
        if (ageMillis > config.staleAgeThresholdMillis()) {
            return ValidationResult.invalid(
                    FailureReason.STALE_METRIC,
                    "Metric timestamp age " + ageMillis + "ms exceeded threshold " + config.staleAgeThresholdMillis() + "ms"
            );
        }

        if (previousHealthySample != null) {
            boolean frozenSequence = sample.sequenceNumber() > 0
                    && previousHealthySample.sequenceNumber() > 0
                    && sample.sequenceNumber() == previousHealthySample.sequenceNumber()
                    && sample.timestamp().equals(previousHealthySample.timestamp());
            if (frozenSequence) {
                return ValidationResult.invalid(
                        FailureReason.STALE_METRIC,
                        "Metric sequence number and timestamp remained frozen at seq=" + sample.sequenceNumber()
                );
            }

            // Detect abrupt zero-collapse: queue depth drops instantaneously from >= threshold to 0
            if (sample.queueDepth() == 0
                    && previousHealthySample.queueDepth() >= config.falseZeroDropThreshold()
                    && consecutiveZeroAfterLoadCount < config.falseZeroConfirmationPolls()) {
                return ValidationResult.invalid(
                        FailureReason.FALSE_ZERO_ANOMALY,
                        "Sudden drop from queueDepth=" + previousHealthySample.queueDepth()
                                + " to 0 without gradual drain (suspect false-zero metric)"
                );
            }
        }

        return ValidationResult.ok();
    }

    public record ValidationResult(boolean valid, FailureReason failureReason, String reasonMessage) {
        public static ValidationResult ok() {
            return new ValidationResult(true, FailureReason.NONE, "Metric sample is fresh and valid");
        }

        public static ValidationResult invalid(FailureReason reason, String message) {
            return new ValidationResult(false, reason, message);
        }
    }
}
