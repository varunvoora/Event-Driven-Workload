package com.eventdriven.workload.kpi.stats;

import com.eventdriven.workload.kpi.model.TrialMeasurement;
import com.eventdriven.workload.kpi.model.TrialStatus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Pure statistical calculator for percentiles (p50, p95, p99), error rates, and recovery percentages.
 * Strictly ignores WARMUP_EXCLUDED, FAILED, INCOMPLETE, and EXCLUDED trials for metric distributions
 * and never substitutes {@code null} missing metrics with zero.
 */
public final class StatisticalSummaryCalculator {

    private StatisticalSummaryCalculator() {
    }

    public record TrialBreakdown(
            int totalTrials,
            int measuredTrials,
            int warmupExcludedTrials,
            int failedTrials,
            int incompleteTrials,
            int excludedTrials
    ) {
    }

    public record PercentileResult(
            int sampleCount,
            Double min,
            Double mean,
            Double p50,
            Double p95,
            Double p99,
            Double max
    ) {
    }

    public static TrialBreakdown countStatuses(List<TrialMeasurement> trials) {
        if (trials == null || trials.isEmpty()) {
            return new TrialBreakdown(0, 0, 0, 0, 0, 0);
        }
        int measured = 0;
        int warmup = 0;
        int failed = 0;
        int incomplete = 0;
        int excluded = 0;
        for (TrialMeasurement t : trials) {
            if (t.status() == null) {
                incomplete++;
                continue;
            }
            switch (t.status()) {
                case MEASURED -> measured++;
                case WARMUP_EXCLUDED -> warmup++;
                case FAILED -> failed++;
                case INCOMPLETE -> incomplete++;
                case EXCLUDED -> excluded++;
            }
        }
        return new TrialBreakdown(trials.size(), measured, warmup, failed, incomplete, excluded);
    }

    public static PercentileResult computePercentiles(
            List<TrialMeasurement> trials,
            Function<TrialMeasurement, Double> extractor
    ) {
        if (trials == null || trials.isEmpty()) {
            return new PercentileResult(0, null, null, null, null, null, null);
        }
        List<Double> values = trials.stream()
                .filter(t -> t.status() == TrialStatus.MEASURED)
                .map(extractor)
                .filter(Objects::nonNull)
                .filter(v -> !v.isNaN() && !v.isInfinite())
                .sorted()
                .toList();

        if (values.isEmpty()) {
            return new PercentileResult(0, null, null, null, null, null, null);
        }

        double sum = 0.0;
        for (double v : values) {
            sum += v;
        }
        double mean = round2(sum / values.size());

        return new PercentileResult(
                values.size(),
                round2(values.get(0)),
                mean,
                round2(nearestRank(values, 50.0)),
                round2(nearestRank(values, 95.0)),
                round2(nearestRank(values, 99.0)),
                round2(values.get(values.size() - 1))
        );
    }

    public static Double computeErrorRatePct(List<TrialMeasurement> trials) {
        if (trials == null || trials.isEmpty()) {
            return null;
        }
        long totalReqs = 0L;
        long failedReqs = 0L;
        for (TrialMeasurement t : trials) {
            if (t.status() != TrialStatus.MEASURED) {
                continue;
            }
            if (t.httpRequestsTotal() != null && t.httpRequestsTotal() > 0 && t.httpRequestsFailed() != null) {
                totalReqs += t.httpRequestsTotal();
                failedReqs += Math.max(0L, t.httpRequestsFailed());
            }
        }
        if (totalReqs <= 0L) {
            return null;
        }
        return round4((failedReqs * 100.0) / totalReqs);
    }

    public static Double computeRecoveryRatePct(List<TrialMeasurement> trials) {
        if (trials == null || trials.isEmpty()) {
            return null;
        }
        int faultTrials = 0;
        int recoveredTrials = 0;
        for (TrialMeasurement t : trials) {
            if (t.status() == TrialStatus.WARMUP_EXCLUDED || t.status() == TrialStatus.EXCLUDED) {
                continue;
            }
            if (t.recovered() != null) {
                faultTrials++;
                if (t.status() == TrialStatus.MEASURED && Boolean.TRUE.equals(t.recovered())) {
                    recoveredTrials++;
                }
            }
        }
        if (faultTrials == 0) {
            return null;
        }
        return round2((recoveredTrials * 100.0) / faultTrials);
    }

    /**
     * Marks leading warmupCount trials matching condition filter as WARMUP_EXCLUDED cleanly if not already flagged.
     */
    public static List<TrialMeasurement> applyWarmupExclusion(List<TrialMeasurement> rawTrials, int warmupCount) {
        if (rawTrials == null || rawTrials.isEmpty() || warmupCount <= 0) {
            return rawTrials == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(rawTrials));
        }
        List<TrialMeasurement> result = new ArrayList<>(rawTrials.size());
        int excludedSoFar = 0;
        for (TrialMeasurement t : rawTrials) {
            if (excludedSoFar < warmupCount && t.status() == TrialStatus.MEASURED) {
                result.add(new TrialMeasurement(
                        t.trialId(), t.phase(), t.condition(), t.trialIndex(),
                        TrialStatus.WARMUP_EXCLUDED,
                        t.startedAt(), t.finishedAt(),
                        t.requestLatencyMs(), t.scalingResponsivenessMs(),
                        t.httpRequestsTotal(), t.httpRequestsFailed(),
                        t.recovered(), t.safetyViolated(),
                        t.workerCpuPct(), t.workerMemMb(), t.workerReplicasObserved(),
                        t.redisQueueDepthPeak(), t.unseenAccumulatedWork(),
                        t.evidenceSource(),
                        (t.notes() == null ? "" : t.notes() + "; ") + "Excluded as warmup trial (" + (excludedSoFar + 1) + "/" + warmupCount + ")",
                        t.syntheticFixture()
                ));
                excludedSoFar++;
            } else {
                result.add(t);
            }
        }
        return result;
    }

    private static double nearestRank(List<Double> sortedValues, double percentile) {
        int n = sortedValues.size();
        int rank = (int) Math.ceil((percentile / 100.0) * n);
        int idx = Math.max(0, Math.min(n - 1, rank - 1));
        return sortedValues.get(idx);
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static double round4(double v) {
        return Math.round(v * 10_000.0) / 10_000.0;
    }
}
