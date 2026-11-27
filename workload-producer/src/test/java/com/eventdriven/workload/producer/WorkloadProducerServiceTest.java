package com.eventdriven.workload.producer;

import com.eventdriven.workload.producer.config.ProducerProperties;
import com.eventdriven.workload.producer.dto.BatchJobRequest;
import com.eventdriven.workload.producer.dto.BatchJobSubmissionResponse;
import com.eventdriven.workload.producer.dto.HealthResponse;
import com.eventdriven.workload.producer.dto.JobRequest;
import com.eventdriven.workload.producer.dto.JobSubmissionResponse;
import com.eventdriven.workload.producer.dto.QueueStatsResponse;
import com.eventdriven.workload.producer.exception.InvalidJobRequestException;
import com.eventdriven.workload.producer.exception.RedisUnavailableException;
import com.eventdriven.workload.producer.repository.JobQueueRepository;
import com.eventdriven.workload.producer.service.WorkloadProducerService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashSet;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkloadProducerServiceTest {

    @Mock
    private JobQueueRepository queueRepository;

    private WorkloadProducerService service;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        ProducerProperties props = new ProducerProperties();
        props.setQueueKey("jobs");
        props.setMaxBatchSize(100);
        service = new WorkloadProducerService(queueRepository, mapper, props);
    }

    @Test
    void submitsSingleJobWithUniqueUuidAndUpdatesStats() {
        when(queueRepository.enqueue(anyString())).thenReturn(1L);
        when(queueRepository.getQueueDepth()).thenReturn(1L);

        JobSubmissionResponse response = service.submitJob(
                new JobRequest("resize", 5, Map.of("width", 1024))
        );

        assertThat(UUID.fromString(response.jobId())).isNotNull();
        assertThat(response.queueKey()).isEqualTo("jobs");
        assertThat(response.queueDepth()).isEqualTo(1L);

        QueueStatsResponse stats = service.getStats();
        assertThat(stats.totalJobsSubmitted()).isEqualTo(1L);
        assertThat(stats.currentQueueDepth()).isEqualTo(1L);
        assertThat(stats.redisStatus()).isEqualTo("UP");
    }

    @Test
    void submitsBatchWithDistinctUuids() {
        when(queueRepository.enqueueBatch(anyList())).thenReturn(25L);

        BatchJobSubmissionResponse response = service.submitBatchJobs(
                new BatchJobRequest(25, "batch-task", Map.of("region", "local"))
        );

        assertThat(response.jobsCreated()).isEqualTo(25);
        assertThat(response.jobIds()).hasSize(25);
        assertThat(new HashSet<>(response.jobIds())).hasSize(25);
        assertThat(response.queueDepth()).isEqualTo(25L);
        verify(queueRepository).enqueueBatch(anyList());
    }

    @Test
    void rejectsBatchExceedingConfiguredMaxSize() {
        assertThatThrownBy(() -> service.submitBatchJobs(new BatchJobRequest(500, "x", Map.of())))
                .isInstanceOf(InvalidJobRequestException.class);
    }

    @Test
    void reportsDegradedHealthAndStatsWhenRedisIsDown() {
        when(queueRepository.isHealthy()).thenReturn(false);
        when(queueRepository.getQueueDepth()).thenThrow(new RedisUnavailableException("down"));

        HealthResponse health = service.getHealth();
        assertThat(health.status()).isEqualTo("DEGRADED");
        assertThat(health.redisStatus()).isEqualTo("DOWN");

        QueueStatsResponse stats = service.getStats();
        assertThat(stats.redisStatus()).isEqualTo("DOWN");
        assertThat(stats.currentQueueDepth()).isEqualTo(-1L);
    }
}
