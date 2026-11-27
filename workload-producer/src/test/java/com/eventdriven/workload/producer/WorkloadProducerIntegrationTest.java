package com.eventdriven.workload.producer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class WorkloadProducerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private StringRedisTemplate redisTemplate;

    private final List<String> simulatedQueue = new ArrayList<>();

    @BeforeEach
    void setUp() {
        simulatedQueue.clear();
        @SuppressWarnings("unchecked")
        ListOperations<String, String> listOps = mock(ListOperations.class);
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(redisTemplate.execute(any(RedisCallback.class))).thenReturn("PONG");

        when(listOps.rightPush(eq("jobs"), anyString())).thenAnswer(invocation -> {
            simulatedQueue.add(invocation.getArgument(1));
            return (long) simulatedQueue.size();
        });
        when(listOps.rightPushAll(eq("jobs"), anyList())).thenAnswer(invocation -> {
            List<String> items = invocation.getArgument(1);
            simulatedQueue.addAll(items);
            return (long) simulatedQueue.size();
        });
        when(listOps.size("jobs")).thenAnswer(invocation -> (long) simulatedQueue.size());
    }

    @Test
    void fullControllerServiceRepositoryFlowEnqueuesAndReportsStats() throws Exception {
        mockMvc.perform(post("/api/jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobType\":\"pdf-export\",\"priority\":3,\"payload\":{\"doc\":1}}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.queueDepth").value(1));

        mockMvc.perform(post("/api/jobs/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"count\":10,\"jobType\":\"bulk-import\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.jobsCreated").value(10))
                .andExpect(jsonPath("$.jobIds.length()").value(10))
                .andExpect(jsonPath("$.queueDepth").value(11));

        assertThat(simulatedQueue).hasSize(11);

        mockMvc.perform(get("/api/jobs/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentQueueDepth").value(11))
                .andExpect(jsonPath("$.redisStatus").value("UP"));

        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
