package io.chaosforge.consortium.source;

import io.chaosforge.consortium.common.Dtos.CheckResult;
import io.chaosforge.consortium.common.Dtos.ColumnMeta;
import io.chaosforge.consortium.common.Dtos.SourceCapabilities;
import io.chaosforge.consortium.common.Dtos.SourceEnvelope;
import io.chaosforge.consortium.util.Csv;
import io.chaosforge.consortium.util.Json;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * REST 源接入：通过 JDK 内置 HttpClient 从院内导出端点读取表结构样例。
 *
 * <p>请求形态固定为 GET {@code {base_url}/api/v1/export-schema?dataset=...}，
 * 头部固定为 {@code authorization: bearer <token>}；响应结构为
 * {@code {dataset, streams:[{name, columns:[{name, sample_values}]}]}}。
 *
 * <p>机制来源（task7 溯源）：{@code airbyte-integrations/connectors/source-asana/source_asana/run.py:32-47}
 * 把启动失败包装成 TRACE ERROR，并携带可读 message 与 stack_trace。本类保留「可读 message」
 * 的约定：所有失败经 {@link SourceErrors} 映射成 CN 错误码，不回显堆栈、令牌或主机地址；
 * 与源产品不同，token 只在内存中使用，不写入任何文件与日志。
 *
 * <p>能力矩阵为 {@link SourceCapabilities#rest()}：可探测、可列列、可取样，但不提供表枚举
 * （导出端点只暴露数据集内的流，不存在通用表目录）。
 */
public final class RestSource implements SourceConnector {

    private final String baseUrl;
    private final String token;
    private final String dataset;
    private final Duration timeout;
    private final Map<String, StreamDef> streams = new LinkedHashMap<>();

    /** 使用默认 30 秒请求超时。 */
    public RestSource(String baseUrl, String token, String dataset) {
        this(baseUrl, token, dataset, Duration.ofSeconds(30));
    }

    /** 可配置请求超时的构造，便于单测用短超时模拟超时分支。 */
    public RestSource(String baseUrl, String token, String dataset, Duration timeout) {
        if (baseUrl == null || baseUrl.isBlank()) throw new SourceErrors.SourceFailure("CN-009");
        if (token == null || token.isBlank()) throw new SourceErrors.SourceFailure("CN-009");
        if (dataset == null || dataset.isBlank()) throw new SourceErrors.SourceFailure("CN-004");
        this.baseUrl = baseUrl;
        this.token = token;
        this.dataset = dataset;
        this.timeout = timeout == null ? Duration.ofSeconds(30) : timeout;
    }

    /** 单个流定义：流名 + 列定义（列名与样例值均原文保留）。 */
    private record StreamDef(String name, List<ColumnDef> columns) {}

    /** 单列定义：列名 + 样例值列表。 */
    private record ColumnDef(String name, List<String> samples) {}

    /** 只读探测：拉取一次导出结构，成功即回显协议版本标识。 */
    @Override
    public CheckResult check() {
        try {
            loadSchema();
            return new CheckResult(true, null, "REST 探测成功，流数=" + streams.size(), "JDK HttpClient");
        } catch (Exception ex) {
            SourceEnvelope env = SourceErrors.from(ex);
            return new CheckResult(false, env.code(), env.message(), "");
        }
    }

    /** 按流名返回列元数据；列名原样保留，REST 样例统一标记为可空字符串。 */
    @Override
    public List<ColumnMeta> listColumns(String table) {
        StreamDef def = find(table);
        List<ColumnMeta> out = new ArrayList<>();
        for (ColumnDef c : def.columns()) out.add(new ColumnMeta(def.name(), c.name(), "STRING", true));
        return out;
    }

    /** REST 导出端点不提供通用表目录，显式拒绝而非静默返回空表。 */
    @Override
    public List<String> listTables() {
        throw new UnsupportedOperationException("REST 源不支持表枚举（能力矩阵 rest()）");
    }

    /**
     * 按列样例值逐位拼出行：第 i 行取每列 sample_values 的第 i 项，缺失项留空；
     * 不折叠重复值、不截断长值、不改写列名以外的任何内容。
     */
    @Override
    public List<String> sample(String table, int limit) {
        if (limit <= 0) return List.of();
        StreamDef def = find(table);
        List<String> out = new ArrayList<>();
        int max = 0;
        for (ColumnDef c : def.columns()) max = Math.max(max, c.samples().size());
        for (int i = 0; i < max && out.size() < limit; i++) {
            List<String> fields = new ArrayList<>();
            for (ColumnDef c : def.columns()) {
                fields.add(i < c.samples().size() ? c.samples().get(i) : "");
            }
            out.add(Csv.line(fields, ','));
        }
        return out;
    }

    /** REST 源能力矩阵：探测/列枚举/取样可用，表枚举不可用。 */
    @Override
    public SourceCapabilities capabilities() { return SourceCapabilities.rest(); }

    /** 按流名定位定义（先精确、后忽略大小写），未找到映射为「源表不存在」。 */
    private StreamDef find(String table) {
        if (streams.isEmpty()) loadSchema();
        StreamDef exact = streams.get(table);
        if (exact != null) return exact;
        if (table != null) {
            for (Map.Entry<String, StreamDef> e : streams.entrySet()) {
                if (e.getKey().equalsIgnoreCase(table)) return e.getValue();
            }
        }
        throw new SourceErrors.SourceFailure("CN-004");
    }

    /** 拉取并解析导出结构；结果缓存到内存 map，顺序与响应一致。 */
    private void loadSchema() {
        String url = endpoint();
        HttpClient client = HttpClient.newBuilder().connectTimeout(timeout).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("authorization", "bearer " + token)
                .GET()
                .build();
        HttpResponse<String> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new SourceErrors.SourceFailure("CN-001");
        } catch (IOException | RuntimeException ex) {
            throw new SourceErrors.SourceFailure("CN-001");
        }
        int status = response.statusCode();
        if (status == 401) throw new SourceErrors.SourceFailure("CN-002");
        if (status == 403) throw new SourceErrors.SourceFailure("CN-003");
        if (status == 404) throw new SourceErrors.SourceFailure("CN-004");
        if (status >= 500) throw new SourceErrors.SourceFailure("CN-001");
        if (status < 200 || status >= 300) throw new SourceErrors.SourceFailure("CN-001");

        Map<String, Object> root;
        try {
            root = Json.parseObject(response.body());
        } catch (RuntimeException ex) {
            throw new SourceErrors.SourceFailure("CN-008");
        }
        Map<String, StreamDef> parsed = new LinkedHashMap<>();
        for (Map<String, Object> s : Json.objects(root, "streams")) {
            String name = Json.str(s, "name");
            if (name == null || name.isBlank()) continue;
            List<ColumnDef> columns = new ArrayList<>();
            for (Map<String, Object> c : Json.objects(s, "columns")) {
                String cname = Json.str(c, "name");
                if (cname == null) continue;
                columns.add(new ColumnDef(cname, Json.strings(c, "sample_values")));
            }
            parsed.put(name, new StreamDef(name, columns));
        }
        streams.clear();
        streams.putAll(parsed);
    }

    /** 构造导出端点 URL；baseUrl 末尾斜杠归一化，数据集名做 URL 编码。 */
    private String endpoint() {
        String b = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        return b + "/api/v1/export-schema?dataset=" + URLEncoder.encode(dataset, StandardCharsets.UTF_8);
    }

    /** 诊断展示：只显示数据集名，不显示 baseUrl 与 token。 */
    @Override
    public String toString() {
        return "RestSource{dataset=" + dataset + ", streams=" + streams.size() + "}";
    }
}
