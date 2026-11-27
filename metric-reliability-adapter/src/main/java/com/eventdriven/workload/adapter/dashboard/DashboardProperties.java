package com.eventdriven.workload.adapter.dashboard;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "dashboard")
public class DashboardProperties {

    private String producerBaseUrl = "http://workload-producer.event-driven-workload.svc.cluster.local:8080";
    private String workerBaseUrl = "http://worker-service.event-driven-workload.svc.cluster.local:8080";
    private String metricSourceBaseUrl = "http://metric-source.event-driven-workload.svc.cluster.local:8080";
    private String reportsDir = "reports";
    private String kubernetesApiUrl = "https://kubernetes.default.svc";
    private String kubernetesProxyUrl = "";
    private String kubernetesNamespace = "event-driven-workload";
    private String scaledObjectName = "worker-scaledobject";
    private String hpaName = "keda-hpa-worker-scaledobject";
    private String workerDeploymentName = "worker-deployment";
    private long requestTimeoutMs = 1500;

    public String getProducerBaseUrl() {
        return producerBaseUrl;
    }

    public void setProducerBaseUrl(String producerBaseUrl) {
        this.producerBaseUrl = producerBaseUrl;
    }

    public String getWorkerBaseUrl() {
        return workerBaseUrl;
    }

    public void setWorkerBaseUrl(String workerBaseUrl) {
        this.workerBaseUrl = workerBaseUrl;
    }

    public String getMetricSourceBaseUrl() {
        return metricSourceBaseUrl;
    }

    public void setMetricSourceBaseUrl(String metricSourceBaseUrl) {
        this.metricSourceBaseUrl = metricSourceBaseUrl;
    }

    public String getReportsDir() {
        return reportsDir;
    }

    public void setReportsDir(String reportsDir) {
        this.reportsDir = reportsDir;
    }

    public String getKubernetesApiUrl() {
        return kubernetesApiUrl;
    }

    public void setKubernetesApiUrl(String kubernetesApiUrl) {
        this.kubernetesApiUrl = kubernetesApiUrl;
    }

    public String getKubernetesProxyUrl() {
        return kubernetesProxyUrl;
    }

    public void setKubernetesProxyUrl(String kubernetesProxyUrl) {
        this.kubernetesProxyUrl = kubernetesProxyUrl;
    }

    public String getKubernetesNamespace() {
        return kubernetesNamespace;
    }

    public void setKubernetesNamespace(String kubernetesNamespace) {
        this.kubernetesNamespace = kubernetesNamespace;
    }

    public String getScaledObjectName() {
        return scaledObjectName;
    }

    public void setScaledObjectName(String scaledObjectName) {
        this.scaledObjectName = scaledObjectName;
    }

    public String getHpaName() {
        return hpaName;
    }

    public void setHpaName(String hpaName) {
        this.hpaName = hpaName;
    }

    public String getWorkerDeploymentName() {
        return workerDeploymentName;
    }

    public void setWorkerDeploymentName(String workerDeploymentName) {
        this.workerDeploymentName = workerDeploymentName;
    }

    public long getRequestTimeoutMs() {
        return requestTimeoutMs;
    }

    public void setRequestTimeoutMs(long requestTimeoutMs) {
        this.requestTimeoutMs = requestTimeoutMs;
    }
}
