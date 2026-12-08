package com.healthai.platform.service.impl;

import com.healthai.platform.audit.AuditAction;
import com.healthai.platform.audit.AuditService;
import com.healthai.platform.client.AiServiceClient;
import com.healthai.platform.client.dto.AiAbnormalValue;
import com.healthai.platform.client.dto.AiAnalyzeResponse;
import com.healthai.platform.config.AppProperties;
import com.healthai.platform.domain.entity.MedicalReport;
import com.healthai.platform.domain.entity.ReportAnalysis;
import com.healthai.platform.domain.enums.ReportStatus;
import com.healthai.platform.domain.enums.ReportType;
import com.healthai.platform.domain.enums.RiskLevel;
import com.healthai.platform.dto.MedicalReportDto;
import com.healthai.platform.dto.ReportAnalysisDto;
import com.healthai.platform.exception.ConflictException;
import com.healthai.platform.exception.FileStorageException;
import com.healthai.platform.exception.InvalidFileException;
import com.healthai.platform.exception.ResourceNotFoundException;
import com.healthai.platform.mapper.ReportMapper;
import com.healthai.platform.repository.MedicalReportRepository;
import com.healthai.platform.repository.ReportAnalysisRepository;
import com.healthai.platform.repository.UserRepository;
import com.healthai.platform.service.ReportService;
import com.healthai.platform.service.event.ReportUploadedEvent;
import com.healthai.platform.storage.FileStorageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Default {@link ReportService}. Uploads are validated (non-empty, max size, allowed MIME type and matching
 * file signature), stored via {@link FileStorageService} under a user-prefixed key and then ingested by the AI
 * service asynchronously. Every operation is scoped to the owning user (foreign reports yield 404).
 */
@Slf4j
@Service
public class ReportServiceImpl implements ReportService {

    static final Set<String> ALLOWED_TYPES = Set.of("application/pdf", "image/png", "image/jpeg");

    private final MedicalReportRepository reportRepository;
    private final ReportAnalysisRepository analysisRepository;
    private final UserRepository userRepository;
    private final FileStorageService storage;
    private final AiServiceClient aiClient;
    private final ReportIngestionService ingestionService;
    private final ReportMapper mapper;
    private final AuditService auditService;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final long maxFileSize;

    public ReportServiceImpl(MedicalReportRepository reportRepository, ReportAnalysisRepository analysisRepository,
                             UserRepository userRepository, FileStorageService storage, AiServiceClient aiClient,
                             ReportIngestionService ingestionService, ReportMapper mapper, AuditService auditService,
                             ApplicationEventPublisher events, PlatformTransactionManager transactionManager,
                             Clock clock, AppProperties properties) {
        this.reportRepository = reportRepository;
        this.analysisRepository = analysisRepository;
        this.userRepository = userRepository;
        this.storage = storage;
        this.aiClient = aiClient;
        this.ingestionService = ingestionService;
        this.mapper = mapper;
        this.auditService = auditService;
        this.events = events;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.maxFileSize = properties.storage().maxFileSizeBytes();
    }

    @Override
    @Transactional
    public MedicalReportDto upload(UUID userId, MultipartFile file, String title, ReportType reportType, LocalDate reportDate) {
        if (file == null || file.isEmpty()) {
            throw new InvalidFileException("File is required and must not be empty");
        }
        if (file.getSize() > maxFileSize) {
            throw new InvalidFileException("File exceeds the maximum size of " + (maxFileSize / (1024 * 1024)) + " MB");
        }
        String contentType = normalizeContentType(file.getContentType());
        if (!ALLOWED_TYPES.contains(contentType)) {
            throw new InvalidFileException("Unsupported file type. Allowed: PDF, PNG, JPG");
        }
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException ex) {
            throw new FileStorageException("Could not read uploaded file", ex);
        }
        if (!signatureMatches(contentType, content)) {
            throw new InvalidFileException("File content does not match its declared type");
        }

        String fileName = sanitizeFileName(file.getOriginalFilename());
        String key = "reports/" + userId + "/" + UUID.randomUUID() + "-" + fileName;
        storage.store(key, content, contentType);

        MedicalReport report = new MedicalReport();
        report.setUser(userRepository.getReferenceById(userId));
        report.setTitle(title == null || title.isBlank() ? fileName : title.trim());
        report.setReportType(reportType != null ? reportType : ReportType.OTHER);
        report.setFileName(fileName);
        report.setContentType(contentType);
        report.setFileSize((long) content.length);
        report.setStorageKey(key);
        report.setStatus(ReportStatus.UPLOADED);
        report.setReportDate(reportDate);
        report.setUploadedAt(clock.instant());
        try {
            report = reportRepository.saveAndFlush(report);
        } catch (RuntimeException ex) {
            safeDelete(key);
            throw ex;
        }
        events.publishEvent(new ReportUploadedEvent(report.getId()));
        auditService.log(userId, AuditAction.REPORT_UPLOADED, "medical_report", report.getId(),
                Map.of("fileName", fileName, "size", content.length, "contentType", contentType));
        return mapper.toDto(report);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MedicalReportDto> list(UUID userId) {
        return reportRepository.findByUserIdOrderByUploadedAtDesc(userId).stream().map(mapper::toDto).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public MedicalReportDto get(UUID userId, UUID reportId) {
        return mapper.toDto(find(userId, reportId));
    }

    @Override
    @Transactional
    public void delete(UUID userId, UUID reportId) {
        MedicalReport report = find(userId, reportId);
        analysisRepository.deleteByReportId(reportId);
        reportRepository.delete(report);
        safeDelete(report.getStorageKey());
        aiClient.deleteDocument(userId, reportId);
        auditService.log(userId, AuditAction.REPORT_DELETED, "medical_report", reportId);
    }

    /** Not transactional: the (slow) AI call must not hold a database connection. */
    @Override
    public ReportAnalysisDto analyze(UUID userId, UUID reportId) {
        MedicalReport report = tx.execute(s -> find(userId, reportId));
        if (report.getStatus() == ReportStatus.PROCESSING) {
            throw new ConflictException("Report is still being processed. Please try again shortly.");
        }
        if (report.getStatus() != ReportStatus.INDEXED
                && ingestionService.ingest(reportId) != ReportStatus.INDEXED) {
            throw new ConflictException("Report could not be indexed by the AI service. Please try again later.");
        }
        AiAnalyzeResponse response = aiClient.analyzeDocument(userId, reportId);
        ReportAnalysisDto dto = tx.execute(s -> {
            ReportAnalysis analysis = analysisRepository.findByReportId(reportId).orElseGet(() -> {
                ReportAnalysis a = new ReportAnalysis();
                a.setReport(reportRepository.getReferenceById(reportId));
                return a;
            });
            analysis.setSummary(response.summary());
            analysis.setFindings(response.findings() != null ? new ArrayList<>(response.findings()) : new ArrayList<>());
            analysis.setRecommendations(response.recommendations() != null ? new ArrayList<>(response.recommendations()) : new ArrayList<>());
            analysis.setAbnormalValues(toMaps(response.abnormalValues()));
            analysis.setRiskLevel(parseRisk(response.riskLevel()));
            return mapper.toDto(analysisRepository.saveAndFlush(analysis));
        });
        auditService.log(userId, AuditAction.REPORT_ANALYZED, "medical_report", reportId,
                Map.of("riskLevel", dto.riskLevel().name()));
        return dto;
    }

    @Override
    @Transactional(readOnly = true)
    public ReportAnalysisDto getAnalysis(UUID userId, UUID reportId) {
        find(userId, reportId);
        return analysisRepository.findByReportId(reportId).map(mapper::toDto)
                .orElseThrow(() -> new ResourceNotFoundException("No analysis exists yet for report " + reportId));
    }

    private MedicalReport find(UUID userId, UUID reportId) {
        return reportRepository.findByIdAndUserId(reportId, userId)
                .orElseThrow(() -> ResourceNotFoundException.of("Report", reportId));
    }

    private void safeDelete(String key) {
        try {
            storage.delete(key);
        } catch (RuntimeException ex) {
            log.warn("Could not delete stored file {}: {}", key, ex.getMessage());
        }
    }

    static String normalizeContentType(String contentType) {
        if (contentType == null) {
            return "";
        }
        String ct = contentType.split(";")[0].trim().toLowerCase(Locale.ROOT);
        return "image/jpg".equals(ct) || "image/pjpeg".equals(ct) ? "image/jpeg" : ct;
    }

    /** Checks magic bytes so that e.g. an executable renamed to .pdf is rejected. */
    static boolean signatureMatches(String contentType, byte[] content) {
        return switch (contentType) {
            case "application/pdf" -> startsWith(content, new byte[]{'%', 'P', 'D', 'F'});
            case "image/png" -> startsWith(content, new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
            case "image/jpeg" -> startsWith(content, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});
            default -> false;
        };
    }

    private static boolean startsWith(byte[] content, byte[] prefix) {
        return content.length >= prefix.length && Arrays.equals(Arrays.copyOf(content, prefix.length), prefix);
    }

    static String sanitizeFileName(String original) {
        String name = original == null ? "report" : original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        name = name.replaceAll("[^A-Za-z0-9._-]", "_").replaceAll("_+", "_");
        if (name.isBlank() || name.chars().allMatch(c -> c == '.' || c == '_')) {
            name = "report";
        }
        return name.length() > 120 ? name.substring(name.length() - 120) : name;
    }

    private static List<Map<String, Object>> toMaps(List<AiAbnormalValue> values) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (values != null) {
            for (AiAbnormalValue v : values) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", v.name());
                m.put("value", v.value());
                m.put("referenceRange", v.referenceRange());
                m.put("severity", v.severity());
                result.add(m);
            }
        }
        return result;
    }

    private static RiskLevel parseRisk(String value) {
        if (value == null) {
            return RiskLevel.LOW;
        }
        try {
            return RiskLevel.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return RiskLevel.MEDIUM;
        }
    }
}
