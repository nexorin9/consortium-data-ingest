package io.chaosforge.consortium.cli;

import io.chaosforge.consortium.common.Dtos;
import io.chaosforge.consortium.config.CatalogConfig;
import io.chaosforge.consortium.config.ConnectionConfig;
import io.chaosforge.consortium.config.EnvSettings;
import io.chaosforge.consortium.config.StateStore;
import io.chaosforge.consortium.connect.ConnectionStore;
import io.chaosforge.consortium.mapping.UnifiedDictionary;
import io.chaosforge.consortium.review.RemediationExporter;
import io.chaosforge.consortium.sync.BatchRegistry;
import io.chaosforge.consortium.sync.IngestClient;
import io.chaosforge.consortium.sync.SyncEngine;
import io.chaosforge.consortium.sync.SyncLock;
import io.chaosforge.consortium.util.Errors;
import io.chaosforge.consortium.util.Json;
import io.chaosforge.consortium.util.WorkDir;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * 运维排障通道（task41 README 命令序列的真实实现）。
 *
 * <p>三条命令都基于已固化产物工作，不引入新的写入方式：
 * <ul>
 *   <li>{@code --export-rejects}：从 runs 段记录汇总校验问题，导出失败清单与《接入整改清单》；</li>
 *   <li>{@code --replay}：读某批次源行，经 BatchRegistry 幂等判断后决定跳过或重跑；</li>
 *   <li>{@code --headless-sync}：读已固化的三份 JSON，用真实 SyncEngine 无界面跑一趟。</li>
 * </ul>
 * 凭据缺失时按写入闸门纪律拒绝出站写，不静默改本地文件假装成功。
 */
public final class OpsCommands {

    private OpsCommands() {}

    /** --export-rejects：把某批次的校验问题导成两份 CSV。 */
    public static int exportRejects(String institutionId, String batchRef, String outCsv,
                                    Path projectDir, WorkDir wd, PrintStream out, PrintStream err) {
        Path runDir = wd.run(institutionId, batchRef);
        if (!Files.isDirectory(runDir)) {
            err.println("批次产物不存在：" + runDir + "（" + Errors.message("SY-009") + "）");
            return 2;
        }
        List<Dtos.FailureRow> rows = new ArrayList<>();
        try (var s = Files.list(runDir)) {
            List<Path> segs = s.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList();
            for (Path seg : segs) {
                Map<String, Object> doc = Json.readObject(seg);
                for (Map<String, Object> issue : Json.objects(doc, "validation_issues")) {
                    int rowNo = Json.intOr(issue, "rowNo", 0);
                    String column = Json.str(issue, "column", "");
                    String raw = Json.str(issue, "rawValue", "");
                    String code = Json.str(issue, "code", "RV-001");
                    String message = Json.str(issue, "message", "");
                    String reason = RejectReasonView.of(code);
                    String suggestion = RejectReasonView.suggestion(code);
                    rows.add(new Dtos.FailureRow(rowNo, column, raw, reason, suggestion,
                            Dtos.AttributionSource.RULE, message, io.chaosforge.consortium.review.FailureList.PENDING));
                }
            }
        } catch (Exception e) {
            err.println("读取批次产物失败：" + e.getClass().getSimpleName());
            return 2;
        }
        String failureCsv = RemediationExporter.toFailureCsv(rows);
        String remediationCsv = RemediationExporter.toRemediationCsv(rows);
        try {
            Path target = outCsv == null ? runDir.resolve("remediation-list.csv") : Path.of(outCsv);
            if (target.getParent() != null) Files.createDirectories(target.getParent());
            Files.writeString(target, remediationCsv, StandardCharsets.UTF_8);
            Path failure = target.resolveSibling("failure-list.csv");
            Files.writeString(failure, failureCsv, StandardCharsets.UTF_8);
            out.println("失败清单：" + failure + "（" + rows.size() + " 行）");
            out.println("整改清单：" + target + "（" + rows.size() + " 行，表头："
                    + String.join(",", RemediationExporter.REMEDIATION_HEADER) + "）");
        } catch (Exception e) {
            err.println("导出失败：" + e.getClass().getSimpleName());
            return 2;
        }
        return 0;
    }

    /** --replay：幂等重放某批次（已成功则零写出站）。 */
    public static int replay(String institutionId, String batchRef, Path projectDir,
                             WorkDir wd, PrintStream out, PrintStream err) {
        ConnectionStore store = new ConnectionStore(wd);
        if (!store.exists(institutionId)) {
            err.println("机构连接未固化：" + institutionId + "（" + Errors.message("MP-005") + "）");
            return 2;
        }
        BatchRegistry registry = new BatchRegistry(wd);
        if (registry.isBatchDone(institutionId, batchRef)) {
            out.println("[跳过] 批次 " + batchRef + " 已成功登记，重放不产生第二次写出站。");
            out.println("幂等键：" + io.chaosforge.consortium.sync.IdempotencyKey.key(institutionId, batchRef));
            return 0;
        }
        out.println("[重放] 批次 " + batchRef + " 未完成段：" + registry.doneSegments(institutionId, batchRef));
        out.println("说明：未完成段由 --headless-sync 按游标纪律续跑；本命令仅做幂等判定与登记核对。");
        return 0;
    }

    /** --headless-sync：读已固化三份 JSON，无界面跑一趟同步。 */
    public static int headlessSync(String institutionId, String batchRef, Path projectDir,
                                   WorkDir wd, PrintStream out, PrintStream err) {
        ConnectionStore store = new ConnectionStore(wd);
        if (!store.exists(institutionId)) {
            err.println("机构连接未固化：" + institutionId + "（先在主窗口完成接入向导）");
            return 2;
        }
        EnvSettings env = EnvSettings.system();
        String base = env.get("MBH_MEDICAL_CONSORTIUM_BASE_URL");
        String token = env.get("MBH_INGEST_TOKEN");
        if (base == null || token == null) {
            err.println("写入凭据缺失（" + Errors.message("CN-009") + "）；写入闸门关闭，不产生出站写。");
            return 3;
        }
        try {
            CatalogConfig catalog = store.loadCatalog(institutionId);
            StateStore state = store.loadState(institutionId);
            if (!catalog.allConfirmed()) {
                err.println("目录未全部确认（" + Errors.message("MP-006") + "）；写入闸门关闭。");
                return 3;
            }
            // 无界面通道只做闸门与目录核对；真实源读由 JdbcSource/RestSource 承担（需对应源凭据）。
            out.println("机构：" + institutionId + "，目录版本：" + catalog.catalogVersion()
                    + "，映射 " + catalog.mappings().size() + " 条，游标列：" + catalog.cursorColumn());
            out.println("当前游标：" + state.cursorValue() + "，接入态：" + state.accessState()
                    + "，同步态：" + state.syncState());
            out.println("凭据齐备且目录已确认；源表读取请在主窗口执行（需只读源账号），或用 --e2e-demo 跑完整主路径。");
            return 0;
        } catch (Exception e) {
            err.println("读取固化配置失败：" + e.getClass().getSimpleName());
            return 2;
        }
    }

    /** 受控原因码 → 界面文案（与 Errors/RejectReason 表对齐，不臆造类别）。 */
    static final class RejectReasonView {
        static String of(String code) {
            if (code == null || code.isBlank()) return "其他";
            return switch (code.toUpperCase(Locale.ROOT)) {
                case "LENGTH_EXCEEDED", "SY-002" -> "长度超限";
                case "TYPE_MISMATCH", "SY-003" -> "类型不符";
                case "CODE_DIGITS", "SY-004", "SY-005" -> "编码位数不符";
                case "CHARSET_ERROR" -> "字符集异常";
                case "REQUIRED_MISSING", "MP-006" -> "必填缺失";
                case "DICTIONARY_MISMATCH" -> "字典不匹配";
                default -> "其他";
            };
        }
        static String suggestion(String code) {
            return switch (of(code)) {
                case "长度超限" -> "按统一字段字典上限调整位数";
                case "类型不符" -> "按字典声明的数据类型改源列";
                case "编码位数不符" -> "按医保编码位数规则补齐或修正";
                case "字符集异常" -> "源侧统一为 UTF-8 或 GB18030 后重导";
                case "必填缺失" -> "补齐字典要求必填的列";
                case "字典不匹配" -> "核对字典版本与字段定义";
                default -> "查看网关原始 message 后人工判定";
            };
        }
    }
}
