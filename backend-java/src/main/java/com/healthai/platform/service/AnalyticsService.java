package com.healthai.platform.service;

import com.healthai.platform.domain.enums.MetricType;
import com.healthai.platform.dto.AnalyticsOverviewDto;
import com.healthai.platform.dto.TrendDto;

import java.util.UUID;

/**
 * Health analytics: per-metric daily trends with statistics and an overview with clinical status.
 */
public interface AnalyticsService {

    TrendDto trends(UUID userId, MetricType type, int days);

    AnalyticsOverviewDto overview(UUID userId);
}
