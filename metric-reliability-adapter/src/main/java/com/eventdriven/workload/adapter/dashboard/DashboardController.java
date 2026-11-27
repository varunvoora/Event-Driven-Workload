package com.eventdriven.workload.adapter.dashboard;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Backend-for-Frontend aggregation and proxy API for the Event-Driven Workload Web Dashboard.
 * Keeps Kubernetes credentials isolated in-cluster via least-privilege RBAC.
 */
@RestController
@RequestMapping("/api/dashboard")
@CrossOrigin(origins = {"http://localhost:5173", "http://127.0.0.1:5173"})
public class DashboardController {

    private final DashboardAggregationService aggregationService;

    public DashboardController(DashboardAggregationService aggregationService) {
        this.aggregationService = aggregationService;
    }

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        return aggregationService.getLiveOverview();
    }

    @GetMapping("/reports")
    public Map<String, Object> reports() {
        return aggregationService.loadReportsSummary();
    }

    @GetMapping("/faults/status")
    public Map<String, Object> faultStatus() {
        return aggregationService.getFaultStatus();
    }

    @PostMapping("/faults/{fault}/{action}")
    public ResponseEntity<?> faultAction(
            @PathVariable String fault,
            @PathVariable String action
    ) {
        try {
            return ResponseEntity.ok(aggregationService.triggerFaultAction(fault, action));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/faults/reset")
    public Map<String, Object> resetAllFaults() {
        return aggregationService.triggerFaultAction("reset", "reset");
    }

    @PostMapping("/workload/submit")
    public Map<String, Object> submitWorkload(@RequestBody(required = false) WorkloadSubmitRequest req) {
        int count = req != null ? Math.max(1, Math.min(200, req.count())) : 20;
        String jobType = req != null && req.jobType() != null ? req.jobType() : "dashboard-batch";
        long sleepMs = req != null ? Math.max(0L, Math.min(4500L, req.sleepMs())) : 2000L;
        return aggregationService.submitWorkload(count, jobType, sleepMs);
    }

    public record WorkloadSubmitRequest(
            @Min(1) @Max(200) int count,
            String jobType,
            long sleepMs
    ) {
    }
}
