package com.eventdriven.workload.worker;

import com.eventdriven.workload.core.model.WorkloadJob;
import com.eventdriven.workload.worker.config.WorkerProperties;
import com.eventdriven.workload.worker.dto.WorkerStatsResponse;
import com.eventdriven.workload.worker.service.JobIdempotencyService;
import com.eventdriven.workload.worker.service.JobProcessor;
import com.eventdriven.workload.worker.service.RedisJobConsumer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Verifies NT-4 concurrency, timeout, and retry safety in {@link RedisJobConsumer} and {@link JobIdempotencyService}.
 */
@ExtendWith(MockitoExtension.class)
class NegativeConcurrencyRetryTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ListOperations<String, String> listOperations;

    private ObjectMapper objectMapper;
    private WorkerProperties properties;
    private RedisJobConsumer consumer;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        properties = new WorkerProperties();
        properties.setQueueKey("jobs");
        properties.setDeadLetterQueueKey("jobs:dlq");
        properties.setProcessedKeyPrefix("jobs:processed:");
        properties.setProcessingDelayMs(20L);
        properties.setJobTimeoutMs(300L);
        properties.setMaxRetries(2);
        properties.setConcurrency(4);
        properties.setPollTimeoutSeconds(1L);
        properties.setAutoStart(false);
    }

    @AfterEach
    void tearDown() {
        if (consumer != null) {
            consumer.stop();
        }
    }

    @Test
    void blocksConcurrentDuplicateDeliveryWhileAllowingRetryAfterTimeout() throws Exception {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.size("jobs")).thenReturn(0L);

        String dupA1 = objectMapper.writeValueAsString(new WorkloadJob("nt4-dup-a", Instant.now(), Map.of(), 1));
        String dupA2 = objectMapper.writeValueAsString(new WorkloadJob("nt4-dup-a", Instant.now(), Map.of(), 1));
        String timeoutRetry1 = objectMapper.writeValueAsString(new WorkloadJob("nt4-timeout-b", Instant.now(), Map.of(), 1));
        String timeoutRetry2 = objectMapper.writeValueAsString(new WorkloadJob("nt4-timeout-b", Instant.now(), Map.of(), 2));

        when(listOperations.leftPop("jobs", Duration.ofSeconds(1L)))
                .thenReturn(dupA1, dupA2, timeoutRetry1, timeoutRetry2, null);

        Map<String, AtomicInteger> executionsPerJob = new ConcurrentHashMap<>();
        JobProcessor deterministicProcessor = job -> {
            executionsPerJob.computeIfAbsent(job.jobId(), k -> new AtomicInteger()).incrementAndGet();
            if ("nt4-dup-a".equals(job.jobId())) {
                Thread.sleep(60L);
                return;
            }
            if ("nt4-timeout-b".equals(job.jobId()) && job.attempt() == 1) {
                Thread.sleep(700L); // exceeds 300ms timeout on attempt 1
                return;
            }
            Thread.sleep(15L); // succeeds on retry attempt 2
        };

        JobIdempotencyService idempotency = new JobIdempotencyService(redisTemplate, properties);
        consumer = new RedisJobConsumer(redisTemplate, objectMapper, properties, deterministicProcessor, idempotency);

        CompletableFuture<RedisJobConsumer.JobOutcome> f1 = consumer.pollAndProcessAsync();
        CompletableFuture<RedisJobConsumer.JobOutcome> f2 = consumer.pollAndProcessAsync();
        CompletableFuture<RedisJobConsumer.JobOutcome> f3 = consumer.pollAndProcessAsync();

        List<RedisJobConsumer.JobOutcome> initialOutcomes = List.of(f1.join(), f2.join(), f3.join());
        RedisJobConsumer.JobOutcome retryOutcome = consumer.pollAndProcessAsync().join();

        List<RedisJobConsumer.JobOutcome> allOutcomes = new ArrayList<>(initialOutcomes);
        allOutcomes.add(retryOutcome);

        WorkerStatsResponse stats = consumer.snapshot();
        assertThat(allOutcomes).containsExactlyInAnyOrder(
                RedisJobConsumer.JobOutcome.COMPLETED,
                RedisJobConsumer.JobOutcome.DUPLICATE_SKIPPED,
                RedisJobConsumer.JobOutcome.RETRIED,
                RedisJobConsumer.JobOutcome.COMPLETED
        );
        assertThat(executionsPerJob.get("nt4-dup-a").get()).isEqualTo(1);
        assertThat(executionsPerJob.get("nt4-timeout-b").get()).isEqualTo(2); // 1 timeout + 1 successful retry
        assertThat(stats.completedJobs()).isEqualTo(2L);
        assertThat(stats.duplicatesSkipped()).isEqualTo(1L);
        assertThat(stats.retriedJobs()).isEqualTo(1L);
        assertThat(stats.failedJobs()).isZero();
    }
}
