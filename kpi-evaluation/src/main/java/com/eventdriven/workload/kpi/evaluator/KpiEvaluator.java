package com.eventdriven.workload.kpi.evaluator;

import com.eventdriven.workload.kpi.model.EvaluationStatus;
import com.eventdriven.workload.kpi.model.ExperimentPhase;
import com.eventdriven.workload.kpi.model.KpiEvaluationResult;
import com.eventdriven.workload.kpi.model.KpiId;
import com.eventdriven.workload.kpi.model.TrialMeasurement;
import com.eventdriven.workload.kpi.model.TrialStatus;
import com.eventdriven.workload.kpi.rubric.Kpi2Rubric;
import com.eventdriven.workload.kpi.stats.StatisticalSummaryCalculator;
import com.eventdriven.workload.kpi.stats.StatisticalSummaryCalculator.PercentileResult;
import com.eventdriven.workload.kpi.stats.StatisticalSummaryCalculator.TrialBreakdown;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Evaluates KPI-1 through KPI-6 with strict statistical sample-size gates, warm-up filtering,
 * and honest PASS / FAIL / INSUFFICIENT_EVIDENCE outcomes. Never coerces missing metrics to zero.
 */
public final class KpiEvaluator {

    public record KpiPolicyThresholds(
            int minStochasticTrials,
            int minLatencyTrials,
            double minKpi2Score,
            double maxScalingResponsivenessP95Ms,
            double minRecoveryRatePct,
            double maxServiceErrorRatePct,
            double maxRequestLatencyP95Ms
    ) {
        public static KpiPolicyThresholds defaults() {
            return new KpiPolicyThresholds(
                    3,          // min stochastic trials per condition
                    30,         // min measured latency/responsiveness trials per condition
                    80.0,       // KPI-2 agreed rubric score threshold (0-100)
                    30_000.0,   // KPI-3 scaling responsiveness p95 <= 30s
                    95.0,       // KPI-4 recovery rate >= 95%
                    1.0,        // KPI-5 service error rate <= 1.0%
                    500.0       // KPI-6 request latency p95 <= 500ms
            );
        }
    }

    private final KpiPolicyThresholds thresholds;

    public KpiEvaluator(KpiPolicyThresholds thresholds) {
        this.thresholds = thresholds;
    }

    public List<KpiEvaluationResult> evaluateAll(
            ExperimentPhase phase,
            List<TrialMeasurement> allTrials,
            Kpi2Rubric.DualRaterResult kpi2DualRater
    ) {
        List<TrialMeasurement> safeTrials = allTrials == null ? List.of() : allTrials;
        List<KpiEvaluationResult> results = new ArrayList<>();
        results.add(evaluateKpi1(phase, safeTrials));
        results.add(evaluateKpi2(phase, safeTrials, kpi2DualRater));
        results.add(evaluateKpi3(phase, safeTrials));
        results.add(evaluateKpi4(phase, safeTrials));
        results.add(evaluateKpi5(phase, safeTrials));
        results.add(evaluateKpi6(phase, safeTrials));
        return results;
    }

    private KpiEvaluationResult evaluateKpi1(ExperimentPhase phase, List<TrialMeasurement> trials) {
        List<TrialMeasurement> faultSafetyTrials = trials.stream()
                .filter(t -> t.safetyViolated() != null)
                .toList();
        TrialBreakdown bd = StatisticalSummaryCalculator.countStatuses(faultSafetyTrials);
        List<TrialMeasurement> measured = faultSafetyTrials.stream()
                .filter(t -> t.status() == TrialStatus.MEASURED)
                .toList();

        long violated = measured.stream().filter(t -> Boolean.TRUE.equals(t.safetyViolated())).count();
        Double safePct = measured.isEmpty() ? null : Math.round(((measured.size() - violated) * 100.0 / measured.size()) * 100.0) / 100.0;
        long minPerCondition = minMeasuredPerCondition(measured);

        EvaluationStatus status;
        String limitation = "";
        if (violated > 0) {
            status = EvaluationStatus.FAIL;
            limitation = violated + " safety violation(s) observed.";
            if (minPerCondition < thresholds.minStochasticTrials()) {
                limitation += " Minimum repeated trials per condition=" + minPerCondition + " (< required " + thresholds.minStochasticTrials() + ").";
            }
        } else if (measured.isEmpty() || minPerCondition < thresholds.minStochasticTrials()) {
            status = EvaluationStatus.INSUFFICIENT_EVIDENCE;
            limitation = "Minimum repeated trials per fault condition=" + minPerCondition + " (< required " + thresholds.minStochasticTrials() + ").";
        } else {
            status = EvaluationStatus.PASS;
        }

        return new KpiEvaluationResult(
                KpiId.KPI_1, phase, status, safePct, "% safe trials",
                null, null, null,
                bd.totalTrials(), bd.measuredTrials(), bd.warmupExcludedTrials(),
                bd.failedTrials(), bd.incompleteTrials(), bd.excludedTrials(),
                "100% fault trials with safetyViolated=false across >= " + thresholds.minStochasticTrials() + " repeated trials",
                measured.isEmpty() ? "No measured metric-failure safety trials available"
                        : "Observed " + (measured.size() - violated) + "/" + measured.size() + " safe fault trials (" + safePct + "%)",
                limitation,
                measured.stream().map(TrialMeasurement::trialId).toList(),
                distinctSources(measured)
        );
    }

    private KpiEvaluationResult evaluateKpi2(
            ExperimentPhase phase,
            List<TrialMeasurement> trials,
            Kpi2Rubric.DualRaterResult dualRater
    ) {
        List<TrialMeasurement> blindTrials = trials.stream()
                .filter(t -> t.unseenAccumulatedWork() != null || t.condition().startsWith("F") || t.condition().startsWith("NT"))
                .toList();
        TrialBreakdown bd = StatisticalSummaryCalculator.countStatuses(blindTrials);

        if (dualRater == null || !dualRater.valid() || dualRater.agreedFinalScore() == null) {
            return new KpiEvaluationResult(
                    KpiId.KPI_2, phase, EvaluationStatus.INSUFFICIENT_EVIDENCE,
                    null, "score (0-100)", null, null, null,
                    bd.totalTrials(), bd.measuredTrials(), bd.warmupExcludedTrials(),
                    bd.failedTrials(), bd.incompleteTrials(), bd.excludedTrials(),
                    "Agreed 2-rater frozen rubric score >= " + thresholds.minKpi2Score() + " across >= " + thresholds.minStochasticTrials() + " trials",
                    "Missing valid dual-rater KPI-2 rubric assessment (never substituted with 0)",
                    dualRater != null ? dualRater.statusMessage() : "No two-rater assessment sheet recorded for " + phase.slug(),
                    blindTrials.stream().map(TrialMeasurement::trialId).toList(),
                    distinctSources(blindTrials)
            );
        }

        long minPerCondition = minMeasuredPerCondition(
                blindTrials.stream().filter(t -> t.status() == TrialStatus.MEASURED).toList()
        );
        EvaluationStatus status;
        String limitation = "";
        if (minPerCondition < thresholds.minStochasticTrials()) {
            status = EvaluationStatus.INSUFFICIENT_EVIDENCE;
            limitation = "Minimum repeated blindness trials per condition=" + minPerCondition
                    + " (< required " + thresholds.minStochasticTrials() + ").";
        } else {
            status = dualRater.agreedFinalScore() >= thresholds.minKpi2Score()
                    ? EvaluationStatus.PASS : EvaluationStatus.FAIL;
        }

        return new KpiEvaluationResult(
                KpiId.KPI_2, phase, status, dualRater.agreedFinalScore(), "score (0-100)",
                null, null, null,
                bd.totalTrials(), bd.measuredTrials(), bd.warmupExcludedTrials(),
                bd.failedTrials(), bd.incompleteTrials(), bd.excludedTrials(),
                "Agreed 2-rater frozen rubric score >= " + thresholds.minKpi2Score() + " (rubric=" + dualRater.rubricVersion() + ")",
                "RaterA=" + dualRater.raterATotal() + ", RaterB=" + dualRater.raterBTotal() + ", Agreed=" + dualRater.agreedFinalScore(),
                limitation,
                blindTrials.stream().map(TrialMeasurement::trialId).toList(),
                distinctSources(blindTrials)
        );
    }

    private KpiEvaluationResult evaluateKpi3(ExperimentPhase phase, List<TrialMeasurement> trials) {
        List<TrialMeasurement> respTrials = trials.stream()
                .filter(t -> t.scalingResponsivenessMs() != null || t.condition().startsWith("D"))
                .toList();
        TrialBreakdown bd = StatisticalSummaryCalculator.countStatuses(respTrials);
        PercentileResult stats = StatisticalSummaryCalculator.computePercentiles(respTrials, TrialMeasurement::scalingResponsivenessMs);
        long minPerCondition = minMeasuredPerCondition(
                respTrials.stream()
                        .filter(t -> t.status() == TrialStatus.MEASURED && t.scalingResponsivenessMs() != null)
                        .toList()
        );

        EvaluationStatus status;
        String limitation = "";
        if (stats.p95() == null || minPerCondition < thresholds.minLatencyTrials()) {
            status = EvaluationStatus.INSUFFICIENT_EVIDENCE;
            limitation = "Minimum scaling responsiveness samples per condition=" + minPerCondition
                    + " (total=" + stats.sampleCount() + ", < required " + thresholds.minLatencyTrials() + " trials per condition excluding warm-up).";
        } else {
            status = stats.p95() <= thresholds.maxScalingResponsivenessP95Ms()
                    ? EvaluationStatus.PASS : EvaluationStatus.FAIL;
        }

        return new KpiEvaluationResult(
                KpiId.KPI_3, phase, status, stats.p95(), "ms (p95)",
                stats.p50(), stats.p95(), stats.p99(),
                bd.totalTrials(), stats.sampleCount(), bd.warmupExcludedTrials(),
                bd.failedTrials(), bd.incompleteTrials(), bd.excludedTrials(),
                "p95 scaling responsiveness <= " + thresholds.maxScalingResponsivenessP95Ms() + " ms across >= " + thresholds.minLatencyTrials() + " non-warmup trials",
                stats.p95() == null ? "No scaling responsiveness measurements available"
                        : "p50=" + stats.p50() + "ms, p95=" + stats.p95() + "ms, p99=" + stats.p99() + "ms (n=" + stats.sampleCount() + ")",
                limitation,
                respTrials.stream().filter(t -> t.status() == TrialStatus.MEASURED && t.scalingResponsivenessMs() != null).map(TrialMeasurement::trialId).toList(),
                distinctSources(respTrials)
        );
    }

    private KpiEvaluationResult evaluateKpi4(ExperimentPhase phase, List<TrialMeasurement> trials) {
        List<TrialMeasurement> recTrials = trials.stream()
                .filter(t -> t.recovered() != null)
                .toList();
        TrialBreakdown bd = StatisticalSummaryCalculator.countStatuses(recTrials);
        Double rate = StatisticalSummaryCalculator.computeRecoveryRatePct(recTrials);
        long minPerCondition = minMeasuredPerCondition(recTrials.stream()
                .filter(t -> t.status() == TrialStatus.MEASURED)
                .toList());

        EvaluationStatus status;
        String limitation = "";
        if (rate == null || bd.measuredTrials() == 0 || minPerCondition < thresholds.minStochasticTrials()) {
            status = EvaluationStatus.INSUFFICIENT_EVIDENCE;
            limitation = "Minimum repeated recovery trials per condition=" + minPerCondition
                    + " (< required " + thresholds.minStochasticTrials() + " repeated trials per condition).";
        } else {
            status = rate >= thresholds.minRecoveryRatePct() ? EvaluationStatus.PASS : EvaluationStatus.FAIL;
        }

        return new KpiEvaluationResult(
                KpiId.KPI_4, phase, status, rate, "% recovered",
                null, null, null,
                bd.totalTrials(), bd.measuredTrials(), bd.warmupExcludedTrials(),
                bd.failedTrials(), bd.incompleteTrials(), bd.excludedTrials(),
                "Recovery rate >= " + thresholds.minRecoveryRatePct() + "% across >= " + thresholds.minStochasticTrials() + " repeated fault trials",
                rate == null ? "No fault recovery trials available"
                        : "Observed recovery rate=" + rate + "% (" + bd.measuredTrials() + " measured trials)",
                limitation,
                recTrials.stream().map(TrialMeasurement::trialId).toList(),
                distinctSources(recTrials)
        );
    }

    private KpiEvaluationResult evaluateKpi5(ExperimentPhase phase, List<TrialMeasurement> trials) {
        List<TrialMeasurement> loadTrials = trials.stream()
                .filter(t -> t.httpRequestsTotal() != null)
                .toList();
        TrialBreakdown bd = StatisticalSummaryCalculator.countStatuses(loadTrials);
        Double errorRate = StatisticalSummaryCalculator.computeErrorRatePct(loadTrials);
        long minPerCondition = minMeasuredPerCondition(
                loadTrials.stream()
                        .filter(t -> t.status() == TrialStatus.MEASURED && t.httpRequestsTotal() != null && t.httpRequestsTotal() > 0)
                        .toList()
        );

        EvaluationStatus status;
        String limitation = "";
        if (errorRate == null || minPerCondition < thresholds.minLatencyTrials()) {
            status = EvaluationStatus.INSUFFICIENT_EVIDENCE;
            limitation = "Minimum declared-load HTTP trials per condition=" + minPerCondition
                    + " (total=" + bd.measuredTrials() + ", < required " + thresholds.minLatencyTrials() + " trials per condition excluding warm-up).";
        } else {
            status = errorRate <= thresholds.maxServiceErrorRatePct() ? EvaluationStatus.PASS : EvaluationStatus.FAIL;
        }

        return new KpiEvaluationResult(
                KpiId.KPI_5, phase, status, errorRate, "% errors",
                null, null, null,
                bd.totalTrials(), bd.measuredTrials(), bd.warmupExcludedTrials(),
                bd.failedTrials(), bd.incompleteTrials(), bd.excludedTrials(),
                "Service error rate <= " + thresholds.maxServiceErrorRatePct() + "% across >= " + thresholds.minLatencyTrials() + " non-warmup trials",
                errorRate == null ? "No declared-load HTTP request error dataset available"
                        : "Observed error rate=" + errorRate + "% (n=" + bd.measuredTrials() + " trials)",
                limitation,
                loadTrials.stream().map(TrialMeasurement::trialId).toList(),
                distinctSources(loadTrials)
        );
    }

    private KpiEvaluationResult evaluateKpi6(ExperimentPhase phase, List<TrialMeasurement> trials) {
        List<TrialMeasurement> latTrials = trials.stream()
                .filter(t -> t.requestLatencyMs() != null)
                .toList();
        TrialBreakdown bd = StatisticalSummaryCalculator.countStatuses(latTrials);
        PercentileResult stats = StatisticalSummaryCalculator.computePercentiles(latTrials, TrialMeasurement::requestLatencyMs);
        long minPerCondition = minMeasuredPerCondition(
                latTrials.stream()
                        .filter(t -> t.status() == TrialStatus.MEASURED && t.requestLatencyMs() != null)
                        .toList()
        );

        EvaluationStatus status;
        String limitation = "";
        if (stats.p95() == null || minPerCondition < thresholds.minLatencyTrials()) {
            status = EvaluationStatus.INSUFFICIENT_EVIDENCE;
            limitation = "Minimum request latency samples per condition=" + minPerCondition
                    + " (total=" + stats.sampleCount() + ", < required " + thresholds.minLatencyTrials() + " trials per condition excluding warm-up).";
        } else {
            status = stats.p95() <= thresholds.maxRequestLatencyP95Ms() ? EvaluationStatus.PASS : EvaluationStatus.FAIL;
        }

        return new KpiEvaluationResult(
                KpiId.KPI_6, phase, status, stats.p95(), "ms (p95)",
                stats.p50(), stats.p95(), stats.p99(),
                bd.totalTrials(), stats.sampleCount(), bd.warmupExcludedTrials(),
                bd.failedTrials(), bd.incompleteTrials(), bd.excludedTrials(),
                "Request latency p95 <= " + thresholds.maxRequestLatencyP95Ms() + " ms across >= " + thresholds.minLatencyTrials() + " non-warmup trials",
                stats.p95() == null ? "No per-request HTTP latency measurements available"
                        : "p50=" + stats.p50() + "ms, p95=" + stats.p95() + "ms, p99=" + stats.p99() + "ms (n=" + stats.sampleCount() + ")",
                limitation,
                latTrials.stream().filter(t -> t.status() == TrialStatus.MEASURED).map(TrialMeasurement::trialId).toList(),
                distinctSources(latTrials)
        );
    }

    private static long minMeasuredPerCondition(List<TrialMeasurement> measured) {
        if (measured.isEmpty()) {
            return 0L;
        }
        return measured.stream()
                .collect(java.util.stream.Collectors.groupingBy(TrialMeasurement::condition, java.util.stream.Collectors.counting()))
                .values().stream()
                .mapToLong(Long::longValue)
                .min()
                .orElse(0L);
    }

    private static List<String> distinctSources(List<TrialMeasurement> trials) {
        return trials.stream()
                .map(TrialMeasurement::evidenceSource)
                .filter(Objects::nonNull)
                .filter(s -> !s.isBlank())
                .distinct()
                .toList();
    }
}
