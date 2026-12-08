package com.healthai.platform.dto;

import com.healthai.platform.domain.enums.MedicationFrequency;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Medication view.
 */
public record MedicationDto(
        UUID id,
        String name,
        String dosage,
        MedicationFrequency frequency,
        List<String> timesOfDay,
        LocalDate startDate,
        LocalDate endDate,
        String instructions,
        String prescribedBy,
        boolean active,
        Instant createdAt){}
