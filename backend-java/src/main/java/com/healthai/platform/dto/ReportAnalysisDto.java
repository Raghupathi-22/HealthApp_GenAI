package com.healthai.platform.dto;

import com.healthai.platform.domain.enums.RiskLevel;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * AI analysis of a medical report.
 */
public record ReportAnalysisDto(
        UUID id,
        UUID reportId,
        String summary,
        List<String> findings,
        List<AbnormalValueDto> abnormalValues,
        List<String> recommendations,
        RiskLevel riskLevel,
        Instant createdAt){}
