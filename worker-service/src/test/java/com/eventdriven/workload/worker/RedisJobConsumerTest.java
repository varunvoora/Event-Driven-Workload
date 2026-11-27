package com.eventdriven.workload.worker;

import com.eventdriven.workload.core.model.WorkloadJob;
import com.eventdriven.workload.worker.config.WorkerProperties;
import com.eventdriven.workload.worker.dto.WorkerStatsResponse;
import com.eventdriven.workload.worker.service.JobIdempotencyService;
import com.eventdriven.workload.worker.service.JobProcessor;
import com.eventdriven.workload.worker.service.RedisJobConsumer;
import com.eventdriven.workload.worker.service.SimulatedJobProcessor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RedisJobConsumerTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ListOperations<String, String> listOperations;

    private ObjectMapper objectMapper;
    private WorkerProperties properties;
    private RedisJobConsumer activeConsumer;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        properties = new WorkerProperties();
        properties.setQueueKey("jobs");
        properties.setDeadLetterQueueKey("jobs:dlq");
        properties.setProcessingDelayMs(10L);
        properties.setJobTimeoutMs(500L);
        properties.setMaxRetries(2);
        properties.setConcurrency(2);
        properties.setPollTimeoutSeconds(1L);
        properties.setAutoStart(false);
    }

    @AfterEach
    void tearDown() {
        if (activeConsumer != null) {
            activeConsumer.stop();
        }
    }

    @Test
    void processesJobsAsynchronouslyAndPreventsDuplicates() throws Exception {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        String json1 = objectMapper.writeValueAsString(new WorkloadJob("job-101", Instant.now(), Map.of(), 1));
        String duplicateJson1 = objectMapper.writeValueAsString(new WorkloadJob("job-101", Instant.now(), Map.of(), 1));
        String json2 = objectMapper.writeValueAsString(new WorkloadJob("job-102", Instant.now(), Map.of(), 1));

        when(listOperations.leftPop("jobs", Duration.ofSeconds(1L)))
                .thenReturn(json1)
                .thenReturn(duplicateJson1)
                .thenReturn(json2)
                .thenReturn(null);
        when(listOperations.size("jobs")).thenReturn(0L);

        JobIdempotencyService idempotency = new JobIdempotencyService(redisTemplate, properties);
        activeConsumer = new RedisJobConsumer(
                redisTemplate,
                objectMapper,
                properties,
                new SimulatedJobProcessor(properties),
                idempotency
        );

        assertThat(activeConsumer.pollAndProcessAsync().get()).isEqualTo(RedisJobConsumer.JobOutcome.COMPLETED);
        assertThat(activeConsumer.pollAndProcessAsync().get()).isEqualTo(RedisJobConsumer.JobOutcome.DUPLICATE_SKIPPED);
        assertThat(activeConsumer.pollAndProcessAsync().get()).isEqualTo(RedisJobConsumer.JobOutcome.COMPLETED);
        assertThat(activeConsumer.pollAndProcessAsync().get()).isEqualTo(RedisJobConsumer.JobOutcome.EMPTY_POLL);

        WorkerStatsResponse stats = activeConsumer.snapshot();
        assertThat(stats.completedJobs()).isEqualTo(2L);
        assertThat(stats.duplicatesSkipped()).isEqualTo(1L);
        assertThat(stats.failedJobs()).isZero();
        assertThat(stats.lastJobId()).isEqualTo("job-102");
        assertThat(stats.redisConnected()).isTrue();
    }

    @Test
    void retriesTransientFailuresAndMovesExhaustedJobsToDlq() throws Exception {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        String attempt1 = objectMapper.writeValueAsString(new WorkloadJob("job-retry", Instant.now(), Map.of(), 1));
        String attempt2 = objectMapper.writeValueAsString(new WorkloadJob("job-retry", Instant.now(), Map.of(), 2));

        when(listOperations.leftPop("jobs", Duration.ofSeconds(1L)))
                .thenReturn(attempt1)
                .thenReturn(attempt2);

        AtomicInteger calls = new AtomicInteger(0);
        JobProcessor flakyProcessor = job -> {
            calls.incrementAndGet();
            throw new IllegalStateException("transient error");
        };

        JobIdempotencyService idempotency = new JobIdempotencyService(redisTemplate, properties);
        activeConsumer = new RedisJobConsumer(redisTemplate, objectMapper, properties, flakyProcessor, idempotency);

        // Attempt 1 fails -> re-queued to "jobs" with attempt=2
        assertThat(activeConsumer.pollAndProcessAsync().get()).isEqualTo(RedisJobConsumer.JobOutcome.RETRIED);
        ArgumentCaptor<String> requeuedCaptor = ArgumentCaptor.forClass(String.class);
        verify(listOperations).rightPush(eq("jobs"), requeuedCaptor.capture());
        WorkloadJob requeued = objectMapper.readValue(requeuedCaptor.getValue(), WorkloadJob.class);
        assertThat(requeued.attempt()).isEqualTo(2);

        // Attempt 2 fails (maxRetries=2 reached) -> moved to DLQ
        assertThat(activeConsumer.pollAndProcessAsync().get()).isEqualTo(RedisJobConsumer.JobOutcome.FAILED_DLQ);
        verify(listOperations, times(1)).rightPush(eq("jobs:dlq"), org.mockito.ArgumentMatchers.anyString());

        WorkerStatsResponse stats = activeConsumer.snapshot();
        assertThat(calls.get()).isEqualTo(2);
        assertThat(stats.retriedJobs()).isEqualTo(1L);
        assertThat(stats.failedJobs()).isEqualTo(1L);
        assertThat(stats.completedJobs()).isZero();
    }

    @Test
    void enforcesTimeoutAndRetriesTimedOutJob() throws Exception {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        properties.setJobTimeoutMs(80L);
        properties.setMaxRetries(2);

        String slowJob = objectMapper.writeValueAsString(new WorkloadJob("job-slow", Instant.now(), Map.of("sleepMs", 400), 1));
        when(listOperations.leftPop("jobs", Duration.ofSeconds(1L))).thenReturn(slowJob);

        JobIdempotencyService idempotency = new JobIdempotencyService(redisTemplate, properties);
        activeConsumer = new RedisJobConsumer(
                redisTemplate,
                objectMapper,
                properties,
                new SimulatedJobProcessor(properties),
                idempotency
        );

        assertThat(activeConsumer.pollAndProcessAsync().get()).isEqualTo(RedisJobConsumer.JobOutcome.RETRIED);
        assertThat(activeConsumer.snapshot().retriedJobs()).isEqualTo(1L);
        verify(listOperations).rightPush(eq("jobs"), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void startsAndStopsGracefullyWithoutHanging() {
        org.mockito.Mockito.lenient().when(redisTemplate.opsForList()).thenReturn(listOperations);
        org.mockito.Mockito.lenient().when(listOperations.leftPop("jobs", Duration.ofSeconds(1L))).thenReturn(null);

        properties.setAutoStart(true);
        properties.setShutdownAwaitMs(2000L);
        activeConsumer = new RedisJobConsumer(
                redisTemplate,
                objectMapper,
                properties,
                new SimulatedJobProcessor(properties),
                new JobIdempotencyService(redisTemplate, properties)
        );

        activeConsumer.start();
        assertThat(activeConsumer.isRunning()).isTrue();
        activeConsumer.stop();
        assertThat(activeConsumer.isRunning()).isFalse();
    }
}
