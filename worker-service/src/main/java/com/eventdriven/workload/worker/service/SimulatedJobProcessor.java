package com.eventdriven.workload.worker.service;

import com.eventdriven.workload.core.model.WorkloadJob;
import com.eventdriven.workload.worker.config.WorkerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class SimulatedJobProcessor implements JobProcessor {

    private static final Logger log = LoggerFactory.getLogger(SimulatedJobProcessor.class);

    private final WorkerProperties properties;

    public SimulatedJobProcessor(WorkerProperties properties) {
        this.properties = properties;
    }

    @Override
    public void process(WorkloadJob job) throws Exception {
        Map<String, Object> payload = job.payload();
        long delayMs = properties.getProcessingDelayMs();
        if (payload != null && payload.get("sleepMs") instanceof Number sleepNum) {
            delayMs = Math.max(0L, sleepNum.longValue());
        }

        if (delayMs > 0L) {
            Thread.sleep(delayMs);
        }

        if (payload != null && Boolean.TRUE.equals(payload.get("simulateFailure"))) {
            throw new IllegalStateException("Simulated job failure for jobId=" + job.jobId());
        }

        log.debug("event=job_payload_executed jobId={} attempt={}", job.jobId(), job.attempt());
    }
}
