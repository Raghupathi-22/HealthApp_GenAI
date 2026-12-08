package com.healthai.platform.dto;

import com.healthai.platform.domain.enums.ReportStatus;
import com.healthai.platform.domain.enums.ReportType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Medical report metadata.
 */
public record MedicalReportDto(
        UUID id,
        String title,
        ReportType reportType,
        String fileName,
        String contentType,
        long fileSize,
        ReportStatus status,
        LocalDate reportDate,
        Instant uploadedAt){}
