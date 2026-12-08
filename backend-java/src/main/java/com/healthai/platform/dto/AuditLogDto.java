package com.healthai.platform.dto;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Audit log entry view (admin only).
 */
public record AuditLogDto(
        UUID id,
        UUID userId,
        String action,
        String entityType,
        String entityId,
        Map<String, Object> details,
        String ipAddress,
        String userAgent,
        Instant createdAt){}
