package io.chaosforge.consortium.review;

import io.chaosforge.consortium.common.Dtos.AttributionSource;
import io.chaosforge.consortium.common.Dtos.FailureRow;
import io.chaosforge.consortium.common.Dtos.RejectedRecord;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 失败清单构建：把网关回执中的拒收记录逐条转为 {@link FailureRow}。
 *
 * <p>源产品（Airbyte source-asana）只有统一错误信封 {@code message + stack_trace}，
 * 没有"失败清单"概念；<b>本类在源产品中无对应模块，属本项目新建能力</b>。
 *
 * <p>硬约束：清单行数严格等于回执拒收数，不折叠重复行、不吞掉空值；
 * 每行保留原始 message，且归因只产生初稿（处置状态恒为"待确认"）。
 */
public final class FailureList {

    /** 归因初稿的处置状态：人工确认前不改变任何处置。 */
    public static final String PENDING = "待确认";

    private FailureList() {}

    /** 源值索引键：行号与列名组合，避免同名列跨行串值。 */
    public static String key(int rowNo, String field) {
        return rowNo + "#" + (field == null ? "" : field);
    }

    /** 仅用规则归因构建清单（无模型请求）。 */
    public static List<FailureRow> build(List<RejectedRecord> rejects) {
        return build(rejects, null, Map.of());
    }

    /** 使用指定归因引擎构建清单；传入 {@code null} 表示只走规则。 */
    public static List<FailureRow> build(List<RejectedRecord> rejects, AttributionEngine engine) {
        return build(rejects, engine, Map.of());
    }

    /**
     * 完整构建：源值按 {@link #key(int, String)} 索引提供，未提供时保留空串（不臆造值）。
     *
     * @param rejects      网关回执拒收记录（一行一条，不折叠）
     * @param engine       归因引擎；null 表示纯规则归因
     * @param sourceValues 行号+列名到源值的映射，可为 null
     * @return 与 rejects 等长、同序的失败清单
     */
    public static List<FailureRow> build(List<RejectedRecord> rejects, AttributionEngine engine,
                                         Map<String, String> sourceValues) {
        List<FailureRow> out = new ArrayList<>();
        if (rejects == null || rejects.isEmpty()) return out;
        AttributionEngine e = engine == null ? new AttributionEngine(null) : engine;
        for (RejectedRecord r : rejects) {
            if (r == null) continue;
            String value = sourceValues == null ? "" : sourceValues.getOrDefault(key(r.index(), r.field()), "");
            out.add(e.attribute(r, value));
        }
        return out;
    }

    /**
     * 按拒收原因码集合构建清单（用于只有原因码分布、没有逐行报文的场景）。
     * 集合若为 {@link LinkedHashSet} 则输出顺序稳定。
     */
    public static List<FailureRow> from(Set<String> rejectionCodes) {
        List<RejectedRecord> synthetic = new ArrayList<>();
        if (rejectionCodes != null) {
            int i = 1;
            for (String code : rejectionCodes) {
                synthetic.add(new RejectedRecord(i++, "未知列", code, code == null ? "" : code));
            }
        }
        return build(synthetic);
    }

    /** 清单中待确认的条目数（处置前统计口径）。 */
    public static long pendingCount(List<FailureRow> rows) {
        if (rows == null) return 0;
        return rows.stream().filter(r -> PENDING.equals(r.disposition())).count();
    }

    /** 清单中各类归因的数量分布（键为受控枚举名，顺序固定）。 */
    public static Map<String, Integer> distribution(List<FailureRow> rows) {
        Map<String, Integer> out = new java.util.LinkedHashMap<>();
        for (RejectReason reason : RejectReason.values()) out.put(reason.name(), 0);
        out.put(AttributionSource.RULE.name(), 0);
        out.put(AttributionSource.MODEL.name(), 0);
        if (rows != null) {
            for (FailureRow r : rows) {
                out.merge(r.reasonCategory(), 1, Integer::sum);
                out.merge(r.source().name(), 1, Integer::sum);
            }
        }
        return out;
    }
}
