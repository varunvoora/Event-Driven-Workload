package com.eventdriven.workload.producer.controller;

import com.eventdriven.workload.producer.dto.BatchJobRequest;
import com.eventdriven.workload.producer.dto.BatchJobSubmissionResponse;
import com.eventdriven.workload.producer.dto.JobRequest;
import com.eventdriven.workload.producer.dto.JobSubmissionResponse;
import com.eventdriven.workload.producer.dto.QueueStatsResponse;
import com.eventdriven.workload.producer.service.WorkloadProducerService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class JobController {

    private final WorkloadProducerService producerService;

    public JobController(WorkloadProducerService producerService) {
        this.producerService = producerService;
    }

    @PostMapping({"/api/jobs", "/jobs"})
    public ResponseEntity<JobSubmissionResponse> submitJob(
            @Valid @RequestBody(required = false) JobRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(producerService.submitJob(request));
    }

    @PostMapping({"/api/jobs/batch", "/jobs/bulk"})
    public ResponseEntity<BatchJobSubmissionResponse> submitBatchJobs(
            @Valid @RequestBody BatchJobRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(producerService.submitBatchJobs(request));
    }

    @GetMapping({"/api/jobs/stats", "/jobs/stats"})
    public QueueStatsResponse getStats() {
        return producerService.getStats();
    }
}
