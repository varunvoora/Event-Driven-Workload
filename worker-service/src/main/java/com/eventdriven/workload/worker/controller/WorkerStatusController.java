package com.eventdriven.workload.worker.controller;

import com.eventdriven.workload.worker.dto.HealthResponse;
import com.eventdriven.workload.worker.dto.WorkerStatsResponse;
import com.eventdriven.workload.worker.service.RedisJobConsumer;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

@RestController
public class WorkerStatusController {

    private final RedisJobConsumer consumer;

    public WorkerStatusController(RedisJobConsumer consumer) {
        this.consumer = consumer;
    }

    @GetMapping("/")
    public Map<String, Object> root() {
        return Map.of(
                "service", "worker-service",
                "project", "Event-Driven Workload",
                "status", "running",
                "timestamp", Instant.now().toString()
        );
    }

    @GetMapping({"/api/worker/stats", "/worker/status"})
    public WorkerStatsResponse stats() {
        return consumer.snapshot();
    }

    @GetMapping("/health")
    public ResponseEntity<HealthResponse> health() {
        HealthResponse health = consumer.healthStatus();
        HttpStatus status = "UP".equals(health.status())
                ? HttpStatus.OK
                : HttpStatus.SERVICE_UNAVAILABLE;
        return ResponseEntity.status(status).body(health);
    }
}
