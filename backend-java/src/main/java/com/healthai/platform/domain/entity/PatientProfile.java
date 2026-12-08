package com.healthai.platform.domain.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Extended clinical profile of a patient (one-to-one with {@link User}).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "patient_profiles")
public class PatientProfile extends BaseEntity {

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    @Column(name = "blood_group", length = 5)
    private String bloodGroup;

    @Column(name = "height_cm", precision = 5, scale = 2)
    private BigDecimal heightCm;

    @Column(name = "allergies", length = 2000)
    private String allergies;

    @Column(name = "chronic_conditions", length = 2000)
    private String chronicConditions;

    @Column(name = "emergency_contact", length = 255)
    private String emergencyContact;
}
