package com.eventdriven.workload.metricsource;

import com.eventdriven.workload.core.model.MetricSample;
import com.eventdriven.workload.metricsource.config.MetricSourceProperties;
import com.eventdriven.workload.metricsource.dto.HealthResponse;
import com.eventdriven.workload.metricsource.exception.InvalidMetricValueException;
import com.eventdriven.workload.metricsource.exception.MetricSourceUnavailableException;
import com.eventdriven.workload.metricsource.service.MetricSourceService;
import com.eventdriven.workload.metricsource.service.MetricSourceState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MetricSourceServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ListOperations<String, String> listOperations;

    private MetricSourceState state;
    private MetricSourceService service;

    @BeforeEach
    void setUp() {
        MetricSourceProperties properties = new MetricSourceProperties();
        properties.setQueueKey("jobs");
        properties.setDefaultStaleAgeSeconds(60L);
        state = new MetricSourceState(properties);
        service = new MetricSourceService(redisTemplate, properties, state);
    }

    @Test
    void reportsNormalLiveQueueDepthAndHealth() {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.size("jobs")).thenReturn(28L);
        when(redisTemplate.execute(ArgumentMatchers.<RedisCallback<String>>any())).thenReturn("PONG");

        MetricSample normal = service.readQueueDepth();
        assertThat(normal.queueDepth()).isEqualTo(28L);
        assertThat(normal.status()).isEqualTo("available");
        assertThat(normal.simulatedStale()).isFalse();
        assertThat(normal.simulatedFalseZero()).isFalse();

        HealthResponse health = service.checkHealth();
        assertThat(health.status()).isEqualTo("UP");
        assertThat(health.redisStatus()).isEqualTo("UP");
    }

    @Test
    void throwsUnavailableWhenRedisIsDownAndDoesNotSubstituteZero() {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.size("jobs")).thenThrow(new RedisConnectionFailureException("connection refused"));
        when(redisTemplate.execute(ArgumentMatchers.<RedisCallback<String>>any()))
                .thenThrow(new RedisConnectionFailureException("connection refused"));

        assertThatThrownBy(() -> service.readQueueDepth())
                .isInstanceOf(MetricSourceUnavailableException.class);

        HealthResponse health = service.checkHealth();
        assertThat(health.status()).isEqualTo("DEGRADED");
        assertThat(health.redisStatus()).isEqualTo("DOWN");
    }

    @Test
    void rejectsNullOrNegativeMetricValuesInsteadOfReturningZero() {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.size("jobs")).thenReturn(null).thenReturn(-3L);

        assertThatThrownBy(() -> service.readQueueDepth())
                .isInstanceOf(InvalidMetricValueException.class)
                .hasMessageContaining("refusing to substitute 0");

        assertThatThrownBy(() -> service.readQueueDepth())
                .isInstanceOf(InvalidMetricValueException.class)
                .hasMessageContaining("negative");
    }

    @Test
    void handlesFaultEnableDisableRecoveryAndSpecialSimulations() {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.size("jobs")).thenReturn(19L);

        MetricSample baseline = service.readQueueDepth();
        assertThat(baseline.queueDepth()).isEqualTo(19L);

        state.enableStale(60L);
        MetricSample stale = service.readQueueDepth();
        assertThat(stale.simulatedStale()).isTrue();
        assertThat(stale.timestamp()).isBefore(Instant.now().minusSeconds(30));
        state.disableStale();

        state.enableFalseZero();
        MetricSample falseZero = service.readQueueDepth();
        assertThat(falseZero.queueDepth()).isZero();
        assertThat(falseZero.simulatedFalseZero()).isTrue();
        state.disableFalseZero();

        state.enableFailure();
        assertThat(state.getFailureStartedAt()).isNotNull();
        assertThatThrownBy(() -> service.readQueueDepth())
                .isInstanceOf(MetricSourceUnavailableException.class);

        state.disableFailure();
        assertThat(state.getLastRecoveredAt()).isNotNull();
        MetricSample recovered = service.readQueueDepth();
        assertThat(recovered.queueDepth()).isEqualTo(19L);
    }

    @Test
    void supportsConcurrentMetricReadsSafelyWithMonotonicSequences() throws Exception {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.size("jobs")).thenReturn(42L);

        int threads = 12;
        int callsPerThread = 25;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        try {
            List<Callable<List<Long>>> tasks = java.util.stream.IntStream.range(0, threads)
                    .<Callable<List<Long>>>mapToObj(i -> () -> {
                        startGate.await();
                        return java.util.stream.IntStream.range(0, callsPerThread)
                                .mapToObj(j -> {
                                    MetricSample s = service.readQueueDepth();
                                    assertThat(s.queueDepth()).isEqualTo(42L);
                                    return s.sequenceNumber();
                                })
                                .toList();
                    })
                    .toList();

            List<Future<List<Long>>> futures = tasks.stream().map(pool::submit).toList();
            startGate.countDown();

            Set<Long> uniqueSequences = new HashSet<>();
            for (Future<List<Long>> future : futures) {
                uniqueSequences.addAll(future.get());
            }
            assertThat(uniqueSequences).hasSize(threads * callsPerThread);
        } finally {
            pool.shutdownNow();
        }
    }
}
