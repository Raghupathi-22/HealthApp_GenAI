package com.healthai.platform.client;

import com.healthai.platform.client.dto.AiAnalyzeRequest;
import com.healthai.platform.client.dto.AiAnalyzeResponse;
import com.healthai.platform.client.dto.AiChatRequest;
import com.healthai.platform.client.dto.AiChatResponse;
import com.healthai.platform.client.dto.AiHistoryMessage;
import com.healthai.platform.client.dto.AiIngestResponse;
import com.healthai.platform.exception.AiServiceUnavailableException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * HTTP client for the Python AI service ({@code AI_SERVICE_URL}, base path {@code /ai/v1}).
 * Sends {@code X-Internal-Api-Key} (configured on the RestClient) and {@code X-User-Id} on every call;
 * request/response records are snake_case on the wire. When the service is unavailable chat degrades to a
 * friendly fallback reply, ingestion returns empty (caller marks the report FAILED) and analysis raises 503.
 */
@Slf4j
@Component
public class AiServiceClient {

    static final String USER_HEADER = "X-User-Id";
    public static final String FALLBACK_AGENT = "fallback";
    static final String FALLBACK_REPLY = "I'm sorry, the AI assistant is temporarily unavailable. "
            + "Please try again in a few minutes. If you are experiencing a medical emergency, call your local emergency number immediately.";
    static final String DISCLAIMER = "This information is for educational purposes only and is not a substitute for professional medical advice.";

    private final RestClient restClient;

    public AiServiceClient(@Qualifier("aiRestClient") RestClient restClient) {
        this.restClient = restClient;
    }

    /** Sends a chat turn; never throws — returns a fallback reply when the AI service fails. */
    public AiChatResponse chat(UUID userId, UUID sessionId, String message, List<AiHistoryMessage> history) {
        try {
            AiChatResponse response = restClient.post()
                    .uri("/ai/v1/chat")
                    .header(USER_HEADER, userId.toString())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new AiChatRequest(userId.toString(), sessionId.toString(), message, history))
                    .retrieve()
                    .body(AiChatResponse.class);
            if (response == null || response.reply() == null) {
                throw new RestClientException("Empty response from AI service");
            }
            return response;
        } catch (RestClientException ex) {
            log.warn("AI chat call failed, using fallback reply: {}", ex.getMessage());
            return new AiChatResponse(FALLBACK_REPLY, FALLBACK_AGENT, "unknown", List.of(), DISCLAIMER);
        }
    }

    /** Uploads a document for chunking/embedding. Returns empty when the AI service fails. */
    public Optional<AiIngestResponse> ingestDocument(UUID userId, UUID documentId, String title,
                                                     String fileName, String contentType, byte[] content) {
        MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        HttpHeaders fileHeaders = new HttpHeaders();
        fileHeaders.setContentType(MediaType.parseMediaType(contentType));
        parts.add("file", new HttpEntity<>(new NamedByteArrayResource(content, fileName), fileHeaders));
        parts.add("user_id", userId.toString());
        parts.add("document_id", documentId.toString());
        parts.add("title", title);
        try {
            return Optional.ofNullable(restClient.post()
                    .uri("/ai/v1/documents/ingest")
                    .header(USER_HEADER, userId.toString())
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(parts)
                    .retrieve()
                    .body(AiIngestResponse.class));
        } catch (RestClientException ex) {
            log.warn("AI ingest failed for document {}: {}", documentId, ex.getMessage());
            return Optional.empty();
        }
    }

    /** Removes a document's vectors. Failures are logged only (best effort). */
    public void deleteDocument(UUID userId, UUID documentId) {
        try {
            restClient.delete()
                    .uri(uri -> uri.path("/ai/v1/documents/{id}").queryParam("user_id", userId).build(documentId))
                    .header(USER_HEADER, userId.toString())
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException ex) {
            log.warn("AI document delete failed for {}: {}", documentId, ex.getMessage());
        }
    }

    /** Requests a structured analysis of an indexed document; throws 503 when unavailable. */
    public AiAnalyzeResponse analyzeDocument(UUID userId, UUID documentId) {
        try {
            AiAnalyzeResponse response = restClient.post()
                    .uri("/ai/v1/documents/{id}/analyze", documentId)
                    .header(USER_HEADER, userId.toString())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new AiAnalyzeRequest(userId.toString()))
                    .retrieve()
                    .body(AiAnalyzeResponse.class);
            if (response == null) {
                throw new AiServiceUnavailableException("AI service returned an empty analysis");
            }
            return response;
        } catch (RestClientException ex) {
            log.warn("AI analyze failed for document {}: {}", documentId, ex.getMessage());
            throw new AiServiceUnavailableException("Report analysis is temporarily unavailable. Please try again later.", ex);
        }
    }

    /** Byte array resource that exposes a filename so it is sent as a file part. */
    private static final class NamedByteArrayResource extends ByteArrayResource {
        private final String fileName;

        NamedByteArrayResource(byte[] content, String fileName) {
            super(content);
            this.fileName = fileName;
        }

        @Override
        public String getFilename() {
            return fileName;
        }
    }
}
