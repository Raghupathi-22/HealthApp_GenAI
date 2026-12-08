package com.healthai.platform.controller;

import com.healthai.platform.dto.ChatMessageDto;
import com.healthai.platform.dto.ChatSessionDto;
import com.healthai.platform.dto.CreateChatSessionRequest;
import com.healthai.platform.dto.SendMessageRequest;
import com.healthai.platform.security.UserPrincipal;
import com.healthai.platform.service.ChatService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * AI assistant chat endpoints (sessions and messages).
 */
@RestController
@RequestMapping("/api/v1/chat/sessions")
@RequiredArgsConstructor
@Tag(name = "AI Chat", description = "Conversations with the AI health assistant")
public class ChatController {

    private final ChatService chatService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Start a new chat session")
    public ChatSessionDto create(@AuthenticationPrincipal UserPrincipal me,
                                 @Valid @RequestBody(required = false) CreateChatSessionRequest request) {
        return chatService.createSession(me.id(), request != null ? request.title() : null);
    }

    @GetMapping
    @Operation(summary = "List my chat sessions (most recent first)")
    public List<ChatSessionDto> list(@AuthenticationPrincipal UserPrincipal me) {
        return chatService.listSessions(me.id());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a chat session and its messages")
    public void delete(@AuthenticationPrincipal UserPrincipal me, @PathVariable UUID id) {
        chatService.deleteSession(me.id(), id);
    }

    @GetMapping("/{id}/messages")
    @Operation(summary = "List messages of a session (oldest first)")
    public List<ChatMessageDto> messages(@AuthenticationPrincipal UserPrincipal me, @PathVariable UUID id) {
        return chatService.getMessages(me.id(), id);
    }

    @PostMapping("/{id}/messages")
    @Operation(summary = "Send a message and receive the assistant's reply")
    public ChatMessageDto send(@AuthenticationPrincipal UserPrincipal me, @PathVariable UUID id,
                               @Valid @RequestBody SendMessageRequest request) {
        return chatService.sendMessage(me.id(), id, request.content());
    }
}
