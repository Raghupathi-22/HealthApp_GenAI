package com.healthai.platform.dto;

import java.time.LocalDate;

/**
 * Daily aggregated (average) value of a metric.
 */
public record TrendPointDto(
        LocalDate date,
        Double value,
        Double secondaryValue){}
