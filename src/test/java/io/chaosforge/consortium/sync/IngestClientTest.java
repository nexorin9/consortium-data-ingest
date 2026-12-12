package io.chaosforge.consortium.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.chaosforge.consortium.common.Dtos.IngestReceipt;
import io.chaosforge.consortium.common.Dtos.IngestRequest;
import io.chaosforge.consortium.config.EnvSettings;
import io.chaosforge.consortium.util.Json;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 真实出站形状、回执四类、错误语义与写入计数。 */
class IngestClientTest {

    private HttpServer server;
    private final AtomicReference<String> capturedBody = new AtomicReference<>();
    private final AtomicReference<String> capturedAuth = new AtomicReference<>();
    private final AtomicReference<String> capturedKey = new AtomicReference<>();
    private final AtomicReference<String> capturedMethod = new AtomicReference<>();
    private final AtomicReference<String> capturedPath = new AtomicReference<>();
    private final AtomicInteger calls = new AtomicInteger();

    private IngestClient client() { return new IngestClient(base(), "tok-123", 3000); }

    private String base() { return "http://127.0.0.1:" + server.getAddress().getPort(); }

    /** 一次调用返回：状态码、响应体（为空表示无体）。 */
    private record Reply(int status, String body) {}

    private void start(IntFunction<Reply> responder) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(IngestClient.ENDPOINT, exchange -> {
            int n = calls.incrementAndGet();
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            capturedAuth.set(exchange.getRequestHeaders().getFirst("authorization"));
            capturedKey.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            capturedMethod.set(exchange.getRequestMethod());
            capturedPath.set(exchange.getRequestURI().getPath());
            Reply reply = responder.apply(n);
            byte[] bytes = reply.body() == null ? new byte[0]
                    : reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("content-type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(reply.status(), reply.body() == null ? -1 : bytes.length);
            if (reply.body() != null) exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private static IngestRequest req() {
        return new IngestRequest("INST-A", "BATCH-1", "v1",
                List.of(Map.of("dept_code", "00123456")),
                IdempotencyKey.key("INST-A", "BATCH-1"));
    }

    private static String receipt(int accepted, String rejected) {
        return "{\"records_accepted\":" + accepted + ",\"records_rejected\":" + rejected
                + ",\"next_cursor\":\"c1\"}";
    }

    @Test
    void 出站请求头与body字段逐项断言() throws IOException {
        start(n -> new Reply(200, receipt(1, "[]")));
        IngestReceipt r = client().send(req());
        assertEquals("POST", capturedMethod.get());
        assertEquals(IngestClient.ENDPOINT, capturedPath.get());
        assertEquals("bearer tok-123", capturedAuth.get());
        assertEquals(IdempotencyKey.key("INST-A", "BATCH-1"), capturedKey.get());
        Map<String, Object> body = Json.parseObject(capturedBody.get());
        assertEquals("INST-A", Json.str(body, "institution_id"));
        assertEquals("BATCH-1", Json.str(body, "batch_ref"));
        assertEquals("v1", Json.str(body, "catalog_version"));
        assertEquals(1, Json.objects(body, "records").size());
        assertEquals("00123456", Json.str(Json.objects(body, "records").get(0), "dept_code"));
        assertEquals(1, r.recordsAccepted());
        assertEquals(1, calls.get());
    }

    @Test
    void 回执四类解析() throws IOException {
        start(n -> new Reply(200, receipt(2, "[]")));
        assertEquals(2, client().send(req()).recordsAccepted());

        server.stop(0);
        calls.set(0);
        start(n -> new Reply(200, receipt(1,
                "[{\"index\":1,\"field\":\"dept_code\",\"reason_code\":\"REQ_MISSING\",\"message\":\"缺科室\"}]")));
        IngestReceipt partial = client().send(req());
        assertEquals(1, partial.recordsAccepted());
        assertEquals("REQ_MISSING", partial.recordsRejected().get(0).reasonCode());

        server.stop(0);
        calls.set(0);
        start(n -> new Reply(200, receipt(0,
                "[{\"index\":0,\"field\":\"a\",\"reason_code\":\"TYPE_MISMATCH\",\"message\":\"类型错\"},"
                        + "{\"index\":1,\"field\":\"b\",\"reason_code\":\"LENGTH_EXCEEDED\",\"message\":\"超长\"}]")));
        IngestReceipt all = client().send(req());
        assertEquals(0, all.recordsAccepted());
        assertEquals(2, all.recordsRejected().size());
    }

    @Test
    void 未知原因码归其他并保留原始message() throws IOException {
        start(n -> new Reply(200, receipt(0,
                "[{\"index\":0,\"field\":\"x\",\"reason_code\":\"ZZZ-999\",\"message\":\"底座新原因\"}]")));
        IngestClient client = client();
        IngestReceipt r = client.send(req());
        assertEquals("RV-001", r.recordsRejected().get(0).reasonCode());
        assertEquals("底座新原因", r.recordsRejected().get(0).message());
        assertEquals("ZZZ-999", client.lastOriginalReasonCodes().get(0));
    }

    @Test
    void 缺凭据构造失败() {
        assertThrows(IllegalStateException.class, () -> IngestClient.from(new EnvSettings(Map.of())));
        assertThrows(IllegalStateException.class,
                () -> IngestClient.from(new EnvSettings(Map.of("MBH_INGEST_TOKEN", "t"))));
        assertTrue(IngestClient.credentialsAvailable(new EnvSettings(Map.of(
                "MBH_MEDICAL_CONSORTIUM_BASE_URL", "http://x", "MBH_INGEST_TOKEN", "t"))));
        assertThrows(IllegalStateException.class, () -> new IngestClient("http://x", null, 1000));
        assertNotNull(IngestClient.ENDPOINT);
    }

    @Test
    void 四xx不重试() throws IOException {
        start(n -> new Reply(400, null));
        IngestClient client = client();
        IngestClient.IngestException ex = assertThrows(IngestClient.IngestException.class,
                () -> client.send(req()));
        assertEquals("SY-013", ex.code());
        assertEquals(400, ex.status());
        assertFalse(ex.retryable());
        assertEquals(1, client.writeCalls());
    }

    @Test
    void 五xx可重试且写入次数计数() throws IOException {
        start(n -> n < 3 ? new Reply(500, null) : new Reply(200, receipt(1, "[]")));
        IngestClient client = client();
        IngestReceipt r = client.send(req());
        assertEquals(1, r.recordsAccepted());
        assertEquals(3, client.writeCalls());
        assertEquals(3, calls.get());
    }
}
