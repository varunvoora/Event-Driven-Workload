package com.eventdriven.workload.worker;

import com.eventdriven.workload.worker.config.WorkerProperties;
import com.eventdriven.workload.worker.service.JobIdempotencyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JobIdempotencyServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private WorkerProperties properties;
    private JobIdempotencyService idempotencyService;

    @BeforeEach
    void setUp() {
        properties = new WorkerProperties();
        properties.setProcessedKeyPrefix("jobs:processed:");
        properties.setIdempotencyTtlSeconds(3600L);
        idempotencyService = new JobIdempotencyService(redisTemplate, properties);
    }

    @Test
    void detectsDuplicatesFromRedisAndPersistsProcessedMarker() {
        when(redisTemplate.hasKey("jobs:processed:job-1")).thenReturn(false);
        when(redisTemplate.hasKey("jobs:processed:job-remote")).thenReturn(true);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        assertThat(idempotencyService.isProcessed("job-1")).isFalse();
        assertThat(idempotencyService.isProcessed("job-remote")).isTrue();

        idempotencyService.markProcessed("job-1", "worker-a");
        verify(valueOperations).setIfAbsent("jobs:processed:job-1", "worker-a", Duration.ofSeconds(3600L));
        assertThat(idempotencyService.isProcessed("job-1")).isTrue();
    }

    @Test
    void fallsBackToLocalSetWhenRedisIsUnavailable() {
        when(redisTemplate.opsForValue()).thenThrow(new RedisConnectionFailureException("down"));

        idempotencyService.markProcessed("job-local", "worker-a");
        assertThat(idempotencyService.isProcessed("job-local")).isTrue();
    }
}
