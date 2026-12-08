package com.healthai.platform.repository;

import com.healthai.platform.domain.entity.MedicalReport;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Ownership-scoped queries for medical reports.
 */
public interface MedicalReportRepository extends JpaRepository<MedicalReport, UUID> {

    List<MedicalReport> findByUserIdOrderByUploadedAtDesc(UUID userId);

    List<MedicalReport> findTop5ByUserIdOrderByUploadedAtDesc(UUID userId);

    Optional<MedicalReport> findByIdAndUserId(UUID id, UUID userId);

    long countByUserId(UUID userId);
}
