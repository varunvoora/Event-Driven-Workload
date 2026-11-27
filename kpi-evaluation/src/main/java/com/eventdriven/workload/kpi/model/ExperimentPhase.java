package com.eventdriven.workload.kpi.model;

public enum ExperimentPhase {
    O2_BASELINE("o2-baseline"),
    O3_FINAL("o3-final");

    private final String slug;

    ExperimentPhase(String slug) {
        this.slug = slug;
    }

    public String slug() {
        return slug;
    }
}
