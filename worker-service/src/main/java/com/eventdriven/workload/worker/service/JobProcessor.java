package com.eventdriven.workload.worker.service;

import com.eventdriven.workload.core.model.WorkloadJob;

public interface JobProcessor {
    void process(WorkloadJob job) throws Exception;
}
