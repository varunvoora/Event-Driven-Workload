package com.eventdriven.workload.worker.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "worker")
public class WorkerProperties {

    private String queueKey = "jobs";
    private String deadLetterQueueKey = "jobs:dlq";
    private String processedKeyPrefix = "jobs:processed:";
    private long idempotencyTtlSeconds = 3600L;
    private long processingDelayMs = 500L;
    private long jobTimeoutMs = 5000L;
    private int maxRetries = 3;
    private int concurrency = 2;
    private long pollTimeoutSeconds = 2L;
    private long reconnectBackoffInitialMs = 1000L;
    private long reconnectBackoffMaxMs = 10000L;
    private long shutdownAwaitMs = 15000L;
    private boolean autoStart = true;

    public String getQueueKey() {
        return queueKey;
    }

    public void setQueueKey(String queueKey) {
        this.queueKey = queueKey;
    }

    public String getDeadLetterQueueKey() {
        return deadLetterQueueKey;
    }

    public void setDeadLetterQueueKey(String deadLetterQueueKey) {
        this.deadLetterQueueKey = deadLetterQueueKey;
    }

    public String getProcessedKeyPrefix() {
        return processedKeyPrefix;
    }

    public void setProcessedKeyPrefix(String processedKeyPrefix) {
        this.processedKeyPrefix = processedKeyPrefix;
    }

    public long getIdempotencyTtlSeconds() {
        return idempotencyTtlSeconds;
    }

    public void setIdempotencyTtlSeconds(long idempotencyTtlSeconds) {
        this.idempotencyTtlSeconds = idempotencyTtlSeconds;
    }

    public long getProcessingDelayMs() {
        return processingDelayMs;
    }

    public void setProcessingDelayMs(long processingDelayMs) {
        this.processingDelayMs = processingDelayMs;
    }

    public long getJobTimeoutMs() {
        return jobTimeoutMs;
    }

    public void setJobTimeoutMs(long jobTimeoutMs) {
        this.jobTimeoutMs = jobTimeoutMs;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    public int getConcurrency() {
        return concurrency;
    }

    public void setConcurrency(int concurrency) {
        this.concurrency = concurrency;
    }

    public long getPollTimeoutSeconds() {
        return pollTimeoutSeconds;
    }

    public void setPollTimeoutSeconds(long pollTimeoutSeconds) {
        this.pollTimeoutSeconds = pollTimeoutSeconds;
    }

    public long getReconnectBackoffInitialMs() {
        return reconnectBackoffInitialMs;
    }

    public void setReconnectBackoffInitialMs(long reconnectBackoffInitialMs) {
        this.reconnectBackoffInitialMs = reconnectBackoffInitialMs;
    }

    public long getReconnectBackoffMaxMs() {
        return reconnectBackoffMaxMs;
    }

    public void setReconnectBackoffMaxMs(long reconnectBackoffMaxMs) {
        this.reconnectBackoffMaxMs = reconnectBackoffMaxMs;
    }

    public long getShutdownAwaitMs() {
        return shutdownAwaitMs;
    }

    public void setShutdownAwaitMs(long shutdownAwaitMs) {
        this.shutdownAwaitMs = shutdownAwaitMs;
    }

    public boolean isAutoStart() {
        return autoStart;
    }

    public void setAutoStart(boolean autoStart) {
        this.autoStart = autoStart;
    }
}
