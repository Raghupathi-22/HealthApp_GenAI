package com.healthai.platform.dto;

import jakarta.validation.constraints.*;
import java.time.Instant;

/**
 * New start time for an existing appointment.
 */
public record RescheduleAppointmentRequest(
        @NotNull @Future Instant startTime){}
