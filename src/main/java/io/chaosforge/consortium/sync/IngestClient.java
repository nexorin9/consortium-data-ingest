package io.chaosforge.consortium.sync;

import io.chaosforge.consortium.common.Dtos.IngestReceipt;
import io.chaosforge.consortium.common.Dtos.IngestRequest;
import io.chaosforge.consortium.common.Dtos.RejectedRecord;
import io.chaosforge.consortium.config.EnvSettings;
import io.chaosforge.consortium.util.Errors;
import io.chaosforge.consortium.util.Json;
import java.io.IOException;
import java.net.URI;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 底座网关真实出站写入：POST {baseUrl}/api/v1/member-institution/records。
 *
 * <p>请求头带 {@code authorization: bearer <token>} 与 {@code Idempotency-Key}，
 * body 固定为 institution_id / batch_ref / catalog_version / records 四个字段。
 * 凭据只从环境变量读取，仅留内存，不落盘、不进日志与异常消息。
 *
 * <p>错误语义：4xx 记 SY-013 不重试；5xx 记 SY-012 可重试；连接失败记 CN-001、
 * 超时记 MD-002。仅在可重试错误上做指数退避，最多 3 次尝试；耗尽后异常标记为
 * 不可重试，避免编排层重复退避导致次数翻倍。
 *
 * <p>回执中未知 reason_code 归入 RV-001「其他」，原始 message 原样保留，
 * 原始原因码另存到 {@link #lastOriginalReasonCodes()} 供归因层复核。
 */
public final class IngestClient {

    /** 网关端点后缀。 */
    public static final String ENDPOINT = "/api/v1/member-institution/records";

    /** 已知拒收原因码：错误码表全集 + 网关常用原因码。 */
    private static final Set<String> KNOWN_REASONS = knownReasons();

    private final String baseUrl;
    private final String token;
    private final String endpoint;
    private final HttpClient http;
    private final int timeoutMs;
    private final int maxAttempts;
    private int writeCalls;
    private Map<Integer, String> lastOriginalReasonCodes = Map.of();

    /**
     * @param baseUrl    网关根地址（末尾斜杠会被去掉）
     * @param token      写入令牌，只留内存
     * @param timeoutMs  单次请求超时（毫秒）
     */
    public IngestClient(String baseUrl, String token, int timeoutMs) {
        this(baseUrl, token, timeoutMs, 3);
    }

    /** 可指定最大尝试次数的构造（编排层会按自身退避策略调成 1）。 */
    public IngestClient(String baseUrl, String token, int timeoutMs, int maxAttempts) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException(Errors.message("CN-009") + "：网关地址缺失");
        }
        if (token == null || token.isBlank()) {
            throw new IllegalStateException(Errors.message("CN-009") + "：写入令牌缺失，写入闸门关闭");
        }
        this.baseUrl = trimTrailingSlash(baseUrl.trim());
        this.endpoint = this.baseUrl + ENDPOINT;
        this.token = token;
        this.timeoutMs = timeoutMs > 0 ? timeoutMs : 15000;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(this.timeoutMs))
                .build();
    }

    /** 从环境变量构造；缺凭据直接拒绝构造，写入闸门保持关闭。 */
    public static IngestClient from(EnvSettings env) {
        Objects.requireNonNull(env, "env 不能为 null");
        String base = env.get("MBH_MEDICAL_CONSORTIUM_BASE_URL");
        String token = env.get("MBH_INGEST_TOKEN");
        if (base == null || token == null) {
            throw new IllegalStateException(Errors.message("CN-009")
                    + "：需要 MBH_MEDICAL_CONSORTIUM_BASE_URL 与 MBH_INGEST_TOKEN");
        }
        return new IngestClient(base, token, env.intOr("MBH_INGEST_TIMEOUT_MS", 15000));
    }

    /** 凭据是否齐备（不返回具体值）。 */
    public static boolean credentialsAvailable(EnvSettings env) {
        return env != null && env.get("MBH_MEDICAL_CONSORTIUM_BASE_URL") != null
                && env.get("MBH_INGEST_TOKEN") != null;
    }

    /** 实际写入次数（含重试尝试），供幂等断言。 */
    public int writeCalls() { return writeCalls; }

    /** 最近一次回执中未知原因码的原始值（索引 → 原始码）。 */
    public Map<Integer, String> lastOriginalReasonCodes() { return lastOriginalReasonCodes; }

    /** 实际端点（便于诊断与测试断言）。 */
    public String endpoint() { return endpoint; }

    /**
     * 发送一批记录并解析回执。
     *
     * @throws IngestException 网关错误；可重试性见异常上的 {@code retryable()}
     */
    public IngestReceipt send(IngestRequest req) {
        Objects.requireNonNull(req, "req 不能为 null");
        IngestException last = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return sendOnce(req);
            } catch (IngestException e) {
                last = e;
                if (!e.retryable() || attempt >= maxAttempts) break;
                if (Errors.retryable(e.code())) backoff(attempt);
            }
        }
        IngestException exhausted;
        if (last == null) {
            exhausted = new IngestException("SY-012", false, 0, "网关写入失败");
        } else {
            // 客户端确已用尽自身重试预算才标记为不可重试；
            // 单次尝试模式（maxAttempts=1）保留可重试性，交由编排层退避。
            boolean retriedByClient = maxAttempts > 1 && last.retryable();
            exhausted = new IngestException(last.code(), last.retryable() && !retriedByClient,
                    last.status(), last.getMessage() + "（已尝试 " + maxAttempts + " 次）");
        }
        throw exhausted;
    }

    /** 单次真实出站。 */
    private IngestReceipt sendOnce(IngestRequest req) {
        writeCalls++;
        Map<String, Object> body = Json.obj();
        body.put("institution_id", req.institutionId());
        body.put("batch_ref", req.batchRef());
        body.put("catalog_version", req.catalogVersion());
        body.put("records", req.records() == null ? List.of() : req.records());
        String key = req.idempotencyKey() != null && !req.idempotencyKey().isBlank()
                ? req.idempotencyKey()
                : IdempotencyKey.key(req.institutionId(), req.batchRef());
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(endpoint))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("content-type", "application/json; charset=utf-8")
                    .header("authorization", "bearer " + token)
                    .header("Idempotency-Key", key)
                    .POST(HttpRequest.BodyPublishers.ofString(Json.stringify(body), StandardCharsets.UTF_8))
                    .build();
        } catch (RuntimeException e) {
            throw new IngestException("SY-013", false, 0, "请求构造失败：" + e.getMessage());
        }
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException e) {
            throw new IngestException("MD-002", true, 0, "网关超时：" + e.getMessage());
        } catch (ConnectException e) {
            throw new IngestException("CN-001", true, 0, "网关连接失败：" + e.getMessage());
        } catch (IOException e) {
            throw new IngestException("CN-001", true, 0, "网关连接失败：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IngestException("CN-001", true, 0, "网关请求被中断");
        }
        int status = response.statusCode();
        if (status >= 400 && status < 500) {
            throw new IngestException("SY-013", false, status, "网关 4xx：" + status);
        }
        if (status >= 500) {
            throw new IngestException("SY-012", true, status, "网关 5xx：" + status);
        }
        if (status < 200 || status >= 300) {
            throw new IngestException("SY-013", false, status, "网关非 2xx：" + status);
        }
        return parseReceipt(response.body());
    }

    /** 解析回执；未知 reason_code 归 RV-001，原始 message 保留。 */
    private IngestReceipt parseReceipt(String body) {
        Map<String, Object> m;
        try {
            m = Json.parseObject(body == null ? "" : body);
        } catch (RuntimeException e) {
            throw new IngestException("SY-012", true, 200, "网关回执不可解析：" + e.getMessage());
        }
        int accepted = Json.intOr(m, "records_accepted", 0);
        List<RejectedRecord> rejected = new ArrayList<>();
        Map<Integer, String> originals = new LinkedHashMap<>();
        for (Map<String, Object> one : Json.objects(m, "records_rejected")) {
            int index = Json.intOr(one, "index", -1);
            String field = Json.str(one, "field");
            String rawCode = Json.str(one, "reason_code");
            String message = Json.str(one, "message", "");
            if (rawCode == null || rawCode.isBlank() || !KNOWN_REASONS.contains(rawCode)) {
                originals.put(index, rawCode == null ? "" : rawCode);
                rejected.add(new RejectedRecord(index, field, "RV-001", message));
            } else {
                rejected.add(new RejectedRecord(index, field, rawCode, message));
            }
        }
        lastOriginalReasonCodes = Map.copyOf(originals);
        return new IngestReceipt(accepted, List.copyOf(rejected), Json.str(m, "next_cursor"));
    }

    /** 指数退避：10ms、20ms、40ms……避免把测试与联调拖慢。 */
    private static void backoff(int attempt) {
        try {
            Thread.sleep(10L << Math.min(attempt - 1, 6));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String trimTrailingSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    private static Set<String> knownReasons() {
        Set<String> out = new LinkedHashSet<>(Errors.all().keySet());
        out.addAll(Set.of("OTHER", "REQ_MISSING", "LENGTH_EXCEEDED", "TYPE_MISMATCH",
                "CODE_STRUCTURE", "DATE_UNKNOWN", "CHARSET_ERROR", "DUPLICATE_KEY",
                "NOT_IN_DICTIONARY", "RULE_VIOLATION", "FORMAT_ERROR", "REQUIRED_MISSING"));
        return Set.copyOf(out);
    }

    /**
     * 网关写入异常：携带错误码、是否可重试、HTTP 状态码。
     * 重试耗尽后 {@code retryable} 为 false，供编排层避免二次退避。
     */
    public static final class IngestException extends RuntimeException {
        private final String code;
        private final boolean retryable;
        private final int status;

        public IngestException(String code, boolean retryable, int status, String message) {
            super(message);
            this.code = code;
            this.retryable = retryable;
            this.status = status;
        }

        public String code() { return code; }
        public boolean retryable() { return retryable; }
        public int status() { return status; }
    }
}
