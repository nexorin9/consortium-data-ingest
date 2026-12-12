package io.chaosforge.consortium.review;

import io.chaosforge.consortium.common.Dtos.FailureRow;
import io.chaosforge.consortium.util.Csv;
import java.util.ArrayList;
import java.util.List;

/**
 * 《接入整改清单》与失败清单的 CSV 导出。
 *
 * <p>源产品（Airbyte source-asana）没有"整改清单"导出能力；
 * <b>本类在源产品中无对应模块，属本项目新建能力</b>。
 *
 * <p>整改清单的表头使用成员单位看得懂的业务列名（源行号/问题列/原值/问题类别/
 * 整改建议/处置状态），不暴露 {@code rowNo}、{@code reasonCategory} 等内部字段名。
 * 导出行数与清单行数严格一致；CSV 转义交给 {@link Csv#escape(String, char)}，
 * 含逗号、引号、换行的字段可无损回读。
 */
public final class RemediationExporter {

    /** 整改清单业务表头。 */
    public static final List<String> REMEDIATION_HEADER = List.of(
            "源行号", "问题列", "原值", "问题类别", "整改建议", "处置状态");

    /** 失败清单表头（比整改清单多归因来源与原始报文，供内部复核）。 */
    public static final List<String> FAILURE_HEADER = List.of(
            "源行号", "问题列", "原值", "问题类别", "整改建议", "归因来源", "原始报文", "处置状态");

    private RemediationExporter() {}

    /** 导出成员单位版《接入整改清单》：一行一个失败行，表头为业务列名。 */
    public static String toRemediationCsv(List<FailureRow> rows) {
        return render(REMEDIATION_HEADER, rows, false);
    }

    /** 导出内部失败清单：在整改清单基础上保留归因来源与原始 message。 */
    public static String toFailureCsv(List<FailureRow> rows) {
        return render(FAILURE_HEADER, rows, true);
    }

    private static String render(List<String> header, List<FailureRow> rows, boolean detail) {
        StringBuilder sb = new StringBuilder();
        sb.append(Csv.line(header, ',')).append('\n');
        if (rows == null) return sb.toString();
        for (FailureRow r : rows) {
            if (r == null) continue;
            List<String> fields = new ArrayList<>();
            fields.add(String.valueOf(r.rowNo()));
            fields.add(r.column());
            fields.add(r.sourceValue());
            fields.add(r.reasonCategory());
            fields.add(r.suggestion());
            if (detail) {
                fields.add(r.source() == null ? "" : r.source().name());
                fields.add(r.rawMessage());
            }
            fields.add(r.disposition());
            sb.append(Csv.line(fields, ',')).append('\n');
        }
        return sb.toString();
    }
}
