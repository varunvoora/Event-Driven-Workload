package com.eventdriven.workload.kpi.model;

public enum KpiId {
    KPI_1("KPI-1", "Safe behaviour under metric failure"),
    KPI_2("KPI-2", "Work accumulated during blindness"),
    KPI_3("KPI-3", "Scaling responsiveness"),
    KPI_4("KPI-4", "Successful recovery rate under fault injection"),
    KPI_5("KPI-5", "Service error rate at declared load"),
    KPI_6("KPI-6", "Request latency p95");

    private final String code;
    private final String title;

    KpiId(String code, String title) {
        this.code = code;
        this.title = title;
    }

    public String code() {
        return code;
    }

    public String title() {
        return title;
    }
}
