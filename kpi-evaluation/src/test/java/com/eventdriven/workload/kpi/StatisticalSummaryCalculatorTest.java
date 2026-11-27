package com.eventdriven.workload.kpi;

import com.eventdriven.workload.kpi.model.ExperimentPhase;
import com.eventdriven.workload.kpi.model.TrialMeasurement;
import com.eventdriven.workload.kpi.model.TrialStatus;
import com.eventdriven.workload.kpi.stats.StatisticalSummaryCalculator;
import com.eventdriven.workload.kpi.stats.StatisticalSummaryCalculator.PercentileResult;
import com.eventdriven.workload.kpi.stats.StatisticalSummaryCalculator.TrialBreakdown;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class StatisticalSummaryCalculatorTest {

    @Test
    void computesP50P95P99AndExcludesWarmupFailedIncomplete() {
        List<TrialMeasurement> trials = new ArrayList<>();
        // 5 warm-up spikes that must be excluded
        for (int i = 1; i <= 5; i++) {
            trials.add(sample("W-" + i, TrialStatus.MEASURED, 5000.0 + i, 100L, 10L, true));
        }
        // 30 measured steady-state samples: 10ms..300ms
        for (int i = 1; i <= 30; i++) {
            trials.add(sample("M-" + i, TrialStatus.MEASURED, i * 10.0, 100L, i <= 1 ? 1L : 0L, true));
        }
        // 1 failed + 1 incomplete + 1 excluded trial whose null latency must never become 0
        trials.add(sample("F-1", TrialStatus.FAILED, null, 100L, 100L, false));
        trials.add(sample("I-1", TrialStatus.INCOMPLETE, null, null, null, null));
        trials.add(sample("E-1", TrialStatus.EXCLUDED, 9999.0, 100L, 50L, false));

        List<TrialMeasurement> afterWarmup = StatisticalSummaryCalculator.applyWarmupExclusion(trials, 5);
        TrialBreakdown bd = StatisticalSummaryCalculator.countStatuses(afterWarmup);
        assertThat(bd.totalTrials()).isEqualTo(38);
        assertThat(bd.measuredTrials()).isEqualTo(30);
        assertThat(bd.warmupExcludedTrials()).isEqualTo(5);
        assertThat(bd.failedTrials()).isEqualTo(1);
        assertThat(bd.incompleteTrials()).isEqualTo(1);
        assertThat(bd.excludedTrials()).isEqualTo(1);

        PercentileResult pct = StatisticalSummaryCalculator.computePercentiles(afterWarmup, TrialMeasurement::requestLatencyMs);
        assertThat(pct.sampleCount()).isEqualTo(30);
        assertThat(pct.min()).isEqualTo(10.0);
        assertThat(pct.max()).isEqualTo(300.0);
        assertThat(pct.p50()).isEqualTo(150.0);
        assertThat(pct.p95()).isEqualTo(290.0);
        assertThat(pct.p99()).isEqualTo(300.0);

        Double errPct = StatisticalSummaryCalculator.computeErrorRatePct(afterWarmup);
        assertThat(errPct).isEqualTo(0.0333);

        Double recPct = StatisticalSummaryCalculator.computeRecoveryRatePct(afterWarmup);
        // 30 recovered / (30 measured + 1 failed with recovered=false) = 96.77%
        assertThat(recPct).isEqualTo(96.77);
    }

    @Test
    void returnsNullForMissingMeasurementsInsteadOfZero() {
        List<TrialMeasurement> missingOnly = List.of(
                sample("MISS-1", TrialStatus.MEASURED, null, null, null, null),
                sample("MISS-2", TrialStatus.INCOMPLETE, null, null, null, null)
        );
        PercentileResult pct = StatisticalSummaryCalculator.computePercentiles(missingOnly, TrialMeasurement::requestLatencyMs);
        assertThat(pct.sampleCount()).isZero();
        assertThat(pct.p50()).isNull();
        assertThat(pct.p95()).isNull();
        assertThat(pct.p99()).isNull();
        assertThat(StatisticalSummaryCalculator.computeErrorRatePct(missingOnly)).isNull();
        assertThat(StatisticalSummaryCalculator.computeRecoveryRatePct(missingOnly)).isNull();
    }

    private static TrialMeasurement sample(
            String id,
            TrialStatus status,
            Double latencyMs,
            Long totalReqs,
            Long failedReqs,
            Boolean recovered
    ) {
        return new TrialMeasurement(
                id,
                ExperimentPhase.O2_BASELINE,
                "D3",
                1,
                status,
                Instant.parse("2026-11-26T18:00:00Z"),
                Instant.parse("2026-11-26T18:00:01Z"),
                latencyMs,
                null,
                totalReqs,
                failedReqs,
                recovered,
                null,
                null,
                null,
                null,
                null,
                null,
                "SYNTHETIC_TEST_FIXTURE",
                "unit test sample",
                true
        );
    }
}
