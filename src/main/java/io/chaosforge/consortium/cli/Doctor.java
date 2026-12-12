package io.chaosforge.consortium.cli;

import io.chaosforge.consortium.config.EnvSettings;
import io.chaosforge.consortium.util.Errors;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code --doctor} 自检：逐项检查凭据位齐否、底座网关可达否、模型端点可达否；
 * 缺失项以显式错误码列出并返回非零退出码。
 */
public final class Doctor {

    public record Check(String item, boolean ok, String code, String detail) {}

    private final EnvSettings env;
    private final boolean probeNetwork;

    public Doctor(EnvSettings env) { this(env, true); }
    public Doctor(EnvSettings env, boolean probeNetwork) {
        this.env = env;
        this.probeNetwork = probeNetwork;
    }

    /** 执行全部检查（网络探测可关闭，便于离线/CI 测试）。 */
    public List<Check> checkAll() {
        List<Check> out = new ArrayList<>();

        // 1. 必需凭据位
        for (String key : EnvSettings.GLOBAL_REQUIRED) {
            boolean ok = env.get(key) != null;
            out.add(new Check("凭据位 " + key, ok, ok ? "OK" : "CN-009",
                    ok ? "已设置" : "缺失，请设置环境变量 " + key + " 后重试"));
        }

        // 2. 底座网关可达性
        String base = env.get("MBH_MEDICAL_CONSORTIUM_BASE_URL");
        String token = env.get("MBH_INGEST_TOKEN");
        if (base == null || token == null) {
            out.add(new Check("底座网关可达性", false, "CN-009",
                    "凭据未齐（MBH_MEDICAL_CONSORTIUM_BASE_URL / MBH_INGEST_TOKEN），无法探测"));
        } else if (!probeNetwork) {
            out.add(new Check("底座网关可达性", true, "OK", "已配置（离线模式跳过探测）"));
        } else {
            out.add(probe("底座网关可达性", base + "/api/v1/health", "authorization", "bearer " + token));
        }

        // 3. 模型端点可达性
        if (!env.modelConfigured()) {
            out.add(new Check("模型端点可达性", false, "MD-006",
                    "模型配置不齐，将回落到机械反推（映射标未确认、写入闸门关闭）"));
        } else if (!probeNetwork) {
            out.add(new Check("模型端点可达性", true, "OK", "已配置（离线模式跳过探测）"));
        } else {
            String modelBase = env.get("MBH_MODEL_BASE_URL");
            out.add(probe("模型端点可达性", modelBase + "/models", "authorization", "Bearer " + env.get("MBH_MODEL_API_KEY")));
        }

        return out;
    }

    private Check probe(String item, String url, String headerName, String headerValue) {
        try {
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .header(headerName, headerValue)
                    .timeout(Duration.ofSeconds(3))
                    .GET().build();
            HttpResponse<Void> resp = client.send(req, HttpResponse.BodyHandlers.discarding());
            boolean ok = resp.statusCode() >= 200 && resp.statusCode() < 500;
            return new Check(item, ok, ok ? "OK" : "CN-010",
                    "HTTP " + resp.statusCode());
        } catch (java.net.ConnectException e) {
            return new Check(item, false, "MD-001", "连接失败：" + Errors.message("MD-001"));
        } catch (java.net.http.HttpTimeoutException e) {
            return new Check(item, false, "MD-002", "超时：" + Errors.message("MD-002"));
        } catch (Exception e) {
            return new Check(item, false, "CN-010", "探测失败：" + e.getClass().getSimpleName());
        }
    }

    /** 打印体检报告；返回退出码（全部通过 0，否则 1）。 */
    public int report(PrintStream out) {
        List<Check> checks = checkAll();
        out.println("=== 运行环境体检（--doctor）===");
        int failed = 0;
        for (Check c : checks) {
            out.println((c.ok() ? "[通过] " : "[失败] ") + c.item() + " [" + c.code() + "]");
            if (!c.ok()) {
                out.println("        " + c.detail());
                failed++;
            }
        }
        out.println("=== 结果：" + (checks.size() - failed) + "/" + checks.size() + " 通过 ===");
        if (!env.modelConfigured()) {
            out.println("注意：" + Errors.message("MD-006") + "——写入闸门保持关闭。");
        }
        return failed == 0 ? 0 : 1;
    }
}
