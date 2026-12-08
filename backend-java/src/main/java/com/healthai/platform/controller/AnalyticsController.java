package com.healthai.platform.controller;

import com.healthai.platform.domain.enums.MetricType;
import com.healthai.platform.dto.AnalyticsOverviewDto;
import com.healthai.platform.dto.TrendDto;
import com.healthai.platform.security.UserPrincipal;
import com.healthai.platform.service.AnalyticsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Health analytics endpoints (trends and overview).
 */
@RestController
@RequestMapping("/api/v1/analytics")
@RequiredArgsConstructor
@Tag(name = "Analytics", description = "Health trends and overview")
public class AnalyticsController {

    private final AnalyticsService analyticsService;

    @GetMapping("/trends")
    @Operation(summary = "Daily trend of a metric over the last N days")
    public TrendDto trends(@AuthenticationPrincipal UserPrincipal me,
                           @RequestParam MetricType type,
                           @RequestParam(defaultValue = "30") @Min(1) @Max(365) int days) {
        return analyticsService.trends(me.id(), type, days);
    }

    @GetMapping("/overview")
    @Operation(summary = "Latest values, 7-day averages, adherence and appointments per month")
    public AnalyticsOverviewDto overview(@AuthenticationPrincipal UserPrincipal me) {
        return analyticsService.overview(me.id());
    }
}
