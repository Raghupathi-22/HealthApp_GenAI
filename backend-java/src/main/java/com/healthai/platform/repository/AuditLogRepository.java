package com.healthai.platform.repository;

import com.healthai.platform.domain.entity.AuditLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/**
 * Persistence and filtered paging of audit log entries.
 * Separate derived queries are used instead of {@code :param is null} checks because PostgreSQL cannot infer
 * the type of a null UUID parameter.
 */
public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {

    Page<AuditLog> findByUserId(UUID userId, Pageable pageable);

    Page<AuditLog> findByAction(String action, Pageable pageable);

    Page<AuditLog> findByUserIdAndAction(UUID userId, String action, Pageable pageable);
}
