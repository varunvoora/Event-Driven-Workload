package com.eventdriven.workload.producer.service;

import com.eventdriven.workload.core.model.WorkloadJob;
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
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class WorkloadProducerService {

    private static final Logger log = LoggerFactory.getLogger(WorkloadProducerService.class);

    private final JobQueueRepository queueRepository;
    private final ObjectMapper objectMapper;
    private final ProducerProperties properties;
    private final AtomicLong totalJobsSubmitted = new AtomicLong(0);

    public WorkloadProducerService(
            JobQueueRepository queueRepository,
            ObjectMapper objectMapper,
            ProducerProperties properties
    ) {
        this.queueRepository = queueRepository;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    public JobSubmissionResponse submitJob(JobRequest request) {
        Instant now = Instant.now();
        String jobId = UUID.randomUUID().toString();
        Map<String, Object> enrichedPayload = buildPayload(
                request != null ? request.jobType() : null,
                request != null ? request.priority() : null,
                request != null ? request.payload() : null,
                false
        );

        WorkloadJob job = new WorkloadJob(jobId, now, enrichedPayload, 1);
        String serialized = serialize(job);

        try (MDC.MDCCloseable ignored = MDC.putCloseable("jobId", jobId)) {
            long queueDepth = queueRepository.enqueue(serialized);
            long total = totalJobsSubmitted.incrementAndGet();
            log.info("event=job_enqueued queueKey={} queueDepth={} totalSubmitted={}",
                    properties.getQueueKey(), queueDepth, total);
            return new JobSubmissionResponse(jobId, properties.getQueueKey(), queueDepth, now);
        }
    }

    public BatchJobSubmissionResponse submitBatchJobs(BatchJobRequest request) {
        if (request == null || request.count() == null) {
            throw new InvalidJobRequestException("Batch job request and count are required");
        }
        int requestedCount = request.count();
        if (requestedCount < 1 || requestedCount > properties.getMaxBatchSize()) {
            throw new InvalidJobRequestException(
                    "Batch count must be between 1 and " + properties.getMaxBatchSize()
            );
        }

        Instant now = Instant.now();
        String batchId = UUID.randomUUID().toString();
        Map<String, Object> basePayload = buildPayload(request.jobType(), null, request.payload(), true);

        List<String> jobIds = new ArrayList<>(requestedCount);
        List<String> serializedJobs = new ArrayList<>(requestedCount);

        for (int i = 0; i < requestedCount; i++) {
            String jobId = UUID.randomUUID().toString();
            jobIds.add(jobId);
            serializedJobs.add(serialize(new WorkloadJob(jobId, now, basePayload, 1)));
        }

        try (MDC.MDCCloseable ignored = MDC.putCloseable("batchId", batchId)) {
            long queueDepth = queueRepository.enqueueBatch(serializedJobs);
            long total = totalJobsSubmitted.addAndGet(requestedCount);
            log.info("event=batch_enqueued count={} queueKey={} queueDepth={} totalSubmitted={}",
                    requestedCount, properties.getQueueKey(), queueDepth, total);
            return new BatchJobSubmissionResponse(
                    requestedCount,
                    List.copyOf(jobIds),
                    properties.getQueueKey(),
                    queueDepth,
                    now
            );
        }
    }

    public QueueStatsResponse getStats() {
        Instant now = Instant.now();
        try {
            long depth = queueRepository.getQueueDepth();
            log.debug("event=stats_queried queueKey={} queueDepth={} redisStatus=UP",
                    properties.getQueueKey(), depth);
            return new QueueStatsResponse(
                    "workload-producer",
                    properties.getQueueKey(),
                    totalJobsSubmitted.get(),
                    depth,
                    "UP",
                    now
            );
        } catch (RedisUnavailableException ex) {
            log.warn("event=stats_redis_unavailable queueKey={} error={}",
                    properties.getQueueKey(), ex.getMessage());
            return new QueueStatsResponse(
                    "workload-producer",
                    properties.getQueueKey(),
                    totalJobsSubmitted.get(),
                    -1L,
                    "DOWN",
                    now
            );
        }
    }

    public HealthResponse getHealth() {
        boolean redisUp = queueRepository.isHealthy();
        return new HealthResponse(
                redisUp ? "UP" : "DEGRADED",
                "workload-producer",
                redisUp ? "UP" : "DOWN",
                properties.getQueueKey(),
                Instant.now()
        );
    }

    private Map<String, Object> buildPayload(
            String jobType,
            Integer priority,
            Map<String, Object> rawPayload,
            boolean batch
    ) {
        Map<String, Object> payload = new HashMap<>();
        if (rawPayload != null) {
            payload.putAll(rawPayload);
        }
        if (jobType != null && !jobType.isBlank()) {
            payload.putIfAbsent("jobType", jobType);
        }
        if (priority != null) {
            payload.putIfAbsent("priority", priority);
        }
        if (batch) {
            payload.putIfAbsent("batch", true);
        }
        return Map.copyOf(payload);
    }

    private String serialize(WorkloadJob job) {
        try {
            return objectMapper.writeValueAsString(job);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize WorkloadJob", ex);
        }
    }
}
