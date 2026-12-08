package com.healthai.platform.domain.entity;

import jakarta.persistence.*;
import com.healthai.platform.domain.enums.ReportStatus;
import com.healthai.platform.domain.enums.ReportType;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Metadata of an uploaded medical document; the binary lives in the configured file storage.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "medical_reports")
public class MedicalReport extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(name = "report_type", nullable = false, length = 20)
    private ReportType reportType;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "content_type", nullable = false, length = 100)
    private String contentType;

    @Column(name = "file_size", nullable = false)
    private Long fileSize;

    @Column(name = "storage_key", nullable = false, length = 500)
    private String storageKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ReportStatus status = ReportStatus.UPLOADED;

    @Column(name = "report_date")
    private LocalDate reportDate;

    @Column(name = "uploaded_at", nullable = false)
    private Instant uploadedAt;

    @Column(name = "error_message", length = 1000)
    private String errorMessage;
}
