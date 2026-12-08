package com.healthai.platform.domain.entity;

import jakarta.persistence.*;
import com.healthai.platform.domain.enums.MetricType;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Single vital-sign / wellness reading (blood pressure uses value=systolic, secondaryValue=diastolic).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "health_metrics")
public class HealthMetric extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(name = "metric_type", nullable = false, length = 30)
    private MetricType metricType;

    @Column(name = "value", nullable = false)
    private Double value;

    @Column(name = "secondary_value")
    private Double secondaryValue;

    @Column(name = "unit", nullable = false, length = 20)
    private String unit;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    @Column(name = "notes", length = 1000)
    private String notes;
}
