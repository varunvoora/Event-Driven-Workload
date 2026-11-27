package com.eventdriven.workload.metricsource.exception;

public class InvalidMetricValueException extends RuntimeException {
    public InvalidMetricValueException(String message) {
        super(message);
    }
}
