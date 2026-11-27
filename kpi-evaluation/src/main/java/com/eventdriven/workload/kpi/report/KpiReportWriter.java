package com.eventdriven.workload.kpi.report;

import com.eventdriven.workload.kpi.model.EvaluationStatus;
import com.eventdriven.workload.kpi.model.ExperimentManifest;
import com.eventdriven.workload.kpi.model.ExperimentPhase;
import com.eventdriven.workload.kpi.model.KpiEvaluationResult;
import com.eventdriven.workload.kpi.model.TrialMeasurement;
import com.eventdriven.workload.kpi.rubric.Kpi2Rubric;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes machine-readable CSV/JSON datasets, trial logs, frozen KPI-2 rubric artifacts,
 * and O2-vs-O3 Markdown comparison reports while preserving strict synthetic-fixture labeling.
 */
public final class KpiReportWriter {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .enable(SerializationFeature.INDENT_OUTPUT);

    private KpiReportWriter() {
    }

    public static void writeFrozenRubric(Path kpiRoot, Kpi2Rubric.FrozenRubricDefinition rubric) throws IOException {
        Path rubricDir = kpiRoot.resolve("rubric");
        Files.createDirectories(rubricDir);

        MAPPER.writeValue(rubricDir.resolve("kpi2-rubric-v1.json").toFile(), rubric);

        StringBuilder md = new StringBuilder();
        md.append("# Frozen KPI-2 Scoring Rubric (`").append(rubric.rubricVersion()).append("`)\n\n");
        md.append("- **Status:** `").append(rubric.frozen() ? "FROZEN" : "UNFROZEN").append("`\n");
        md.append("- **Frozen At (UTC):** `").append(rubric.frozenAt()).append("`\n");
        md.append("- **Scale:** `0–").append(rubric.maxTotalScore()).append("`\n");
        md.append("- **Inter-Rater Disagreement Threshold:** `> ").append(rubric.interRaterDisagreementThreshold())
                .append("` points requires formal adjudication\n");
        md.append("- **SHA-256 Lock:** `").append(rubric.sha256Checksum()).append("`\n\n");
        md.append("> [!IMPORTANT]\n");
        md.append("> This rubric is frozen prior to O3 execution. Dual independent raters (`raterA` and `raterB`) ")
                .append("must each score all 5 criteria independently against recorded logs and cluster telemetry.\n\n");
        md.append("## Criteria Breakdown (100 Points Total)\n\n");
        md.append("| ID | Criterion | Max Points | Description | Scoring Anchors |\n");
        md.append("| --- | --- | ---: | --- | --- |\n");
        for (Kpi2Rubric.RubricCriterion c : rubric.criteria()) {
            md.append("| `").append(c.criterionId()).append("` | ")
                    .append(c.name()).append(" | ")
                    .append(c.maxPoints()).append(" | ")
                    .append(c.description()).append(" | ")
                    .append(c.scoringAnchors()).append(" |\n");
        }

        Files.writeString(rubricDir.resolve("kpi2-rubric-v1.md"), md.toString(), StandardCharsets.UTF_8);
    }

    public static void writePhaseArtifacts(
            Path kpiRoot,
            ExperimentManifest manifest,
            List<TrialMeasurement> trials,
            List<KpiEvaluationResult> results,
            Kpi2Rubric.DualRaterResult kpi2Assessment,
            boolean executed
    ) throws IOException {
        Path phaseDir = kpiRoot.resolve(manifest.phase().slug());
        Path logsDir = kpiRoot.resolve("trial-logs");
        Files.createDirectories(phaseDir);
        Files.createDirectories(logsDir);

        MAPPER.writeValue(phaseDir.resolve("manifest.json").toFile(), manifest);
        MAPPER.writeValue(phaseDir.resolve("trials.json").toFile(), trials);
        MAPPER.writeValue(phaseDir.resolve("kpi-results.json").toFile(), results);
        if (kpi2Assessment != null) {
            MAPPER.writeValue(phaseDir.resolve("kpi2-assessment.json").toFile(), kpi2Assessment);
        }

        writeTrialsCsv(phaseDir.resolve("trials.csv"), trials);
        writeKpiResultsCsv(phaseDir.resolve("kpi-results.csv"), results);
        writeTrialExecutionLog(logsDir.resolve(manifest.phase().slug() + "-trials.log"), manifest, trials, executed);
        writePhaseSummaryMarkdown(
                phaseDir.resolve(manifest.phase().slug() + "-summary.md"),
                manifest, trials, results, kpi2Assessment, executed
        );
    }

    public static void writeComparisonReport(
            Path kpiRoot,
            ExperimentManifest o2Manifest,
            List<KpiEvaluationResult> o2Results,
            boolean o2Executed,
            ExperimentManifest o3Manifest,
            List<KpiEvaluationResult> o3Results,
            boolean o3Executed,
            Kpi2Rubric.FrozenRubricDefinition rubric
    ) throws IOException {
        Path compDir = kpiRoot.resolve("comparison");
        Files.createDirectories(compDir);

        boolean anySynthetic = o2Manifest.syntheticFixture() || o3Manifest.syntheticFixture();

        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < o2Results.size(); i++) {
            KpiEvaluationResult o2 = o2Results.get(i);
            KpiEvaluationResult o3 = o3Results.get(i);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("kpi", o2.kpiId().code());
            row.put("title", o2.kpiId().title());
            row.put("o2Status", o2.status().name());
            row.put("o2Value", o2.primaryValue());
            row.put("o2MeasuredTrials", o2.measuredTrials());
            row.put("o3Status", o3Executed ? o3.status().name() : "NOT_EXECUTED_INSUFFICIENT_EVIDENCE");
            row.put("o3Value", o3.primaryValue());
            row.put("o3MeasuredTrials", o3.measuredTrials());
            row.put("unit", o2.primaryUnit());
            row.put("delta", (o2.primaryValue() != null && o3.primaryValue() != null)
                    ? round4(o3.primaryValue() - o2.primaryValue()) : null);
            row.put("syntheticFixture", anySynthetic);
            rows.add(row);
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("generatedAt", Instant.now().toString());
        payload.put("syntheticFixture", anySynthetic);
        payload.put("rubricVersion", rubric.rubricVersion());
        payload.put("rubricChecksum", rubric.sha256Checksum());
        payload.put("o2Executed", o2Executed);
        payload.put("o3Executed", o3Executed);
        payload.put("o2ConfigurationVersion", o2Manifest.configurationVersion());
        payload.put("o3ConfigurationVersion", o3Manifest.configurationVersion());
        payload.put("kpis", rows);
        MAPPER.writeValue(compDir.resolve("comparison.json").toFile(), payload);

        StringBuilder md = new StringBuilder();
        if (anySynthetic) {
            md.append("# [SYNTHETIC_TEST_FIXTURE] O2 vs O3 KPI Comparison Report\n\n");
            md.append("> [!WARNING]\n");
            md.append("> **SYNTHETIC_TEST_FIXTURE:** Generated strictly from automated unit/integration test fixtures. Not real cluster data.\n\n");
        } else {
            md.append("# Event-Driven Workload — O2 vs O3 KPI Comparison Report\n\n");
        }

        md.append("- **Generated At (UTC):** `").append(Instant.now()).append("`\n");
        md.append("- **O2 Phase Status:** `").append(o2Executed ? "PARTIAL_BASELINE_EVIDENCE_COLLECTED" : "NOT_EXECUTED").append("` (`config=")
                .append(o2Manifest.configurationVersion()).append("`)\n");
        md.append("- **O3 Phase Status:** `").append(o3Executed ? "EXECUTED" : "NOT_EXECUTED — AWAITING APPROVAL").append("` (`config=")
                .append(o3Manifest.configurationVersion()).append("`)\n");
        md.append("- **Frozen KPI-2 Rubric:** `").append(rubric.rubricVersion()).append("` (`sha256=").append(rubric.sha256Checksum()).append("`)\n");
        md.append("- **Shared Workload Profile:** normal sweep `").append(o2Manifest.workloadProfile().normalSweepDepths())
                .append("`, fault backlog `").append(o2Manifest.workloadProfile().faultBacklogJobs())
                .append("`, high backlog `").append(o2Manifest.workloadProfile().highBacklogJobs())
                .append("`, warm-up excluded `").append(o2Manifest.workloadProfile().warmupTrialsPerLatencyCondition()).append("`\n");
        md.append("- **Shared Resource Envelope:** workers `").append(o2Manifest.resourceEnvelope().minReplicas())
                .append("..").append(o2Manifest.resourceEnvelope().maxReplicas())
                .append("`, CPU `").append(o2Manifest.resourceEnvelope().workerCpuRequest()).append("/").append(o2Manifest.resourceEnvelope().workerCpuLimit())
                .append("`, Memory `").append(o2Manifest.resourceEnvelope().workerMemoryRequest()).append("/").append(o2Manifest.resourceEnvelope().workerMemoryLimit())
                .append("`\n\n");

        md.append("## KPI Comparison Matrix\n\n");
        md.append("| KPI | Metric | O2 Value | O2 Status | O2 Samples | O3 Value | O3 Status | O3 Samples | Delta |\n");
        md.append("| --- | --- | ---: | --- | ---: | ---: | --- | ---: | ---: |\n");
        for (int i = 0; i < o2Results.size(); i++) {
            KpiEvaluationResult o2 = o2Results.get(i);
            KpiEvaluationResult o3 = o3Results.get(i);
            String o2Val = formatNum(o2.primaryValue(), o2.primaryUnit());
            String o3Val = o3Executed ? formatNum(o3.primaryValue(), o3.primaryUnit()) : "N/A (NOT EXECUTED)";
            String o3Stat = o3Executed ? o3.status().name() : "INSUFFICIENT_EVIDENCE (NOT EXECUTED)";
            String delta = (o2.primaryValue() != null && o3.primaryValue() != null)
                    ? formatNum(round4(o3.primaryValue() - o2.primaryValue()), "") : "N/A";
            md.append("| **").append(o2.kpiId().code()).append("** | ").append(o2.kpiId().title())
                    .append(" | ").append(o2Val).append(" | `").append(o2.status()).append("` | ").append(o2.measuredTrials())
                    .append(" | ").append(o3Val).append(" | `").append(o3Stat).append("` | ").append(o3.measuredTrials())
                    .append(" | ").append(delta).append(" |\n");
        }

        md.append("\n## O2 Detailed Findings & Statistical Limitations\n\n");
        for (KpiEvaluationResult r : o2Results) {
            md.append("- **").append(r.kpiId().code()).append(" (").append(r.kpiId().title()).append("):** ")
                    .append("`").append(r.status()).append("` — ").append(r.summary());
            if (!r.limitations().isBlank()) {
                md.append(" _Limitation:_ ").append(r.limitations());
            }
            if (!r.evidenceSources().isEmpty()) {
                md.append(" _Sources:_ `").append(String.join(", ", r.evidenceSources())).append("`");
            }
            md.append("\n");
        }

        md.append("\n## Evidence Traceability & Trial Status Accounting\n\n");
        md.append("| KPI | Phase | Measured | Warm-Up Excluded | Failed | Incomplete | Excluded | Percentiles (p50 / p95 / p99) | Evidence Sources | Sample Trial IDs |\n");
        md.append("| --- | --- | ---: | ---: | ---: | ---: | ---: | --- | --- | --- |\n");
        List<KpiEvaluationResult> traceRows = new ArrayList<>(o2Results);
        traceRows.addAll(o3Results);
        for (KpiEvaluationResult r : traceRows) {
            String pctText = (r.p50() != null || r.p95() != null || r.p99() != null)
                    ? formatNum(r.p50(), "") + " / " + formatNum(r.p95(), "") + " / " + formatNum(r.p99(), "")
                    : "N/A";
            String srcText = r.evidenceSources().isEmpty() ? "NONE" : String.join(", ", r.evidenceSources());
            String idsText = r.evidenceTrialIds().isEmpty() ? "NONE"
                    : (r.evidenceTrialIds().size() <= 5
                    ? String.join(", ", r.evidenceTrialIds())
                    : String.join(", ", r.evidenceTrialIds().subList(0, 4)) + ", ... (" + r.evidenceTrialIds().size() + " total)");
            md.append("| `").append(r.kpiId().code()).append("` | `").append(r.phase().slug()).append("` | ")
                    .append(r.measuredTrials()).append(" | ").append(r.warmupExcludedTrials()).append(" | ")
                    .append(r.failedTrials()).append(" | ").append(r.incompleteTrials()).append(" | ")
                    .append(r.excludedTrials()).append(" | ").append(pctText).append(" | `")
                    .append(srcText).append("` | `").append(idsText).append("` |\n");
        }

        md.append("\n## Missing Evidence Required Before Final O2 vs O3 Verdict\n\n");
        if (!o3Executed) {
            md.append("1. **O3 Final Experiment Has Not Been Executed:** Per evaluation governance, O3 runs are intentionally stopped awaiting explicit approval.\n");
        }
        md.append("2. **Stochastic Sample Sizes (>= 3 repeated trials):** Existing O2 fault/recovery reports contain single-run (`N=1`) observations per condition (`F1..F5`, `R1..R3`), plus O2 `F5` failed (`NotTreatedAsValidZero=false`).\n");
        md.append("3. **Latency & Error Rate Sample Sizes (>= 30 non-warmup trials):** Existing O2 runs lack per-request HTTP latency samples (`KPI-6`) and declared-load HTTP error counts (`KPI-5`), and have `n=3` scaling responsiveness timings (`D3`, `D4`, `D5`) rather than `>= 30` trials.\n");
        md.append("4. **Dual Independent Rater KPI-2 Sheets:** No O2/O3 independent dual-rater scoring sheets have been submitted yet against frozen `").append(rubric.rubricVersion()).append("`.\n");

        Files.writeString(compDir.resolve("o2-vs-o3-comparison.md"), md.toString(), StandardCharsets.UTF_8);
    }

    private static void writeTrialsCsv(Path path, List<TrialMeasurement> trials) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("trial_id,phase,condition,trial_index,status,started_at,finished_at,request_latency_ms,scaling_responsiveness_ms,http_requests_total,http_requests_failed,recovered,safety_violated,worker_cpu_pct,worker_mem_mb,worker_replicas_observed,redis_queue_depth_peak,unseen_accumulated_work,synthetic_fixture,evidence_source,notes\n");
        for (TrialMeasurement t : trials) {
            sb.append(csv(t.trialId())).append(',')
                    .append(csv(t.phase().slug())).append(',')
                    .append(csv(t.condition())).append(',')
                    .append(t.trialIndex()).append(',')
                    .append(csv(t.status().name())).append(',')
                    .append(csv(t.startedAt())).append(',')
                    .append(csv(t.finishedAt())).append(',')
                    .append(csv(t.requestLatencyMs())).append(',')
                    .append(csv(t.scalingResponsivenessMs())).append(',')
                    .append(csv(t.httpRequestsTotal())).append(',')
                    .append(csv(t.httpRequestsFailed())).append(',')
                    .append(csv(t.recovered())).append(',')
                    .append(csv(t.safetyViolated())).append(',')
                    .append(csv(t.workerCpuPct())).append(',')
                    .append(csv(t.workerMemMb())).append(',')
                    .append(csv(t.workerReplicasObserved())).append(',')
                    .append(csv(t.redisQueueDepthPeak())).append(',')
                    .append(csv(t.unseenAccumulatedWork())).append(',')
                    .append(t.syntheticFixture()).append(',')
                    .append(csv(t.evidenceSource())).append(',')
                    .append(csv(t.notes())).append('\n');
        }
        Files.writeString(path, sb.toString(), StandardCharsets.UTF_8);
    }

    private static void writeKpiResultsCsv(Path path, List<KpiEvaluationResult> results) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("kpi_id,title,phase,status,primary_value,primary_unit,p50,p95,p99,total_trials,measured_trials,warmup_excluded,failed_trials,incomplete_trials,excluded_trials,threshold_rule,summary,limitations\n");
        for (KpiEvaluationResult r : results) {
            sb.append(csv(r.kpiId().code())).append(',')
                    .append(csv(r.kpiId().title())).append(',')
                    .append(csv(r.phase().slug())).append(',')
                    .append(csv(r.status().name())).append(',')
                    .append(csv(r.primaryValue())).append(',')
                    .append(csv(r.primaryUnit())).append(',')
                    .append(csv(r.p50())).append(',')
                    .append(csv(r.p95())).append(',')
                    .append(csv(r.p99())).append(',')
                    .append(r.totalTrials()).append(',')
                    .append(r.measuredTrials()).append(',')
                    .append(r.warmupExcludedTrials()).append(',')
                    .append(r.failedTrials()).append(',')
                    .append(r.incompleteTrials()).append(',')
                    .append(r.excludedTrials()).append(',')
                    .append(csv(r.thresholdRule())).append(',')
                    .append(csv(r.summary())).append(',')
                    .append(csv(r.limitations())).append('\n');
        }
        Files.writeString(path, sb.toString(), StandardCharsets.UTF_8);
    }

    private static void writeTrialExecutionLog(
            Path path,
            ExperimentManifest manifest,
            List<TrialMeasurement> trials,
            boolean executed
    ) throws IOException {
        StringBuilder sb = new StringBuilder();
        if (manifest.syntheticFixture()) {
            sb.append("# SYNTHETIC_TEST_FIXTURE — NOT REAL CLUSTER DATA\n");
        }
        sb.append("phase=").append(manifest.phase().slug())
                .append(" datasetId=").append(manifest.datasetId())
                .append(" configVersion=").append(manifest.configurationVersion())
                .append(" executed=").append(executed)
                .append(" capturedAt=").append(manifest.capturedAt())
                .append('\n');
        if (!executed && trials.isEmpty()) {
            sb.append("[INFO] Phase ").append(manifest.phase().slug()).append(" NOT EXECUTED — awaiting approval.\n");
        } else {
            for (TrialMeasurement t : trials) {
                sb.append("trial=").append(t.trialId())
                        .append(" cond=").append(t.condition())
                        .append(" status=").append(t.status())
                        .append(" latMs=").append(t.requestLatencyMs())
                        .append(" respMs=").append(t.scalingResponsivenessMs())
                        .append(" recovered=").append(t.recovered())
                        .append(" safetyViolated=").append(t.safetyViolated())
                        .append(" src=").append(t.evidenceSource())
                        .append('\n');
            }
        }
        Files.writeString(path, sb.toString(), StandardCharsets.UTF_8);
    }

    private static void writePhaseSummaryMarkdown(
            Path path,
            ExperimentManifest manifest,
            List<TrialMeasurement> trials,
            List<KpiEvaluationResult> results,
            Kpi2Rubric.DualRaterResult kpi2Assessment,
            boolean executed
    ) throws IOException {
        StringBuilder md = new StringBuilder();
        if (manifest.syntheticFixture()) {
            md.append("# [SYNTHETIC_TEST_FIXTURE] ").append(manifest.phase().slug()).append(" Summary\n\n");
        } else {
            md.append("# KPI Phase Summary — `").append(manifest.phase().slug()).append("`\n\n");
        }
        md.append("- **Dataset ID:** `").append(manifest.datasetId()).append("`\n");
        md.append("- **Executed:** `").append(executed).append("`\n");
        md.append("- **Configuration Version:** `").append(manifest.configurationVersion()).append("`\n");
        md.append("- **Trial Records:** `").append(trials.size()).append("`\n");
        md.append("- **Notes:** ").append(manifest.notes()).append("\n\n");

        md.append("| KPI | Status | Primary Value | Measured Trials | Warm-Up Excluded | Failed | Limitations |\n");
        md.append("| --- | --- | ---: | ---: | ---: | ---: | --- |\n");
        for (KpiEvaluationResult r : results) {
            md.append("| `").append(r.kpiId().code()).append("` | `")
                    .append(executed ? r.status().name() : EvaluationStatus.INSUFFICIENT_EVIDENCE.name())
                    .append("` | ").append(formatNum(r.primaryValue(), r.primaryUnit()))
                    .append(" | ").append(r.measuredTrials())
                    .append(" | ").append(r.warmupExcludedTrials())
                    .append(" | ").append(r.failedTrials())
                    .append(" | ").append(r.limitations().isBlank() ? "None" : r.limitations())
                    .append(" |\n");
        }
        if (kpi2Assessment != null) {
            md.append("\n## KPI-2 Dual-Rater Status\n\n");
            md.append("- Valid: `").append(kpi2Assessment.valid()).append("` — ").append(kpi2Assessment.statusMessage()).append("\n");
        }
        Files.writeString(path, md.toString(), StandardCharsets.UTF_8);
    }

    private static String csv(Object v) {
        if (v == null) {
            return "";
        }
        String s = String.valueOf(v);
        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    private static String formatNum(Double value, String unit) {
        if (value == null) {
            return "MISSING (null)";
        }
        return unit == null || unit.isBlank() ? String.valueOf(value) : value + " " + unit;
    }

    private static double round4(double v) {
        return Math.round(v * 10_000.0) / 10_000.0;
    }
}
