package com.healthai.platform.dto;

import java.util.List;

/**
 * Medication adherence over a period: TAKEN / (TAKEN+MISSED+SKIPPED) * 100.
 */
public record AdherenceDto(
        double adherenceRate,
        long taken,
        long missed,
        long skipped,
        List<DailyAdherenceDto> daily){}
