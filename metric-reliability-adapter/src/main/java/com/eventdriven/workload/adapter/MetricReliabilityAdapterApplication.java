package com.eventdriven.workload.adapter;

import com.eventdriven.workload.adapter.config.AdapterProperties;
import com.eventdriven.workload.adapter.dashboard.DashboardProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties({AdapterProperties.class, DashboardProperties.class})
public class MetricReliabilityAdapterApplication {

    public static void main(String[] args) {
        SpringApplication.run(MetricReliabilityAdapterApplication.class, args);
    }
}
