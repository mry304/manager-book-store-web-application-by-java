package com.bittercode.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.bittercode.model.AiChatResult;
import com.bittercode.model.AiConfigException;
import com.bittercode.model.AiException;
import com.bittercode.model.AiMessage;
import com.bittercode.model.AiRateLimitException;
import com.bittercode.model.AiUnavailableException;
import com.bittercode.service.impl.OpenAiCompatibleChatClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

/**
 * Kiểm thử OpenAiCompatibleChatClient bằng com.sun.net.httpserver.HttpServer cục bộ (loopback, không gọi API thật).
 */
class OpenAiCompatibleChatClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final List<AiMessage> SAMPLE_MESSAGES = Collections.singletonList(
            new AiMessage(AiMessage.ROLE_USER, "Gợi ý giúp tôi sách lập trình Java"));

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    private String startServer(HttpHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", handler);
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    @Test
    @DisplayName("200 OK: gửi đúng header/body (max_completion_tokens, ẩn reasoning_effort khi rỗng) và bỏ qua reasoning")
    void testSuccess200WithoutReasoningEffort() throws Exception {
        AtomicReference<String> authHeader = new AtomicReference<>();
        AtomicReference<String> contentTypeHeader = new AtomicReference<>();
        AtomicReference<String> requestBody = new AtomicReference<>();

        String responseJson = "{\"id\":\"chatcmpl-x\",\"object\":\"chat.completion\",\"model\":\"openai/gpt-oss-120b\","
                + "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"Nội dung trả lời\","
                + "\"reasoning\":\"suy luận nội bộ\"},\"finish_reason\":\"stop\"}],"
                + "\"usage\":{\"prompt_tokens\":87,\"completion_tokens\":600,\"total_tokens\":687}}";

        String baseUrl = startServer(exchange -> {
            authHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            contentTypeHeader.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = responseJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        OpenAiCompatibleChatClient client = new OpenAiCompatibleChatClient(
                baseUrl, "test-dummy-key", "openai/gpt-oss-120b", 600, Duration.ofSeconds(5), "");

        AiChatResult result = client.chat(SAMPLE_MESSAGES);

        assertEquals("Bearer test-dummy-key", authHeader.get());
        assertEquals("application/json; charset=utf-8", contentTypeHeader.get());
        JsonNode reqJson = MAPPER.readTree(requestBody.get());
        assertEquals("openai/gpt-oss-120b", reqJson.get("model").asText());
        assertEquals(600, reqJson.get("max_completion_tokens").asInt());
        assertNull(reqJson.get("max_tokens"));
        assertNull(reqJson.get("reasoning_effort"));

        assertEquals("Nội dung trả lời", result.getContent());
        assertEquals(Integer.valueOf(687), result.getTotalTokens());
        assertEquals("chatcmpl-x", result.getRequestId());
    }

    @Test
    @DisplayName("200 OK: gửi trường reasoning_effort khi được cấu hình")
    void testSuccess200WithReasoningEffort() throws Exception {
        AtomicReference<String> requestBody = new AtomicReference<>();
        String responseJson = "{\"id\":\"chatcmpl-2\",\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"OK\"}}]}";

        String baseUrl = startServer(exchange -> {
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = responseJson.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        OpenAiCompatibleChatClient client = new OpenAiCompatibleChatClient(
                baseUrl, "test-dummy-key", "openai/gpt-oss-120b", 600, Duration.ofSeconds(5), "low");

        AiChatResult result = client.chat(SAMPLE_MESSAGES);
        JsonNode reqJson = MAPPER.readTree(requestBody.get());
        assertEquals("low", reqJson.get("reasoning_effort").asText());
        assertEquals("OK", result.getContent());
    }

    @Test
    @DisplayName("429 Too Many Requests: đọc Retry-After, ném AiRateLimitException và KHÔNG tự động thử lại")
    void testRateLimit429WithRetryAfterNoRetry() throws Exception {
        AtomicInteger callCount = new AtomicInteger(0);
        String baseUrl = startServer(exchange -> {
            callCount.incrementAndGet();
            byte[] bytes = "{\"error\":{\"message\":\"rate limit exceeded\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Retry-After", "42");
            exchange.sendResponseHeaders(429, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        OpenAiCompatibleChatClient client = new OpenAiCompatibleChatClient(
                baseUrl, "test-dummy-key", "openai/gpt-oss-120b", 600, Duration.ofSeconds(5), "");

        AiRateLimitException ex = assertThrows(AiRateLimitException.class, () -> client.chat(SAMPLE_MESSAGES));
        assertEquals(429, ex.getHttpStatus());
        assertEquals(Long.valueOf(42L), ex.getRetryAfterSeconds());
        assertEquals(1, callCount.get(), "Tuyệt đối không được tự động retry khi gặp 429");
    }

    @Test
    @DisplayName("401 Unauthorized -> AiConfigException")
    void testUnauthorized401() throws Exception {
        String baseUrl = startServer(exchange -> {
            byte[] bytes = "{\"error\":\"invalid_api_key\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(401, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        OpenAiCompatibleChatClient client = new OpenAiCompatibleChatClient(
                baseUrl, "bad-key", "openai/gpt-oss-120b", 600, Duration.ofSeconds(5), "");

        AiConfigException ex = assertThrows(AiConfigException.class, () -> client.chat(SAMPLE_MESSAGES));
        assertEquals(401, ex.getHttpStatus());
        assertFalse(ex.getUserMessage().isEmpty());
    }

    @Test
    @DisplayName("500 Internal Server Error -> AiUnavailableException")
    void testServerError500() throws Exception {
        String baseUrl = startServer(exchange -> {
            byte[] bytes = "Internal Server Error".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        OpenAiCompatibleChatClient client = new OpenAiCompatibleChatClient(
                baseUrl, "test-dummy-key", "openai/gpt-oss-120b", 600, Duration.ofSeconds(5), "");

        AiUnavailableException ex = assertThrows(AiUnavailableException.class, () -> client.chat(SAMPLE_MESSAGES));
        assertEquals(500, ex.getHttpStatus());
    }

    @Test
    @DisplayName("Timeout khi máy chủ phản hồi chậm -> AiUnavailableException")
    void testTimeoutThrowsUnavailable() throws Exception {
        String baseUrl = startServer(exchange -> {
            try {
                Thread.sleep(1500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = "{}".getBytes(StandardCharsets.UTF_8);
            try {
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(bytes);
                }
            } catch (IOException ignored) {
                // Client đã đóng kết nối do timeout
            }
        });

        OpenAiCompatibleChatClient client = new OpenAiCompatibleChatClient(
                baseUrl, "test-dummy-key", "openai/gpt-oss-120b", 600, Duration.ofMillis(300), "");

        AiUnavailableException ex = assertThrows(AiUnavailableException.class, () -> client.chat(SAMPLE_MESSAGES));
        assertTrue(ex.getTechnicalDetail().toLowerCase().contains("timeout"));
    }

    @Test
    @DisplayName("Thiếu API key -> ném AiConfigException thân thiện mà không gọi mạng")
    void testMissingApiKeyThrowsConfigException() {
        OpenAiCompatibleChatClient client = new OpenAiCompatibleChatClient(
                "http://127.0.0.1:1/v1", "", "openai/gpt-oss-120b", 600, Duration.ofSeconds(2), "");

        AiConfigException ex = assertThrows(AiConfigException.class, () -> client.chat(SAMPLE_MESSAGES));
        assertTrue(ex.getUserMessage().contains("chưa được cấu hình"));
    }

    @Test
    @DisplayName("400 Bad Request -> AiException chung")
    void testBadRequest400ThrowsGenericAiException() throws Exception {
        String baseUrl = startServer(exchange -> {
            byte[] bytes = "{\"error\":\"bad request\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(400, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        OpenAiCompatibleChatClient client = new OpenAiCompatibleChatClient(
                baseUrl, "test-dummy-key", "openai/gpt-oss-120b", 600, Duration.ofSeconds(5), "");

        AiException ex = assertThrows(AiException.class, () -> client.chat(SAMPLE_MESSAGES));
        assertEquals(AiException.class, ex.getClass());
        assertEquals(400, ex.getHttpStatus());
    }

    @Test
    @DisplayName("JSON phản hồi có choices rỗng -> ném AiUnavailableException tiếng Việt")
    void testParseEmptyChoicesThrowsUnavailable() {
        String json = "{\"id\":\"chatcmpl-empty\",\"object\":\"chat.completion\",\"model\":\"openai/gpt-oss-120b\","
                + "\"choices\":[],\"usage\":{\"prompt_tokens\":50,\"completion_tokens\":0,\"total_tokens\":50}}";

        AiUnavailableException ex = assertThrows(AiUnavailableException.class,
                () -> OpenAiCompatibleChatClient.parseResponseBody(json));
        assertFalse(ex.getUserMessage().isEmpty());
        assertTrue(ex.getTechnicalDetail().contains("chatcmpl-empty"));
    }

    @Test
    @DisplayName("JSON phản hồi có content chỉ khoảng trắng -> ném AiUnavailableException tiếng Việt")
    void testParseBlankContentThrowsUnavailable() {
        String json = "{\"id\":\"chatcmpl-blank\",\"object\":\"chat.completion\",\"model\":\"openai/gpt-oss-120b\","
                + "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"   \\n\\t  \"},"
                + "\"finish_reason\":\"stop\"}],"
                + "\"usage\":{\"prompt_tokens\":50,\"completion_tokens\":5,\"total_tokens\":55}}";

        AiUnavailableException ex = assertThrows(AiUnavailableException.class,
                () -> OpenAiCompatibleChatClient.parseResponseBody(json));
        assertFalse(ex.getUserMessage().isEmpty());
        assertTrue(ex.getTechnicalDetail().contains("finish_reason=stop"));
        assertTrue(ex.getTechnicalDetail().contains("completion_tokens=5"));
        assertTrue(ex.getTechnicalDetail().contains("chatcmpl-blank"));
    }

    @Test
    @DisplayName("JSON phản hồi finish_reason=length mà không có content (hết token cho reasoning) -> ném AiUnavailableException")
    void testParseFinishReasonLengthWithoutContentThrowsUnavailable() {
        String json = "{\"id\":\"chatcmpl-len-empty\",\"object\":\"chat.completion\",\"model\":\"openai/gpt-oss-120b\","
                + "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":null,"
                + "\"reasoning\":\"suy luận nội bộ bị cắt ngang\"},\"finish_reason\":\"length\"}],"
                + "\"usage\":{\"prompt_tokens\":80,\"completion_tokens\":900,\"total_tokens\":980}}";

        AiUnavailableException ex = assertThrows(AiUnavailableException.class,
                () -> OpenAiCompatibleChatClient.parseResponseBody(json));
        assertFalse(ex.getUserMessage().isEmpty());
        assertTrue(ex.getTechnicalDetail().contains("finish_reason=length"));
        assertTrue(ex.getTechnicalDetail().contains("completion_tokens=900"));
        assertTrue(ex.getTechnicalDetail().contains("chatcmpl-len-empty"));
        assertFalse(ex.getUserMessage().contains("suy luận nội bộ"));
    }

    @Test
    @DisplayName("JSON phản hồi finish_reason=length nhưng vẫn có content -> vẫn trả về content (bỏ qua reasoning)")
    void testParseFinishReasonLengthWithContentReturnsResult() throws Exception {
        String json = "{\"id\":\"chatcmpl-len-ok\",\"object\":\"chat.completion\",\"model\":\"openai/gpt-oss-120b\","
                + "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\","
                + "\"content\":\"Bạn có thể tham khảo Clean Code.\",\"reasoning\":\"suy luận nội bộ\"},"
                + "\"finish_reason\":\"length\"}],"
                + "\"usage\":{\"prompt_tokens\":87,\"completion_tokens\":900,\"total_tokens\":987}}";

        AiChatResult result = OpenAiCompatibleChatClient.parseResponseBody(json);
        assertEquals("Bạn có thể tham khảo Clean Code.", result.getContent());
        assertEquals(Integer.valueOf(987), result.getTotalTokens());
        assertEquals("chatcmpl-len-ok", result.getRequestId());
        assertTrue(result.isTruncated());
        assertFalse(result.getContent().contains("suy luận nội bộ"));
    }
}
