package com.eventdriven.workload.metricsource.exception;

public class MetricSourceUnavailableException extends RuntimeException {
    public MetricSourceUnavailableException(String message) {
        super(message);
    }

    public MetricSourceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
