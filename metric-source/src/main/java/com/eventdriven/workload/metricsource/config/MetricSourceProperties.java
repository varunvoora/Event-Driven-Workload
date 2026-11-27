package com.eventdriven.workload.metricsource.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "metric.source")
public class MetricSourceProperties {

    private String queueKey = "jobs";
    private long defaultLatencyMs = 0L;
    private long defaultStaleAgeSeconds = 60L;

    public String getQueueKey() {
        return queueKey;
    }

    public void setQueueKey(String queueKey) {
        this.queueKey = queueKey;
    }

    public long getDefaultLatencyMs() {
        return defaultLatencyMs;
    }

    public void setDefaultLatencyMs(long defaultLatencyMs) {
        this.defaultLatencyMs = defaultLatencyMs;
    }

    public long getDefaultStaleAgeSeconds() {
        return defaultStaleAgeSeconds;
    }

    public void setDefaultStaleAgeSeconds(long defaultStaleAgeSeconds) {
        this.defaultStaleAgeSeconds = defaultStaleAgeSeconds;
    }
}
