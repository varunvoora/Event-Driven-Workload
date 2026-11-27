package com.eventdriven.workload.producer;

import com.eventdriven.workload.producer.config.ProducerProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(ProducerProperties.class)
public class WorkloadProducerApplication {

    public static void main(String[] args) {
        SpringApplication.run(WorkloadProducerApplication.class, args);
    }
}
