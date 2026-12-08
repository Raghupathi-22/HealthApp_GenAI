package com.healthai.platform.service.event;

import java.util.UUID;

/**
 * Published after a report is persisted; triggers asynchronous AI ingestion once the transaction commits.
 */
public record ReportUploadedEvent(UUID reportId) {
}
