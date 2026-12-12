package io.chaosforge.consortium.model;

import io.chaosforge.consortium.common.Dtos.ModelRequest;
import io.chaosforge.consortium.common.Dtos.ModelSuggestion;
import io.chaosforge.consortium.config.EnvSettings;
import io.chaosforge.consortium.util.Json;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * OpenAI-compatible 协议实现（本项目**唯一**一种模型协议实现）。
 *
 * <p>只负责"把受限请求送给模型并取回建议"这段：POST {base_url}/chat/completions，
 * 头带 authorization: Bearer + Content-Type: application/json，
 * 体为 OpenAI-compatible chat/completions 形状（messages 含 system+user，
 * 用 response_format.type=json_object 表达结构化输出约束），
 * 解析 choices[0].message.content 为 JSON 对象并包装进 {@link ModelSuggestion#data()}。
 * 全程使用 JDK 内置 {@link HttpClient}，不引入任何厂商 SDK。
 *
 * <p><b>错误语义五类分码：</b>
 * <ul>
 *   <li>连接失败 → MD-001（可重试）</li>
 *   <li>超时 → MD-002（不重试）</li>
 *   <li>非 2xx → MD-003，带状态码（5xx 可重试，4xx 不重试）</li>
 *   <li>响应不可解析 → MD-004（不重试）</li>
 *   <li>结构校验失败 → MD-005（不重试；content 非对象结构）</li>
 * </ul>
 * 重试只对连接失败与 5xx 生效，次数由 maxRetries 控制（首次尝试 + maxRetries 次重试）。
 *
 * <p><b>请求体裁剪纪律：</b>发给模型的 prompt 只允许受限句柄——源列名、样例值样本、
 * 统一字段定义、字典版本、枚举白名单；不得含任何数据库口令、主机地址或患者可识别明细。
 * 构造请求时用 {@link #redact(String, List)} 移除任何误拼进 prompt 的凭据（至少包括 apiKey），
 * 并提供该公开工具便于单测断言。apiKey 只留进程内存，不落盘、不进日志、不进异常消息。
 */
public final class OpenAiCompatibleClient implements ModelGateway {

    /** system 消息：约束模型只输出受控 JSON，不臆造字段、不泄露敏感信息。 */
    private static final String SYSTEM_PROMPT =
            "你是医共体数据接入的受控建议器。只输出一个 JSON 对象，不要输出解释文字。"
            + "所有字段取值必须来自用户消息给出的枚举白名单与统一字段定义；"
            + "不得臆造字段名、转换类型、游标列或归因码；"
            + "不得输出任何口令、主机地址或患者可识别明细。";

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final int timeoutMs;
    private final int maxRetries;
    private final double temperature;
    private final HttpClient http;

    /**
     * 全参数构造器（配置从外部注入）。
     *
     * @param baseUrl     模型服务根地址（如 http://127.0.0.1:8080/v1）
     * @param apiKey      API 密钥（只留内存，不进日志/异常/落盘）
     * @param model       模型名
     * @param timeoutMs   单次调用超时毫秒（须大于 0，否则回退 30000）
     * @param maxRetries  最大重试次数（0 表示不重试）
     * @param temperature 采样温度，默认 0
     */
    public OpenAiCompatibleClient(String baseUrl, String apiKey, String model,
                                  int timeoutMs, int maxRetries, double temperature) {
        this.baseUrl = baseUrl;
        this.apiKey = apiKey == null ? "" : apiKey;
        this.model = model;
        this.timeoutMs = timeoutMs > 0 ? timeoutMs : 30000;
        this.maxRetries = Math.max(0, maxRetries);
        this.temperature = temperature;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(this.timeoutMs))
                .build();
    }

    /** 从 MBH_MODEL_* 环境变量构造（temperature 默认 0，其余有合理默认值）。 */
    public static OpenAiCompatibleClient from(EnvSettings env) {
        return new OpenAiCompatibleClient(
                env.get("MBH_MODEL_BASE_URL"),
                env.get("MBH_MODEL_API_KEY"),
                env.get("MBH_MODEL_NAME"),
                env.intOr("MBH_MODEL_TIMEOUT_MS", 30000),
                env.intOr("MBH_MODEL_MAX_RETRIES", 2),
                env.doubleOr("MBH_MODEL_TEMPERATURE", 0.0));
    }

    /**
     * 请求体裁剪工具：把 prompt 中出现的凭据值替换为"[已脱敏]"。
     *
     * <p>供构造请求时自检、单测断言使用。空/null 凭据会被跳过。
     *
     * @param prompt  原始 prompt
     * @param secrets 需要移除的敏感字符串列表
     * @return 不含任何 secrets 字样的 prompt
     */
    public static String redact(String prompt, List<String> secrets) {
        if (prompt == null) return "";
        String out = prompt;
        if (secrets != null) {
            for (String s : secrets) {
                if (s != null && !s.isBlank()) out = out.replace(s, "[已脱敏]");
            }
        }
        return out;
    }

    @Override
    public ModelSuggestion suggest(ModelRequest request) {
        long start = System.nanoTime();
        String endpoint = (baseUrl == null ? "" : stripTrailingSlash(baseUrl)) + "/chat/completions";
        final URI uri;
        try {
            uri = URI.create(endpoint);
        } catch (RuntimeException e) {
            return new ModelSuggestion(false, "MD-001", Map.of(), "", 0, false, "base_url 非法");
        }
        String body = buildRequestBody(request);

        Outcome outcome;
        int attempts = 0;
        do {
            attempts++;
            outcome = callOnce(uri, body);
        } while (outcome.retry() && attempts <= maxRetries);

        long latencyMs = Math.max(0, (System.nanoTime() - start) / 1_000_000L);
        if (outcome.ok()) {
            return new ModelSuggestion(true, null, outcome.data(), outcome.rawJson(), latencyMs, false, null);
        }
        return new ModelSuggestion(false, outcome.errorCode(), Map.of(),
                outcome.rawJson(), latencyMs, false, outcome.rejectReason());
    }

    /** 构造 OpenAI-compatible chat/completions 请求体，并做凭据裁剪。 */
    private String buildRequestBody(ModelRequest request) {
        String prompt = request == null ? "" : request.prompt();
        // 请求体裁剪纪律：只发受限句柄；移除任何误拼进 prompt 的凭据（至少 apiKey 本身）
        String safePrompt = redact(prompt, List.of(apiKey));

        Map<String, Object> root = Json.obj();
        root.put("model", model);
        root.put("temperature", temperature);
        Map<String, Object> responseFormat = Json.obj();
        responseFormat.put("type", "json_object");
        root.put("response_format", responseFormat);

        List<Object> messages = new ArrayList<>();
        Map<String, Object> system = Json.obj();
        system.put("role", "system");
        system.put("content", SYSTEM_PROMPT);
        messages.add(system);
        Map<String, Object> user = Json.obj();
        user.put("role", "user");
        user.put("content", safePrompt);
        messages.add(user);
        root.put("messages", messages);
        return Json.stringify(root);
    }

    /** 执行一次 HTTP 调用并分类错误；rejectReason 不含 apiKey 等敏感值。 */
    private Outcome callOnce(URI uri, String body) {
        final HttpRequest req;
        try {
            req = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("Content-Type", "application/json")
                    .header("authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
        } catch (RuntimeException e) {
            return Outcome.failure("MD-001", "", "请求构建失败：" + e.getClass().getSimpleName(), false);
        }
        try {
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int status = resp.statusCode();
            if (status < 200 || status >= 300) {
                return Outcome.failure("MD-003", resp.body(), "HTTP 状态码 " + status, status >= 500);
            }
            return parseResponse(resp.body());
        } catch (HttpTimeoutException e) {
            return Outcome.failure("MD-002", "", "模型调用超时", false);
        } catch (IOException e) {
            return Outcome.failure("MD-001", "", "连接失败：" + e.getClass().getSimpleName(), true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Outcome.failure("MD-001", "", "调用被中断", false);
        } catch (IllegalArgumentException e) {
            return Outcome.failure("MD-001", "", "请求非法：" + e.getClass().getSimpleName(), false);
        }
    }

    /** 解析响应：body → choices[0].message.content → JSON 对象。 */
    @SuppressWarnings("unchecked")
    private static Outcome parseResponse(String raw) {
        final Object parsed;
        try {
            parsed = Json.parse(raw);
        } catch (RuntimeException e) {
            return Outcome.failure("MD-004", raw, "响应体不是合法 JSON", false);
        }
        if (!(parsed instanceof Map<?, ?>)) {
            return Outcome.failure("MD-004", raw, "响应顶层不是对象", false);
        }
        Map<String, Object> root = (Map<String, Object>) parsed;
        List<Map<String, Object>> choices = Json.objects(root, "choices");
        if (choices.isEmpty()) {
            return Outcome.failure("MD-004", raw, "choices 为空", false);
        }
        Object messageObj = choices.get(0).get("message");
        if (!(messageObj instanceof Map<?, ?>)) {
            return Outcome.failure("MD-004", raw, "message 缺失", false);
        }
        Map<String, Object> message = (Map<String, Object>) messageObj;
        String content = Json.str(message, "content");
        if (content == null) {
            return Outcome.failure("MD-004", raw, "content 缺失", false);
        }
        final Object data;
        try {
            data = Json.parse(content);
        } catch (RuntimeException e) {
            return Outcome.failure("MD-004", raw, "content 不是合法 JSON", false);
        }
        if (!(data instanceof Map<?, ?>)) {
            return Outcome.failure("MD-005", raw, "content 结构不是对象", false);
        }
        return Outcome.success((Map<String, Object>) data, raw);
    }

    private static String stripTrailingSlash(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '/') end--;
        return s.substring(0, end);
    }

    /** 单次调用结果：成功数据或失败分类，retry 标志决定是否需要重试。 */
    private record Outcome(boolean ok, String errorCode, Map<String, Object> data,
                           String rawJson, String rejectReason, boolean retry) {
        static Outcome success(Map<String, Object> data, String rawJson) {
            return new Outcome(true, null, data, rawJson, null, false);
        }
        static Outcome failure(String code, String rawJson, String reason, boolean retry) {
            return new Outcome(false, code, Map.of(), rawJson, reason, retry);
        }
    }
}
