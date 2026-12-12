package io.chaosforge.consortium.model;

import io.chaosforge.consortium.common.Dtos.ModelAuditEntry;
import io.chaosforge.consortium.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 模型调用审计：每次调用都能回答"这次调用是干什么的、耗时多少、结果被采纳没有、
 * 被哪条规则否决、为什么否决"。
 *
 * <p>写入策略为**只增不改**（APPEND + CREATE），一行一个 JSON 对象，逐字节可复现。
 * 审计条目不落敏感内容：只记 purpose、requestHash（SHA-256 摘要）、latencyMs、
 * accepted、rejectReason、degraded，绝不写 api_key、完整样例值与患者可识别明细。
 *
 * <p>审计与业务状态解耦：写入失败（磁盘满/权限不足）只向 stderr 记一条告警（AU-001），
 * 不抛异常、不中断同步主流程。
 */
public final class ModelCallAudit {

    /** 审计写入失败告警使用的错误码。 */
    public static final String AUDIT_ERROR_CODE = "AU-001";

    /**
     * 追加一条审计记录（只增不改）。
     *
     * <p>写失败不抛异常，告警到 stderr 后主流程继续。
     *
     * @param entry     审计条目（不含敏感内容）
     * @param auditFile 审计文件路径（如 audit/audit.jsonl）
     */
    public void record(ModelAuditEntry entry, Path auditFile) {
        if (entry == null || auditFile == null) return;
        try {
            if (auditFile.getParent() != null) Files.createDirectories(auditFile.getParent());
            String line = toLine(entry);
            Files.writeString(auditFile, line + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception e) {
            System.err.println("[" + AUDIT_ERROR_CODE + "] " + io.chaosforge.consortium.util.Errors.message(AUDIT_ERROR_CODE)
                    + "：" + e.getClass().getSimpleName());
        }
    }

    /**
     * 逐行读取全部审计记录（保持写入顺序）。
     *
     * <p>文件不存在返回空列表；读取失败告警到 stderr 并返回空列表，不抛异常。
     *
     * @param auditFile 审计文件路径
     * @return 按写入顺序排列的审计条目
     */
    public List<ModelAuditEntry> readAll(Path auditFile) {
        List<ModelAuditEntry> out = new ArrayList<>();
        if (auditFile == null || !Files.exists(auditFile)) return out;
        try {
            List<String> lines = Files.readAllLines(auditFile, StandardCharsets.UTF_8);
            for (String line : lines) {
                if (line == null || line.isBlank()) continue;
                try {
                    out.add(fromLine(line));
                } catch (RuntimeException ignored) {
                    // 单行损坏不影响其余记录：跳过该行，保持"审计失败不中断主流程"的纪律
                }
            }
        } catch (IOException e) {
            System.err.println("[" + AUDIT_ERROR_CODE + "] " + io.chaosforge.consortium.util.Errors.message(AUDIT_ERROR_CODE)
                    + "：" + e.getClass().getSimpleName());
        }
        return out;
    }

    /** 把审计条目序列化为单行紧凑 JSON（只含六个非敏感字段）。 */
    private static String toLine(ModelAuditEntry e) {
        Map<String, Object> m = Json.obj();
        m.put("purpose", nullToEmpty(e.purpose()));
        m.put("requestHash", nullToEmpty(e.requestHash()));
        m.put("latencyMs", e.latencyMs());
        m.put("accepted", e.accepted());
        m.put("rejectReason", nullToEmpty(e.rejectReason()));
        m.put("degraded", e.degraded());
        return Json.stringify(m);
    }

    /** 从单行 JSON 反序列化为审计条目。 */
    private static ModelAuditEntry fromLine(String line) {
        Map<String, Object> m = Json.parseObject(line);
        Object lv = m.get("latencyMs");
        long latency = 0;
        if (lv instanceof Number n) latency = n.longValue();
        else if (lv != null) {
            try { latency = Long.parseLong(String.valueOf(lv)); } catch (NumberFormatException ignored) { }
        }
        return new ModelAuditEntry(
                Json.str(m, "purpose", ""),
                Json.str(m, "requestHash", ""),
                latency,
                Json.bool(m, "accepted", false),
                Json.str(m, "rejectReason", ""),
                Json.bool(m, "degraded", false));
    }

    private static String nullToEmpty(String s) { return s == null ? "" : s; }
}
