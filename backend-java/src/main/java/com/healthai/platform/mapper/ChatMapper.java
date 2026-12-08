package com.healthai.platform.mapper;

import com.healthai.platform.domain.entity.ChatMessage;
import com.healthai.platform.domain.entity.ChatSession;
import com.healthai.platform.dto.ChatMessageDto;
import com.healthai.platform.dto.ChatSessionDto;
import com.healthai.platform.dto.SourceDto;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Maps chat sessions and messages (including jsonb RAG sources) to API DTOs.
 */
@Component
public class ChatMapper {

    public ChatSessionDto toDto(ChatSession s) {
        return new ChatSessionDto(s.getId(), s.getTitle(), s.getCreatedAt(), s.getUpdatedAt());
    }

    public ChatMessageDto toDto(ChatMessage m) {
        List<SourceDto> sources = m.getSources() == null ? List.of()
                : m.getSources().stream().filter(Objects::nonNull).map(ChatMapper::toSource).toList();
        return new ChatMessageDto(m.getId(), m.getRole(), m.getContent(), m.getAgent(), sources, m.getCreatedAt());
    }

    private static SourceDto toSource(Map<String, Object> map) {
        return new SourceDto(str(map.get("documentId")), str(map.get("title")),
                map.get("page") instanceof Number n ? n.intValue() : null,
                str(map.get("snippet")),
                map.get("score") instanceof Number n ? n.doubleValue() : null);
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }
}
