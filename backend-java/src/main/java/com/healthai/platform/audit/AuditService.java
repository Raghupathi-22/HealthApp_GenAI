package com.healthai.platform.audit;

import com.healthai.platform.domain.entity.AuditLog;
import com.healthai.platform.dto.AuditLogDto;
import com.healthai.platform.dto.PageResponse;
import com.healthai.platform.repository.AuditLogRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Map;
import java.util.UUID;

/**
 * Writes security/compliance events to {@code audit_logs} (in its own transaction so that auditing
 * survives business rollbacks, e.g. failed logins) and serves the admin audit-log query.
 * Audit failures are logged and never propagate to the business operation.
 */
@Slf4j
@Service
public class AuditService {

    private final AuditLogRepository auditLogRepository;
    private final TransactionTemplate requiresNewTx;

    public AuditService(AuditLogRepository auditLogRepository, PlatformTransactionManager transactionManager) {
        this.auditLogRepository = auditLogRepository;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void log(UUID userId, AuditAction action, String entityType, Object entityId, Map<String, Object> details) {
        HttpServletRequest request = currentRequest();
        String ip = request != null ? clientIp(request) : null;
        String rawUa = request != null ? request.getHeader("User-Agent") : null;
        String ua = rawUa != null && rawUa.length() > 500 ? rawUa.substring(0, 500) : rawUa;
        // Entries tied to a user may reference a row created in the caller's uncommitted transaction (FK),
        // so defer them until that transaction commits.
        if (userId != null && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    write(userId, action, entityType, entityId, details, ip, ua);
                }
            });
        } else {
            write(userId, action, entityType, entityId, details, ip, ua);
        }
    }

    private void write(UUID userId, AuditAction action, String entityType, Object entityId,
                       Map<String, Object> details, String ip, String ua) {
        try {
            AuditLog entry = new AuditLog();
            entry.setUserId(userId);
            entry.setAction(action.name());
            entry.setEntityType(entityType);
            entry.setEntityId(entityId != null ? entityId.toString() : null);
            entry.setDetails(details);
            entry.setIpAddress(ip);
            entry.setUserAgent(ua);
            requiresNewTx.executeWithoutResult(status -> auditLogRepository.save(entry));
        } catch (RuntimeException ex) {
            log.warn("Failed to write audit log {} for user {}: {}", action, userId, ex.getMessage());
        }
    }

    public void log(UUID userId, AuditAction action, String entityType, Object entityId) {
        log(userId, action, entityType, entityId, null);
    }

    @Transactional(readOnly = true)
    public PageResponse<AuditLogDto> search(UUID userId, String action, int page, int size) {
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100),
                Sort.by(Sort.Direction.DESC, "createdAt"));
        String normalizedAction = action == null || action.isBlank() ? null : action.trim().toUpperCase();
        Page<AuditLog> result;
        if (userId != null && normalizedAction != null) {
            result = auditLogRepository.findByUserIdAndAction(userId, normalizedAction, pageable);
        } else if (userId != null) {
            result = auditLogRepository.findByUserId(userId, pageable);
        } else if (normalizedAction != null) {
            result = auditLogRepository.findByAction(normalizedAction, pageable);
        } else {
            result = auditLogRepository.findAll(pageable);
        }
        return PageResponse.of(result, a -> new AuditLogDto(a.getId(), a.getUserId(), a.getAction(), a.getEntityType(),
                a.getEntityId(), a.getDetails(), a.getIpAddress(), a.getUserAgent(), a.getCreatedAt()));
    }

    private static HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            return attrs.getRequest();
        }
        return null;
    }

    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        String ip = forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
        return ip != null && ip.length() > 45 ? ip.substring(0, 45) : ip;
    }
}
