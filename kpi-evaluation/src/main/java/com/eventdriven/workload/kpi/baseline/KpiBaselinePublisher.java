package com.eventdriven.workload.kpi.baseline;

import com.eventdriven.workload.kpi.evaluator.KpiEvaluator;
import com.eventdriven.workload.kpi.model.ExperimentManifest;
import com.eventdriven.workload.kpi.model.ExperimentPhase;
import com.eventdriven.workload.kpi.model.KpiEvaluationResult;
import com.eventdriven.workload.kpi.model.TrialMeasurement;
import com.eventdriven.workload.kpi.report.KpiReportWriter;
import com.eventdriven.workload.kpi.rubric.Kpi2Rubric;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

/**
 * Publishes the frozen KPI-2 rubric, existing O2 baseline readiness evidence,
 * unexecuted O3 placeholder manifest, and O2-vs-O3 comparison report under {@code reports/kpi/}.
 */
public final class KpiBaselinePublisher {

    private static final Instant RUBRIC_FREEZE_TIMESTAMP = Instant.parse("2026-11-26T19:15:00Z");

    private KpiBaselinePublisher() {
    }

    public static void main(String[] args) throws Exception {
        Path reportsDir = args.length > 0 ? Path.of(args[0]) : Path.of("reports");
        publish(reportsDir);
    }

    public static void publish(Path reportsDir) throws Exception {
        Path kpiRoot = reportsDir.resolve("kpi");
        Kpi2Rubric.FrozenRubricDefinition frozenRubric = Kpi2Rubric.createDefaultFrozen(RUBRIC_FREEZE_TIMESTAMP);
        KpiReportWriter.writeFrozenRubric(kpiRoot, frozenRubric);

        ExperimentManifest o2Manifest = O2BaselineEvidenceAssembler.createSharedEnvelopeManifest(
                ExperimentPhase.O2_BASELINE,
                "Assembled strictly from verified existing O2 report artifacts without fabricating missing metrics."
        );
        List<TrialMeasurement> o2Trials = O2BaselineEvidenceAssembler.assembleFromReportsDirectory(reportsDir);
        Kpi2Rubric.DualRaterResult o2DualRater = O2BaselineEvidenceAssembler.loadDualRaterIfPresent(
                kpiRoot.resolve("o2-baseline/kpi2-dual-rater.json")
        );
        KpiEvaluator evaluator = new KpiEvaluator(KpiEvaluator.KpiPolicyThresholds.defaults());
        List<KpiEvaluationResult> o2Results = evaluator.evaluateAll(ExperimentPhase.O2_BASELINE, o2Trials, o2DualRater);

        KpiReportWriter.writePhaseArtifacts(kpiRoot, o2Manifest, o2Trials, o2Results, o2DualRater, true);

        List<TrialMeasurement> o3Trials = new java.util.ArrayList<>();
        O2BaselineEvidenceAssembler.ingestLiveTrialsJson(kpiRoot.resolve("o3-final/live-trials.json"), o3Trials);
        boolean o3Executed = !o3Trials.isEmpty();
        Kpi2Rubric.DualRaterResult o3DualRater = O2BaselineEvidenceAssembler.loadDualRaterIfPresent(
                kpiRoot.resolve("o3-final/kpi2-dual-rater.json")
        );
        ExperimentManifest o3Manifest = O2BaselineEvidenceAssembler.createSharedEnvelopeManifest(
                ExperimentPhase.O3_FINAL,
                o3Executed ? "Loaded executed O3 live trials."
                        : "O3 NOT EXECUTED — evaluation framework prepared; waiting for explicit approval before O3 trials."
        );
        List<KpiEvaluationResult> o3Results = evaluator.evaluateAll(ExperimentPhase.O3_FINAL, o3Trials, o3DualRater);
        KpiReportWriter.writePhaseArtifacts(kpiRoot, o3Manifest, o3Trials, o3Results, o3DualRater, o3Executed);

        KpiReportWriter.writeComparisonReport(
                kpiRoot,
                o2Manifest, o2Results, true,
                o3Manifest, o3Results, o3Executed,
                frozenRubric
        );
    }
}
