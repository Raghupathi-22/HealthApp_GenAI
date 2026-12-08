package com.healthai.platform.dto;

import jakarta.validation.constraints.*;
import com.healthai.platform.domain.enums.IntakeStatus;
import java.time.Instant;

/**
 * Records the outcome of a scheduled dose.
 */
public record IntakeRequest(
        @NotNull Instant scheduledAt,
        Instant takenAt,
        @NotNull IntakeStatus status){}
