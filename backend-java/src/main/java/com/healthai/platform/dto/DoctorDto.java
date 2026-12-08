package com.healthai.platform.dto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Doctor listing entry.
 */
public record DoctorDto(
        UUID id,
        String fullName,
        String specialty,
        String qualification,
        Integer yearsExperience,
        BigDecimal consultationFee,
        BigDecimal rating,
        String bio){}
