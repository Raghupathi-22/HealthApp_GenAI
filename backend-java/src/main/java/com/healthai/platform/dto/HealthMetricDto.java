package com.healthai.platform.dto;

import com.healthai.platform.domain.enums.MetricType;
import java.time.Instant;
import java.util.UUID;

/**
 * Health metric reading.
 */
public record HealthMetricDto(
        UUID id,
        MetricType metricType,
        Double value,
        Double secondaryValue,
        String unit,
        Instant recordedAt,
        String notes,
        Instant createdAt){}
