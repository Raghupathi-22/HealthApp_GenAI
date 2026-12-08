package com.healthai.platform.client.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.util.List;

/**
 * Request body for {@code POST /ai/v1/chat} (snake_case on the wire).
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record AiChatRequest(
        String userId,
        String sessionId,
        String message,
        List<AiHistoryMessage> history) {
}
