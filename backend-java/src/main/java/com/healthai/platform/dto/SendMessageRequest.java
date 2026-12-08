package com.healthai.platform.dto;

import jakarta.validation.constraints.*;

/**
 * User message sent to the AI assistant.
 */
public record SendMessageRequest(
        @NotBlank @Size(max = 4000) String content){}
