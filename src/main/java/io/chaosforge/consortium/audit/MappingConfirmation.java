package io.chaosforge.consortium.audit;

import io.chaosforge.consortium.common.Dtos.AuditEntry;
import io.chaosforge.consortium.util.WorkDir;
import java.util.ArrayList;
import java.util.List;

/**
 * 三类确认（字段映射/增量游标/编码转换）与驳回的逐条留痕。
 *
 * <p>源产品（Airbyte source-asana）没有"人工确认留痕"这一层；
 * <b>本类在源产品中无对应模块，属本项目新建能力</b>。
 *
 * <p>每条记录都写进 {@link AuditLog}：谁、何时、哪一列、采纳模型建议还是人工改写、
 * 以及决定内容（含驳回理由）。确认动作与驳回动作共用同一入口，
 * 由 {@code decision} 描述结果，不另建第二套账。
 */
public final class MappingConfirmation {

    /** 字段映射确认。 */
    public static final String KIND_MAPPING = "字段映射";
    /** 增量游标确认。 */
    public static final String KIND_CURSOR = "增量游标";
    /** 编码转换确认。 */
    public static final String KIND_CONVERSION = "编码转换";

    private static final String OBJECT_TYPE = "确认留痕";

    private final AuditLog audit = new AuditLog();

    /** 留痕：{@code adoptedModel=true} 表示采纳模型建议，false 表示人工改写或驳回。 */
    public void record(String kind, String column, String decision, boolean adoptedModel,
                       String operator, String at, WorkDir wd) {
        if (kind == null || kind.isBlank()) {
            throw new IllegalArgumentException("确认类型为空");
        }
        String source = adoptedModel ? "采纳模型建议" : "人工改写";
        String summary = "决定=" + (decision == null ? "" : decision) + "；来源=" + source;
        audit.append(new AuditEntry(at, operator, OBJECT_TYPE,
                column == null ? "" : column, kind, summary), wd);
    }

    /** 只回读确认类留痕（按写入顺序）。 */
    public List<AuditEntry> history(WorkDir wd) {
        List<AuditEntry> out = new ArrayList<>();
        for (AuditEntry e : audit.readAll(wd)) {
            if (OBJECT_TYPE.equals(e.objectType())) out.add(e);
        }
        return out;
    }
}
