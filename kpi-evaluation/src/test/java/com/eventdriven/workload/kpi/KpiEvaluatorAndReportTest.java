package com.eventdriven.workload.kpi;

import com.eventdriven.workload.kpi.baseline.O2BaselineEvidenceAssembler;
import com.eventdriven.workload.kpi.evaluator.KpiEvaluator;
import com.eventdriven.workload.kpi.model.EvaluationStatus;
import com.eventdriven.workload.kpi.model.ExperimentManifest;
import com.eventdriven.workload.kpi.model.ExperimentPhase;
import com.eventdriven.workload.kpi.model.KpiEvaluationResult;
import com.eventdriven.workload.kpi.model.KpiId;
import com.eventdriven.workload.kpi.model.TrialMeasurement;
import com.eventdriven.workload.kpi.model.TrialStatus;
import com.eventdriven.workload.kpi.report.KpiReportWriter;
import com.eventdriven.workload.kpi.rubric.Kpi2Rubric;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class KpiEvaluatorAndReportTest {

    @Test
    void validatesSyntheticO2VsO3ComparisonAndNeverTouchesRealReports(@TempDir Path tempDir) throws Exception {
        Kpi2Rubric.FrozenRubricDefinition rubric = Kpi2Rubric.createDefaultFrozen(Instant.parse("2026-11-26T19:15:00Z"));

        Kpi2Rubric.RaterAssessment raterA = new Kpi2Rubric.RaterAssessment(
                "synthetic-rater-A", Instant.now(),
                Map.of(
                        "C1_UNSEEN_BACKLOG_CONTROL", 23,
                        "C2_REPLICA_FLOOR_PRESERVATION", 25,
                        "C3_BLINDNESS_DETECTION_LATENCY", 18,
                        "C4_QUEUE_AND_IDEMPOTENCY_INTEGRITY", 20,
                        "C5_POST_RECOVERY_DRAIN_ORDERING", 10
                ),
                "SYNTHETIC_TEST_FIXTURE rater A"
        );
        Kpi2Rubric.RaterAssessment raterB = new Kpi2Rubric.RaterAssessment(
                "synthetic-rater-B", Instant.now(),
                Map.of(
                        "C1_UNSEEN_BACKLOG_CONTROL", 21,
                        "C2_REPLICA_FLOOR_PRESERVATION", 25,
                        "C3_BLINDNESS_DETECTION_LATENCY", 18,
                        "C4_QUEUE_AND_IDEMPOTENCY_INTEGRITY", 20,
                        "C5_POST_RECOVERY_DRAIN_ORDERING", 8
                ),
                "SYNTHETIC_TEST_FIXTURE rater B"
        );
        Kpi2Rubric.DualRaterResult o3DualRater = Kpi2Rubric.evaluateDualRaters(
                "SYNTH-KPI2-O3", ExperimentPhase.O3_FINAL, rubric, raterA, raterB, null
        );

        List<TrialMeasurement> o2Synthetic = buildSyntheticTrials(ExperimentPhase.O2_BASELINE, true);
        List<TrialMeasurement> o3Synthetic = buildSyntheticTrials(ExperimentPhase.O3_FINAL, false);

        KpiEvaluator evaluator = new KpiEvaluator(KpiEvaluator.KpiPolicyThresholds.defaults());
        List<KpiEvaluationResult> o2Results = evaluator.evaluateAll(ExperimentPhase.O2_BASELINE, o2Synthetic, null);
        List<KpiEvaluationResult> o3Results = evaluator.evaluateAll(ExperimentPhase.O3_FINAL, o3Synthetic, o3DualRater);

        assertThat(statusOf(o2Results, KpiId.KPI_1)).isEqualTo(EvaluationStatus.FAIL);
        assertThat(statusOf(o2Results, KpiId.KPI_2)).isEqualTo(EvaluationStatus.INSUFFICIENT_EVIDENCE);

        assertThat(statusOf(o3Results, KpiId.KPI_1)).isEqualTo(EvaluationStatus.PASS);
        assertThat(statusOf(o3Results, KpiId.KPI_2)).isEqualTo(EvaluationStatus.PASS);
        assertThat(statusOf(o3Results, KpiId.KPI_3)).isEqualTo(EvaluationStatus.PASS);
        assertThat(statusOf(o3Results, KpiId.KPI_4)).isEqualTo(EvaluationStatus.PASS);
        assertThat(statusOf(o3Results, KpiId.KPI_5)).isEqualTo(EvaluationStatus.PASS);
        assertThat(statusOf(o3Results, KpiId.KPI_6)).isEqualTo(EvaluationStatus.PASS);

        ExperimentManifest o2Manifest = syntheticManifest(ExperimentPhase.O2_BASELINE);
        ExperimentManifest o3Manifest = syntheticManifest(ExperimentPhase.O3_FINAL);

        Path outRoot = tempDir.resolve("test-kpi-output");
        KpiReportWriter.writeFrozenRubric(outRoot, rubric);
        KpiReportWriter.writePhaseArtifacts(outRoot, o2Manifest, o2Synthetic, o2Results, null, true);
        KpiReportWriter.writePhaseArtifacts(outRoot, o3Manifest, o3Synthetic, o3Results, o3DualRater, true);
        KpiReportWriter.writeComparisonReport(outRoot, o2Manifest, o2Results, true, o3Manifest, o3Results, true, rubric);

        String comparisonMd = Files.readString(outRoot.resolve("comparison/o2-vs-o3-comparison.md"));
        assertThat(comparisonMd).contains("SYNTHETIC_TEST_FIXTURE");
        assertThat(comparisonMd).contains("Evidence Traceability & Trial Status Accounting");
        assertThat(Files.exists(outRoot.resolve("o3-final/kpi-results.csv"))).isTrue();
    }

    @Test
    void rejectsLatencyPassWhenSampleCount30IsSplitBelow30PerCondition() {
        List<TrialMeasurement> split = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            split.add(new TrialMeasurement(
                    "SYNTH-SPLIT-D2-" + i, ExperimentPhase.O2_BASELINE, "D2", i, TrialStatus.MEASURED,
                    Instant.now(), Instant.now(), 90.0, 8_000.0, 50L, 0L, null, null,
                    null, null, 1, 10L, null, "SYNTHETIC_TEST_FIXTURE", "split D2", true
            ));
            split.add(new TrialMeasurement(
                    "SYNTH-SPLIT-D3-" + i, ExperimentPhase.O2_BASELINE, "D3", i, TrialStatus.MEASURED,
                    Instant.now(), Instant.now(), 110.0, 12_000.0, 50L, 0L, null, null,
                    null, null, 3, 30L, null, "SYNTHETIC_TEST_FIXTURE", "split D3", true
            ));
        }
        KpiEvaluator evaluator = new KpiEvaluator(KpiEvaluator.KpiPolicyThresholds.defaults());
        List<KpiEvaluationResult> results = evaluator.evaluateAll(ExperimentPhase.O2_BASELINE, split, null);

        assertThat(statusOf(results, KpiId.KPI_3)).isEqualTo(EvaluationStatus.INSUFFICIENT_EVIDENCE);
        assertThat(statusOf(results, KpiId.KPI_5)).isEqualTo(EvaluationStatus.INSUFFICIENT_EVIDENCE);
        assertThat(statusOf(results, KpiId.KPI_6)).isEqualTo(EvaluationStatus.INSUFFICIENT_EVIDENCE);
    }

    private static List<TrialMeasurement> buildSyntheticTrials(ExperimentPhase phase, boolean injectO2Violation) {
        List<TrialMeasurement> list = new ArrayList<>();
        // 35 trials (5 warmup + 30 measured) for latency + scaling responsiveness + HTTP error rate
        for (int i = 1; i <= 35; i++) {
            TrialStatus st = i <= 5 ? TrialStatus.WARMUP_EXCLUDED : TrialStatus.MEASURED;
            list.add(new TrialMeasurement(
                    "SYNTH-" + phase.slug() + "-L-" + i, phase, "D3", i, st,
                    Instant.parse("2026-11-26T20:00:00Z"), Instant.parse("2026-11-26T20:00:05Z"),
                    110.0 + i, 12_000.0 + (i * 100.0), 100L, 0L,
                    null, null, 85.0, 290.0, 3, 30L, null,
                    "SYNTHETIC_TEST_FIXTURE", "synthetic load trial", true
            ));
        }
        // 3 stochastic fault/recovery trials
        for (int i = 1; i <= 3; i++) {
            boolean safetyViolated = injectO2Violation && i == 3;
            list.add(new TrialMeasurement(
                    "SYNTH-" + phase.slug() + "-F-" + i, phase, "F5", i, TrialStatus.MEASURED,
                    Instant.parse("2026-11-26T20:10:00Z"), Instant.parse("2026-11-26T20:11:00Z"),
                    null, null, null, null,
                    true, safetyViolated, null, null, 2, 70L, 5L,
                    "SYNTHETIC_TEST_FIXTURE", "synthetic fault trial", true
            ));
        }
        return list;
    }

    private static ExperimentManifest syntheticManifest(ExperimentPhase phase) {
        ExperimentManifest base = O2BaselineEvidenceAssembler.createSharedEnvelopeManifest(phase, "SYNTHETIC_TEST_FIXTURE");
        return new ExperimentManifest(
                phase, "synthetic-" + phase.slug(), base.configurationVersion(),
                base.clusterContext(), base.namespace(), base.authoritativeManifestDir(),
                base.workloadProfile(), base.resourceEnvelope(), base.statisticalRequirements(),
                Instant.now(), true, "SYNTHETIC_TEST_FIXTURE — test only"
        );
    }

    private static EvaluationStatus statusOf(List<KpiEvaluationResult> results, KpiId id) {
        return results.stream().filter(r -> r.kpiId() == id).findFirst().orElseThrow().status();
    }
}
