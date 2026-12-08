package com.healthai.platform.dto;

import com.healthai.platform.domain.enums.AppointmentStatus;
import com.healthai.platform.domain.enums.AppointmentType;
import java.time.Instant;
import java.util.UUID;

/**
 * Appointment view including denormalised doctor name and specialty.
 */
public record AppointmentDto(
        UUID id,
        UUID doctorId,
        String doctorName,
        String specialty,
        Instant startTime,
        Instant endTime,
        AppointmentStatus status,
        AppointmentType type,
        String reason,
        String notes,
        Instant createdAt){}
