package com.healthai.platform.controller;

import com.healthai.platform.dto.DashboardSummaryDto;
import com.healthai.platform.security.UserPrincipal;
import com.healthai.platform.service.impl.DashboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Patient dashboard summary endpoint.
 */
@RestController
@RequestMapping("/api/v1/dashboard")
@RequiredArgsConstructor
@Tag(name = "Dashboard", description = "Aggregated overview for the patient home screen")
public class DashboardController {

    private final DashboardService dashboardService;

    @GetMapping("/summary")
    @Operation(summary = "Get dashboard summary for the current user")
    public DashboardSummaryDto summary(@AuthenticationPrincipal UserPrincipal me) {
        return dashboardService.summary(me.id());
    }
}
