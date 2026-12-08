package com.healthai.platform.client.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;


/**
 * Previous conversation turn sent to the AI service ({@code role} is {@code user} or {@code assistant}).
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record AiHistoryMessage(
        String role,
        String content) {
}
