package com.eventdriven.workload.producer.controller;

import com.eventdriven.workload.producer.dto.HealthResponse;
import com.eventdriven.workload.producer.service.WorkloadProducerService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

@RestController
public class HealthController {

    private final WorkloadProducerService producerService;

    public HealthController(WorkloadProducerService producerService) {
        this.producerService = producerService;
    }

    @GetMapping("/")
    public Map<String, Object> root() {
        return Map.of(
                "service", "workload-producer",
                "project", "Event-Driven Workload",
                "status", "running",
                "timestamp", Instant.now().toString()
        );
    }

    @GetMapping("/health")
    public ResponseEntity<HealthResponse> health() {
        HealthResponse response = producerService.getHealth();
        HttpStatus status = "UP".equals(response.status())
                ? HttpStatus.OK
                : HttpStatus.SERVICE_UNAVAILABLE;
        return ResponseEntity.status(status).body(response);
    }
}
