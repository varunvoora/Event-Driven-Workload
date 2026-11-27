package com.eventdriven.workload.producer;

import com.eventdriven.workload.producer.config.ProducerProperties;
import com.eventdriven.workload.producer.exception.RedisUnavailableException;
import com.eventdriven.workload.producer.repository.RedisJobQueueRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.List;

import org.mockito.ArgumentMatchers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RedisJobQueueRepositoryTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ListOperations<String, String> listOperations;

    private RedisJobQueueRepository repository;

    @BeforeEach
    void setUp() {
        ProducerProperties properties = new ProducerProperties();
        properties.setQueueKey("jobs");
        repository = new RedisJobQueueRepository(redisTemplate, properties);
    }

    @Test
    void enqueuesSingleAndBatchItemsAndReadsDepth() {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.rightPush("jobs", "{\"jobId\":\"1\"}")).thenReturn(1L);
        when(listOperations.rightPushAll("jobs", List.of("a", "b"))).thenReturn(3L);
        when(listOperations.size("jobs")).thenReturn(3L);

        assertThat(repository.enqueue("{\"jobId\":\"1\"}")).isEqualTo(1L);
        assertThat(repository.enqueueBatch(List.of("a", "b"))).isEqualTo(3L);
        assertThat(repository.getQueueDepth()).isEqualTo(3L);
    }

    @Test
    void wrapsRedisFailureInRedisUnavailableException() {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.rightPush("jobs", "payload"))
                .thenThrow(new RedisConnectionFailureException("Connection refused"));

        assertThatThrownBy(() -> repository.enqueue("payload"))
                .isInstanceOf(RedisUnavailableException.class)
                .hasMessageContaining("Redis unavailable");
    }

    @Test
    void checksRedisPingHealth() {
        when(redisTemplate.execute(ArgumentMatchers.<RedisCallback<String>>any())).thenReturn("PONG");
        assertThat(repository.isHealthy()).isTrue();

        when(redisTemplate.execute(ArgumentMatchers.<RedisCallback<String>>any()))
                .thenThrow(new RedisConnectionFailureException("down"));
        assertThat(repository.isHealthy()).isFalse();
    }
}
