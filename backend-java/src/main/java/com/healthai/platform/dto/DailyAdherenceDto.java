package com.healthai.platform.dto;

import java.time.LocalDate;

/**
 * Adherence rate (0-100) for a single day; {@code rate} is null when no doses were logged.
 */
public record DailyAdherenceDto(
        LocalDate date,
        Double rate){}
