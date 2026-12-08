package com.healthai.platform.client.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;


/**
 * Response of {@code POST /ai/v1/documents/ingest}.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record AiIngestResponse(
        String documentId,
        Integer chunks,
        Integer pages,
        String status) {
}
