package com.healthai.platform.dto;

import jakarta.validation.constraints.*;
import com.healthai.platform.domain.enums.MetricType;
import java.time.Instant;

/**
 * New health metric reading; {@code unit} defaults per metric type, {@code recordedAt} defaults to now.
 */
public record HealthMetricRequest(
        @NotNull MetricType metricType,
        @NotNull @PositiveOrZero @Max(1_000_000) Double value,
        @PositiveOrZero @Max(1_000) Double secondaryValue,
        @Size(max = 20) String unit,
        @PastOrPresent Instant recordedAt,
        @Size(max = 1000) String notes){}
