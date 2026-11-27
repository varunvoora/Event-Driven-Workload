package com.eventdriven.workload.metricsource;

import com.eventdriven.workload.metricsource.config.MetricSourceProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(MetricSourceProperties.class)
public class MetricSourceApplication {

    public static void main(String[] args) {
        SpringApplication.run(MetricSourceApplication.class, args);
    }
}
