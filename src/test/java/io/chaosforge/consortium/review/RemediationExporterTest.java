package io.chaosforge.consortium.review;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.common.Dtos.AttributionSource;
import io.chaosforge.consortium.common.Dtos.FailureRow;
import io.chaosforge.consortium.util.Csv;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 整改清单导出测试：业务列名表头、导出行数一致、CSV 转义可无损回读。
 *
 * <p>《接入整改清单》导出在源产品中无对应模块，属本项目新建能力。
 */
class RemediationExporterTest {

    private static FailureRow row() {
        return new FailureRow(7, "备注", "含,逗号和\"引号\"\n换行", "LENGTH_EXCEEDED",
                "请核实长度后重传", AttributionSource.RULE, "原始,message\n第二行", "待确认");
    }

    @Test
    void remediationHeaderUsesBusinessColumnNames() {
        String csv = RemediationExporter.toRemediationCsv(List.of(row()));
        Csv.Table table = Csv.parseTable(csv, ',');
        assertEquals(List.of("源行号", "问题列", "原值", "问题类别", "整改建议", "处置状态"), table.header());
        assertFalse(csv.contains("rowNo"));
        assertFalse(csv.contains("reasonCategory"));
        assertFalse(csv.contains("sourceValue"));
    }

    @Test
    void exportedRowCountMatchesFailureList() {
        List<FailureRow> rows = List.of(row(), row(), row());
        assertEquals(3, Csv.parseTable(RemediationExporter.toRemediationCsv(rows), ',').rows().size());
        assertEquals(3, Csv.parseTable(RemediationExporter.toFailureCsv(rows), ',').rows().size());
        assertEquals(0, Csv.parseTable(RemediationExporter.toRemediationCsv(List.of()), ',').rows().size());
    }

    @Test
    void csvEscapingRoundTrips() {
        Csv.Table table = Csv.parseTable(RemediationExporter.toRemediationCsv(List.of(row())), ',');
        assertEquals("7", table.cell(0, 0));
        assertEquals("备注", table.cell(0, 1));
        assertEquals("含,逗号和\"引号\"\n换行", table.cell(0, 2));
        assertEquals("LENGTH_EXCEEDED", table.cell(0, 3));
        assertEquals("待确认", table.cell(0, 5));

        Csv.Table detail = Csv.parseTable(RemediationExporter.toFailureCsv(List.of(row())), ',');
        assertTrue(detail.header().contains("归因来源"));
        assertTrue(detail.header().contains("原始报文"));
        assertEquals("RULE", detail.cell(0, 5));
        assertEquals("原始,message\n第二行", detail.cell(0, 6));
    }
}
