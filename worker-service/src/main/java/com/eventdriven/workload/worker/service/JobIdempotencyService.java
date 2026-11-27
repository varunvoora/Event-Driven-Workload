package com.eventdriven.workload.worker.service;

import com.eventdriven.workload.worker.config.WorkerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Prevents duplicate job processing across retries and concurrent deliveries using Redis SETNX
 * with an in-memory fallback set when Redis value operations are unavailable.
 */
@Service
public class JobIdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(JobIdempotencyService.class);

    private final StringRedisTemplate redisTemplate;
    private final WorkerProperties properties;
    private final Set<String> localProcessedIds = ConcurrentHashMap.newKeySet();
    private final Set<String> inFlightIds = ConcurrentHashMap.newKeySet();

    public JobIdempotencyService(StringRedisTemplate redisTemplate, WorkerProperties properties) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
    }

    public boolean tryClaimExecution(String jobId, String workerId, long leaseSeconds) {
        if (jobId == null || jobId.isBlank()) {
            return true;
        }
        if (isProcessed(jobId)) {
            return false;
        }
        if (!inFlightIds.add(jobId)) {
            return false;
        }
        try {
            ValueOperations<String, String> valueOps = redisTemplate.opsForValue();
            if (valueOps != null) {
                Boolean acquired = valueOps.setIfAbsent(
                        inFlightKey(jobId),
                        workerId,
                        Duration.ofSeconds(Math.max(10L, leaseSeconds))
                );
                if (Boolean.FALSE.equals(acquired)) {
                    inFlightIds.remove(jobId);
                    return false;
                }
            }
        } catch (Exception ex) {
            log.debug("event=inflight_claim_fallback jobId={} reason={}", jobId, ex.getMessage());
        }
        return true;
    }

    public void releaseExecutionClaim(String jobId) {
        if (jobId == null || jobId.isBlank()) {
            return;
        }
        inFlightIds.remove(jobId);
        try {
            redisTemplate.delete(inFlightKey(jobId));
        } catch (Exception ex) {
            log.debug("event=inflight_release_fallback jobId={} reason={}", jobId, ex.getMessage());
        }
    }

    public boolean isProcessed(String jobId) {
        if (jobId == null || jobId.isBlank()) {
            return false;
        }
        if (localProcessedIds.contains(jobId)) {
            return true;
        }
        try {
            Boolean exists = redisTemplate.hasKey(properties.getProcessedKeyPrefix() + jobId);
            if (Boolean.TRUE.equals(exists)) {
                localProcessedIds.add(jobId);
                return true;
            }
        } catch (Exception ex) {
            log.debug("event=idempotency_check_fallback jobId={} reason={}", jobId, ex.getMessage());
        }
        return false;
    }

    public void markProcessed(String jobId, String workerId) {
        markProcessedIfFirst(jobId, workerId);
    }

    public boolean markProcessedIfFirst(String jobId, String workerId) {
        if (jobId == null || jobId.isBlank()) {
            return true;
        }
        boolean addedLocally = localProcessedIds.add(jobId);
        boolean claimedRemotely = true;
        try {
            ValueOperations<String, String> valueOps = redisTemplate.opsForValue();
            if (valueOps != null) {
                Boolean acquired = valueOps.setIfAbsent(
                        properties.getProcessedKeyPrefix() + jobId,
                        workerId,
                        Duration.ofSeconds(Math.max(60L, properties.getIdempotencyTtlSeconds()))
                );
                if (Boolean.FALSE.equals(acquired)) {
                    claimedRemotely = false;
                }
            }
        } catch (Exception ex) {
            log.warn("event=idempotency_persist_failed jobId={} error={}", jobId, ex.getMessage());
        } finally {
            releaseExecutionClaim(jobId);
        }
        return addedLocally && claimedRemotely;
    }

    private String inFlightKey(String jobId) {
        return properties.getProcessedKeyPrefix() + "inflight:" + jobId;
    }
}
