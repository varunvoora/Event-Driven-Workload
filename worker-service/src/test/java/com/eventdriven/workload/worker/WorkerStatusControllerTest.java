package com.eventdriven.workload.worker;

import com.eventdriven.workload.worker.controller.WorkerStatusController;
import com.eventdriven.workload.worker.dto.HealthResponse;
import com.eventdriven.workload.worker.dto.WorkerStatsResponse;
import com.eventdriven.workload.worker.service.RedisJobConsumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(WorkerStatusController.class)
class WorkerStatusControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RedisJobConsumer consumer;

    @Test
    void exposesWorkerStatsAndHealthEndpoints() throws Exception {
        when(consumer.snapshot()).thenReturn(new WorkerStatsResponse(
                "worker-1",
                "jobs",
                true,
                true,
                14L,
                6L,
                1L,
                2L,
                3L,
                1,
                "job-14",
                500L,
                5000L,
                3,
                Instant.now()
        ));
        when(consumer.healthStatus())
                .thenReturn(new HealthResponse("UP", "worker-service", "worker-1", "UP", true, 14L, 6L, 1L, Instant.now()))
                .thenReturn(new HealthResponse("DEGRADED", "worker-service", "worker-1", "DOWN", true, 14L, -1L, 1L, Instant.now()));

        mockMvc.perform(get("/api/worker/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completedJobs").value(14))
                .andExpect(jsonPath("$.pendingJobs").value(6))
                .andExpect(jsonPath("$.failedJobs").value(1))
                .andExpect(jsonPath("$.duplicatesSkipped").value(3));

        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DEGRADED"));
    }
}
