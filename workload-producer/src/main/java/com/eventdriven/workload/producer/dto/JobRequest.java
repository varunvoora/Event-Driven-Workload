package com.eventdriven.workload.producer.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import java.util.Map;

public record JobRequest(
        @Size(max = 64, message = "jobType must not exceed 64 characters")
        String jobType,
        @Min(value = 1, message = "priority must be >= 1")
        @Max(value = 10, message = "priority must be <= 10")
        Integer priority,
        @Size(max = 50, message = "payload cannot contain more than 50 entries")
        Map<String, Object> payload
) {
}
