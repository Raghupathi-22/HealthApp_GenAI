package com.healthai.platform.dto;

import com.healthai.platform.domain.enums.IntakeStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * Medication intake log entry.
 */
public record IntakeDto(
        UUID id,
        UUID medicationId,
        String medicationName,
        Instant scheduledAt,
        Instant takenAt,
        IntakeStatus status,
        Instant createdAt){}
