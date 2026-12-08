package com.healthai.platform.dto;

import jakarta.validation.constraints.*;
import java.time.LocalDate;

/**
 * Editable fields of the current user's profile.
 */
public record UpdateProfileRequest(
        @NotBlank @Size(min = 2, max = 150) String fullName,
        @Size(max = 30) @Pattern(regexp = "^[+0-9()\\-\\s]*$", message = "must be a valid phone number") String phone,
        @Past LocalDate dateOfBirth,
        @Size(max = 20) String gender){}
