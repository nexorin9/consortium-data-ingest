package io.chaosforge.consortium.util;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 JSON 解析器/序列化器 —— 项目运行时零第三方依赖的核心地基之一。
 *
 * <p>支持对象、数组、字符串、数字、布尔、null；支持标准字符串转义序列与 Unicode 码点转义。
 * 数字统一解析为 {@link BigDecimal}（整数可用 {@link #asLong(Object)} 读取）。
 * 对象用 {@link LinkedHashMap} 保序，便于逐字节可复现的落盘。
 */
public final class Json {

    private Json() {}

    /** 解析 JSON 文本；对象→LinkedHashMap，数组→ArrayList，数字→BigDecimal。 */
    public static Object parse(String text) {
        if (text == null) throw new IllegalArgumentException("JSON 文本为 null");
        Parser p = new Parser(text);
        p.skipWs();
        Object v = p.value();
        p.skipWs();
        if (!p.eof()) throw new IllegalArgumentException("JSON 尾部存在多余内容，位置 " + p.pos);
        return v;
    }

    /** 解析并断言顶层为对象。 */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text) {
        Object v = parse(text);
        if (!(v instanceof Map)) throw new IllegalArgumentException("期望 JSON 对象");
        return (Map<String, Object>) v;
    }

    /** 从文件读取并解析为对象。 */
    public static Map<String, Object> readObject(Path path) throws IOException {
        return parseObject(Files.readString(path, StandardCharsets.UTF_8));
    }

    /** 序列化为紧凑 JSON 字符串。 */
    public static String stringify(Object value) {
        StringBuilder sb = new StringBuilder();
        write(value, sb);
        return sb.toString();
    }

    /** 序列化并写入文件（UTF-8，带尾换行，保证可复现）。 */
    public static void write(Path path, Object value) throws IOException {
        if (path.getParent() != null) Files.createDirectories(path.getParent());
        Files.writeString(path, stringify(value) + "\n", StandardCharsets.UTF_8);
    }

    // ---- 类型安全读取助手 ----

    public static String str(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v == null ? null : String.valueOf(v);
    }

    public static String str(Map<String, Object> m, String key, String def) {
        String s = str(m, key);
        return s == null ? def : s;
    }

    public static long asLong(Object v) {
        if (v == null) throw new IllegalArgumentException("期望数字但为 null");
        if (v instanceof Number n) return n.longValue();
        return Long.parseLong(String.valueOf(v));
    }

    public static int asInt(Object v) {
        return (int) asLong(v);
    }

    public static int intOr(Map<String, Object> m, String key, int def) {
        Object v = m.get(key);
        if (v == null) return def;
        try { return asInt(v); } catch (RuntimeException e) { return def; }
    }

    public static boolean bool(Map<String, Object> m, String key, boolean def) {
        Object v = m.get(key);
        if (v == null) return def;
        if (v instanceof Boolean b) return b;
        return Boolean.parseBoolean(String.valueOf(v));
    }

    /** 读取对象数组字段；缺失返回空列表。 */
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> objects(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (!(v instanceof List)) return new ArrayList<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : (List<Object>) v) {
            if (o instanceof Map) out.add((Map<String, Object>) o);
        }
        return out;
    }

    /** 读取字符串数组字段；缺失返回空列表。 */
    @SuppressWarnings("unchecked")
    public static List<String> strings(Map<String, Object> m, String key) {
        Object v = m.get(key);
        List<String> out = new ArrayList<>();
        if (v instanceof List) {
            for (Object o : (List<Object>) v) out.add(o == null ? null : String.valueOf(o));
        }
        return out;
    }

    // ---- 序列化 ----

    private static void write(Object value, StringBuilder sb) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof String s) {
            quote(s, sb);
        } else if (value instanceof Boolean || value instanceof Number) {
            sb.append(value);
        } else if (value instanceof Map<?, ?> map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                quote(String.valueOf(e.getKey()), sb);
                sb.append(':');
                write(e.getValue(), sb);
            }
            sb.append('}');
        } else if (value instanceof Iterable<?> it) {
            sb.append('[');
            boolean first = true;
            for (Object o : it) {
                if (!first) sb.append(',');
                first = false;
                write(o, sb);
            }
            sb.append(']');
        } else if (value.getClass().isArray()) {
            sb.append('[');
            int n = java.lang.reflect.Array.getLength(value);
            for (int i = 0; i < n; i++) {
                if (i > 0) sb.append(',');
                write(java.lang.reflect.Array.get(value, i), sb);
            }
            sb.append(']');
        } else {
            quote(String.valueOf(value), sb);
        }
    }

    private static void quote(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }

    /** 构造有序对象（便捷方法）。 */
    public static Map<String, Object> obj() {
        return new LinkedHashMap<>();
    }

    // ---- 递归下降解析器 ----

    private static final class Parser {
        private final String src;
        private int pos;

        Parser(String src) { this.src = src; }

        boolean eof() { return pos >= src.length(); }
        void skipWs() {
            while (pos < src.length()) {
                char c = src.charAt(pos);
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') pos++;
                else break;
            }
        }
        private char peek() {
            if (eof()) throw new IllegalArgumentException("JSON 意外结束，位置 " + pos);
            return src.charAt(pos);
        }
        private void expect(char c) {
            if (peek() != c) throw new IllegalArgumentException("期望 '" + c + "'，位置 " + pos + " 实际 '" + peek() + "'");
            pos++;
        }

        Object value() {
            skipWs();
            char c = peek();
            return switch (c) {
                case '{' -> object();
                case '[' -> array();
                case '"' -> string();
                case 't' -> literal("true", Boolean.TRUE);
                case 'f' -> literal("false", Boolean.FALSE);
                case 'n' -> literal("null", null);
                default -> number();
            };
        }

        private Object literal(String word, Object val) {
            if (!src.startsWith(word, pos)) throw new IllegalArgumentException("非法字面量，位置 " + pos);
            pos += word.length();
            return val;
        }

        private Map<String, Object> object() {
            expect('{');
            Map<String, Object> m = new LinkedHashMap<>();
            skipWs();
            if (peek() == '}') { pos++; return m; }
            while (true) {
                skipWs();
                String key = string();
                skipWs();
                expect(':');
                Object v = value();
                m.put(key, v);
                skipWs();
                char c = peek();
                if (c == ',') { pos++; continue; }
                if (c == '}') { pos++; break; }
                throw new IllegalArgumentException("对象内期望 ',' 或 '}'，位置 " + pos);
            }
            return m;
        }

        private List<Object> array() {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWs();
            if (peek() == ']') { pos++; return list; }
            while (true) {
                list.add(value());
                skipWs();
                char c = peek();
                if (c == ',') { pos++; continue; }
                if (c == ']') { pos++; break; }
                throw new IllegalArgumentException("数组内期望 ',' 或 ']'，位置 " + pos);
            }
            return list;
        }

        private String string() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (true) {
                char c = peek();
                pos++;
                if (c == '"') break;
                if (c == '\\') {
                    if (eof()) throw new IllegalArgumentException("转义意外结束");
                    char e = src.charAt(pos++);
                    switch (e) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 > src.length()) throw new IllegalArgumentException("\\u 转义不完整");
                            String hex = src.substring(pos, pos + 4);
                            try { sb.append((char) Integer.parseInt(hex, 16)); }
                            catch (NumberFormatException ex) { throw new IllegalArgumentException("非法 \\u 转义: " + hex); }
                            pos += 4;
                        }
                        default -> throw new IllegalArgumentException("非法转义 \\" + e);
                    }
                } else {
                    if (c < 0x20) throw new IllegalArgumentException("字符串含未转义控制字符，位置 " + (pos - 1));
                    sb.append(c);
                }
            }
            return sb.toString();
        }

        private BigDecimal number() {
            int start = pos;
            if (peek() == '-' || peek() == '+') pos++;
            boolean digit = false;
            while (!eof() && Character.isDigit(src.charAt(pos))) { pos++; digit = true; }
            if (!eof() && src.charAt(pos) == '.') {
                pos++;
                while (!eof() && Character.isDigit(src.charAt(pos))) { pos++; digit = true; }
            }
            if (!eof() && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
                pos++;
                if (!eof() && (src.charAt(pos) == '-' || src.charAt(pos) == '+')) pos++;
                while (!eof() && Character.isDigit(src.charAt(pos))) pos++;
            }
            if (!digit) throw new IllegalArgumentException("非法数字，位置 " + start);
            try { return new BigDecimal(src.substring(start, pos)); }
            catch (NumberFormatException ex) { throw new IllegalArgumentException("非法数字: " + src.substring(start, pos)); }
        }
    }
}
