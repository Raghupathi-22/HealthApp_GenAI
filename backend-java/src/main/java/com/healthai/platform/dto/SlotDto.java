package com.healthai.platform.dto;

import java.time.Instant;

/**
 * A 30-minute bookable time slot of a doctor.
 */
public record SlotDto(
        Instant startTime,
        Instant endTime,
        boolean available){}
