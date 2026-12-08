package com.healthai.platform.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Chat session view.
 */
public record ChatSessionDto(
        UUID id,
        String title,
        Instant createdAt,
        Instant updatedAt){}
