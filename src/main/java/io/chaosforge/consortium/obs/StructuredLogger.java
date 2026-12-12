package io.chaosforge.consortium.obs;

import io.chaosforge.consortium.common.Dtos.LogEvent;
import io.chaosforge.consortium.util.Errors;
import io.chaosforge.consortium.util.Json;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 结构化日志：一行一事件（时间/级别/模块/事件码/关键字段）。
 *
 * <p>源产品（Airbyte source-asana）的 TRACE 错误信封会把 message 与 stack_trace 全文发出，
 * 没有字段级脱敏；<b>本类在源产品中无对应模块，属本项目新建能力</b>。
 *
 * <p>落盘路径由构造器接收的绝对路径决定（约定为 round 根 {@code logs/}），
 * 绝不写项目发布目录。写失败只告警（AU-001），不阻断业务。
 * 所有关键字段在落盘前经脱敏：口令/令牌键值置为星号，URL 与 IP 地址替换为占位符，
 * 因此日志中不出现口令与主机地址字样。
 */
public final class StructuredLogger {

    private final Path logFile;

    /** 构造器：传日志文件路径；若传目录或无名路径则自动定位到其下的 events.jsonl。 */
    public StructuredLogger(Path logFileOrDir) {
        this.logFile = resolveFile(logFileOrDir);
    }

    /** 当前日志文件路径。 */
    public Path logFile() { return logFile; }

    /** 实例方法：追加一条结构化事件。 */
    public void log(String level, String module, String eventCode, Map<String, Object> fields) {
        log(level, module, eventCode, fields, logFile);
    }

    /** 静态方法：把事件追加到指定日志文件或目录。 */
    public static void log(String level, String module, String eventCode,
                           Map<String, Object> fields, Path logFileOrDir) {
        Path file = resolveFile(logFileOrDir);
        Map<String, Object> line = Json.obj();
        line.put("at", Instant.now().toString());
        line.put("level", level == null ? "INFO" : level);
        line.put("module", module == null ? "" : module);
        line.put("event_code", eventCode == null ? "" : eventCode);
        line.put("fields", Json.stringify(sanitize(fields)));
        try {
            Path parent = file.getParent();
            if (parent != null) Files.createDirectories(parent);
            Files.writeString(file, Json.stringify(line) + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            System.err.println(Errors.message("AU-001") + "：结构化日志写入失败（" + file
                    + "）：" + ex.getMessage());
        }
    }

    /** 回读事件（供事件码反查）。 */
    public List<LogEvent> readAll() { return readAll(logFile); }

    /** 回读指定日志文件的全部事件。 */
    public static List<LogEvent> readAll(Path logFileOrDir) {
        List<LogEvent> out = new ArrayList<>();
        Path file = resolveFile(logFileOrDir);
        if (!Files.isRegularFile(file)) return out;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                try {
                    Map<String, Object> m = Json.parseObject(line);
                    out.add(new LogEvent(Json.str(m, "at", ""), Json.str(m, "level", ""),
                            Json.str(m, "module", ""), Json.str(m, "event_code", ""),
                            Json.str(m, "fields", "{}")));
                } catch (RuntimeException bad) {
                    System.err.println(Errors.message("AU-001") + "：跳过损坏的日志行：" + bad.getMessage());
                }
            }
        } catch (IOException ex) {
            System.err.println(Errors.message("AU-001") + "：结构化日志读取失败：" + ex.getMessage());
        }
        return out;
    }

    private static Path resolveFile(Path p) {
        if (p == null) throw new IllegalArgumentException("日志路径为空");
        String s = p.toString();
        boolean fileLike = s.endsWith(".jsonl") || s.endsWith(".log");
        if (!fileLike || Files.isDirectory(p)
                || s.endsWith("/") || s.endsWith(File.separator)) {
            return p.resolve("events.jsonl");
        }
        return p;
    }

    /** 敏感键名一律置星号，避免凭据以任何形态落盘。 */
    private static boolean sensitiveKey(String key) {
        String k = key.toLowerCase(java.util.Locale.ROOT);
        return k.contains("password") || k.contains("passwd") || k.contains("pwd")
                || k.contains("secret") || k.contains("token")
                || k.contains("api_key") || k.contains("apikey") || k.contains("credential");
    }

    private static Map<String, Object> sanitize(Map<String, Object> fields) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (fields == null) return out;
        for (Map.Entry<String, Object> e : fields.entrySet()) {
            String key = String.valueOf(e.getKey());
            Object v = e.getValue();
            if (sensitiveKey(key)) {
                out.put(key, "***");
            } else if (v instanceof String s) {
                out.put(key, redact(s));
            } else if (v instanceof Map<?, ?> map) {
                Map<String, Object> nested = new LinkedHashMap<>();
                for (Map.Entry<?, ?> n : map.entrySet()) {
                    String nk = String.valueOf(n.getKey());
                    nested.put(nk, sensitiveKey(nk) ? "***" : redact(String.valueOf(n.getValue())));
                }
                out.put(key, nested);
            } else if (v instanceof Iterable<?> it) {
                List<String> list = new ArrayList<>();
                for (Object o : it) list.add(redact(String.valueOf(o)));
                out.put(key, list);
            } else {
                out.put(key, v);
            }
        }
        return out;
    }

    /** 脱敏：口令/令牌赋值、URL（含 jdbc）与 IPv4 地址全部替换为占位符。 */
    private static String redact(String text) {
        if (text == null) return "";
        String s = text;
        s = s.replaceAll("(?i)(password|passwd|pwd|api[_-]?key|token|secret)\\s*[:=]\\s*[^,;\\s]+", "$1=***");
        s = s.replaceAll("(?i)(?:https?|jdbc:[A-Za-z]+)://[^\\s,;\"']+", "<地址已脱敏>");
        s = s.replaceAll("\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b", "<地址已脱敏>");
        return s;
    }
}
