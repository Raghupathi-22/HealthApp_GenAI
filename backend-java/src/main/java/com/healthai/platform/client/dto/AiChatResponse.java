package com.healthai.platform.client.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.util.List;

/**
 * Response of {@code POST /ai/v1/chat}.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record AiChatResponse(
        String reply,
        String agent,
        String intent,
        List<AiSource> sources,
        String disclaimer) {
}
