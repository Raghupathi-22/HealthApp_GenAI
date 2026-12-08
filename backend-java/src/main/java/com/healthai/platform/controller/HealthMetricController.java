package com.healthai.platform.controller;

import com.healthai.platform.domain.enums.MetricType;
import com.healthai.platform.dto.HealthMetricDto;
import com.healthai.platform.dto.HealthMetricRequest;
import com.healthai.platform.security.UserPrincipal;
import com.healthai.platform.service.impl.HealthMetricService;
import com.healthai.platform.util.TimeRange;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.util.List;

/**
 * Health metric recording and querying endpoints.
 */
@RestController
@RequestMapping("/api/v1/health-metrics")
@RequiredArgsConstructor
@Tag(name = "Health Metrics", description = "Vitals and wellness readings")
public class HealthMetricController {

    private final HealthMetricService healthMetricService;
    private final Clock clock;

    @GetMapping
    @Operation(summary = "List readings (newest first); from/to accept yyyy-MM-dd or ISO date-time, default last 30 days")
    public List<HealthMetricDto> list(@AuthenticationPrincipal UserPrincipal me,
                                      @RequestParam(required = false) MetricType type,
                                      @RequestParam(required = false) String from,
                                      @RequestParam(required = false) String to) {
        return healthMetricService.list(me.id(), type, TimeRange.parse(from, to, 30, clock));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Record a reading (blood pressure: value=systolic, secondaryValue=diastolic)")
    public HealthMetricDto create(@AuthenticationPrincipal UserPrincipal me, @Valid @RequestBody HealthMetricRequest request) {
        return healthMetricService.create(me.id(), request);
    }
}
