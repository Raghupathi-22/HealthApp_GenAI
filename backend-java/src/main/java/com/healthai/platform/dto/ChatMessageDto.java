package com.healthai.platform.dto;

import com.healthai.platform.domain.enums.ChatRole;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Chat message view.
 */
public record ChatMessageDto(
        UUID id,
        ChatRole role,
        String content,
        String agent,
        List<SourceDto> sources,
        Instant createdAt){}
