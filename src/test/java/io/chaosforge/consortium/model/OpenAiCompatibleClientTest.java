package io.chaosforge.consortium.model;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import io.chaosforge.consortium.common.Dtos.ModelRequest;
import io.chaosforge.consortium.common.Dtos.ModelSuggestion;
import io.chaosforge.consortium.config.EnvSettings;
import io.chaosforge.consortium.util.Json;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OpenAI-compatible 客户端单测：用 JDK 内置 HttpServer 起 stub 端点，覆盖
 * 正常响应 / Bearer 头 / 请求体脱敏 / 400 / 500 / 超时 / 非法 JSON / 结构错误 / 重试计数 / 源码检索。
 */
class OpenAiCompatibleClientTest {

    private static final String API_KEY = "sk-test-key-12345";

    private HttpServer server;
    private int port;
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final List<Headers> headers = new CopyOnWriteArrayList<>();
    private final AtomicInteger hits = new AtomicInteger();
    private final AtomicReference<Resp> next = new AtomicReference<>(new Resp(200, validBody(), 0));

    /** stub 的一次响应配置：状态码、响应体、响应前延迟毫秒。 */
    private record Resp(int status, String body, long delayMs) { }

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        port = server.getAddress().getPort();
        server.createContext("/chat/completions", this::handle);
        server.start();
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.stop(0);
    }

    private void handle(com.sun.net.httpserver.HttpExchange ex) throws IOException {
        hits.incrementAndGet();
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        bodies.add(body);
        headers.add(ex.getRequestHeaders());
        Resp r = next.get();
        try {
            if (r.delayMs() > 0) {
                try { Thread.sleep(r.delayMs()); }
                catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            }
            byte[] bytes = r.body().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(r.status(), bytes.length);
            ex.getResponseBody().write(bytes);
        } catch (IOException ignored) {
            // 客户端超时断开时写响应会失败：忽略，避免污染 stub 线程与断言
        } finally {
            ex.close();
        }
    }

    /** 构造一个合法 OpenAI-compatible 响应（content 为 JSON 字符串）。 */
    private static String validBody() {
        Map<String, Object> content = Json.obj();
        content.put("fieldCodes", List.of("F01"));
        content.put("conversions", List.of("trim"));
        Map<String, Object> message = Json.obj();
        message.put("role", "assistant");
        message.put("content", Json.stringify(content));
        Map<String, Object> choice = Json.obj();
        choice.put("message", message);
        Map<String, Object> root = Json.obj();
        root.put("choices", List.of(choice));
        return Json.stringify(root);
    }

    private OpenAiCompatibleClient client(int timeoutMs, int maxRetries) {
        return new OpenAiCompatibleClient("http://127.0.0.1:" + port, API_KEY, "test-model",
                timeoutMs, maxRetries, 0.0);
    }

    private static ModelRequest request(String prompt) {
        return new ModelRequest("mapping", prompt, null, Map.of());
    }

    @Test
    void normalResponseParsed() {
        ModelSuggestion s = client(5000, 0).suggest(request("列名=诊断码 样本=ABC123"));
        assertTrue(s.ok(), s.rejectReason());
        assertNotNull(s.data());
        assertEquals(List.of("F01"), s.data().get("fieldCodes"));
        assertEquals(List.of("trim"), s.data().get("conversions"));
        assertEquals(1, hits.get());
        assertTrue(s.rawJson().contains("choices"));
    }

    @Test
    void bearerHeaderAndJsonShape() {
        client(5000, 0).suggest(request("p"));
        assertFalse(headers.isEmpty());
        Headers h = headers.get(0);
        assertEquals("Bearer " + API_KEY, h.getFirst("authorization"));
        assertEquals("application/json", h.getFirst("Content-Type"));
        String body = bodies.get(0);
        assertTrue(body.contains("\"messages\""));
        assertTrue(body.contains("\"response_format\""));
        assertTrue(body.contains("\"type\":\"json_object\""));
        assertTrue(body.contains("\"role\":\"system\""));
        assertTrue(body.contains("\"role\":\"user\""));
    }

    @Test
    void redactRemovesSecretsAndRequestBodyExcludesCredentials() {
        String prompt = "列名=诊断码 误拼凭据=" + API_KEY + " 样本=ABC123";
        String redacted = OpenAiCompatibleClient.redact(prompt, List.of(API_KEY));
        assertFalse(redacted.contains(API_KEY), "redact 须移除全部凭据字样");
        assertTrue(redacted.contains("[已脱敏]"));

        client(5000, 0).suggest(request(prompt));
        String sent = bodies.get(0);
        assertFalse(sent.contains(API_KEY), "请求体不得出现 apiKey/口令字样");
        assertTrue(sent.contains("列名=诊断码"), "请求体保留受限句柄");
    }

    @Test
    void clientError400DoesNotRetry() {
        next.set(new Resp(400, "{\"error\":\"bad request\"}", 0));
        ModelSuggestion s = client(5000, 3).suggest(request("p"));
        assertFalse(s.ok());
        assertEquals("MD-003", s.errorCode());
        assertTrue(s.rejectReason().contains("400"));
        assertEquals(1, hits.get(), "4xx 不重试");
    }

    @Test
    void serverError500Retries() {
        next.set(new Resp(500, "boom", 0));
        ModelSuggestion s = client(5000, 2).suggest(request("p"));
        assertFalse(s.ok());
        assertEquals("MD-003", s.errorCode());
        assertEquals(3, hits.get(), "首次 + maxRetries(2) 次重试 = 3 次请求");
    }

    @Test
    void timeoutErrorCode() {
        next.set(new Resp(200, validBody(), 300));
        ModelSuggestion s = client(60, 0).suggest(request("p"));
        assertFalse(s.ok());
        assertEquals("MD-002", s.errorCode(), "超时对应 MD-002 且不重试");
    }

    @Test
    void invalidJsonErrorCode() {
        next.set(new Resp(200, "this-is-not-json", 0));
        ModelSuggestion s = client(5000, 0).suggest(request("p"));
        assertFalse(s.ok());
        assertEquals("MD-004", s.errorCode());
    }

    @Test
    void malformedContentStructureErrorCode() {
        next.set(new Resp(200, "{\"choices\":[{\"message\":{\"content\":\"[]\"}}]}", 0));
        ModelSuggestion s = client(5000, 0).suggest(request("p"));
        assertFalse(s.ok());
        assertEquals("MD-005", s.errorCode(), "content 非对象结构对应 MD-005");
    }

    @Test
    void connectionFailureErrorCode() throws IOException {
        HttpServer tmp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        tmp.start();
        int closedPort = tmp.getAddress().getPort();
        tmp.stop(0);
        OpenAiCompatibleClient c = new OpenAiCompatibleClient(
                "http://127.0.0.1:" + closedPort, API_KEY, "m", 500, 0, 0.0);
        ModelSuggestion s = c.suggest(request("p"));
        assertFalse(s.ok());
        assertEquals("MD-001", s.errorCode(), "连接失败对应 MD-001");
    }

    @Test
    void fromEnvReadsModelConfig() {
        EnvSettings env = new EnvSettings(Map.of(
                "MBH_MODEL_BASE_URL", "http://127.0.0.1:" + port,
                "MBH_MODEL_API_KEY", API_KEY,
                "MBH_MODEL_NAME", "model-from-env",
                "MBH_MODEL_TEMPERATURE", "0.3"));
        assertDoesNotThrow(() -> OpenAiCompatibleClient.from(env).suggest(request("p")));
        String body = bodies.get(0);
        assertTrue(body.contains("\"model\":\"model-from-env\""));
        assertTrue(body.contains("\"temperature\":0.3"));
    }

    @Test
    void noVendorSdkImportsInBusinessSources() throws IOException {
        Path src = Path.of("src/main/java");
        assertTrue(Files.exists(src), "源码目录应存在");
        List<String> banned = List.of(
                "com.openai", "com.anthropic", "dev.langchain4j",
                "org.springframework.ai", "com.google.generativeai");
        List<Path> javaFiles;
        try (var stream = Files.walk(src)) {
            javaFiles = stream.filter(p -> p.toString().endsWith(".java")).toList();
        }
        assertFalse(javaFiles.isEmpty());
        for (Path p : javaFiles) {
            String text = Files.readString(p);
            for (String b : banned) {
                assertFalse(text.contains("import " + b),
                        p + " 不得直接依赖厂商 SDK：" + b);
            }
        }
    }
}
