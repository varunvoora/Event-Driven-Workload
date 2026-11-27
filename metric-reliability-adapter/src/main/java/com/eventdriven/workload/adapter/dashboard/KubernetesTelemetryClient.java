package com.eventdriven.workload.adapter.dashboard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Least-privilege in-cluster Kubernetes & KEDA telemetry reader using mounted ServiceAccount RBAC.
 * Never fabricates cluster values when running outside Kubernetes without a proxy.
 */
@Component
public class KubernetesTelemetryClient {

    private static final Path TOKEN_PATH = Path.of("/var/run/secrets/kubernetes.io/serviceaccount/token");
    private static final Path CA_PATH = Path.of("/var/run/secrets/kubernetes.io/serviceaccount/ca.crt");

    private final DashboardProperties properties;
    private final ObjectMapper objectMapper;

    public KubernetesTelemetryClient(DashboardProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> fetchClusterTelemetry() {
        boolean hasProxy = properties.getKubernetesProxyUrl() != null && !properties.getKubernetesProxyUrl().isBlank();
        boolean inCluster = Files.exists(TOKEN_PATH);

        if (!hasProxy && !inCluster) {
            Map<String, Object> unavailable = new LinkedHashMap<>();
            unavailable.put("available", false);
            unavailable.put("mode", "OUT_OF_CLUSTER_NO_PROXY");
            unavailable.put("namespace", properties.getKubernetesNamespace());
            unavailable.put("message", "ServiceAccount token not mounted and DASHBOARD_K8S_PROXY_URL not set; live KEDA/HPA requires running in Kubernetes or starting kubectl proxy.");
            return unavailable;
        }

        try {
            String baseUrl = hasProxy ? trimTrailingSlash(properties.getKubernetesProxyUrl()) : trimTrailingSlash(properties.getKubernetesApiUrl());
            String token = hasProxy ? null : Files.readString(TOKEN_PATH).trim();
            HttpClient client = hasProxy ? HttpClient.newBuilder().connectTimeout(Duration.ofMillis(1500)).build() : buildInClusterClient();
            String ns = properties.getKubernetesNamespace();

            JsonNode workerDep = getJson(client, baseUrl + "/apis/apps/v1/namespaces/" + ns + "/deployments/" + properties.getWorkerDeploymentName(), token);
            JsonNode scaledObject = getJson(client, baseUrl + "/apis/keda.sh/v1alpha1/namespaces/" + ns + "/scaledobjects/" + properties.getScaledObjectName(), token);
            JsonNode hpa = getJson(client, baseUrl + "/apis/autoscaling/v2/namespaces/" + ns + "/horizontalpodautoscalers/" + properties.getHpaName(), token);
            JsonNode podsNode = getJson(client, baseUrl + "/api/v1/namespaces/" + ns + "/pods", token);
            JsonNode deploymentsNode = getJson(client, baseUrl + "/apis/apps/v1/namespaces/" + ns + "/deployments", token);

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("available", true);
            out.put("mode", hasProxy ? "KUBECTL_PROXY" : "IN_CLUSTER_RBAC");
            out.put("namespace", ns);
            out.put("workerDeployment", extractDeploymentSummary(workerDep));
            out.put("scaledObject", extractScaledObjectSummary(scaledObject));
            out.put("hpa", extractHpaSummary(hpa));
            out.put("deployments", extractDeploymentsList(deploymentsNode));
            out.put("pods", extractPodsList(podsNode));
            return out;
        } catch (Exception ex) {
            Map<String, Object> errorOut = new LinkedHashMap<>();
            errorOut.put("available", false);
            errorOut.put("mode", hasProxy ? "KUBECTL_PROXY_ERROR" : "IN_CLUSTER_ERROR");
            errorOut.put("namespace", properties.getKubernetesNamespace());
            errorOut.put("message", "Kubernetes API query failed: " + ex.getMessage());
            return errorOut;
        }
    }

    private JsonNode getJson(HttpClient client, String url, String bearerToken) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofMillis(Math.max(1000, properties.getRequestTimeoutMs())))
                .header("Accept", "application/json")
                .GET();
        if (bearerToken != null && !bearerToken.isBlank()) {
            req.header("Authorization", "Bearer " + bearerToken);
        }
        HttpResponse<String> resp = client.send(req.build(), HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("HTTP " + resp.statusCode() + " from " + url);
        }
        return objectMapper.readTree(resp.body());
    }

    private HttpClient buildInClusterClient() throws Exception {
        HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(1500));
        if (Files.exists(CA_PATH)) {
            byte[] certBytes = Files.readAllBytes(CA_PATH);
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            Collection<? extends Certificate> certs = cf.generateCertificates(new ByteArrayInputStream(certBytes));
            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            ks.load(null, null);
            int idx = 0;
            for (Certificate c : certs) {
                ks.setCertificateEntry("k8s-ca-" + (idx++), c);
            }
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(ks);
            SSLContext ssl = SSLContext.getInstance("TLS");
            ssl.init(null, tmf.getTrustManagers(), null);
            builder.sslContext(ssl);
        }
        return builder.build();
    }

    private static Map<String, Object> extractDeploymentSummary(JsonNode dep) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", dep.path("metadata").path("name").asText(null));
        m.put("specReplicas", dep.path("spec").path("replicas").isMissingNode() ? null : dep.path("spec").path("replicas").asInt());
        m.put("readyReplicas", dep.path("status").path("readyReplicas").isMissingNode() ? 0 : dep.path("status").path("readyReplicas").asInt());
        m.put("availableReplicas", dep.path("status").path("availableReplicas").isMissingNode() ? 0 : dep.path("status").path("availableReplicas").asInt());
        m.put("updatedReplicas", dep.path("status").path("updatedReplicas").isMissingNode() ? 0 : dep.path("status").path("updatedReplicas").asInt());
        return m;
    }

    private static Map<String, Object> extractScaledObjectSummary(JsonNode so) {
        JsonNode spec = so.path("spec");
        JsonNode status = so.path("status");
        Map<String, Object> conditions = new LinkedHashMap<>();
        for (JsonNode c : status.path("conditions")) {
            conditions.put(c.path("type").asText(), Map.of(
                    "status", c.path("status").asText(""),
                    "reason", c.path("reason").asText(""),
                    "message", c.path("message").asText("")
            ));
        }

        JsonNode health = status.path("health");
        Integer metricFailures = null;
        String metricStatus = null;
        if (health.isObject() && health.fields().hasNext()) {
            JsonNode first = health.fields().next().getValue();
            metricFailures = first.path("numberOfFailures").asInt(0);
            metricStatus = first.path("status").asText(null);
        }

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", so.path("metadata").path("name").asText(null));
        m.put("minReplicaCount", spec.path("minReplicaCount").isMissingNode() ? null : spec.path("minReplicaCount").asInt());
        m.put("maxReplicaCount", spec.path("maxReplicaCount").isMissingNode() ? null : spec.path("maxReplicaCount").asInt());
        m.put("pollingInterval", spec.path("pollingInterval").isMissingNode() ? null : spec.path("pollingInterval").asInt());
        m.put("cooldownPeriod", spec.path("cooldownPeriod").isMissingNode() ? null : spec.path("cooldownPeriod").asInt());
        m.put("fallback", Map.of(
                "failureThreshold", spec.path("fallback").path("failureThreshold").asInt(0),
                "replicas", spec.path("fallback").path("replicas").asInt(0),
                "behavior", spec.path("fallback").path("behavior").asText("")
        ));
        m.put("ready", conditionStatus(conditions, "Ready"));
        m.put("active", conditionStatus(conditions, "Active"));
        m.put("fallbackActive", conditionStatus(conditions, "Fallback"));
        m.put("paused", conditionStatus(conditions, "Paused"));
        m.put("metricHealthStatus", metricStatus);
        m.put("metricFailureCount", metricFailures);
        m.put("lastActiveTime", status.path("lastActiveTime").asText(null));
        m.put("conditions", conditions);
        return m;
    }

    private static Map<String, Object> extractHpaSummary(JsonNode hpa) {
        JsonNode spec = hpa.path("spec");
        JsonNode status = hpa.path("status");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", hpa.path("metadata").path("name").asText(null));
        m.put("minReplicas", spec.path("minReplicas").isMissingNode() ? null : spec.path("minReplicas").asInt());
        m.put("maxReplicas", spec.path("maxReplicas").isMissingNode() ? null : spec.path("maxReplicas").asInt());
        m.put("currentReplicas", status.path("currentReplicas").isMissingNode() ? null : status.path("currentReplicas").asInt());
        m.put("desiredReplicas", status.path("desiredReplicas").isMissingNode() ? null : status.path("desiredReplicas").asInt());
        m.put("lastScaleTime", status.path("lastScaleTime").asText(null));
        List<Map<String, String>> conds = new ArrayList<>();
        for (JsonNode c : status.path("conditions")) {
            conds.add(Map.of(
                    "type", c.path("type").asText(""),
                    "status", c.path("status").asText(""),
                    "reason", c.path("reason").asText(""),
                    "message", c.path("message").asText("")
            ));
        }
        m.put("conditions", conds);
        return m;
    }

    private static List<Map<String, Object>> extractDeploymentsList(JsonNode deps) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (JsonNode d : deps.path("items")) {
            list.add(extractDeploymentSummary(d));
        }
        return list;
    }

    private static List<Map<String, Object>> extractPodsList(JsonNode pods) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (JsonNode p : pods.path("items")) {
            int restarts = 0;
            boolean ready = true;
            for (JsonNode cs : p.path("status").path("containerStatuses")) {
                restarts += cs.path("restartCount").asInt(0);
                if (!cs.path("ready").asBoolean(false)) {
                    ready = false;
                }
            }
            if (!p.path("status").path("containerStatuses").isArray() || p.path("status").path("containerStatuses").isEmpty()) {
                ready = false;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", p.path("metadata").path("name").asText(""));
            item.put("app", p.path("metadata").path("labels").path("app").asText(""));
            item.put("phase", p.path("status").path("phase").asText("Unknown"));
            item.put("ready", ready);
            item.put("restarts", restarts);
            item.put("podIP", p.path("status").path("podIP").asText(null));
            list.add(item);
        }
        return list;
    }

    private static Boolean conditionStatus(Map<String, Object> conditions, String key) {
        Object val = conditions.get(key);
        if (val instanceof Map<?, ?> m) {
            return "True".equalsIgnoreCase(String.valueOf(m.get("status")));
        }
        return null;
    }

    private static String trimTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
