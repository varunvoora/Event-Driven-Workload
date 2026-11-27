package com.eventdriven.workload.adapter;

import com.eventdriven.workload.adapter.client.MetricSourceClient;
import com.eventdriven.workload.adapter.client.RestClientMetricSourceClient;
import com.eventdriven.workload.adapter.config.AdapterProperties;
import com.eventdriven.workload.core.model.FailureReason;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class RestClientMetricSourceClientTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void handles200Http503TimeoutAndHealthCheck() throws Exception {
        AtomicInteger mode = new AtomicInteger(0); // 0=200, 1=503, 2=timeout, 3=malformed
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/metrics/queue-depth", exchange -> {
            int current = mode.get();
            if (current == 1) {
                byte[] body = "{\"status\":\"unavailable\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(503, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
                return;
            }
            if (current == 3) {
                byte[] body = "{\"queueDepth\":\"malformed-nan\",\"timestamp\":".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
                return;
            }
            if (current == 2) {
                try {
                    Thread.sleep(1600);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] body = ("{\"queueDepth\":17,\"timestamp\":\"2026-11-25T18:00:00Z\",\"status\":\"available\","
                    + "\"sequenceNumber\":1,\"simulatedStale\":false,\"simulatedFalseZero\":false}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.createContext("/health", exchange -> {
            int status = mode.get() == 0 ? 200 : 503;
            byte[] body = (status == 200 ? "{\"status\":\"UP\"}" : "{\"status\":\"DEGRADED\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();

        int port = server.getAddress().getPort();
        AdapterProperties properties = new AdapterProperties();
        properties.setMetricSourceUrl("http://localhost:" + port + "/metrics/queue-depth");
        properties.setMetricSourceHealthUrl("http://localhost:" + port + "/health");
        properties.setRequestTimeoutMs(1000L);
        RestClientMetricSourceClient client = new RestClientMetricSourceClient(properties);

        assertThat(client.checkHealth().healthy()).isTrue();
        MetricSourceClient.FetchResult ok = client.fetchQueueDepth();
        assertThat(ok.success()).isTrue();
        assertThat(ok.sample().queueDepth()).isEqualTo(17L);

        mode.set(1);
        assertThat(client.checkHealth().healthy()).isFalse();
        MetricSourceClient.FetchResult err503 = client.fetchQueueDepth();
        assertThat(err503.success()).isFalse();
        assertThat(err503.failureReason()).isEqualTo(FailureReason.HTTP_ERROR);

        mode.set(2);
        MetricSourceClient.FetchResult timeout = client.fetchQueueDepth();
        assertThat(timeout.success()).isFalse();
        assertThat(timeout.failureReason()).isEqualTo(FailureReason.TIMEOUT);

        mode.set(3);
        MetricSourceClient.FetchResult malformed = client.fetchQueueDepth();
        assertThat(malformed.success()).isFalse();
        assertThat(malformed.failureReason()).isEqualTo(FailureReason.INVALID_PAYLOAD);
    }
}
