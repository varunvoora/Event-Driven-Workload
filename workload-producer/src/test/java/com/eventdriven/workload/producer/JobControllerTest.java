package com.eventdriven.workload.producer;

import com.eventdriven.workload.producer.controller.HealthController;
import com.eventdriven.workload.producer.controller.JobController;
import com.eventdriven.workload.producer.dto.BatchJobSubmissionResponse;
import com.eventdriven.workload.producer.dto.HealthResponse;
import com.eventdriven.workload.producer.dto.JobSubmissionResponse;
import com.eventdriven.workload.producer.dto.QueueStatsResponse;
import com.eventdriven.workload.producer.exception.GlobalExceptionHandler;
import com.eventdriven.workload.producer.exception.RedisUnavailableException;
import com.eventdriven.workload.producer.service.WorkloadProducerService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({JobController.class, HealthController.class})
@Import(GlobalExceptionHandler.class)
class JobControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private WorkloadProducerService producerService;

    @Test
    void exposesApiJobsBatchStatsAndHealthEndpoints() throws Exception {
        when(producerService.submitJob(any()))
                .thenReturn(new JobSubmissionResponse("job-1", "jobs", 1L, Instant.now()));
        when(producerService.submitBatchJobs(any()))
                .thenReturn(new BatchJobSubmissionResponse(25, List.of("j1", "j2"), "jobs", 26L, Instant.now()));
        when(producerService.getStats())
                .thenReturn(new QueueStatsResponse("workload-producer", "jobs", 26L, 26L, "UP", Instant.now()));
        when(producerService.getHealth())
                .thenReturn(new HealthResponse("UP", "workload-producer", "UP", "jobs", Instant.now()));

        mockMvc.perform(post("/api/jobs").contentType(MediaType.APPLICATION_JSON).content("{\"priority\":5}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.jobId").value("job-1"))
                .andExpect(jsonPath("$.queueDepth").value(1));

        mockMvc.perform(post("/api/jobs/batch").contentType(MediaType.APPLICATION_JSON).content("{\"count\":25}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.jobsCreated").value(25))
                .andExpect(jsonPath("$.queueDepth").value(26));

        mockMvc.perform(get("/api/jobs/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentQueueDepth").value(26))
                .andExpect(jsonPath("$.redisStatus").value("UP"));

        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.redisStatus").value("UP"));
    }

    @Test
    void validatesRequestsAndHandlesRedisOutage() throws Exception {
        mockMvc.perform(post("/api/jobs/batch").contentType(MediaType.APPLICATION_JSON).content("{\"count\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Validation Failed"))
                .andExpect(jsonPath("$.fieldErrors.count").exists());

        mockMvc.perform(post("/api/jobs").contentType(MediaType.APPLICATION_JSON).content("{invalid-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Bad Request"));

        when(producerService.submitJob(any())).thenThrow(new RedisUnavailableException("Redis unavailable"));
        mockMvc.perform(post("/api/jobs").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("Service Unavailable"));
    }
}
