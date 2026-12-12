package io.chaosforge.consortium.source;

import io.chaosforge.consortium.common.Dtos.SourceEnvelope;
import io.chaosforge.consortium.util.Errors;
import java.util.Locale;
import java.util.Map;

/**
 * 源侧错误码到 {@link SourceEnvelope} 的唯一映射口。
 *
 * <p>机制来源（task7 溯源）：{@code source-asana/run.py:32-47} 在启动失败时发出 TRACE ERROR，
 * 同时携带可读 message 与 stack_trace。本产品有意只保留「院内可读文案」这一半：
 * 错误信封的 message 只取 {@link Errors} 表中的 CN-001..CN-010 文案，rawFragment 经过
 * 白名单过滤与敏感词剔除，堆栈、口令、令牌、主机地址与 JDBC 连接串一律不回显。
 *
 * <p>任何源实现（{@link JdbcSource}/{@link RestSource}/{@link SampleReader}）都通过本类
 * 把异常转成信封，保证界面只显示错误码文案而不显示底层异常。
 */
public final class SourceErrors {

    private SourceErrors() {}

    /**
     * 带错误码的源侧受控失败：由各源在识别到明确语义（如认证失败、表不存在）时主动抛出。
     * 异常消息只包含 {@link Errors} 文案，不包含任何源侧原始文本。
     */
    public static final class SourceFailure extends RuntimeException {
        private final String code;

        public SourceFailure(String code) {
            super(Errors.message(code));
            this.code = code;
        }

        public String code() { return code; }
    }

    /** 按错误码构造信封：message 取全局错误码表，raw 只作为已脱敏片段使用。 */
    public static SourceEnvelope of(String code, String raw) {
        String safeCode = (code == null || code.isBlank()) ? "CN-001" : code;
        Errors.Code entry = Errors.get(safeCode);
        return new SourceEnvelope(entry.code(), entry.message(), sanitize(raw), entry.retryable());
    }

    /**
     * 把任意异常映射成源侧错误信封；只读取异常类型与安全关键词，不把异常消息原样外泄。
     */
    public static SourceEnvelope from(Exception ex) {
        if (ex == null) return of("CN-001", "无异常对象");
        if (ex instanceof SourceFailure sf) return of(sf.code(), sf.getClass().getSimpleName());

        String type = ex.getClass().getSimpleName();
        String text = String.valueOf(ex.getMessage() == null ? "" : ex.getMessage()).toLowerCase(Locale.ROOT);
        String code = classify(type, text);
        return of(code, type);
    }

    /** 按异常类型与受限关键词判定 CN 错误码（关键词只用于归类，不进入输出）。 */
    private static String classify(String type, String text) {
        if (type.contains("Timeout") || type.contains("Socket") || type.contains("Connect")
                || text.contains("timed out") || text.contains("timeout")) return "CN-001";
        if (type.contains("SSL") || text.contains("ssl") || text.contains("handshake")) return "CN-010";
        if (type.contains("ClassNotFound") || type.contains("NoClassDef")
                || text.contains("no suitable driver")) return "CN-007";
        if (text.contains("credential") || text.contains("凭据") || text.contains("凭据缺失")) return "CN-009";
        if (text.contains("charset") || text.contains("字符集") || text.contains("json")) return "CN-008";
        if (text.contains("cursor") || text.contains("游标")) return "CN-006";
        if (text.contains("column") || text.contains("列不存在")) return "CN-005";
        if (text.contains("table") || text.contains("源表不存在")) return "CN-004";
        if (text.contains("permission") || text.contains("denied") || text.contains("权限")
                || text.contains("forbidden")) return "CN-003";
        if (text.contains("auth") || text.contains("unauthorized") || text.contains("认证")
                || text.contains("401")) return "CN-002";
        return "CN-001";
    }

    /**
     * 把原始片段收敛成院内可读内容：先白名单滤掉协议/引号/换行，再剔除凭据、令牌、IP 与连接串。
     * 本方法不抛异常，任何输入都返回可安全展示的字符串。
     */
    private static String sanitize(String raw) {
        if (raw == null || raw.isBlank()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length() && sb.length() < 120; i++) {
            char c = raw.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '.' || c == '_' || c == '-' || c == ' '
                    || c == ':' || c >= 0x4E00 && c <= 0x9FFF) {
                sb.append(c);
            } else {
                sb.append(' ');
            }
        }
        String s = sb.toString().trim();
        // 出现任何凭据相关词就整段丢弃，避免「关键字后面跟着的口令值」被遗漏。
        s = s.replaceAll("(?i).*(password|passwd|token|secret|authorization|bearer|credential).*$", "[已隐藏]");
        s = s.replaceAll("(?i)jdbc:[^\\s]+", "[已隐藏]");
        s = s.replaceAll("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b", "[已隐藏]");
        s = s.replaceAll("\\s+", " ").trim();
        return s.length() <= 80 ? s : s.substring(0, 80);
    }

    /** 供界面构建「错误码 → 文案/重试建议」展示表，顺序与全局错误码表一致。 */
    public static Map<String, Errors.Code> catalog() { return Errors.all(); }
}
