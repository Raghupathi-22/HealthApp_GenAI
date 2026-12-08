package com.healthai.platform.dto;

import jakarta.validation.constraints.*;

/**
 * Payload carrying a refresh token for refresh/logout.
 */
public record RefreshTokenRequest(
        @NotBlank String refreshToken){}
