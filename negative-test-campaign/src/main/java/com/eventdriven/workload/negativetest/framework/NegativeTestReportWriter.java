package com.eventdriven.workload.negativetest.framework;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Persists raw per-test logs, time-series measurements, JSON summaries, and Markdown test reports.
 */
public final class NegativeTestReportWriter {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .enable(SerializationFeature.INDENT_OUTPUT);

    private NegativeTestReportWriter() {
    }

    public static void writeCaseArtifacts(Path outputDir, NegativeTestCaseRecord record) throws IOException {
        Files.createDirectories(outputDir);
        Path logFile = outputDir.resolve(record.testId() + ".log");
        Path metricsFile = outputDir.resolve(record.testId() + "-measurements.json");
        Path summaryFile = outputDir.resolve(record.testId() + "-record.json");

        Files.write(logFile, record.logs(), StandardCharsets.UTF_8);
        MAPPER.writeValue(metricsFile.toFile(), record.measurements());
        MAPPER.writeValue(summaryFile.toFile(), record);
    }

    public static void writeCampaignReport(
            Path outputDir,
            String campaignTitle,
            String configurationVersion,
            List<NegativeTestCaseRecord> records
    ) throws IOException {
        Files.createDirectories(outputDir);
        List<NegativeTestCaseRecord> ordered = records.stream()
                .sorted(Comparator.comparing(NegativeTestCaseRecord::testId))
                .toList();

        long passedCount = ordered.stream().filter(NegativeTestCaseRecord::passed).count();
        long failedCount = ordered.size() - passedCount;

        Map<String, Object> jsonSummary = new LinkedHashMap<>();
        jsonSummary.put("campaignTitle", campaignTitle);
        jsonSummary.put("generatedAt", Instant.now().toString());
        jsonSummary.put("configurationVersion", configurationVersion);
        jsonSummary.put("totalTests", ordered.size());
        jsonSummary.put("passed", passedCount);
        jsonSummary.put("failed", failedCount);
        jsonSummary.put("results", ordered);

        MAPPER.writeValue(outputDir.resolve("campaign-report.json").toFile(), jsonSummary);

        StringBuilder md = new StringBuilder();
        md.append("# ").append(campaignTitle).append("\n\n");
        md.append("- **Generated At:** `").append(Instant.now()).append("`\n");
        md.append("- **Configuration Version:** `").append(configurationVersion).append("`\n");
        md.append("- **Result Summary:** `").append(passedCount).append("/").append(ordered.size()).append("` passed, `")
                .append(failedCount).append("` failed\n\n");

        md.append("## Summary Matrix\n\n");
        md.append("| Test ID | Scenario | Environment | Status | Queue Intact | Unique Jobs | Min/Max/Final Replicas | Recovery |\n");
        md.append("|---|---|---|---|---|---|---|---|\n");
        for (NegativeTestCaseRecord r : ordered) {
            md.append("| ").append(r.testId())
                    .append(" | ").append(r.testName())
                    .append(" | ").append(r.environment())
                    .append(" | ").append(r.passed() ? "PASS" : "FAIL")
                    .append(" | ").append(r.queueIntegrity().intact())
                    .append(" | ").append(r.completedJobUniqueness().unique())
                    .append(" (`").append(r.completedJobUniqueness().duplicateExecutions()).append("` dups)")
                    .append(" | `").append(r.workerReplicas().minObservedReplicas())
                    .append("/").append(r.workerReplicas().maxObservedReplicas())
                    .append("/").append(r.workerReplicas().finalReplicas()).append("`")
                    .append(" | ").append(r.recovery().recovered())
                    .append(" (`").append(r.recovery().recoveryDurationMs()).append("ms`) |\n");
        }
        md.append("\n## Detailed Evidence Per Test\n\n");
        for (NegativeTestCaseRecord r : ordered) {
            md.append("### ").append(r.testId()).append(": ").append(r.testName()).append(" (")
                    .append(r.passed() ? "PASS" : "FAIL").append(")\n\n");
            md.append("- **Configuration Version:** `").append(r.configurationVersion()).append("`\n");
            md.append("- **Fixture ID / Seed:** `").append(r.fixture().fixtureId())
                    .append("` / `").append(r.fixture().deterministicSeed()).append("`\n");
            md.append("- **Preconditions:** `").append(MAPPER.writeValueAsString(r.preconditions()).replace("\r", "").replace("\n", " ")).append("`\n");
            md.append("- **Fault Injected:** `").append(r.faultInjection().faultType()).append("` on `")
                    .append(r.faultInjection().target()).append("` at `").append(r.faultInjection().injectedAt()).append("`\n");
            md.append("- **Expected Behaviour:** ").append(r.expectedBehavior()).append("\n");
            md.append("- **Actual Behaviour:** ").append(r.actualBehavior()).append("\n");
            md.append("- **Queue Integrity:** ").append(r.queueIntegrity().details()).append("\n");
            md.append("- **Completed Job Uniqueness:** ").append(r.completedJobUniqueness().details()).append("\n");
            md.append("- **Worker Replica Count:** ").append(r.workerReplicas().details()).append("\n");
            md.append("- **Recovery Verification:** ").append(r.recovery().details()).append("\n");
            md.append("- **Artifacts:** `").append(r.testId()).append(".log`, `")
                    .append(r.testId()).append("-measurements.json`, `").append(r.testId()).append("-record.json`\n\n");
        }

        Files.writeString(outputDir.resolve("NEGATIVE_TEST_REPORT.md"), md.toString(), StandardCharsets.UTF_8);
    }
}
