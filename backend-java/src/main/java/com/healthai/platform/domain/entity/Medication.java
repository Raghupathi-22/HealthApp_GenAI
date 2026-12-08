package com.healthai.platform.domain.entity;

import jakarta.persistence.*;
import com.healthai.platform.domain.enums.MedicationFrequency;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Medication prescribed to / tracked by a patient, with a daily schedule ({@code times_of_day} as jsonb array of HH:mm).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "medications")
public class Medication extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "dosage", nullable = false, length = 100)
    private String dosage;

    @Enumerated(EnumType.STRING)
    @Column(name = "frequency", nullable = false, length = 20)
    private MedicationFrequency frequency;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "times_of_day")
    private List<String> timesOfDay = new ArrayList<>();

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date")
    private LocalDate endDate;

    @Column(name = "instructions", length = 1000)
    private String instructions;

    @Column(name = "prescribed_by", length = 150)
    private String prescribedBy;

    @Column(name = "active", nullable = false)
    private boolean active = true;
}
