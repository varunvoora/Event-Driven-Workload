package com.eventdriven.workload.adapter.dashboard;

import com.eventdriven.workload.adapter.config.AdapterProperties;
import com.eventdriven.workload.adapter.service.ReliabilityMonitorService;
import com.eventdriven.workload.core.model.FailureReason;
import com.eventdriven.workload.core.model.OperationalMode;
import com.eventdriven.workload.core.model.ReliabilityState;
import com.eventdriven.workload.adapter.dto.ReliabilityStatusResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DashboardControllerTest {

    private HttpServer mockServer;

    @AfterEach
    void tearDown() {
        if (mockServer != null) {
            mockServer.stop(0);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void overviewReportsLiveServicePayloadsAndExplicitUnavailableWhenDown() throws Exception {
        mockServer = HttpServer.create(new InetSocketAddress(0), 0);
        mockServer.createContext("/health", exchange -> {
            byte[] body = "{\"status\":\"UP\",\"redisStatus\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        mockServer.createContext("/api/jobs/stats", exchange -> {
            byte[] body = "{\"queueKey\":\"jobs\",\"totalJobsSubmitted\":45,\"currentQueueDepth\":12,\"redisStatus\":\"UP\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        mockServer.createContext("/api/v1/stats", exchange -> {
            byte[] body = "{\"queueDepth\":12,\"status\":\"available\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        mockServer.createContext("/api/fault/status", exchange -> {
            byte[] body = "{\"failureMode\":false}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        mockServer.createContext("/api/fault/enable", exchange -> {
            byte[] body = "{\"failureMode\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        mockServer.start();
        String base = "http://127.0.0.1:" + mockServer.getAddress().getPort();

        DashboardProperties props = new DashboardProperties();
        props.setProducerBaseUrl(base);
        props.setMetricSourceBaseUrl(base);
        // Point worker to a guaranteed unused localhost port so unavailable state is verified cleanly
        props.setWorkerBaseUrl("http://127.0.0.1:1");
        props.setReportsDir(Path.of("..", "reports").normalize().toString());
        props.setRequestTimeoutMs(3000);

        ReliabilityMonitorService monitor = mock(ReliabilityMonitorService.class);
        when(monitor.currentStatus()).thenReturn(new ReliabilityStatusResponse(
                OperationalMode.NORMAL, ReliabilityState.HEALTHY, true, FailureReason.NONE,
                12L, 12L, 12L, 2, 2, true, "NO_OP", 0, 5, 0, Instant.now(), Instant.now(), "Healthy"
        ));
        when(monitor.transitionHistory()).thenReturn(List.of());

        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        DashboardAggregationService service = new DashboardAggregationService(
                props, new AdapterProperties(), monitor, new KubernetesTelemetryClient(props, mapper), mapper
        );
        DashboardController controller = new DashboardController(service);

        Map<String, Object> overview = controller.overview();
        Map<String, Object> services = (Map<String, Object>) overview.get("services");
        Map<String, Object> producer = (Map<String, Object>) services.get("workloadProducer");
        Map<String, Object> worker = (Map<String, Object>) services.get("workerService");
        Map<String, Object> k8s = (Map<String, Object>) overview.get("kubernetes");

        assertThat(producer.get("reachable")).isEqualTo(true);
        assertThat(producer.get("status")).isEqualTo("UP");
        assertThat(worker.get("reachable")).isEqualTo(false);
        assertThat(worker.get("status")).isEqualTo("UNAVAILABLE");
        assertThat(k8s.get("available")).isEqualTo(false);

        ResponseEntity<?> faultOk = controller.faultAction("503", "enable");
        assertThat(faultOk.getStatusCode().value()).isEqualTo(200);

        ResponseEntity<?> unsupported = controller.faultAction("unknown-fault", "enable");
        assertThat(unsupported.getStatusCode().value()).isEqualTo(400);

        Map<String, Object> reports = controller.reports();
        assertThat(reports.get("acceptanceTests")).isNotNull();
        assertThat(reports.get("negativeTests")).isNotNull();
    }
}
