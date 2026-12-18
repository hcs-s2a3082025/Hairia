package jp.hairia.counseling.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import jp.hairia.common.exception.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class AiClientTest {

    private final ObjectMapper om = new ObjectMapper();
    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private String startServer(int statusCode, String responseBody) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", exchange -> {
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
            exchange.sendResponseHeaders(statusCode, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    @Test
    void enabledAndModelAndDisabledCall() {
        AiClient disabled = new AiClient(om, "   ", "claude-test", "https://api.anthropic.com/");
        assertFalse(disabled.enabled());
        assertEquals("claude-test", disabled.model());

        ApiException ex = assertThrows(ApiException.class, () -> disabled.analyze("テスト"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());

        AiClient nullKeyClient = new AiClient(om, null, "claude-test", "https://api.anthropic.com");
        assertFalse(nullKeyClient.enabled());
    }

    @Test
    void describePhoto_invalidFormat_throwsBadRequest() {
        AiClient client = new AiClient(om, "test-key", "claude-test", "http://127.0.0.1:1");

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () ->
                client.describePhoto(null)).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () ->
                client.describePhoto("https://example.com/a.png")).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () ->
                client.describePhoto("data:image/svg+xml;base64,PHN2Zz4=")).getStatus());
    }

    @Test
    void describePhoto_successAndEmptyText() throws IOException {
        String baseUrl = startServer(200, """
                {
                  "content": [
                    {"type": "tool_use", "name": "ignored"},
                    {"type": "text", "text": "髪にツヤがあり、"},
                    {"type": "text", "text": "毛先は落ち着いています。"}
                  ]
                }
                """);
        AiClient client = new AiClient(om, "test-key", "claude-test", baseUrl);
        assertTrue(client.enabled());

        String out = client.describePhoto("data:image/png;base64,iVBORw0KGgo=");
        assertEquals("髪にツヤがあり、毛先は落ち着いています。", out);

        server.stop(0);
        baseUrl = startServer(200, """
                {
                  "content": [
                    {"type": "text", "text": "   "}
                  ]
                }
                """);
        AiClient emptyClient = new AiClient(om, "test-key", "claude-test", baseUrl);
        ApiException ex = assertThrows(ApiException.class, () ->
                emptyClient.describePhoto("data:image/jpeg;base64,/9j/4AAQ"));
        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatus());
    }

    @Test
    void analyze_successAndMissingToolUse() throws IOException {
        String baseUrl = startServer(200, """
                {
                  "content": [
                    {"type": "text", "text": "補足"},
                    {
                      "type": "tool_use",
                      "name": "report_hair_analysis",
                      "input": {"rank": "A", "score": 90}
                    }
                  ]
                }
                """);
        AiClient client = new AiClient(om, "test-key", "claude-test", baseUrl);
        Map<String, Object> result = client.analyze("髪の状態");
        assertEquals("A", result.get("rank"));
        assertEquals(90, result.get("score"));

        server.stop(0);
        baseUrl = startServer(200, """
                {"content": [{"type": "text", "text": "ツール呼び出しなし"}]}
                """);
        AiClient noToolClient = new AiClient(om, "test-key", "claude-test", baseUrl);
        ApiException ex = assertThrows(ApiException.class, () -> noToolClient.analyze("髪の状態"));
        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatus());
    }

    @Test
    void analyzeColor_successAndMissingToolUse() throws IOException {
        String baseUrl = startServer(200, """
                {
                  "content": [
                    {
                      "type": "tool_use",
                      "name": "report_color_analysis",
                      "input": {"feasibility": "B", "sessions": 2}
                    }
                  ]
                }
                """);
        AiClient client = new AiClient(om, "test-key", "claude-test", baseUrl);
        Map<String, Object> result = client.analyzeColor("アッシュにしたい");
        assertEquals("B", result.get("feasibility"));
        assertEquals(2, result.get("sessions"));

        server.stop(0);
        baseUrl = startServer(200, """
                {"content": [{"type": "text", "text": "No structured result"}]}
                """);
        AiClient noToolClient = new AiClient(om, "test-key", "claude-test", baseUrl);
        ApiException ex = assertThrows(ApiException.class, () -> noToolClient.analyzeColor("アッシュにしたい"));
        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatus());
    }

    @Test
    void call_non2xxStatusAndNetworkError_throwBadGateway() throws IOException {
        String baseUrl = startServer(500, """
                {"error": {"message": "internal error"}}
                """);
        AiClient errClient = new AiClient(om, "test-key", "claude-test", baseUrl);
        ApiException httpEx = assertThrows(ApiException.class, () -> errClient.analyze("テスト"));
        assertEquals(HttpStatus.BAD_GATEWAY, httpEx.getStatus());
        assertTrue(httpEx.getMessage().contains("500"));

        // 接続拒否（未開放ポート）で IOException 分岐を確認
        AiClient connRefusedClient = new AiClient(om, "test-key", "claude-test", "http://127.0.0.1:59999");
        ApiException netEx = assertThrows(ApiException.class, () -> connRefusedClient.analyzeColor("テスト"));
        assertEquals(HttpStatus.BAD_GATEWAY, netEx.getStatus());
    }

    @Test
    void analyze_whenObjectMapperReadTreeThrowsIOException_throwsBadGateway() throws IOException {
        ObjectMapper throwingMapper = new ObjectMapper() {
            @Override
            public com.fasterxml.jackson.databind.JsonNode readTree(String content) throws JsonProcessingException {
                if (content != null && content.contains("\"maxTimes\"")) {
                    throw new JsonProcessingException("schema parse error") {};
                }
                return super.readTree(content);
            }
        };
        AiClient client = new AiClient(throwingMapper, "test-key", "claude-test", "http://127.0.0.1:59999");
        ApiException ex = assertThrows(ApiException.class, () -> client.analyze("テスト"));
        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatus());

        ObjectMapper throwingColorMapper = new ObjectMapper() {
            @Override
            public com.fasterxml.jackson.databind.JsonNode readTree(String content) throws JsonProcessingException {
                if (content != null && content.contains("\"feasibility\"")) {
                    throw new JsonProcessingException("color schema parse error") {};
                }
                return super.readTree(content);
            }
        };
        AiClient colorClient = new AiClient(throwingColorMapper, "test-key", "claude-test", "http://127.0.0.1:59999");
        ApiException colorEx = assertThrows(ApiException.class, () -> colorClient.analyzeColor("テスト"));
        assertEquals(HttpStatus.BAD_GATEWAY, colorEx.getStatus());
    }

    @Test
    void call_whenInterrupted_restoresInterruptFlagAndThrowsBadGateway() throws Exception {
        AtomicReference<Thread> workerRef = new AtomicReference<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", exchange -> {
            try {
                Thread.sleep(5000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().close();
        });
        server.start();

        // 短いタイムアウト相当の待機中に別スレッドから割り込みをかける
        AiClient client = new AiClient(om, "test-key", "claude-test", "http://127.0.0.1:" + server.getAddress().getPort());
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread runner = new Thread(() -> {
            workerRef.set(Thread.currentThread());
            try {
                client.analyze("割り込みテスト");
            } catch (Throwable t) {
                thrown.set(t);
            }
        });
        runner.start();
        Thread.sleep(150);
        runner.interrupt();
        runner.join(3000);

        assertInstanceOf(ApiException.class, thrown.get());
        assertEquals(HttpStatus.BAD_GATEWAY, ((ApiException) thrown.get()).getStatus());
    }
}