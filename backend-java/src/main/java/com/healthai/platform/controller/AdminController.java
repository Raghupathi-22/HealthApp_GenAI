package com.healthai.platform.controller;

import com.healthai.platform.audit.AuditService;
import com.healthai.platform.dto.AuditLogDto;
import com.healthai.platform.dto.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Administrator-only endpoints (audit trail).
 */
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Admin", description = "Administrative operations (ADMIN role)")
public class AdminController {

    private final AuditService auditService;

    @GetMapping("/audit-logs")
    @Operation(summary = "Page through audit logs, optionally filtered by user and action")
    public PageResponse<AuditLogDto> auditLogs(@RequestParam(required = false) UUID userId,
                                               @RequestParam(required = false) String action,
                                               @RequestParam(defaultValue = "0") int page,
                                               @RequestParam(defaultValue = "20") int size) {
        return auditService.search(userId, action, page, size);
    }
}
