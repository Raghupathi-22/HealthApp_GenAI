package com.healthai.platform.dto;

import jakarta.validation.constraints.*;

/**
 * Credentials for email/password login.
 */
public record LoginRequest(
        @NotBlank @Email String email,
        @NotBlank String password){}
