package com.eventdriven.workload.worker.health;

import com.eventdriven.workload.worker.dto.WorkerStatsResponse;
import com.eventdriven.workload.worker.service.RedisJobConsumer;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

@Component("worker")
public class WorkerHealthIndicator implements HealthIndicator {

    private final RedisJobConsumer consumer;

    public WorkerHealthIndicator(RedisJobConsumer consumer) {
        this.consumer = consumer;
    }

    @Override
    public Health health() {
        WorkerStatsResponse status = consumer.snapshot();
        return Health.up()
                .withDetail("workerId", status.workerId())
                .withDetail("redisConnected", status.redisConnected())
                .withDetail("completedJobs", status.completedJobs())
                .withDetail("pendingJobs", status.pendingJobs())
                .withDetail("failedJobs", status.failedJobs())
                .withDetail("inFlightJobs", status.inFlightJobs())
                .build();
    }
}
