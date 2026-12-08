package com.healthai.platform.client.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.util.List;

/**
 * Response of {@code POST /ai/v1/documents/{id}/analyze}.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record AiAnalyzeResponse(
        String summary,
        List<String> findings,
        List<AiAbnormalValue> abnormalValues,
        List<String> recommendations,
        String riskLevel) {
}
