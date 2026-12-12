package io.chaosforge.consortium.obs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.common.Dtos.LogEvent;
import io.chaosforge.consortium.util.Json;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 结构化日志测试：一行一事件、无凭据/主机地址字样、事件码可反查。
 *
 * <p>字段级脱敏的结构化日志在源产品中无对应模块，属本项目新建能力。
 */
class StructuredLoggerTest {

    @Test
    void oneLinePerEventAndNoSecretsOrAddresses(@TempDir Path temp) throws Exception {
        Path file = temp.resolve("logs").resolve("events.jsonl");
        StructuredLogger logger = new StructuredLogger(file);

        Map<String, Object> first = Json.obj();
        first.put("batch", "BATCH-1");
        first.put("dsn", "jdbc:mysql://10.0.0.5:3306/db");
        first.put("note", "password=secret123;host=10.0.0.5");
        logger.log("INFO", "sync", "SYNC_DONE", first);

        Map<String, Object> second = Json.obj();
        second.put("api_key", "abc123XYZ");
        second.put("count", 3);
        logger.log("WARN", "review", "RV_FALLBACK", second);

        String raw = Files.readString(file, StandardCharsets.UTF_8);
        assertEquals(2, raw.lines().count());
        assertFalse(raw.contains("secret123"));
        assertFalse(raw.contains("10.0.0.5"));
        assertFalse(raw.contains("abc123XYZ"));
        assertTrue(raw.contains("SYNC_DONE"));

        List<LogEvent> events = logger.readAll();
        assertEquals(2, events.size());
        assertEquals("SYNC_DONE", events.get(0).eventCode());
        assertEquals("INFO", events.get(0).level());
        assertEquals("sync", events.get(0).module());
        assertEquals("RV_FALLBACK", events.get(1).eventCode());
        assertFalse(events.get(0).at().isBlank());

        Map<String, Object> parsedFirst = Json.parseObject(events.get(0).fields());
        assertEquals("BATCH-1", parsedFirst.get("batch"));
        assertEquals("<地址已脱敏>", parsedFirst.get("dsn"));
        Map<String, Object> parsedSecond = Json.parseObject(events.get(1).fields());
        assertEquals("***", parsedSecond.get("api_key"));
    }

    @Test
    void staticLogAcceptsDirectoryAndEventCodeIsSearchable(@TempDir Path temp) {
        Path dir = temp.resolve("round-logs");
        StructuredLogger.log("ERROR", "obs", "AU_WRITE_WARN", Map.of("code", "AU-001"), dir);
        Path file = dir.resolve("events.jsonl");
        assertTrue(Files.isRegularFile(file));
        List<LogEvent> found = StructuredLogger.readAll(dir).stream()
                .filter(e -> "AU_WRITE_WARN".equals(e.eventCode())).toList();
        assertEquals(1, found.size());
        assertEquals("AU-001", Json.str(Json.parseObject(found.get(0).fields()), "code"));
    }
}
