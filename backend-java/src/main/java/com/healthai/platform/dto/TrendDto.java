package com.healthai.platform.dto;

import com.healthai.platform.domain.enums.MetricType;
import com.healthai.platform.domain.enums.Trend;
import java.util.List;

/**
 * Metric trend over a number of days with summary statistics.
 */
public record TrendDto(
        MetricType metricType,
        String unit,
        List<TrendPointDto> points,
        Double average,
        Double min,
        Double max,
        Trend trend){}
