package com.healthai.platform.service.impl;

import com.healthai.platform.domain.enums.AppointmentStatus;
import com.healthai.platform.dto.AppointmentDto;
import com.healthai.platform.dto.DashboardSummaryDto;
import com.healthai.platform.dto.HealthMetricDto;
import com.healthai.platform.dto.MedicalReportDto;
import com.healthai.platform.mapper.AppointmentMapper;
import com.healthai.platform.mapper.HealthMetricMapper;
import com.healthai.platform.mapper.ReportMapper;
import com.healthai.platform.repository.AppointmentRepository;
import com.healthai.platform.repository.HealthMetricRepository;
import com.healthai.platform.repository.MedicalReportRepository;
import com.healthai.platform.repository.MedicationRepository;
import com.healthai.platform.service.MedicationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Builds the patient dashboard summary (counts, adherence, next appointment, latest metrics, recent reports).
 */
@Service
@RequiredArgsConstructor
public class DashboardService {

    private final AppointmentRepository appointmentRepository;
    private final MedicationRepository medicationRepository;
    private final MedicalReportRepository reportRepository;
    private final HealthMetricRepository metricRepository;
    private final MedicationService medicationService;
    private final AppointmentMapper appointmentMapper;
    private final HealthMetricMapper metricMapper;
    private final ReportMapper reportMapper;
    private final Clock clock;

    @Transactional(readOnly = true)
    public DashboardSummaryDto summary(UUID userId) {
        Instant now = clock.instant();
        long upcoming = appointmentRepository.countByPatientIdAndStatusAndStartTimeAfter(userId, AppointmentStatus.SCHEDULED, now);
        AppointmentDto next = appointmentRepository.findUpcomingForPatient(userId, now).stream()
                .findFirst().map(appointmentMapper::toDto).orElse(null);
        Set<Object> seenTypes = new HashSet<>();
        List<HealthMetricDto> latestMetrics = metricRepository.findLatestPerType(userId).stream()
                .filter(m -> seenTypes.add(m.getMetricType()))
                .map(metricMapper::toDto)
                .toList();
        List<MedicalReportDto> recentReports = reportRepository.findTop5ByUserIdOrderByUploadedAtDesc(userId).stream()
                .map(reportMapper::toDto).toList();
        return new DashboardSummaryDto(
                (int) upcoming,
                (int) medicationRepository.countByUserIdAndActiveTrue(userId),
                (int) reportRepository.countByUserId(userId),
                medicationService.adherence(userId, 30).adherenceRate(),
                next,
                latestMetrics,
                recentReports);
    }
}
