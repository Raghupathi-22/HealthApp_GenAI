package com.healthai.platform.controller;

import com.healthai.platform.domain.enums.AppointmentStatus;
import com.healthai.platform.dto.AppointmentDto;
import com.healthai.platform.dto.CreateAppointmentRequest;
import com.healthai.platform.dto.RescheduleAppointmentRequest;
import com.healthai.platform.security.UserPrincipal;
import com.healthai.platform.service.AppointmentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Appointment booking, listing, cancellation and rescheduling for the current user.
 */
@RestController
@RequestMapping("/api/v1/appointments")
@RequiredArgsConstructor
@Tag(name = "Appointments", description = "Book and manage appointments")
public class AppointmentController {

    private final AppointmentService appointmentService;

    @GetMapping
    @Operation(summary = "List my appointments (patients: own bookings, doctors: their schedule)")
    public List<AppointmentDto> list(@AuthenticationPrincipal UserPrincipal me,
                                     @RequestParam(required = false) AppointmentStatus status) {
        return appointmentService.list(me, status);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Book an appointment in a free 30-minute slot")
    public AppointmentDto book(@AuthenticationPrincipal UserPrincipal me, @Valid @RequestBody CreateAppointmentRequest request) {
        return appointmentService.book(me, request);
    }

    @PatchMapping("/{id}/cancel")
    @Operation(summary = "Cancel a scheduled appointment")
    public AppointmentDto cancel(@AuthenticationPrincipal UserPrincipal me, @PathVariable UUID id) {
        return appointmentService.cancel(me, id);
    }

    @PatchMapping("/{id}/reschedule")
    @Operation(summary = "Move a scheduled appointment to another free slot")
    public AppointmentDto reschedule(@AuthenticationPrincipal UserPrincipal me, @PathVariable UUID id,
                                     @Valid @RequestBody RescheduleAppointmentRequest request) {
        return appointmentService.reschedule(me, id, request);
    }
}
