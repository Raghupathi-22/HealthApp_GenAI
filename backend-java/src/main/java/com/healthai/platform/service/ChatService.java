package com.healthai.platform.service;

import com.healthai.platform.dto.ChatMessageDto;
import com.healthai.platform.dto.ChatSessionDto;

import java.util.List;
import java.util.UUID;

/**
 * AI assistant conversations: session management and message exchange delegated to the Python AI service.
 */
public interface ChatService {

    ChatSessionDto createSession(UUID userId, String title);

    List<ChatSessionDto> listSessions(UUID userId);

    void deleteSession(UUID userId, UUID sessionId);

    List<ChatMessageDto> getMessages(UUID userId, UUID sessionId);

    ChatMessageDto sendMessage(UUID userId, UUID sessionId, String content);
}
