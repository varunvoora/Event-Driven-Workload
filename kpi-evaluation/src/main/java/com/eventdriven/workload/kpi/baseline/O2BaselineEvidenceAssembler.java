package com.eventdriven.workload.kpi.baseline;

import com.eventdriven.workload.kpi.model.ExperimentManifest;
import com.eventdriven.workload.kpi.model.ExperimentPhase;
import com.eventdriven.workload.kpi.model.TrialMeasurement;
import com.eventdriven.workload.kpi.model.TrialStatus;
import com.eventdriven.workload.kpi.rubric.Kpi2Rubric;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Ingests only verified, existing O2/O3 experiment artifacts from {@code reports/} without fabricating missing metrics.
 */
public final class O2BaselineEvidenceAssembler {

    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());

    private O2BaselineEvidenceAssembler() {
    }

    public static ExperimentManifest createSharedEnvelopeManifest(ExperimentPhase phase, String notes) {
        return new ExperimentManifest(
                phase,
                phase == ExperimentPhase.O2_BASELINE ? "o2-baseline-existing-evidence" : "o3-final-not-executed",
                "keda-2.21.0+k8s-authoritative-v1",
                "docker-desktop",
                "event-driven-workload",
                "k8s/",
                new ExperimentManifest.WorkloadProfile(
                        "D1=0,D2=10,D3=30,D4=70,D5=100",
                        70,
                        100,
                        100,
                        2500,
                        5
                ),
                new ExperimentManifest.ResourceEnvelope(
                        1,
                        10,
                        10,
                        3,
                        3,
                        2,
                        "100m",
                        "500m",
                        "256Mi",
                        "512Mi"
                ),
                new ExperimentManifest.StatisticalRequirements(
                        3,
                        30,
                        true,
                        true
                ),
                Instant.now(),
                false,
                notes
        );
    }

    public static List<TrialMeasurement> assembleFromReportsDirectory(Path reportsDir) throws IOException {
        List<TrialMeasurement> trials = new ArrayList<>();
        ingestNormalScalingSummary(reportsDir.resolve("normal-scaling-summary.json"), trials);
        ingestMetricFailureSummary(reportsDir.resolve("metric-failure-summary.json"), trials);
        ingestRecoverySummary(reportsDir.resolve("recovery-summary.json"), trials);
        ingestNegativeTestCsv(reportsDir.resolve("negative-test-results.csv"), trials);
        ingestLiveTrialsJson(reportsDir.resolve("kpi/o2-baseline/live-trials.json"), trials);
        return trials;
    }

    public static void ingestLiveTrialsJson(Path liveJsonPath, List<TrialMeasurement> out) throws IOException {
        if (!Files.exists(liveJsonPath)) {
            return;
        }
        List<TrialMeasurement> liveTrials = MAPPER.readValue(
                liveJsonPath.toFile(),
                new TypeReference<List<TrialMeasurement>>() { }
        );
        out.addAll(liveTrials);
    }

    public static Kpi2Rubric.DualRaterResult loadDualRaterIfPresent(Path dualRaterPath) throws IOException {
        if (!Files.exists(dualRaterPath)) {
            return null;
        }
        return MAPPER.readValue(dualRaterPath.toFile(), Kpi2Rubric.DualRaterResult.class);
    }

    private static void ingestNormalScalingSummary(Path jsonPath, List<TrialMeasurement> out) throws IOException {
        if (!Files.exists(jsonPath)) {
            return;
        }
        JsonNode root = MAPPER.readTree(jsonPath.toFile());
        if (!root.isArray()) {
            return;
        }
        for (JsonNode n : root) {
            String condition = n.path("Condition").asText("");
            Instant submitted = parseInstantOrNull(n.path("SubmittedAt").asText(null));
            Instant completed = parseInstantOrNull(n.path("CompletedAt").asText(null));
            Instant firstScaleUp = parseInstantOrNull(n.path("FirstScaleUpAt").asText(null));
            Double responsivenessMs = (submitted != null && firstScaleUp != null)
                    ? (double) Duration.between(submitted, firstScaleUp).toMillis()
                    : null;

            Double cpuPct = n.hasNonNull("PeakWorkerCpuPct") ? n.get("PeakWorkerCpuPct").asDouble() : null;
            Double memMb = n.hasNonNull("PeakWorkerMemMb") ? n.get("PeakWorkerMemMb").asDouble() : null;
            Integer maxReplicas = n.hasNonNull("MaxWorkerSpec") ? n.get("MaxWorkerSpec").asInt() : null;
            Long depth = n.hasNonNull("TargetDepth") ? n.get("TargetDepth").asLong() : null;

            out.add(new TrialMeasurement(
                    "O2-" + condition + "-RUN1",
                    ExperimentPhase.O2_BASELINE,
                    condition,
                    1,
                    TrialStatus.MEASURED,
                    submitted,
                    completed,
                    null, // per-request HTTP latency p95 was not captured in Prompt 9
                    responsivenessMs,
                    null, // HTTP total/error counts not captured in Prompt 9
                    null,
                    null,
                    null,
                    cpuPct,
                    memMb,
                    maxReplicas,
                    depth,
                    null,
                    "reports/normal-scaling-summary.json",
                    responsivenessMs == null ? "No scale-up triggered at target depth " + depth + " (worker remained at floor)"
                            : "Observed SubmittedAt->FirstScaleUpAt=" + responsivenessMs + "ms",
                    false
            ));
        }
    }

    private static void ingestMetricFailureSummary(Path jsonPath, List<TrialMeasurement> out) throws IOException {
        if (!Files.exists(jsonPath)) {
            return;
        }
        JsonNode root = MAPPER.readTree(jsonPath.toFile());
        if (!root.isArray()) {
            return;
        }
        for (JsonNode n : root) {
            String scenario = firstNonBlank(n.path("TestId").asText(""), n.path("Scenario").asText(""));
            String faultCondition = firstNonBlank(n.path("FaultCondition").asText(""), n.path("FaultType").asText(""));
            boolean allPassed = n.path("AllSafetyConditionsPassed").asBoolean(false);
            boolean notTreatedZero = n.path("NotTreatedAsValidZero").asBoolean(false);
            boolean safetyViolated = !(allPassed && notTreatedZero);
            Long maxFaultDepth = n.hasNonNull("MaxFaultRedisDepth") ? n.get("MaxFaultRedisDepth").asLong() : null;
            Long preFaultDepth = n.hasNonNull("PreFaultRedisDepth") ? n.get("PreFaultRedisDepth").asLong() : null;
            Integer maxReplicas = n.hasNonNull("MaxWorkerReplicas") ? n.get("MaxWorkerReplicas").asInt() : null;

            out.add(new TrialMeasurement(
                    "O2-" + scenario + "-RUN1",
                    ExperimentPhase.O2_BASELINE,
                    scenario,
                    1,
                    TrialStatus.MEASURED,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    safetyViolated,
                    null,
                    null,
                    maxReplicas,
                    maxFaultDepth != null ? maxFaultDepth : preFaultDepth,
                    maxFaultDepth,
                    "reports/metric-failure-summary.json",
                    "FaultCondition=" + faultCondition + ", SawKedaFallback=" + n.path("SawKedaFallback").asBoolean(false)
                            + ", NotTreatedAsValidZero=" + notTreatedZero,
                    false
            ));
        }
    }

    private static void ingestRecoverySummary(Path jsonPath, List<TrialMeasurement> out) throws IOException {
        if (!Files.exists(jsonPath)) {
            return;
        }
        JsonNode root = MAPPER.readTree(jsonPath.toFile());
        if (!root.isArray()) {
            return;
        }
        for (JsonNode n : root) {
            String scenario = firstNonBlank(n.path("TestId").asText(""), n.path("Scenario").asText(""));
            String faultCondition = firstNonBlank(n.path("FaultCondition").asText(""), n.path("FaultType").asText(""));
            Instant restoredAt = parseInstantOrNull(n.path("RestoredAt").asText(null));
            boolean passed = n.path("AllRecoveryCriteriaPassed").asBoolean(false);
            Double fallbackClearMs = n.hasNonNull("KedaFallbackClearedMs") ? n.get("KedaFallbackClearedMs").asDouble() : null;

            out.add(new TrialMeasurement(
                    "O2-" + scenario + "-RUN1",
                    ExperimentPhase.O2_BASELINE,
                    scenario,
                    1,
                    TrialStatus.MEASURED,
                    restoredAt,
                    null,
                    null,
                    fallbackClearMs,
                    null,
                    null,
                    passed,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    "reports/recovery-summary.json",
                    "FaultCondition=" + faultCondition + ", AdapterHealthyMs=" + n.path("AdapterHealthyMs").asText("null"),
                    false
            ));
        }
    }

    private static String firstNonBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary.trim();
        }
        return fallback != null ? fallback.trim() : "";
    }

    private static void ingestNegativeTestCsv(Path csvPath, List<TrialMeasurement> out) throws IOException {
        if (!Files.exists(csvPath)) {
            return;
        }
        List<String> lines = Files.readAllLines(csvPath);
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i).trim();
            if (line.isEmpty()) {
                continue;
            }
            List<String> cols = parseCsvLine(line);
            if (cols.size() < 9) {
                continue;
            }
            String testId = cols.get(0);
            String scenario = cols.get(1);
            String actualOutput = cols.get(4);
            String verdict = cols.get(5);
            Instant startedAt = parseInstantOrNull(cols.get(7));
            Instant finishedAt = parseInstantOrNull(cols.get(8));
            int minWorkerSpec = extractIntToken(actualOutput, "minWorkerSpec=", 0);
            long maxRedisDepth = extractLongToken(actualOutput, "maxRedisDepth=", -1L);
            boolean passed = "PASS".equalsIgnoreCase(verdict);

            out.add(new TrialMeasurement(
                    "O2-" + testId + "-RUN1",
                    ExperimentPhase.O2_BASELINE,
                    testId,
                    1,
                    TrialStatus.MEASURED,
                    startedAt,
                    finishedAt,
                    null,
                    null,
                    null,
                    null,
                    passed,
                    !passed,
                    null,
                    null,
                    minWorkerSpec > 0 ? minWorkerSpec : null,
                    maxRedisDepth >= 0 ? maxRedisDepth : null,
                    maxRedisDepth >= 0 ? maxRedisDepth : null,
                    "reports/negative-test-results.csv",
                    "Scenario=" + scenario + ", Verdict=" + verdict,
                    false
            ));
        }
    }

    private static int extractIntToken(String text, String prefix, int def) {
        if (text == null) {
            return def;
        }
        int idx = text.indexOf(prefix);
        if (idx < 0) {
            return def;
        }
        int start = idx + prefix.length();
        int end = start;
        while (end < text.length() && Character.isDigit(text.charAt(end))) {
            end++;
        }
        return end > start ? parseIntOrDefault(text.substring(start, end), def) : def;
    }

    private static long extractLongToken(String text, String prefix, long def) {
        int val = extractIntToken(text, prefix, -1);
        return val >= 0 ? val : def;
    }

    private static Instant parseInstantOrNull(String raw) {
        if (raw == null || raw.isBlank() || raw.startsWith("N/A")) {
            return null;
        }
        try {
            return Instant.parse(raw.trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    private static int parseIntOrDefault(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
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
}
