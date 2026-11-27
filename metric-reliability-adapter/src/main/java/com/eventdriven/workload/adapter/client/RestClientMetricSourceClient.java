package com.eventdriven.workload.adapter.client;

import com.eventdriven.workload.adapter.config.AdapterProperties;
import com.eventdriven.workload.core.model.FailureReason;
import com.eventdriven.workload.core.model.MetricSample;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Duration;
import java.util.Map;

@Component
public class RestClientMetricSourceClient implements MetricSourceClient {

    private final RestClient restClient;
    private final String metricSourceUrl;
    private final String healthCheckUrl;

    public RestClientMetricSourceClient(AdapterProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        int timeoutMs = (int) Math.max(200L, properties.getRequestTimeoutMs());
        factory.setConnectTimeout(Duration.ofMillis(timeoutMs));
        factory.setReadTimeout(Duration.ofMillis(timeoutMs));

        this.restClient = RestClient.builder()
                .requestFactory(factory)
                .build();
        this.metricSourceUrl = properties.getMetricSourceUrl();
        this.healthCheckUrl = resolveHealthUrl(properties);
    }

    private String resolveHealthUrl(AdapterProperties properties) {
        if (properties.getMetricSourceHealthUrl() != null && !properties.getMetricSourceHealthUrl().isBlank()) {
            return properties.getMetricSourceHealthUrl();
        }
        try {
            URI uri = URI.create(properties.getMetricSourceUrl());
            int port = uri.getPort();
            String portPart = port > 0 ? ":" + port : "";
            return uri.getScheme() + "://" + uri.getHost() + portPart + "/health";
        } catch (Exception ex) {
            return "http://localhost:8082/health";
        }
    }

    @Override
    public FetchResult fetchQueueDepth() {
        try {
            MetricSample sample = restClient.get()
                    .uri(metricSourceUrl)
                    .retrieve()
                    .body(MetricSample.class);

            if (sample == null) {
                return FetchResult.failure(FailureReason.INVALID_PAYLOAD, "Empty response body from metric source");
            }
            return FetchResult.ok(sample);
        } catch (HttpServerErrorException | HttpClientErrorException httpEx) {
            return FetchResult.failure(
                    FailureReason.HTTP_ERROR,
                    "Metric source returned HTTP " + httpEx.getStatusCode().value()
            );
        } catch (ResourceAccessException accessEx) {
            if (isTimeoutCause(accessEx)) {
                return FetchResult.failure(FailureReason.TIMEOUT, "Metric source request timed out: " + accessEx.getMessage());
            }
            return FetchResult.failure(FailureReason.CONNECTION_ERROR, "Metric source unreachable: " + accessEx.getMessage());
        } catch (RestClientException ex) {
            return FetchResult.failure(FailureReason.INVALID_PAYLOAD, "Failed to parse metric payload: " + ex.getMessage());
        } catch (Exception ex) {
            return FetchResult.failure(FailureReason.INVALID_PAYLOAD, "Malformed metric payload: " + ex.getMessage());
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public HealthCheckResult checkHealth() {
        try {
            Map<String, Object> body = restClient.get()
                    .uri(healthCheckUrl)
                    .retrieve()
                    .body(Map.class);
            Object statusObj = body != null ? body.get("status") : null;
            String status = statusObj != null ? statusObj.toString() : "UP";
            boolean healthy = "UP".equalsIgnoreCase(status);
            return new HealthCheckResult(healthy, status, "Metric source health=" + status);
        } catch (HttpServerErrorException | HttpClientErrorException httpEx) {
            return new HealthCheckResult(false, "DOWN", "HTTP " + httpEx.getStatusCode().value());
        } catch (Exception ex) {
            return new HealthCheckResult(false, "DOWN", ex.getMessage());
        }
    }

    private boolean isTimeoutCause(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof SocketTimeoutException) {
                return true;
            }
            String msg = cursor.getMessage();
            if (msg != null && msg.toLowerCase().contains("timed out")) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }
}
