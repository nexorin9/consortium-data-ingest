package io.chaosforge.consortium.config;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 凭据值对象：只在进程内存，不落盘，toString/日志/异常消息均不泄露口令。
 *
 * <p>有意偏离源产品（Airbyte 落盘 secrets 目录）的做法：本产品只留内存。
 */
public final class Credentials {

    private final Map<String, String> values = new LinkedHashMap<>();

    public void put(String key, String value) {
        if (value != null && !value.isBlank()) values.put(key, value);
    }

    public String get(String key) { return values.get(key); }
    public boolean has(String key) { return values.containsKey(key); }
    public int size() { return values.size(); }
    public boolean isEmpty() { return values.isEmpty(); }

    /** 只返回键名，不返回值 —— 供界面/日志显示"哪些位齐了"。 */
    public String keysSummary() { return String.join(",", values.keySet()); }

    /** 显式禁止序列化：不存在任何写盘方法。 */
    @Override
    public String toString() {
        return "Credentials{keys=" + values.keySet() + ", values=[已隐藏]}";
    }
}
