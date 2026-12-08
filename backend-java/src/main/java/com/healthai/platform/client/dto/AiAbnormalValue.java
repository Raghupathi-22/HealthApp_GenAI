package com.healthai.platform.client.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;


/**
 * Abnormal lab value as returned by the AI service.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record AiAbnormalValue(
        String name,
        String value,
        String referenceRange,
        String severity) {
}
