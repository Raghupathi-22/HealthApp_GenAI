package com.healthai.platform.controller;

import com.healthai.platform.dto.DoctorDto;
import com.healthai.platform.dto.SlotDto;
import com.healthai.platform.service.AppointmentService;
import com.healthai.platform.service.impl.DoctorService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Doctor directory and slot availability endpoints.
 */
@RestController
@RequestMapping("/api/v1/doctors")
@RequiredArgsConstructor
@Tag(name = "Doctors", description = "Doctor directory and available slots")
public class DoctorController {

    private final DoctorService doctorService;
    private final AppointmentService appointmentService;

    @GetMapping
    @Operation(summary = "List doctors, optionally filtered by specialty")
    public List<DoctorDto> list(@RequestParam(required = false) String specialty) {
        return doctorService.list(specialty);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a doctor")
    public DoctorDto get(@PathVariable UUID id) {
        return doctorService.get(id);
    }

    @GetMapping("/{id}/slots")
    @Operation(summary = "List 30-minute slots of a doctor for a date with availability flags")
    public List<SlotDto> slots(@PathVariable UUID id,
                               @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return appointmentService.getSlots(id, date);
    }
}
