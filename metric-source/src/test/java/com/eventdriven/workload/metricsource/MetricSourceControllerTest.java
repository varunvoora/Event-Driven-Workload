package com.eventdriven.workload.metricsource;

import com.eventdriven.workload.core.model.MetricSample;
import com.eventdriven.workload.metricsource.controller.MetricSourceController;
import com.eventdriven.workload.metricsource.dto.HealthResponse;
import com.eventdriven.workload.metricsource.exception.GlobalExceptionHandler;
import com.eventdriven.workload.metricsource.exception.InvalidMetricValueException;
import com.eventdriven.workload.metricsource.exception.MetricSourceUnavailableException;
import com.eventdriven.workload.metricsource.service.MetricSourceService;
import com.eventdriven.workload.metricsource.service.MetricSourceState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(MetricSourceController.class)
@Import({MetricSourceState.class, GlobalExceptionHandler.class})
class MetricSourceControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MetricSourceService metricSourceService;

    @Test
    void exposesStatsHealthAndFaultControlEndpoints() throws Exception {
        when(metricSourceService.checkHealth())
                .thenReturn(new HealthResponse("UP", "metric-source", "UP", false, "jobs", Instant.now()))
                .thenReturn(new HealthResponse("DEGRADED", "metric-source", "UP", true, "jobs", Instant.now()));

        when(metricSourceService.readQueueDepth())
                .thenReturn(new MetricSample(25L, Instant.now(), "available", 1L, false, false))
                .thenThrow(new MetricSourceUnavailableException("Metric source unavailable"))
                .thenThrow(new InvalidMetricValueException("Invalid negative queue depth"));

        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.redisStatus").value("UP"));

        mockMvc.perform(get("/api/v1/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.queueDepth").value(25))
                .andExpect(jsonPath("$.queueDepth").isNumber());

        mockMvc.perform(post("/api/fault/enable"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.failureMode").value(true))
                .andExpect(jsonPath("$.failureStartedAt").isNotEmpty());

        mockMvc.perform(get("/api/fault/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.failureMode").value(true));

        mockMvc.perform(get("/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DEGRADED"));

        mockMvc.perform(get("/api/v1/stats"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.queueDepth").doesNotExist());

        mockMvc.perform(get("/api/v1/stats"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("Invalid Metric Value"))
                .andExpect(jsonPath("$.queueDepth").doesNotExist());

        mockMvc.perform(post("/api/fault/disable"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.failureMode").value(false))
                .andExpect(jsonPath("$.lastRecoveredAt").isNotEmpty());

        mockMvc.perform(post("/failure/malformed/enable"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.malformedMode").value(true));

        mockMvc.perform(get("/api/v1/stats"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string("{\"queueDepth\":\"malformed-nan\",\"timestamp\":"));

        mockMvc.perform(post("/failure/malformed/disable"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.malformedMode").value(false));
    }
}
