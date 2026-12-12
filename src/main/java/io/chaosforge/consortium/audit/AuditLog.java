package io.chaosforge.consortium.audit;

import io.chaosforge.consortium.common.Dtos.AuditEntry;
import io.chaosforge.consortium.util.Errors;
import io.chaosforge.consortium.util.Json;
import io.chaosforge.consortium.util.WorkDir;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 只增不改的审计台账（audit.jsonl）。
 *
 * <p>源产品（Airbyte source-asana）只有 TRACE 级别的错误信封，没有业务审计留痕；
 * <b>本类在源产品中无对应模块，属本项目新建能力</b>。
 *
 * <p>写入使用 {@code APPEND + CREATE}，绝不回读改写；读回顺序与写入顺序一致。
 * 写失败（磁盘满/权限不足等）只向 stderr 告警（AU-001），不抛异常阻断主流程。
 */
public final class AuditLog {

    /** 审计条目在 JSONL 中的键名（固定，便于反查）。 */
    public static final String K_AT = "at";
    public static final String K_OPERATOR = "operator";
    public static final String K_OBJECT_TYPE = "object_type";
    public static final String K_OBJECT_ID = "object_id";
    public static final String K_ACTION = "action";
    public static final String K_RESULT = "result_summary";

    /** 追加一条审计；写失败不阻断主流程。 */
    public void append(AuditEntry e, WorkDir wd) {
        if (e == null || wd == null) return;
        Path file = wd.auditFile();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(K_AT, e.at() == null ? "" : e.at());
        m.put(K_OPERATOR, e.operator() == null ? "" : e.operator());
        m.put(K_OBJECT_TYPE, e.objectType() == null ? "" : e.objectType());
        m.put(K_OBJECT_ID, e.objectId() == null ? "" : e.objectId());
        m.put(K_ACTION, e.action() == null ? "" : e.action());
        m.put(K_RESULT, e.resultSummary() == null ? "" : e.resultSummary());
        String line = Json.stringify(m) + "\n";
        try {
            Path parent = file.getParent();
            if (parent != null) Files.createDirectories(parent);
            Files.writeString(file, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            System.err.println(Errors.message("AU-001") + "：审计写入失败（" + file
                    + "），主流程继续：" + ex.getMessage());
        }
    }

    /** 顺序读回全部审计条目；文件不存在返回空列表。 */
    public List<AuditEntry> readAll(WorkDir wd) {
        List<AuditEntry> out = new ArrayList<>();
        if (wd == null) return out;
        Path file = wd.auditFile();
        if (!Files.isRegularFile(file)) return out;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                try {
                    Map<String, Object> m = Json.parseObject(line);
                    out.add(new AuditEntry(
                            Json.str(m, K_AT, ""), Json.str(m, K_OPERATOR, ""),
                            Json.str(m, K_OBJECT_TYPE, ""), Json.str(m, K_OBJECT_ID, ""),
                            Json.str(m, K_ACTION, ""), Json.str(m, K_RESULT, "")));
                } catch (RuntimeException bad) {
                    System.err.println(Errors.message("AU-001") + "：跳过损坏的审计行：" + bad.getMessage());
                }
            }
        } catch (IOException ex) {
            System.err.println(Errors.message("AU-001") + "：审计读取失败（" + file
                    + "）：" + ex.getMessage());
        }
        return out;
    }
}
