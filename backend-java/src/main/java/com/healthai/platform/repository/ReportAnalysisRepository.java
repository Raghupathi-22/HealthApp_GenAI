package com.healthai.platform.repository;

import com.healthai.platform.domain.entity.ReportAnalysis;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence operations for AI report analyses.
 */
public interface ReportAnalysisRepository extends JpaRepository<ReportAnalysis, UUID> {

    Optional<ReportAnalysis> findByReportId(UUID reportId);

    void deleteByReportId(UUID reportId);
}
