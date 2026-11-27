package com.eventdriven.workload.adapter.client;

import com.eventdriven.workload.core.model.FailureReason;
import com.eventdriven.workload.core.model.MetricSample;

public interface MetricSourceClient {

    FetchResult fetchQueueDepth();

    default HealthCheckResult checkHealth() {
        return new HealthCheckResult(true, "UP", "Health check assumed healthy");
    }

    record FetchResult(
            boolean success,
            MetricSample sample,
            FailureReason failureReason,
            String errorDetail
    ) {
        public static FetchResult ok(MetricSample sample) {
            return new FetchResult(true, sample, FailureReason.NONE, null);
        }

        public static FetchResult failure(FailureReason reason, String errorDetail) {
            return new FetchResult(false, null, reason, errorDetail);
        }
    }

    record HealthCheckResult(
            boolean healthy,
            String status,
            String detail
    ) {
    }
}
