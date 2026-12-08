package com.healthai.platform.service;

import com.healthai.platform.domain.enums.ReportType;
import com.healthai.platform.dto.MedicalReportDto;
import com.healthai.platform.dto.ReportAnalysisDto;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Medical report management: validated upload to file storage, AI ingestion, analysis and deletion,
 * all scoped to the owning user.
 */
public interface ReportService {

    MedicalReportDto upload(UUID userId, MultipartFile file, String title, ReportType reportType, LocalDate reportDate);

    List<MedicalReportDto> list(UUID userId);

    MedicalReportDto get(UUID userId, UUID reportId);

    void delete(UUID userId, UUID reportId);

    ReportAnalysisDto analyze(UUID userId, UUID reportId);

    ReportAnalysisDto getAnalysis(UUID userId, UUID reportId);
}
