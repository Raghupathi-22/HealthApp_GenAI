package com.healthai.platform.client.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;


/**
 * RAG source returned by the AI service.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record AiSource(
        String documentId,
        String title,
        Integer page,
        String snippet,
        Double score) {
}
