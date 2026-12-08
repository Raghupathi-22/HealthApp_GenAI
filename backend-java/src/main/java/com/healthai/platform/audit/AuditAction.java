package com.healthai.platform.audit;

/**
 * Catalogue of auditable actions written to {@code audit_logs.action}.
 */
public enum AuditAction {
    USER_REGISTERED,
    LOGIN_SUCCESS,
    LOGIN_FAILED,
    TOKEN_REFRESHED,
    TOKEN_REUSE_DETECTED,
    LOGOUT,
    PROFILE_UPDATED,
    REPORT_UPLOADED,
    REPORT_DELETED,
    REPORT_ANALYZED,
    APPOINTMENT_BOOKED,
    APPOINTMENT_CANCELLED,
    APPOINTMENT_RESCHEDULED,
    MEDICATION_CREATED,
    MEDICATION_UPDATED,
    MEDICATION_DELETED
}
