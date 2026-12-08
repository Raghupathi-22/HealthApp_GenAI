package com.healthai.platform.dto;

import jakarta.validation.constraints.*;
import com.healthai.platform.domain.enums.AppointmentType;
import java.time.Instant;
import java.util.UUID;

/**
 * Booking request; {@code startTime} must match a free 30-minute slot. {@code type} defaults to IN_PERSON.
 */
public record CreateAppointmentRequest(
        @NotNull UUID doctorId,
        @NotNull @Future Instant startTime,
        @Size(max = 500) String reason,
        AppointmentType type){}
