package io.chaosforge.consortium.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.common.Dtos;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 失败清单测试：归因抽屉区分规则 / 模型归因、过滤逻辑、CSV 导出。 */
class FailureListPanelTest {

    private FailureListPanel panel;

    @BeforeEach
    void setUp() {
        panel = new FailureListPanel();
        Dtos.FailureRow rule = new Dtos.FailureRow(12, "visit_date", "20260101",
                "日期格式不符", "按 yyyyMMdd → yyyy-MM-dd 转换",
                Dtos.AttributionSource.RULE, "规则命中 SY-006", "");
        Dtos.FailureRow model = new Dtos.FailureRow(13, "ksbh", "12345",
                "编码位数不足", "补零至 8 位",
                Dtos.AttributionSource.MODEL, "原始报文：MODEL-RAW-139", "");
        panel.setFailures(List.of(
                FailureListPanel.FailureEntry.of(rule, "inst-A", "B-001"),
                FailureListPanel.FailureEntry.of(model, "inst-B", "B-002")));
    }

    @Test
    void drawerTextDistinguishesRuleAndModel() {
        String rule = panel.drawerText(0);
        assertTrue(rule.contains("规则归因"), rule);
        assertTrue(rule.contains("规则依据："), rule);
        assertTrue(rule.contains("受控校验结论："), rule);
        assertTrue(rule.contains("规则命中 SY-006"), rule);
        assertFalse(rule.contains("模型归因"), rule);

        String model = panel.drawerText(1);
        assertTrue(model.contains("模型归因"), model);
        assertTrue(model.contains("模型建议："), model);
        assertTrue(model.contains("原始报文：MODEL-RAW-139"), model);
        assertFalse(model.contains("规则归因"), model);
        assertEquals("", panel.drawerText(99));
    }

    @Test
    void filterByReasonInstitutionAndBatch() {
        assertEquals(2, panel.filteredRows().size());
        panel.setFilter("日期格式不符", "inst-A", "B-001");
        assertEquals(1, panel.filteredRows().size());
        assertEquals(12, panel.filteredRows().get(0).row().rowNo());
        panel.setFilter("编码位数不足", "inst-A", "B-001");
        assertEquals(0, panel.filteredRows().size());
        panel.setFilter("全部", "全部", "全部");
        assertEquals(2, panel.filteredRows().size());
    }

    @Test
    void csvExportsContainHeadersAndRows() {
        String failure = FailureListPanel.toFailureCsv(
                panel.filteredRows().stream().map(FailureListPanel.FailureEntry::row).toList());
        assertTrue(failure.contains("源行号,问题列,原值,问题类别,整改建议,归因来源,原始报文,处置状态"),
                failure);
        assertTrue(failure.contains("20260101"), failure);
        assertTrue(failure.contains("MODEL"), failure);
        String remediation = FailureListPanel.toRemediationCsv(
                panel.filteredRows().stream().map(FailureListPanel.FailureEntry::row).toList());
        assertTrue(remediation.contains("源行号,问题列,原值,问题类别,整改建议,处置状态"),
                remediation);
        assertTrue(remediation.contains("补零至 8 位"), remediation);
    }

    @Test
    void disposeInHeadlessDoesNotMutate() {
        assertFalse(panel.dispose(0, "确认整改", "工程师"), "无头环境确认不生效");
        assertEquals("", panel.filteredRows().get(0).row().disposition());
    }
}
