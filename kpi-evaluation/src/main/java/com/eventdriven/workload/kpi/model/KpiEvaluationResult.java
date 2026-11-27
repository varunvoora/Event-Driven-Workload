package com.eventdriven.workload.kpi.model;

import java.util.List;

/**
 * Traceable evaluation output for a single KPI.
 */
public record KpiEvaluationResult(
        KpiId kpiId,
        ExperimentPhase phase,
        EvaluationStatus status,
        Double primaryValue,
        String primaryUnit,
        Double p50,
        Double p95,
        Double p99,
        int totalTrials,
        int measuredTrials,
        int warmupExcludedTrials,
        int failedTrials,
        int incompleteTrials,
        int excludedTrials,
        String thresholdRule,
        String summary,
        String limitations,
        List<String> evidenceTrialIds,
        List<String> evidenceSources
) {
}
