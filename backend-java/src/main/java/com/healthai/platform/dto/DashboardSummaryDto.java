package com.healthai.platform.dto;

import java.util.List;

/**
 * Aggregated data for the patient dashboard.
 */
public record DashboardSummaryDto(
        int upcomingAppointments,
        int activeMedications,
        int reportsCount,
        double adherenceRate,
        AppointmentDto nextAppointment,
        List<HealthMetricDto> latestMetrics,
        List<MedicalReportDto> recentReports){}
