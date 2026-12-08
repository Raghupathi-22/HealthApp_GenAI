package com.healthai.platform.service;

import com.healthai.platform.dto.AdherenceDto;
import com.healthai.platform.dto.IntakeDto;
import com.healthai.platform.dto.IntakeRequest;
import com.healthai.platform.dto.MedicationDto;
import com.healthai.platform.dto.MedicationRequest;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Medication CRUD, dose intake logging and adherence calculation for the owning user.
 */
public interface MedicationService {

    List<MedicationDto> list(UUID userId, Boolean active);

    MedicationDto create(UUID userId, MedicationRequest request);

    MedicationDto update(UUID userId, UUID medicationId, MedicationRequest request);

    void delete(UUID userId, UUID medicationId);

    IntakeDto recordIntake(UUID userId, UUID medicationId, IntakeRequest request);

    List<IntakeDto> listIntakes(UUID userId, UUID medicationId, Instant from, Instant to);

    AdherenceDto adherence(UUID userId, int days);
}
