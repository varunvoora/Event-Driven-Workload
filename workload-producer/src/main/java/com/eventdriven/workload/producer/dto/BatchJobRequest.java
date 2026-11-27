package com.eventdriven.workload.producer.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.Map;

public record BatchJobRequest(
        @NotNull(message = "count is required")
        @Min(value = 1, message = "count must be at least 1")
        @Max(value = 1000, message = "count must not exceed 1000")
        Integer count,
        @Size(max = 64, message = "jobType must not exceed 64 characters")
        String jobType,
        @Size(max = 50, message = "payload cannot contain more than 50 entries")
        Map<String, Object> payload
) {
}
