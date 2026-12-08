package com.healthai.platform.service.impl;

import com.healthai.platform.client.AiServiceClient;
import com.healthai.platform.client.dto.AiIngestResponse;
import com.healthai.platform.domain.entity.MedicalReport;
import com.healthai.platform.domain.enums.ReportStatus;
import com.healthai.platform.repository.MedicalReportRepository;
import com.healthai.platform.service.event.ReportUploadedEvent;
import com.healthai.platform.storage.FileStorageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;
import java.util.UUID;

/**
 * Sends stored report files to the AI service for chunking/embedding and tracks the status transitions
 * {@code UPLOADED -> PROCESSING -> INDEXED | FAILED}. Runs asynchronously after the upload transaction commits,
 * and can also be invoked synchronously (e.g. to retry before analysis). The AI call is made outside any DB transaction.
 */
@Slf4j
@Component
public class ReportIngestionService {

    private final MedicalReportRepository reportRepository;
    private final FileStorageService storage;
    private final AiServiceClient aiClient;
    private final TransactionTemplate tx;

    public ReportIngestionService(MedicalReportRepository reportRepository, FileStorageService storage,
                                  AiServiceClient aiClient, PlatformTransactionManager transactionManager) {
        this.reportRepository = reportRepository;
        this.storage = storage;
        this.aiClient = aiClient;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onReportUploaded(ReportUploadedEvent event) {
        ingest(event.reportId());
    }

    /** Ingests the report and returns its final status. */
    public ReportStatus ingest(UUID reportId) {
        MedicalReport report = tx.execute(status -> reportRepository.findById(reportId).map(r -> {
            r.setStatus(ReportStatus.PROCESSING);
            r.setErrorMessage(null);
            return r;
        }).orElse(null));
        if (report == null) {
            log.warn("Report {} disappeared before ingestion", reportId);
            return ReportStatus.FAILED;
        }
        UUID userId = report.getUser().getId();
        Optional<AiIngestResponse> result;
        try {
            byte[] content = storage.load(report.getStorageKey());
            result = aiClient.ingestDocument(userId, reportId, report.getTitle(), report.getFileName(),
                    report.getContentType(), content);
        } catch (RuntimeException ex) {
            log.warn("Ingestion of report {} failed: {}", reportId, ex.getMessage());
            result = Optional.empty();
        }
        ReportStatus finalStatus = result.isPresent() ? ReportStatus.INDEXED : ReportStatus.FAILED;
        String error = result.isPresent() ? null : "AI service unavailable or failed to index the document";
        tx.executeWithoutResult(status -> reportRepository.findById(reportId).ifPresent(r -> {
            r.setStatus(finalStatus);
            r.setErrorMessage(error);
        }));
        log.info("Report {} ingestion finished with status {}", reportId, finalStatus);
        return finalStatus;
    }
}
