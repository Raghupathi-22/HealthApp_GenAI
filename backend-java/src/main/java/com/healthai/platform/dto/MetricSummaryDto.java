package com.healthai.platform.dto;

import com.healthai.platform.domain.enums.MetricStatus;
import com.healthai.platform.domain.enums.MetricType;

/**
 * Latest value and 7-day average of one metric type with a clinical status.
 */
public record MetricSummaryDto(
        MetricType metricType,
        Double latest,
        Double average7d,
        String unit,
        MetricStatus status){}
