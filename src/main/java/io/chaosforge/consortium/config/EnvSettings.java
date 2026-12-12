package io.chaosforge.consortium.config;

import io.chaosforge.consortium.util.WorkDir;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 环境变量解析与体检：全部 MBH_* 凭据位从环境变量读取，不读 .env 文件、不落盘。
 *
 * <p>{@code --doctor} 复用 {@link #missing()} 逐项列出缺失变量名并返回非零退出码。
 */
public final class EnvSettings {

    /** 全局必需的凭据位（与 .env.example 一致）。 */
    public static final List<String> GLOBAL_REQUIRED = List.of(
            "MBH_MEDICAL_CONSORTIUM_BASE_URL",
            "MBH_INGEST_TOKEN"
    );

    public static final List<String> MODEL_KEYS = List.of(
            "MBH_MODEL_BASE_URL", "MBH_MODEL_API_KEY", "MBH_MODEL_NAME",
            "MBH_MODEL_TIMEOUT_MS", "MBH_MODEL_MAX_RETRIES", "MBH_MODEL_TEMPERATURE"
    );

    public static final List<String> MEMBER_KEYS = List.of(
            "MBH_MEMBER_API_BASE_URL", "MBH_MEMBER_API_TOKEN"
    );

    private final Map<String, String> env;

    /** 从进程环境变量构造（便于测试注入）。 */
    public EnvSettings(Map<String, String> env) { this.env = new LinkedHashMap<>(env); }

    /** 从真实 System.getenv() 构造。 */
    public static EnvSettings system() { return new EnvSettings(System.getenv()); }

    public String get(String key) {
        String v = env.get(key);
        return v == null || v.isBlank() ? null : v;
    }

    public String orDefault(String key, String def) {
        String v = get(key);
        return v == null ? def : v;
    }

    public int intOr(String key, int def) {
        String v = get(key);
        if (v == null) return def;
        try { return Integer.parseInt(v); } catch (NumberFormatException e) { return def; }
    }

    public double doubleOr(String key, double def) {
        String v = get(key);
        if (v == null) return def;
        try { return Double.parseDouble(v); } catch (NumberFormatException e) { return def; }
    }

    /** 某机构的 JDBC 凭据位名。 */
    public static String dbUrlKey(String inst) { return "MBH_" + WorkDir.safe(inst).toUpperCase() + "_DB_URL"; }
    public static String dbDriverKey(String inst) { return "MBH_" + WorkDir.safe(inst).toUpperCase() + "_DB_DRIVER"; }
    public static String dbUserKey(String inst) { return "MBH_" + WorkDir.safe(inst).toUpperCase() + "_DB_USER"; }
    public static String dbPasswordKey(String inst) { return "MBH_" + WorkDir.safe(inst).toUpperCase() + "_DB_PASSWORD"; }

    /** 把某机构 JDBC 凭据装入值对象（只留内存）。 */
    public Credentials jdbcCredentials(String inst) {
        Credentials c = new Credentials();
        for (String k : List.of(dbUrlKey(inst), dbDriverKey(inst), dbUserKey(inst), dbPasswordKey(inst))) {
            c.put(k, get(k));
        }
        return c;
    }

    /** 全局与模型凭据装入值对象。 */
    public Credentials globalCredentials() {
        Credentials c = new Credentials();
        for (String k : allKnownKeys()) c.put(k, get(k));
        return c;
    }

    public List<String> allKnownKeys() {
        List<String> keys = new ArrayList<>(GLOBAL_REQUIRED);
        keys.addAll(MEMBER_KEYS);
        keys.addAll(MODEL_KEYS);
        return keys;
    }

    /** 体检：列出缺失的必需位名（不含具体值）。 */
    public List<String> missing() {
        List<String> miss = new ArrayList<>();
        for (String k : GLOBAL_REQUIRED) if (get(k) == null) miss.add(k);
        return miss;
    }

    /** 模型配置是否齐备（base_url+api_key+name）。 */
    public boolean modelConfigured() {
        return get("MBH_MODEL_BASE_URL") != null
                && get("MBH_MODEL_API_KEY") != null
                && get("MBH_MODEL_NAME") != null;
    }

    /** 底座网关是否配置。 */
    public boolean gatewayConfigured() {
        return get("MBH_MEDICAL_CONSORTIUM_BASE_URL") != null && get("MBH_INGEST_TOKEN") != null;
    }
}
