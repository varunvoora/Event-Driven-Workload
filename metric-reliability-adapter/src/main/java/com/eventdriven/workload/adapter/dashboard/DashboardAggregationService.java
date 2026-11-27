package com.eventdriven.workload.adapter.dashboard;

import com.eventdriven.workload.adapter.config.AdapterProperties;
import com.eventdriven.workload.adapter.service.ReliabilityMonitorService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Aggregates live microservice health, Redis queue stats, adapter state transitions,
 * least-privilege Kubernetes/KEDA/HPA telemetry, and real stored experiment reports.
 * Never fabricates values: unreachable services or absent metrics return explicit unavailable/null state.
 */
@Service
public class DashboardAggregationService {

    private final DashboardProperties dashboardProperties;
    private final AdapterProperties adapterProperties;
    private final ReliabilityMonitorService monitorService;
    private final KubernetesTelemetryClient kubernetesClient;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public DashboardAggregationService(
            DashboardProperties dashboardProperties,
            AdapterProperties adapterProperties,
            ReliabilityMonitorService monitorService,
            KubernetesTelemetryClient kubernetesClient,
            ObjectMapper objectMapper
    ) {
        this.dashboardProperties = dashboardProperties;
        this.adapterProperties = adapterProperties;
        this.monitorService = monitorService;
        this.kubernetesClient = kubernetesClient;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(1200))
                .build();
    }

    public Map<String, Object> getLiveOverview() {
        Instant capturedAt = Instant.now();

        ProbeResult producerHealth = probeGet(trim(dashboardProperties.getProducerBaseUrl()) + "/health");
        ProbeResult producerStats = probeGet(trim(dashboardProperties.getProducerBaseUrl()) + "/api/jobs/stats");
        ProbeResult workerHealth = probeGet(trim(dashboardProperties.getWorkerBaseUrl()) + "/health");
        ProbeResult workerStats = probeGet(trim(dashboardProperties.getWorkerBaseUrl()) + "/api/worker/stats");
        ProbeResult metricSourceHealth = probeGet(trim(dashboardProperties.getMetricSourceBaseUrl()) + "/health");
        ProbeResult metricSourceStats = probeGet(trim(dashboardProperties.getMetricSourceBaseUrl()) + "/api/v1/stats");
        ProbeResult metricSourceFault = probeGet(trim(dashboardProperties.getMetricSourceBaseUrl()) + "/api/fault/status");

        var adapterStatus = monitorService.currentStatus();
        var adapterTransitions = monitorService.transitionHistory();
        Map<String, Object> k8s = kubernetesClient.fetchClusterTelemetry();

        Map<String, Object> services = new LinkedHashMap<>();
        services.put("workloadProducer", buildServiceSummary("workload-producer", producerHealth, producerStats.data()));
        services.put("workerService", buildServiceSummary("worker-service", workerHealth, workerStats.data()));
        services.put("metricSource", buildServiceSummary("metric-source", metricSourceHealth, metricSourceStats.data()));

        Map<String, Object> adapterSvc = new LinkedHashMap<>();
        adapterSvc.put("name", "metric-reliability-adapter");
        adapterSvc.put("reachable", true);
        adapterSvc.put("httpStatus", 200);
        adapterSvc.put("status", "UP");
        adapterSvc.put("latencyMs", 0L);
        adapterSvc.put("checkedAt", capturedAt.toString());
        adapterSvc.put("details", adapterStatus);
        services.put("metricReliabilityAdapter", adapterSvc);

        // Derive Redis connectivity strictly from real downstream service reports (never guessed)
        Map<String, Object> redisSvc = new LinkedHashMap<>();
        String redisStatus = resolveRedisStatus(producerStats.data(), workerStats.data(), metricSourceHealth.data());
        redisSvc.put("name", "redis");
        redisSvc.put("reachable", "UP".equalsIgnoreCase(redisStatus));
        redisSvc.put("status", redisStatus != null ? redisStatus : "UNAVAILABLE");
        redisSvc.put("checkedAt", capturedAt.toString());
        redisSvc.put("details", Map.of(
                "queueDepthFromProducer", producerStats.data() != null && producerStats.data().containsKey("currentQueueDepth")
                        ? producerStats.data().get("currentQueueDepth") : "UNAVAILABLE",
                "redisStatusFromWorker", workerStats.data() != null && workerStats.data().containsKey("redisConnected")
                        ? workerStats.data().get("redisConnected") : "UNAVAILABLE"
        ));
        services.put("redis", redisSvc);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("timestamp", capturedAt.toString());
        out.put("services", services);
        out.put("producerStats", producerStats.data());
        out.put("workerStats", workerStats.data());
        out.put("metricSource", Map.of(
                "health", metricSourceHealth,
                "stats", metricSourceStats,
                "faultStatus", metricSourceFault
        ));
        out.put("reliabilityAdapter", Map.of(
                "status", adapterStatus,
                "transitions", adapterTransitions,
                "policyConfig", Map.of(
                        "failureThreshold", adapterProperties.getFailureThreshold(),
                        "staleAgeThresholdMillis", adapterProperties.getStaleAgeThresholdMillis(),
                        "falseZeroDropThreshold", adapterProperties.getFalseZeroDropThreshold(),
                        "falseZeroConfirmationPolls", adapterProperties.getFalseZeroConfirmationPolls(),
                        "recoverySuccessThreshold", adapterProperties.getRecoverySuccessThreshold(),
                        "safeFloorQueueDepth", adapterProperties.getSafeFloorQueueDepth(),
                        "minReplicas", adapterProperties.getMinReplicas(),
                        "maxReplicas", adapterProperties.getMaxReplicas(),
                        "propagateOutageAsHttp503", adapterProperties.isPropagateOutageAsHttp503()
                )
        ));
        out.put("kubernetes", k8s);
        return out;
    }

    public Map<String, Object> submitWorkload(int count, String jobType, long sleepMs) {
        String url = trim(dashboardProperties.getProducerBaseUrl()) + "/api/jobs/batch";
        Map<String, Object> payload = sleepMs > 0 ? Map.of("sleepMs", sleepMs) : Map.of();
        Map<String, Object> reqBody = Map.of(
                "count", count,
                "jobType", (jobType == null || jobType.isBlank()) ? "dashboard-job" : jobType,
                "payload", payload
        );
        return proxyPostJson(url, reqBody);
    }

    public Map<String, Object> triggerFaultAction(String fault, String action) {
        String base = trim(dashboardProperties.getMetricSourceBaseUrl());
        String targetUrl;
        Object body = null;

        String normalizedFault = fault == null ? "" : fault.toLowerCase();
        String normalizedAction = action == null ? "" : action.toLowerCase();

        switch (normalizedFault) {
            case "503", "f1" -> targetUrl = "enable".equals(normalizedAction)
                    ? base + "/api/fault/enable"
                    : base + "/api/fault/disable";
            case "latency", "timeout", "f2" -> {
                if ("enable".equals(normalizedAction)) {
                    targetUrl = base + "/failure/latency";
                    body = Map.of("latencyMs", 3500L);
                } else {
                    targetUrl = base + "/failure/latency/reset";
                }
            }
            case "malformed", "f3" -> targetUrl = "enable".equals(normalizedAction)
                    ? base + "/failure/malformed/enable"
                    : base + "/failure/malformed/disable";
            case "stale", "f4" -> {
                if ("enable".equals(normalizedAction)) {
                    targetUrl = base + "/failure/stale/enable";
                    body = Map.of("staleAgeSeconds", 60L);
                } else {
                    targetUrl = base + "/failure/stale/disable";
                }
            }
            case "false-zero", "f5" -> targetUrl = "enable".equals(normalizedAction)
                    ? base + "/failure/false-zero/enable"
                    : base + "/failure/false-zero/disable";
            case "reset" -> targetUrl = base + "/api/fault/reset";
            default -> throw new IllegalArgumentException("Unsupported fault action: " + fault + "/" + action);
        }

        Map<String, Object> proxied = proxyPostJson(targetUrl, body);
        // Trigger immediate adapter poll if reset was explicitly invoked so transition state stays responsive
        if ("reset".equals(normalizedFault) || "disable".equals(normalizedAction)) {
            monitorService.pollAndEvaluate();
        }
        Map<String, Object> result = new LinkedHashMap<>(proxied);
        result.put("fault", normalizedFault);
        result.put("action", normalizedAction);
        result.put("targetEndpoint", targetUrl);
        result.put("adapterStatusAfter", monitorService.currentStatus());
        result.put("metricSourceFaultSnapshot", probeGet(base + "/api/fault/status"));
        return result;
    }

    public Map<String, Object> getFaultStatus() {
        String base = trim(dashboardProperties.getMetricSourceBaseUrl());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("timestamp", Instant.now().toString());
        out.put("faultSnapshot", probeGet(base + "/api/fault/status"));
        out.put("metricProbe", probeGet(base + "/api/v1/stats"));
        out.put("adapterStatus", monitorService.currentStatus());
        return out;
    }

    public Map<String, Object> loadReportsSummary() {
        Path root = Path.of(dashboardProperties.getReportsDir());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reportsDir", root.toAbsolutePath().toString());
        out.put("normalScaling", readJsonArrayIfExists(root.resolve("normal-scaling-summary.json")));
        out.put("metricFailures", readJsonArrayIfExists(root.resolve("metric-failure-summary.json")));
        out.put("recoveryRuns", readJsonArrayIfExists(root.resolve("recovery-summary.json")));
        out.put("negativeTests", readCsvIfExists(root.resolve("negative-test-results.csv")));
        out.put("acceptanceTests", readCsvIfExists(root.resolve("acceptance-test-results.csv")));
        out.put("baselineVsCandidate", readCsvIfExists(root.resolve("baseline-vs-candidate.csv")));
        out.put("ablationResults", readCsvIfExists(root.resolve("ablation-results.csv")));
        out.put("sensitivityResults", readCsvIfExists(root.resolve("sensitivity-results.csv")));
        out.put("kpiO2Results", readJsonArrayIfExists(root.resolve("kpi/o2-baseline/kpi-results.json")));
        out.put("kpiComparison", readJsonObjectIfExists(root.resolve("kpi/comparison/comparison.json")));
        return out;
    }

    private Map<String, Object> buildServiceSummary(String name, ProbeResult healthProbe, Map<String, Object> statsData) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("reachable", healthProbe.reachable());
        m.put("httpStatus", healthProbe.httpStatus());
        m.put("latencyMs", healthProbe.latencyMs());
        m.put("checkedAt", healthProbe.checkedAt());
        String derivedStatus = "UNAVAILABLE";
        if (healthProbe.reachable()) {
            if (healthProbe.data() != null && healthProbe.data().get("status") != null) {
                derivedStatus = String.valueOf(healthProbe.data().get("status"));
            } else {
                derivedStatus = healthProbe.httpStatus() >= 200 && healthProbe.httpStatus() < 300 ? "UP" : "DEGRADED";
            }
        }
        m.put("status", derivedStatus);
        m.put("health", healthProbe.data());
        m.put("stats", statsData);
        m.put("error", healthProbe.error());
        m.put("rawBody", healthProbe.rawBody());
        return m;
    }

    private String resolveRedisStatus(
            Map<String, Object> producerStats,
            Map<String, Object> workerStats,
            Map<String, Object> msHealth
    ) {
        if (producerStats != null && producerStats.get("redisStatus") != null) {
            return String.valueOf(producerStats.get("redisStatus"));
        }
        if (msHealth != null && msHealth.get("redisStatus") != null) {
            return String.valueOf(msHealth.get("redisStatus"));
        }
        if (workerStats != null && workerStats.get("redisConnected") instanceof Boolean b) {
            return b ? "UP" : "DOWN";
        }
        return null;
    }

    private ProbeResult probeGet(String url) {
        long start = System.nanoTime();
        Instant now = Instant.now();
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(Math.max(500, dashboardProperties.getRequestTimeoutMs())))
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            long ms = Math.round((System.nanoTime() - start) / 1_000_000.0);
            Map<String, Object> parsed = tryParseMap(resp.body());
            return new ProbeResult(true, resp.statusCode(), ms, now.toString(), parsed,
                    parsed == null ? resp.body() : null, parsed == null && resp.statusCode() == 200 ? "Malformed/non-JSON response body" : null);
        } catch (Exception ex) {
            long ms = Math.round((System.nanoTime() - start) / 1_000_000.0);
            return new ProbeResult(false, 0, ms, now.toString(), null, null, ex.getMessage());
        }
    }

    private Map<String, Object> proxyPostJson(String url, Object bodyObj) {
        long start = System.nanoTime();
        try {
            String json = bodyObj == null ? "" : objectMapper.writeValueAsString(bodyObj);
            HttpRequest.Builder req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(Math.max(1500, dashboardProperties.getRequestTimeoutMs() * 2)));
            if (bodyObj == null) {
                req.POST(HttpRequest.BodyPublishers.noBody());
            } else {
                req.header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
            }
            HttpResponse<String> resp = httpClient.send(req.build(), HttpResponse.BodyHandlers.ofString());
            long ms = Math.round((System.nanoTime() - start) / 1_000_000.0);
            Map<String, Object> parsed = tryParseMap(resp.body());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", resp.statusCode() >= 200 && resp.statusCode() < 300);
            out.put("httpStatus", resp.statusCode());
            out.put("latencyMs", ms);
            out.put("body", parsed != null ? parsed : resp.body());
            return out;
        } catch (Exception ex) {
            long ms = Math.round((System.nanoTime() - start) / 1_000_000.0);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", false);
            out.put("httpStatus", 0);
            out.put("latencyMs", ms);
            out.put("error", ex.getMessage());
            return out;
        }
    }

    private Map<String, Object> tryParseMap(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() { });
        } catch (Exception ignored) {
            return null;
        }
    }

    private List<Map<String, Object>> readJsonArrayIfExists(Path path) {
        if (!Files.exists(path)) {
            return null;
        }
        try {
            return objectMapper.readValue(path.toFile(), new TypeReference<>() { });
        } catch (IOException ex) {
            return null;
        }
    }

    private Map<String, Object> readJsonObjectIfExists(Path path) {
        if (!Files.exists(path)) {
            return null;
        }
        try {
            JsonNode n = objectMapper.readTree(path.toFile());
            return objectMapper.convertValue(n, new TypeReference<>() { });
        } catch (IOException ex) {
            return null;
        }
    }

    private List<Map<String, String>> readCsvIfExists(Path path) {
        if (!Files.exists(path)) {
            return null;
        }
        try {
            List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
            if (lines.isEmpty()) {
                return List.of();
            }
            List<String> headers = parseCsvLine(lines.get(0));
            List<Map<String, String>> rows = new ArrayList<>();
            for (int i = 1; i < lines.size(); i++) {
                String line = lines.get(i).trim();
                if (line.isEmpty()) {
                    continue;
                }
                List<String> cols = parseCsvLine(line);
                Map<String, String> row = new LinkedHashMap<>();
                for (int c = 0; c < headers.size(); c++) {
                    row.put(headers.get(c), c < cols.size() ? cols.get(c) : "");
                }
                rows.add(row);
            }
            return rows;
        } catch (IOException ex) {
            return null;
        }
    }

    private static List<String> parseCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (ch == ',' && !inQuotes) {
                fields.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        fields.add(cur.toString());
        return fields;
    }

    private static String trim(String url) {
        return url != null && url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    public record ProbeResult(
            boolean reachable,
            int httpStatus,
            long latencyMs,
            String checkedAt,
            Map<String, Object> data,
            String rawBody,
            String error
    ) {
    }
}
