package com.eventdriven.workload.metricsource.exception;

import com.eventdriven.workload.metricsource.dto.MetricErrorResponse;
import com.eventdriven.workload.metricsource.service.MetricSourceState;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final MetricSourceState state;

    public GlobalExceptionHandler(MetricSourceState state) {
        this.state = state;
    }

    @ExceptionHandler(MetricSourceUnavailableException.class)
    public ResponseEntity<MetricErrorResponse> handleUnavailable(
            MetricSourceUnavailableException ex,
            HttpServletRequest request
    ) {
        log.warn("event=metric_source_unavailable path={} message={}", request.getRequestURI(), ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new MetricErrorResponse(
                HttpStatus.SERVICE_UNAVAILABLE.value(),
                "Service Unavailable",
                ex.getMessage(),
                request.getRequestURI(),
                state.getFailureStartedAt(),
                state.now()
        ));
    }

    @ExceptionHandler(InvalidMetricValueException.class)
    public ResponseEntity<MetricErrorResponse> handleInvalidMetric(
            InvalidMetricValueException ex,
            HttpServletRequest request
    ) {
        log.error("event=invalid_metric_value path={} message={}", request.getRequestURI(), ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new MetricErrorResponse(
                HttpStatus.SERVICE_UNAVAILABLE.value(),
                "Invalid Metric Value",
                ex.getMessage(),
                request.getRequestURI(),
                state.getFailureStartedAt(),
                state.now()
        ));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<MetricErrorResponse> handleUnexpected(
            Exception ex,
            HttpServletRequest request
    ) {
        log.error("event=unexpected_error path={} error={}", request.getRequestURI(), ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(new MetricErrorResponse(
                HttpStatus.INTERNAL_SERVER_ERROR.value(),
                "Internal Server Error",
                "Unexpected error reading queue metrics",
                request.getRequestURI(),
                state.getFailureStartedAt(),
                state.now()
        ));
    }
}
