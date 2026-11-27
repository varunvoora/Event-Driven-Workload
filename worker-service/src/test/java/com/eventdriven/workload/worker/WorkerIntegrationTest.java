package com.eventdriven.workload.worker;

import com.eventdriven.workload.core.model.WorkloadJob;
import com.eventdriven.workload.worker.service.RedisJobConsumer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "worker.auto-start=false",
        "worker.processing-delay-ms=20",
        "worker.job-timeout-ms=500",
        "worker.max-retries=2",
        "worker.concurrency=2"
})
@AutoConfigureMockMvc
class WorkerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RedisJobConsumer consumer;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private StringRedisTemplate redisTemplate;

    private final Queue<String> queue = new ConcurrentLinkedQueue<>();
    private final Queue<String> dlq = new ConcurrentLinkedQueue<>();
    private final Set<String> processedKeys = ConcurrentHashMap.newKeySet();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        queue.clear();
        dlq.clear();
        processedKeys.clear();

        ListOperations<String, String> listOps = mock(ListOperations.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(redisTemplate.execute(ArgumentMatchers.<RedisCallback<String>>any())).thenReturn("PONG");

        when(listOps.leftPop(eq("jobs"), any(Duration.class))).thenAnswer(inv -> queue.poll());
        when(listOps.rightPush(eq("jobs"), anyString())).thenAnswer(inv -> {
            queue.add(inv.getArgument(1));
            return (long) queue.size();
        });
        when(listOps.rightPush(eq("jobs:dlq"), anyString())).thenAnswer(inv -> {
            dlq.add(inv.getArgument(1));
            return (long) dlq.size();
        });
        when(listOps.size("jobs")).thenAnswer(inv -> (long) queue.size());

        when(redisTemplate.hasKey(anyString())).thenAnswer(inv -> processedKeys.contains(inv.getArgument(0)));
        when(redisTemplate.delete(anyString())).thenAnswer(inv -> processedKeys.remove(inv.getArgument(0)));
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenAnswer(inv ->
                processedKeys.add(inv.getArgument(0))
        );
    }

    @Test
    void processesQueuedJobsWithDeduplicationRetriesAndLiveStatsWithoutMetricSource() throws Exception {
        queue.add(objectMapper.writeValueAsString(new WorkloadJob("job-a", Instant.now(), Map.of(), 1)));
        queue.add(objectMapper.writeValueAsString(new WorkloadJob("job-a", Instant.now(), Map.of(), 1))); // duplicate
        queue.add(objectMapper.writeValueAsString(new WorkloadJob("job-b", Instant.now(), Map.of("simulateFailure", true), 1)));
        queue.add(objectMapper.writeValueAsString(new WorkloadJob("job-c", Instant.now(), Map.of(), 1)));

        // Process queued items sequentially via async method to verify all outcomes deterministically
        assertThat(consumer.pollAndProcessAsync().get()).isEqualTo(RedisJobConsumer.JobOutcome.COMPLETED);
        assertThat(consumer.pollAndProcessAsync().get()).isEqualTo(RedisJobConsumer.JobOutcome.DUPLICATE_SKIPPED);
        assertThat(consumer.pollAndProcessAsync().get()).isEqualTo(RedisJobConsumer.JobOutcome.RETRIED);
        assertThat(consumer.pollAndProcessAsync().get()).isEqualTo(RedisJobConsumer.JobOutcome.COMPLETED);
        // Retried job-b (attempt=2) now pops and exhausts retries -> DLQ
        assertThat(consumer.pollAndProcessAsync().get()).isEqualTo(RedisJobConsumer.JobOutcome.FAILED_DLQ);

        assertThat(queue).isEmpty();
        assertThat(dlq).hasSize(1);

        mockMvc.perform(get("/api/worker/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completedJobs").value(2))
                .andExpect(jsonPath("$.pendingJobs").value(0))
                .andExpect(jsonPath("$.failedJobs").value(1))
                .andExpect(jsonPath("$.retriedJobs").value(1))
                .andExpect(jsonPath("$.duplicatesSkipped").value(1));

        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.completedJobs").value(2));
    }
}
