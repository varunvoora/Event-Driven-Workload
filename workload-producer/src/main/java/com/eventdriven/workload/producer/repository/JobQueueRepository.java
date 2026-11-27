package com.eventdriven.workload.producer.repository;

import java.util.List;

public interface JobQueueRepository {

    long enqueue(String serializedJob);

    long enqueueBatch(List<String> serializedJobs);

    long getQueueDepth();

    boolean isHealthy();
}
