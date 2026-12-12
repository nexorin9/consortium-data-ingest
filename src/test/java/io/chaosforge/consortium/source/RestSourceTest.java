package io.chaosforge.consortium.source;

import com.sun.net.httpserver.HttpServer;
import io.chaosforge.consortium.common.Dtos.CheckResult;
import io.chaosforge.consortium.common.Dtos.ColumnMeta;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** RestSource 单测：进程内 HttpServer stub，断言鉴权头、结构解析与六种错误响应。 */
class RestSourceTest {

    private static final String VALID_JSON = """
            {"dataset":"ds-1","streams":[
              {"name":"patients","columns":[
                {"name":"姓名","sample_values":["张三","李四"]},
                {"name":"年龄","sample_values":["30","40"]}
              ]}
            ]}
            """;

    private HttpServer server;
    private volatile int status = 200;
    private volatile String body = VALID_JSON;
    private volatile boolean slow = false;
    private volatile String seenAuthorization;
    private volatile String seenPath;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/export-schema", ex -> {
            seenAuthorization = ex.getRequestHeaders().getFirst("authorization");
            seenPath = ex.getRequestURI().toString();
            if (slow) {
                try {
                    Thread.sleep(700);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(status, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void checkSendsBearerHeaderAndParsesSchema() {
        CheckResult result = new RestSource(baseUrl(), "tok-123", "ds-1").check();
        assertTrue(result.ok(), result.message());
        assertEquals("bearer tok-123", seenAuthorization);
        assertTrue(seenPath.contains("dataset=ds-1"), seenPath);
        assertTrue(seenPath.contains("/api/v1/export-schema"), seenPath);
    }

    @Test
    void listColumnsAndSampleUseSampleValues() {
        RestSource src = new RestSource(baseUrl(), "tok-123", "ds-1");
        List<ColumnMeta> columns = src.listColumns("patients");
        assertEquals(2, columns.size());
        assertEquals("姓名", columns.get(0).column());
        assertEquals("patients", columns.get(0).table());
        List<String> rows = src.sample("patients", 10);
        assertEquals(2, rows.size());
        assertEquals("张三,30", rows.get(0));
        assertEquals("李四,40", rows.get(1));
    }

    @Test
    void capabilitiesDisableTableEnumeration() {
        RestSource src = new RestSource(baseUrl(), "tok-123", "ds-1");
        assertTrue(src.capabilities().check());
        assertTrue(src.capabilities().listColumns());
        assertTrue(src.capabilities().sample());
        assertFalse(src.capabilities().listTables());
        assertThrows(UnsupportedOperationException.class, src::listTables);
    }

    @Test
    void http401MapsToNonEmptyCode() {
        assertNonEmptyCode(401, VALID_JSON);
    }

    @Test
    void http403MapsToNonEmptyCode() {
        assertNonEmptyCode(403, VALID_JSON);
    }

    @Test
    void http404MapsToNonEmptyCode() {
        assertNonEmptyCode(404, VALID_JSON);
    }

    @Test
    void http500MapsToNonEmptyCode() {
        assertNonEmptyCode(500, VALID_JSON);
    }

    @Test
    void illegalJsonMapsToNonEmptyCode() {
        assertNonEmptyCode(200, "{不是合法 JSON");
    }

    @Test
    void timeoutMapsToNonEmptyCode() {
        slow = true;
        CheckResult result = new RestSource(baseUrl(), "tok-123", "ds-1", Duration.ofMillis(150)).check();
        assertFalse(result.ok());
        assertFalse(result.errorCode().isBlank());
    }

    private void assertNonEmptyCode(int responseStatus, String responseBody) {
        status = responseStatus;
        body = responseBody;
        CheckResult result = new RestSource(baseUrl(), "tok-123", "ds-1").check();
        assertFalse(result.ok());
        assertNotNull(result.errorCode());
        assertFalse(result.errorCode().isBlank());
        assertFalse(result.message().isBlank());
    }

    @Test
    void errorEnvelopeDoesNotEchoToken() {
        status = 401;
        body = VALID_JSON;
        CheckResult result = new RestSource(baseUrl(), "super-secret-token", "ds-1").check();
        String visible = result.errorCode() + result.message();
        assertFalse(visible.contains("super-secret-token"));
        assertFalse(visible.contains("127.0.0.1"));
    }
}
