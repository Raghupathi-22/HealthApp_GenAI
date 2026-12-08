package com.healthai.platform.dto;

import jakarta.validation.constraints.*;
import com.healthai.platform.domain.enums.MedicationFrequency;
import java.time.LocalDate;
import java.util.List;

/**
 * Create/update payload for a medication. {@code active} defaults to true; {@code startDate} defaults to today.
 */
public record MedicationRequest(
        @NotBlank @Size(max = 150) String name,
        @NotBlank @Size(max = 100) String dosage,
        @NotNull MedicationFrequency frequency,
        @Size(max = 6) List<@NotBlank @Pattern(regexp = "^([01]\\d|2[0-3]):[0-5]\\d$", message = "must be HH:mm") String> timesOfDay,
        LocalDate startDate,
        LocalDate endDate,
        @Size(max = 1000) String instructions,
        @Size(max = 150) String prescribedBy,
        Boolean active){}
