package com.healthai.platform.dto;

import java.util.List;

/**
 * Analytics overview across all metrics, adherence and appointment volume.
 */
public record AnalyticsOverviewDto(
        List<MetricSummaryDto> metrics,
        double adherenceRate,
        List<MonthCountDto> appointmentsByMonth){}
