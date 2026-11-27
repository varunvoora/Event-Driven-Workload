package com.eventdriven.workload.metricsource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.concurrent.atomic.AtomicLong;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class MetricSourceIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private StringRedisTemplate redisTemplate;

    private ListOperations<String, String> listOperations;
    private final AtomicLong depth = new AtomicLong(15L);

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        listOperations = mock(ListOperations.class);
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.size("jobs")).thenAnswer(inv -> depth.get());
        when(redisTemplate.execute(ArgumentMatchers.<RedisCallback<String>>any())).thenReturn("PONG");
        mockMvc.perform(post("/api/fault/reset")).andExpect(status().isOk());
    }

    @Test
    void endToEndNormalFault503RedisOutageAndRecoveryFlow() throws Exception {
        // 1. Normal availability
        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/api/v1/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.queueDepth").value(15));

        // 2. Enable fault -> 503 and failureStartedAt recorded
        mockMvc.perform(post("/api/fault/enable"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.failureMode").value(true))
                .andExpect(jsonPath("$.failureStartedAt").isNotEmpty());

        mockMvc.perform(get("/api/v1/stats"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.failureStartedAt").isNotEmpty())
                .andExpect(jsonPath("$.queueDepth").doesNotExist());

        // 3. Disable fault -> recovery time recorded and live backlog visible
        depth.set(37L);
        mockMvc.perform(post("/api/fault/disable"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.failureMode").value(false))
                .andExpect(jsonPath("$.lastRecoveredAt").isNotEmpty());

        mockMvc.perform(get("/api/fault/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.failureStartedAt").isNotEmpty())
                .andExpect(jsonPath("$.lastRecoveredAt").isNotEmpty())
                .andExpect(jsonPath("$.lastOutageDurationMs").isNumber());

        mockMvc.perform(get("/api/v1/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.queueDepth").value(37));

        // 4. Redis outage -> HTTP 503 without returning 0
        when(listOperations.size("jobs")).thenThrow(new RedisConnectionFailureException("Redis down"));
        mockMvc.perform(get("/api/v1/stats"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.queueDepth").doesNotExist());
    }
}
