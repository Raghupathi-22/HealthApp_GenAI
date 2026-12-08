package com.healthai.platform.repository;

import com.healthai.platform.domain.entity.Medication;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Ownership-scoped queries for medications.
 */
public interface MedicationRepository extends JpaRepository<Medication, UUID> {

    List<Medication> findByUserIdOrderByCreatedAtDesc(UUID userId);

    List<Medication> findByUserIdAndActiveOrderByCreatedAtDesc(UUID userId, boolean active);

    Optional<Medication> findByIdAndUserId(UUID id, UUID userId);

    long countByUserIdAndActiveTrue(UUID userId);
}
