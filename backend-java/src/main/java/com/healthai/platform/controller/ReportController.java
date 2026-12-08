package com.healthai.platform.controller;

import com.healthai.platform.domain.enums.ReportType;
import com.healthai.platform.dto.MedicalReportDto;
import com.healthai.platform.dto.ReportAnalysisDto;
import com.healthai.platform.security.UserPrincipal;
import com.healthai.platform.service.ReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Medical report upload, listing, deletion and AI analysis endpoints (owner-scoped).
 */
@RestController
@RequestMapping("/api/v1/reports")
@RequiredArgsConstructor
@Tag(name = "Medical Reports", description = "Upload and AI analysis of medical documents")
public class ReportController {

    private final ReportService reportService;

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Upload a medical report (PDF/PNG/JPG, max 10MB)")
    public MedicalReportDto upload(@AuthenticationPrincipal UserPrincipal me,
                                   @RequestPart("file") MultipartFile file,
                                   @RequestParam(value = "title", required = false) String title,
                                   @RequestParam(value = "reportType", required = false, defaultValue = "OTHER") ReportType reportType,
                                   @RequestParam(value = "reportDate", required = false)
                                   @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate reportDate) {
        return reportService.upload(me.id(), file, title, reportType, reportDate);
    }

    @GetMapping
    @Operation(summary = "List the current user's reports (newest first)")
    public List<MedicalReportDto> list(@AuthenticationPrincipal UserPrincipal me) {
        return reportService.list(me.id());
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a report")
    public MedicalReportDto get(@AuthenticationPrincipal UserPrincipal me, @PathVariable UUID id) {
        return reportService.get(me.id(), id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a report, its file and its AI index entries")
    public void delete(@AuthenticationPrincipal UserPrincipal me, @PathVariable UUID id) {
        reportService.delete(me.id(), id);
    }

    @PostMapping("/{id}/analyze")
    @Operation(summary = "Run AI analysis on a report and persist the result")
    public ReportAnalysisDto analyze(@AuthenticationPrincipal UserPrincipal me, @PathVariable UUID id) {
        return reportService.analyze(me.id(), id);
    }

    @GetMapping("/{id}/analysis")
    @Operation(summary = "Get the stored AI analysis of a report")
    public ReportAnalysisDto analysis(@AuthenticationPrincipal UserPrincipal me, @PathVariable UUID id) {
        return reportService.getAnalysis(me.id(), id);
    }
}
