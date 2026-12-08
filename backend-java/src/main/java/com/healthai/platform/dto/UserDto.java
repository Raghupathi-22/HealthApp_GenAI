package com.healthai.platform.dto;

import com.healthai.platform.domain.enums.Role;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Public representation of a user account.
 */
public record UserDto(
        UUID id,
        String email,
        String fullName,
        Role role,
        String phone,
        LocalDate dateOfBirth,
        String gender,
        Instant createdAt){}
