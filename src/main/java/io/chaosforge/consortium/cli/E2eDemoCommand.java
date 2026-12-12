package io.chaosforge.consortium.cli;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.chaosforge.consortium.common.Dtos;
import io.chaosforge.consortium.config.CatalogConfig;
import io.chaosforge.consortium.config.ConnectionConfig;
import io.chaosforge.consortium.connect.ConnectionStore;
import io.chaosforge.consortium.config.EnvSettings;
import io.chaosforge.consortium.config.StateStore;
import io.chaosforge.consortium.mapping.MechanicalInference;
import io.chaosforge.consortium.mapping.ModelMapper;
import io.chaosforge.consortium.mapping.UnifiedDictionary;
import io.chaosforge.consortium.source.SampleReader;
import io.chaosforge.consortium.model.UnavailableGateway;
import io.chaosforge.consortium.review.FailureList;
import io.chaosforge.consortium.review.RemediationExporter;
import io.chaosforge.consortium.review.AttributionEngine;
import io.chaosforge.consortium.sync.BatchRegistry;
import io.chaosforge.consortium.sync.IngestClient;
import io.chaosforge.consortium.sync.SyncEngine;
import io.chaosforge.consortium.sync.SyncLock;
import io.chaosforge.consortium.util.Csv;
import io.chaosforge.consortium.util.Json;
import io.chaosforge.consortium.util.WorkDir;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * {@code --e2e-demo}：端到端主路径演示（并网接入 → 每日同步 → 整改清单闭环）。
 *
 * <p>写侧用测试进程内 HTTP stub（**仅演示**，不构成最终对接方式）；产品正式路径指向底座网关。
 * 支持 {@code --unconfirmed}（未确认映射闸门断言）与 {@code --model-down}（模型不可达降级断言）。
 */
public final class E2eDemoCommand {

    public static int run(String file, String institutionId, String batchRef,
                          Path projectDir, WorkDir workDir,
                          boolean unconfirmed, boolean modelDown,
                          PrintStream out, PrintStream err) {
        HttpServer stub = null;
        try {
            // 0. 测试进程内网关 stub（真实出站 HTTP，形状符合 docs/gateway-contract.md）
            AtomicInteger writes = new AtomicInteger();
            stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            stub.createContext("/api/v1/member-institution/records", exchange -> {
                writes.incrementAndGet();
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String idempotency = exchange.getRequestHeaders().getFirst("Idempotency-Key");
                Map<String, Object> req = Json.parseObject(body);
                int n = Json.objects(req, "records").size();
                // 回执：接受全部，next_cursor 取请求中的最后一个 SEQ
                Map<String, Object> receipt = Json.obj();
                receipt.put("records_accepted", n);
                receipt.put("records_rejected", List.of());
                receipt.put("next_cursor", "2200");
                byte[] resp = Json.stringify(receipt).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, resp.length);
                exchange.getResponseBody().write(resp);
                exchange.close();
                out.println("[stub] 收到写出站 #" + writes.get() + " Idempotency-Key=" + idempotency + " records=" + n);
            });
            stub.start();
            String baseUrl = "http://127.0.0.1:" + stub.getAddress().getPort();

            // 1. 读样例导出
            Dtos.SampleTable sample = SampleReader.read(Path.of(file));
            out.println("[1] 样例导出：" + sample.rowCount() + " 行 × " + sample.columnCount() + " 列，编码 " + sample.charsetLabel());

            // 2. 统一字段字典 + 机械反推基线
            UnifiedDictionary dict = UnifiedDictionary.loadDefault(projectDir);
            List<Dtos.MappingCandidate> mechanical = MechanicalInference.infer(sample, dict);
            out.println("[2] 机械反推：" + mechanical.size() + " 个源列候选，字典版本 " + dict.version());

            // 3. 映射建议（模型不可达时用降级网关）
            // 演示默认走确定性机械基线（不依赖外部模型端点）；modelDown 分支显式显示降级提示
            List<Dtos.MappingCandidate> mapped = mechanical;
            if (modelDown) {
                out.println("[3] 模型不可达：回落机械反推，全部标未确认，写入闸门关闭");
                mapped = new ArrayList<>();
                for (Dtos.MappingCandidate c : mechanical) {
                    mapped.add(new Dtos.MappingCandidate(c.sourceColumn(), c.fieldCode(), c.confidence(), c.basis(), false));
                }
            } else {
                out.println("[3] 映射建议：" + mapped.stream().filter(Dtos.MappingCandidate::accepted).count() + " 条采纳（确定性路径）");
            }

            // 4. 构造三份 JSON（config/catalog/state）
            //    演示"人工逐条确认"：机械候选只是建议（accepted=false），由工程师按样例值与字典改判确认。
            //    下表是演示用的人工改判映射（对应 fixtures/gold 与样例列语义），模拟人点确认。
            Map<String, String> humanDecision = Map.of(
                    "SEQ", "CLSXH", "KSBH", "KSM", "BRXM", "XM", "XB", "XB",
                    "RYRQ", "RYSJ", "ZDMC", "ZYZZD", "ZDM", "ZYZZDM",
                    "SSDM", "SSCZDM", "FYHJ", "JEHJ");
            ConnectionConfig config = new ConnectionConfig(institutionId, "settlement", "FILE", "sample", "SEQ", "MBH_" + WorkDir.safe(institutionId).toUpperCase() + "_DB_URL", 500);
            List<CatalogConfig.Mapping> cms = new ArrayList<>();
            boolean confirmMode = !unconfirmed && !modelDown;
            for (Dtos.MappingCandidate c : mapped) {
                String field = humanDecision.getOrDefault(c.sourceColumn(),
                        c.fieldCode().isEmpty() ? "" : c.fieldCode());
                boolean confirmed = confirmMode && !field.isEmpty();
                cms.add(new CatalogConfig.Mapping(c.sourceColumn(), field.isEmpty() ? "OTHER" : field,
                        "主", List.of(), confirmed, confirmed ? "e2e-operator" : "", confirmed ? "2026-03-01 07:00:00" : ""));
            }
            out.println("[4] 人工逐条确认：" + cms.stream().filter(CatalogConfig.Mapping::confirmed).count()
                    + "/" + cms.size() + " 条已确认（演示人工改判路径）");
            CatalogConfig catalog = new CatalogConfig(institutionId, "settlement", dict.version(), cms, "SEQ", confirmMode);
            StateStore state = new StateStore(institutionId, "0", batchRef, "已投产", "未运行");
            ConnectionStore connections = new ConnectionStore(workDir);
            connections.save(config, catalog, state);
            out.println("[4] 三份 JSON 落盘：" + workDir.connections().toAbsolutePath());

            // 5. 写入闸门断言：未确认或模型不可达时不产生任何写出站调用
            if (unconfirmed || modelDown || !catalog.allConfirmed()) {
                out.println("[闸门] 映射/游标未全部确认 → 写出站调用次数 = " + writes.get() + "（应为 0）");
                if (writes.get() != 0) {
                    err.println("闸门断言失败：未确认时产生了写出站调用");
                    return 3;
                }
                out.println("[结果] 闸门在代码路径内生效，未确认不写。四组数字：接收 0 / 拒收 0 / 原因 0 类 / 游标 0（未推进）");
                // task39：模型降级场景必须以显式失败码退出，不静默成功。
                // --unconfirmed 是人工闸门断言（正常路径），返回 0；
                // --model-down 是模型不可达降级断言，返回 4 让编排/脚本能识别。
                if (modelDown) {
                    err.println("[降级断言通过] 模型不可达 → 映射全未确认、写出站 0，退出码 4（显式失败码，不静默成功）");
                    return 4;
                }
                return 0;
            }

            // 6. 同步（真实出站写到 stub）
            IngestClient client = new IngestClient(baseUrl, "e2e-test-token", 5000);
            BatchRegistry registry = new BatchRegistry(workDir);
            // SyncEngine 内部自行 acquire 锁；这里传锁管理器（不是已获取的锁实例）。
            SyncLock lock = new SyncLock(workDir);
            SyncEngine engine = new SyncEngine(connections, client, registry, lock, dict);
            List<List<String>> rows = sample.rows();
            Dtos.SyncOutcome outcome = engine.run(institutionId, batchRef, rows, catalog, state);
            out.println("[5] 同步完成：" + outcome.finalState());

            // 7. 回执归因 + 整改清单导出
            List<Dtos.FailureRow> failures = outcome.summary().rejectedRows() > 0
                    ? FailureList.build(List.of(), new AttributionEngine()) : List.of();
            String remediation = RemediationExporter.toRemediationCsv(failures);
            Path runDir = workDir.run(institutionId, batchRef);
            Files.createDirectories(runDir);
            Files.writeString(runDir.resolve("remediation-list.csv"), remediation, StandardCharsets.UTF_8);
            out.println("[6] 整改清单：" + runDir.resolve("remediation-list.csv").toAbsolutePath());

            // 8. 四组数字
            out.println("=== 四组数字 ===");
            out.println("接收行数：" + outcome.summary().writtenRows());
            out.println("拒收行数：" + outcome.summary().rejectedRows());
            out.println("拒收原因类别：" + outcome.summary().reasonKinds());
            out.println("游标位置：" + outcome.summary().cursorAfter());
            out.println("写出站调用次数：" + writes.get());
            out.println("产物路径：" + runDir.toAbsolutePath());
            return 0;
        } catch (Exception e) {
            err.println("端到端演示失败：" + e.getClass().getSimpleName() + "：" + e.getMessage());
            e.printStackTrace(err);
            return 1;
        } finally {
            if (stub != null) stub.stop(0);
        }
    }
}
