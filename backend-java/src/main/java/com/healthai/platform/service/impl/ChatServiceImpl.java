package com.healthai.platform.service.impl;

import com.healthai.platform.client.AiServiceClient;
import com.healthai.platform.client.dto.AiChatResponse;
import com.healthai.platform.client.dto.AiHistoryMessage;
import com.healthai.platform.client.dto.AiSource;
import com.healthai.platform.domain.entity.ChatMessage;
import com.healthai.platform.domain.entity.ChatSession;
import com.healthai.platform.domain.enums.ChatRole;
import com.healthai.platform.dto.ChatMessageDto;
import com.healthai.platform.dto.ChatSessionDto;
import com.healthai.platform.exception.ResourceNotFoundException;
import com.healthai.platform.mapper.ChatMapper;
import com.healthai.platform.repository.ChatMessageRepository;
import com.healthai.platform.repository.ChatSessionRepository;
import com.healthai.platform.repository.UserRepository;
import com.healthai.platform.service.ChatService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Default {@link ChatService}. Persists the user's message, forwards it with recent history to the AI service
 * (outside any DB transaction) and persists the assistant reply with its agent and RAG sources.
 * If the AI service is down the client returns a fallback reply, so the conversation never errors.
 */
@Service
public class ChatServiceImpl implements ChatService {

    static final String DEFAULT_TITLE = "New conversation";
    private static final int TITLE_MAX = 60;

    private final ChatSessionRepository sessionRepository;
    private final ChatMessageRepository messageRepository;
    private final UserRepository userRepository;
    private final AiServiceClient aiClient;
    private final ChatMapper mapper;
    private final TransactionTemplate tx;
    private final Clock clock;

    public ChatServiceImpl(ChatSessionRepository sessionRepository, ChatMessageRepository messageRepository,
                           UserRepository userRepository, AiServiceClient aiClient, ChatMapper mapper,
                           PlatformTransactionManager transactionManager, Clock clock) {
        this.sessionRepository = sessionRepository;
        this.messageRepository = messageRepository;
        this.userRepository = userRepository;
        this.aiClient = aiClient;
        this.mapper = mapper;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Override
    @Transactional
    public ChatSessionDto createSession(UUID userId, String title) {
        ChatSession session = new ChatSession();
        session.setUser(userRepository.getReferenceById(userId));
        session.setTitle(title == null || title.isBlank() ? DEFAULT_TITLE : truncate(title.trim(), 200));
        return mapper.toDto(sessionRepository.saveAndFlush(session));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ChatSessionDto> listSessions(UUID userId) {
        return sessionRepository.findByUserIdOrderByUpdatedAtDesc(userId).stream().map(mapper::toDto).toList();
    }

    @Override
    @Transactional
    public void deleteSession(UUID userId, UUID sessionId) {
        ChatSession session = find(userId, sessionId);
        messageRepository.deleteBySessionId(sessionId);
        sessionRepository.delete(session);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ChatMessageDto> getMessages(UUID userId, UUID sessionId) {
        find(userId, sessionId);
        return messageRepository.findBySessionIdOrderByCreatedAtAsc(sessionId).stream().map(mapper::toDto).toList();
    }

    @Override
    public ChatMessageDto sendMessage(UUID userId, UUID sessionId, String content) {
        String text = content.trim();
        List<AiHistoryMessage> history = tx.execute(status -> {
            ChatSession session = find(userId, sessionId);
            List<ChatMessage> recent = new ArrayList<>(messageRepository.findTop20BySessionIdOrderByCreatedAtDesc(sessionId));
            Collections.reverse(recent);
            if (recent.isEmpty() && DEFAULT_TITLE.equals(session.getTitle())) {
                session.setTitle(truncate(text, TITLE_MAX));
            }
            session.setUpdatedAt(clock.instant());
            ChatMessage userMessage = new ChatMessage();
            userMessage.setSession(session);
            userMessage.setRole(ChatRole.USER);
            userMessage.setContent(text);
            userMessage.setSources(new ArrayList<>());
            messageRepository.save(userMessage);
            return recent.stream()
                    .map(m -> new AiHistoryMessage(m.getRole().name().toLowerCase(Locale.ROOT), m.getContent()))
                    .toList();
        });

        AiChatResponse response = aiClient.chat(userId, sessionId, text, history);

        return tx.execute(status -> {
            ChatSession session = find(userId, sessionId);
            session.setUpdatedAt(clock.instant());
            ChatMessage reply = new ChatMessage();
            reply.setSession(session);
            reply.setRole(ChatRole.ASSISTANT);
            reply.setContent(withDisclaimer(response.reply(), response.disclaimer()));
            reply.setAgent(response.agent());
            reply.setSources(toMaps(response.sources()));
            return mapper.toDto(messageRepository.saveAndFlush(reply));
        });
    }

    private ChatSession find(UUID userId, UUID sessionId) {
        return sessionRepository.findByIdAndUserId(sessionId, userId)
                .orElseThrow(() -> ResourceNotFoundException.of("Chat session", sessionId));
    }

    static String withDisclaimer(String reply, String disclaimer) {
        String body = reply == null ? "" : reply.trim();
        if (disclaimer == null || disclaimer.isBlank() || body.contains(disclaimer.trim())) {
            return body;
        }
        return body + "\n\n" + disclaimer.trim();
    }

    private static List<Map<String, Object>> toMaps(List<AiSource> sources) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (sources != null) {
            for (AiSource s : sources) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("documentId", s.documentId());
                m.put("title", s.title());
                m.put("page", s.page());
                m.put("snippet", s.snippet());
                m.put("score", s.score());
                result.add(m);
            }
        }
        return result;
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max - 1).trim() + "…";
    }
}
