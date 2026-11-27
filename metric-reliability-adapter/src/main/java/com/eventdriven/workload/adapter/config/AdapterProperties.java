package com.eventdriven.workload.adapter.config;

import com.eventdriven.workload.core.policy.ScalingPolicyConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "reliability.adapter")
public class AdapterProperties {

    private String metricSourceUrl = "http://localhost:8082/metrics/queue-depth";
    private String metricSourceHealthUrl;
    private long pollIntervalMs = 2000L;
    private long requestTimeoutMs = 1500L;
    private boolean schedulingEnabled = true;
    private boolean propagateOutageAsHttp503 = true;

    private int minReplicas = 1;
    private int maxReplicas = 5;
    private int targetQueuePerReplica = 10;
    private int failureThreshold = 2;
    private long staleAgeThresholdMillis = 10_000L;
    private long falseZeroDropThreshold = 5L;
    private int falseZeroConfirmationPolls = 15;
    private int recoverySuccessThreshold = 2;
    private long safeFloorQueueDepth = 10L;
    private int maxAuditEntries = 100;

    public ScalingPolicyConfig toPolicyConfig() {
        return new ScalingPolicyConfig(
                minReplicas,
                maxReplicas,
                targetQueuePerReplica,
                failureThreshold,
                staleAgeThresholdMillis,
                falseZeroDropThreshold,
                falseZeroConfirmationPolls,
                recoverySuccessThreshold,
                safeFloorQueueDepth,
                maxAuditEntries
        );
    }

    public String getMetricSourceUrl() {
        return metricSourceUrl;
    }

    public void setMetricSourceUrl(String metricSourceUrl) {
        this.metricSourceUrl = metricSourceUrl;
    }

    public String getMetricSourceHealthUrl() {
        return metricSourceHealthUrl;
    }

    public void setMetricSourceHealthUrl(String metricSourceHealthUrl) {
        this.metricSourceHealthUrl = metricSourceHealthUrl;
    }

    public long getPollIntervalMs() {
        return pollIntervalMs;
    }

    public void setPollIntervalMs(long pollIntervalMs) {
        this.pollIntervalMs = pollIntervalMs;
    }

    public long getRequestTimeoutMs() {
        return requestTimeoutMs;
    }

    public void setRequestTimeoutMs(long requestTimeoutMs) {
        this.requestTimeoutMs = requestTimeoutMs;
    }

    public boolean isSchedulingEnabled() {
        return schedulingEnabled;
    }

    public void setSchedulingEnabled(boolean schedulingEnabled) {
        this.schedulingEnabled = schedulingEnabled;
    }

    public boolean isPropagateOutageAsHttp503() {
        return propagateOutageAsHttp503;
    }

    public void setPropagateOutageAsHttp503(boolean propagateOutageAsHttp503) {
        this.propagateOutageAsHttp503 = propagateOutageAsHttp503;
    }

    public int getMinReplicas() {
        return minReplicas;
    }

    public void setMinReplicas(int minReplicas) {
        this.minReplicas = minReplicas;
    }

    public int getMaxReplicas() {
        return maxReplicas;
    }

    public void setMaxReplicas(int maxReplicas) {
        this.maxReplicas = maxReplicas;
    }

    public int getTargetQueuePerReplica() {
        return targetQueuePerReplica;
    }

    public void setTargetQueuePerReplica(int targetQueuePerReplica) {
        this.targetQueuePerReplica = targetQueuePerReplica;
    }

    public int getFailureThreshold() {
        return failureThreshold;
    }

    public void setFailureThreshold(int failureThreshold) {
        this.failureThreshold = failureThreshold;
    }

    public long getStaleAgeThresholdMillis() {
        return staleAgeThresholdMillis;
    }

    public void setStaleAgeThresholdMillis(long staleAgeThresholdMillis) {
        this.staleAgeThresholdMillis = staleAgeThresholdMillis;
    }

    public long getFalseZeroDropThreshold() {
        return falseZeroDropThreshold;
    }

    public void setFalseZeroDropThreshold(long falseZeroDropThreshold) {
        this.falseZeroDropThreshold = falseZeroDropThreshold;
    }

    public int getFalseZeroConfirmationPolls() {
        return falseZeroConfirmationPolls;
    }

    public void setFalseZeroConfirmationPolls(int falseZeroConfirmationPolls) {
        this.falseZeroConfirmationPolls = falseZeroConfirmationPolls;
    }

    public int getRecoverySuccessThreshold() {
        return recoverySuccessThreshold;
    }

    public void setRecoverySuccessThreshold(int recoverySuccessThreshold) {
        this.recoverySuccessThreshold = recoverySuccessThreshold;
    }

    public long getSafeFloorQueueDepth() {
        return safeFloorQueueDepth;
    }

    public void setSafeFloorQueueDepth(long safeFloorQueueDepth) {
        this.safeFloorQueueDepth = safeFloorQueueDepth;
    }

    public int getMaxAuditEntries() {
        return maxAuditEntries;
    }

    public void setMaxAuditEntries(int maxAuditEntries) {
        this.maxAuditEntries = maxAuditEntries;
    }
}
