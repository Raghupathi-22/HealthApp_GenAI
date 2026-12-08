package com.healthai.platform.dto;

import jakarta.validation.constraints.*;

/**
 * Optional title for a new chat session.
 */
public record CreateChatSessionRequest(
        @Size(max = 200) String title){}
