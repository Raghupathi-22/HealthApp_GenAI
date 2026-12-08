package com.healthai.platform.mapper;

import com.healthai.platform.domain.entity.MedicalReport;
import com.healthai.platform.domain.entity.ReportAnalysis;
import com.healthai.platform.dto.AbnormalValueDto;
import com.healthai.platform.dto.MedicalReportDto;
import com.healthai.platform.dto.ReportAnalysisDto;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Maps medical reports and their AI analyses (jsonb maps) to API DTOs.
 */
@Component
public class ReportMapper {

    public MedicalReportDto toDto(MedicalReport r) {
        return new MedicalReportDto(r.getId(), r.getTitle(), r.getReportType(), r.getFileName(), r.getContentType(),
                r.getFileSize() != null ? r.getFileSize() : 0L, r.getStatus(), r.getReportDate(), r.getUploadedAt());
    }

    public ReportAnalysisDto toDto(ReportAnalysis a) {
        List<AbnormalValueDto> abnormal = a.getAbnormalValues() == null ? List.of()
                : a.getAbnormalValues().stream().filter(Objects::nonNull).map(ReportMapper::toAbnormal).toList();
        return new ReportAnalysisDto(a.getId(), a.getReport().getId(), a.getSummary(),
                a.getFindings() != null ? a.getFindings() : List.of(), abnormal,
                a.getRecommendations() != null ? a.getRecommendations() : List.of(),
                a.getRiskLevel(), a.getCreatedAt());
    }

    private static AbnormalValueDto toAbnormal(Map<String, Object> m) {
        return new AbnormalValueDto(str(m.get("name")), str(m.get("value")),
                str(m.get("referenceRange")), str(m.get("severity")));
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }
}
