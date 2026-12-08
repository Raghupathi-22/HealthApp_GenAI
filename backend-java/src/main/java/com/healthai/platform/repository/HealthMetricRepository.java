package com.healthai.platform.repository;

import com.healthai.platform.domain.entity.HealthMetric;
import org.springframework.data.jpa.repository.JpaRepository;
import com.healthai.platform.domain.enums.MetricType;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Queries over health metric readings scoped to a user.
 */
public interface HealthMetricRepository extends JpaRepository<HealthMetric, UUID> {

    @Query("select m from HealthMetric m where m.user.id = :userId and (:type is null or m.metricType = :type) "
            + "and m.recordedAt >= :from and m.recordedAt <= :to order by m.recordedAt desc")
    List<HealthMetric> search(@Param("userId") UUID userId, @Param("type") MetricType type,
                              @Param("from") Instant from, @Param("to") Instant to);

    List<HealthMetric> findByUserIdAndMetricTypeAndRecordedAtBetweenOrderByRecordedAtAsc(UUID userId, MetricType type, Instant from, Instant to);

    /** Latest reading of every metric type for a user. */
    @Query("select m from HealthMetric m where m.user.id = :userId and m.recordedAt = "
            + "(select max(m2.recordedAt) from HealthMetric m2 where m2.user.id = :userId and m2.metricType = m.metricType) "
            + "order by m.metricType")
    List<HealthMetric> findLatestPerType(@Param("userId") UUID userId);
}
