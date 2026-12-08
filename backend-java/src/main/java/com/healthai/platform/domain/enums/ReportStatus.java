package com.healthai.platform.domain.enums;

/**
 * Processing state of a medical report in the AI ingestion pipeline.
 */
public enum ReportStatus {
    UPLOADED,
    PROCESSING,
    INDEXED,
    FAILED
}
