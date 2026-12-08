package com.healthai.platform.controller;

import com.healthai.platform.dto.AdherenceDto;
import com.healthai.platform.dto.IntakeDto;
import com.healthai.platform.dto.IntakeRequest;
import com.healthai.platform.dto.MedicationDto;
import com.healthai.platform.dto.MedicationRequest;
import com.healthai.platform.security.UserPrincipal;
import com.healthai.platform.service.MedicationService;
import com.healthai.platform.util.TimeRange;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

/**
 * Medication CRUD, intake logging and adherence endpoints.
 */
@RestController
@RequestMapping("/api/v1/medications")
@RequiredArgsConstructor
@Tag(name = "Medications", description = "Medication schedule, intake log and adherence")
public class MedicationController {

    private final MedicationService medicationService;
    private final Clock clock;

    @GetMapping
    @Operation(summary = "List medications (optionally only active/inactive)")
    public List<MedicationDto> list(@AuthenticationPrincipal UserPrincipal me,
                                    @RequestParam(required = false) Boolean active) {
        return medicationService.list(me.id(), active);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Add a medication")
    public MedicationDto create(@AuthenticationPrincipal UserPrincipal me, @Valid @RequestBody MedicationRequest request) {
        return medicationService.create(me.id(), request);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update a medication")
    public MedicationDto update(@AuthenticationPrincipal UserPrincipal me, @PathVariable UUID id,
                                @Valid @RequestBody MedicationRequest request) {
        return medicationService.update(me.id(), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a medication and its intake history")
    public void delete(@AuthenticationPrincipal UserPrincipal me, @PathVariable UUID id) {
        medicationService.delete(me.id(), id);
    }

    @PostMapping("/{id}/intakes")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Log a dose as TAKEN, MISSED or SKIPPED")
    public IntakeDto recordIntake(@AuthenticationPrincipal UserPrincipal me, @PathVariable UUID id,
                                  @Valid @RequestBody IntakeRequest request) {
        return medicationService.recordIntake(me.id(), id, request);
    }

    @GetMapping("/{id}/intakes")
    @Operation(summary = "List intake history (from/to accept yyyy-MM-dd or ISO date-time; default last 30 days)")
    public List<IntakeDto> intakes(@AuthenticationPrincipal UserPrincipal me, @PathVariable UUID id,
                                   @RequestParam(required = false) String from,
                                   @RequestParam(required = false) String to) {
        TimeRange range = TimeRange.parse(from, to, 30, clock);
        return medicationService.listIntakes(me.id(), id, range.from(), range.to());
    }

    @GetMapping("/adherence")
    @Operation(summary = "Adherence statistics over the last N days")
    public AdherenceDto adherence(@AuthenticationPrincipal UserPrincipal me,
                                  @RequestParam(defaultValue = "30") @Min(1) @Max(365) int days) {
        return medicationService.adherence(me.id(), days);
    }
}
