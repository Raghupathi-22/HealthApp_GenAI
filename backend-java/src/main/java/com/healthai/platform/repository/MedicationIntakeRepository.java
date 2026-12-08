package com.healthai.platform.repository;

import com.healthai.platform.domain.entity.MedicationIntake;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Queries over medication intake logs used for history and adherence.
 */
public interface MedicationIntakeRepository extends JpaRepository<MedicationIntake, UUID> {

    List<MedicationIntake> findByMedicationIdAndScheduledAtBetweenOrderByScheduledAtDesc(UUID medicationId, Instant from, Instant to);

    List<MedicationIntake> findByUserIdAndScheduledAtBetween(UUID userId, Instant from, Instant to);

    void deleteByMedicationId(UUID medicationId);
}
