package com.healthai.platform.domain.entity;

import jakarta.persistence.*;
import com.healthai.platform.domain.enums.RiskLevel;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * AI generated analysis of a medical report (one per report; re-analysis overwrites). List fields are stored as jsonb.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "report_analyses")
public class ReportAnalysis extends BaseEntity {

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "report_id", nullable = false, unique = true)
    private MedicalReport report;

    @Column(name = "summary", length = 10000)
    private String summary;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "findings")
    private List<String> findings = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "abnormal_values")
    private List<Map<String, Object>> abnormalValues = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "recommendations")
    private List<String> recommendations = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    @Column(name = "risk_level", nullable = false, length = 10)
    private RiskLevel riskLevel = RiskLevel.LOW;
}
