package com.eventdriven.workload.kpi;

import com.eventdriven.workload.kpi.baseline.O2BaselineEvidenceAssembler;
import com.eventdriven.workload.kpi.evaluator.KpiEvaluator;
import com.eventdriven.workload.kpi.model.EvaluationStatus;
import com.eventdriven.workload.kpi.model.ExperimentPhase;
import com.eventdriven.workload.kpi.model.KpiEvaluationResult;
import com.eventdriven.workload.kpi.model.KpiId;
import com.eventdriven.workload.kpi.model.TrialMeasurement;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class O2BaselineAssemblyTest {

    @Test
    void assemblesExistingRealO2EvidenceWithoutFabricatingMissingKpis() throws Exception {
        Path reportsDir = Path.of("..", "reports").normalize();
        List<TrialMeasurement> trials = O2BaselineEvidenceAssembler.assembleFromReportsDirectory(reportsDir);

        assertThat(trials).hasSize(18);
        assertThat(trials).allMatch(t -> !t.syntheticFixture());
        assertThat(trials).allMatch(t -> t.condition() != null && !t.condition().isBlank() && !t.trialId().contains("--"));

        KpiEvaluator evaluator = new KpiEvaluator(KpiEvaluator.KpiPolicyThresholds.defaults());
        List<KpiEvaluationResult> results = evaluator.evaluateAll(ExperimentPhase.O2_BASELINE, trials, null);

        KpiEvaluationResult kpi1 = byId(results, KpiId.KPI_1);
        assertThat(kpi1.status()).isEqualTo(EvaluationStatus.FAIL);
        assertThat(kpi1.limitations()).contains("safety violation");

        KpiEvaluationResult kpi4 = byId(results, KpiId.KPI_4);
        assertThat(kpi4.status()).isEqualTo(EvaluationStatus.INSUFFICIENT_EVIDENCE);
        assertThat(kpi4.limitations()).contains("repeated recovery trials per condition=1");

        // No HTTP per-request latencies or declared-load error rates exist in current O2 artifacts -> must stay null / INSUFFICIENT_EVIDENCE
        KpiEvaluationResult kpi5 = byId(results, KpiId.KPI_5);
        assertThat(kpi5.status()).isEqualTo(EvaluationStatus.INSUFFICIENT_EVIDENCE);
        assertThat(kpi5.primaryValue()).isNull();

        KpiEvaluationResult kpi6 = byId(results, KpiId.KPI_6);
        assertThat(kpi6.status()).isEqualTo(EvaluationStatus.INSUFFICIENT_EVIDENCE);
        assertThat(kpi6.primaryValue()).isNull();

        KpiEvaluationResult kpi3 = byId(results, KpiId.KPI_3);
        assertThat(kpi3.status()).isEqualTo(EvaluationStatus.INSUFFICIENT_EVIDENCE);
        assertThat(kpi3.p95()).isNotNull();
    }

    private static KpiEvaluationResult byId(List<KpiEvaluationResult> results, KpiId id) {
        return results.stream().filter(r -> r.kpiId() == id).findFirst().orElseThrow();
    }
}
