package com.healthai.platform.client;

import com.healthai.platform.client.dto.AiAnalyzeResponse;
import com.healthai.platform.client.dto.AiChatResponse;
import com.healthai.platform.client.dto.AiHistoryMessage;
import com.healthai.platform.client.dto.AiIngestResponse;
import com.healthai.platform.exception.AiServiceUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Verifies the AI client's wire contract (snake_case, auth headers) and its graceful-degradation behaviour using MockRestServiceServer.
 */
class AiServiceClientTest {

    private MockRestServiceServer server;
    private AiServiceClient client;
    private final UUID userId = UUID.randomUUID();
    private final UUID sessionId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("http://ai.test")
                .defaultHeader("X-Internal-Api-Key", "dev-internal-key");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new AiServiceClient(builder.build());
    }

    @Test
    void chatSendsSnakeCaseBodyAndAuthHeadersAndMapsResponse() {
        server.expect(requestTo("http://ai.test/ai/v1/chat"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Internal-Api-Key", "dev-internal-key"))
                .andExpect(header("X-User-Id", userId.toString()))
                .andExpect(jsonPath("$.user_id").value(userId.toString()))
                .andExpect(jsonPath("$.session_id").value(sessionId.toString()))
                .andExpect(jsonPath("$.history[0].role").value("user"))
                .andRespond(withSuccess("""
                        {"reply":"Drink water","agent":"health_coach_agent","intent":"wellness",
                         "sources":[{"document_id":"doc-1","title":"Lab","page":2,"snippet":"...","score":0.8}],
                         "disclaimer":"Not medical advice"}
                        """, MediaType.APPLICATION_JSON));

        AiChatResponse response = client.chat(userId, sessionId, "How to stay healthy?",
                List.of(new AiHistoryMessage("user", "hi")));

        assertThat(response.reply()).isEqualTo("Drink water");
        assertThat(response.agent()).isEqualTo("health_coach_agent");
        assertThat(response.sources()).singleElement().satisfies(s -> {
            assertThat(s.documentId()).isEqualTo("doc-1");
            assertThat(s.page()).isEqualTo(2);
        });
        server.verify();
    }

    @Test
    void chatFallsBackGracefullyWhenServiceFails() {
        server.expect(requestTo("http://ai.test/ai/v1/chat")).andRespond(withServerError());

        AiChatResponse response = client.chat(userId, sessionId, "hello", List.of());

        assertThat(response.agent()).isEqualTo(AiServiceClient.FALLBACK_AGENT);
        assertThat(response.reply()).contains("temporarily unavailable");
    }

    @Test
    void analyzeMapsSnakeCaseFieldsAndThrows503OnFailure() {
        UUID docId = UUID.randomUUID();
        server.expect(requestTo("http://ai.test/ai/v1/documents/" + docId + "/analyze"))
                .andExpect(content().json("{\"user_id\":\"" + userId + "\"}"))
                .andRespond(withSuccess("""
                        {"summary":"ok","findings":["a"],"abnormal_values":[{"name":"LDL","value":"142",
                         "reference_range":"<100","severity":"MEDIUM"}],"recommendations":["b"],"risk_level":"MEDIUM"}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://ai.test/ai/v1/documents/" + docId + "/analyze")).andRespond(withServerError());

        AiAnalyzeResponse response = client.analyzeDocument(userId, docId);

        assertThat(response.riskLevel()).isEqualTo("MEDIUM");
        assertThat(response.abnormalValues()).singleElement()
                .satisfies(v -> assertThat(v.referenceRange()).isEqualTo("<100"));
        assertThatThrownBy(() -> client.analyzeDocument(userId, docId)).isInstanceOf(AiServiceUnavailableException.class);
    }

    @Test
    void ingestReturnsEmptyWhenServiceFails() {
        UUID docId = UUID.randomUUID();
        server.expect(requestTo("http://ai.test/ai/v1/documents/ingest")).andRespond(withSuccess(
                "{\"document_id\":\"" + docId + "\",\"chunks\":3,\"pages\":1,\"status\":\"INDEXED\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://ai.test/ai/v1/documents/ingest")).andRespond(withServerError());

        Optional<AiIngestResponse> ok = client.ingestDocument(userId, docId, "Lab", "lab.pdf", "application/pdf", "%PDF-1.4".getBytes());
        Optional<AiIngestResponse> failed = client.ingestDocument(userId, docId, "Lab", "lab.pdf", "application/pdf", "%PDF-1.4".getBytes());

        assertThat(ok).hasValueSatisfying(r -> assertThat(r.chunks()).isEqualTo(3));
        assertThat(failed).isEmpty();
    }
}
