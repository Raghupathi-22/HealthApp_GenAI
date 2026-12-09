package com.healthai.platform;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Entry point of the HealthAI Platform core API. Bootstraps Spring Boot and scans
 * {@code @ConfigurationProperties} records under {@code com.healthai.platform}.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class HealthAiApplication {

    public static void main(String[] args) {

        SpringApplication.run(HealthAiApplication.class, args);
    }
}
