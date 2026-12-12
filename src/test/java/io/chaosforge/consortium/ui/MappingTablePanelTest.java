package io.chaosforge.consortium.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.common.Dtos;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 映射确认表测试：三动作、批量边界、游标闸门、依据展开。 */
class MappingTablePanelTest {

    private MappingTablePanel panel;

    @BeforeEach
    void setUp() {
        panel = new MappingTablePanel();
        List<MappingTablePanel.MappingItem> rows = List.of(
                new MappingTablePanel.MappingItem("PAT_ID", "P0001", "patient_id", "0.95",
                        "字典 fieldCodes + 样例一致", false),
                new MappingTablePanel.MappingItem("BIRTH", "19900101", "birth_date", "0.80",
                        "模型建议 + 样例", true, List.of("birth_date", "visit_date"),
                        "19900101", "出生日期", "v3"),
                new MappingTablePanel.MappingItem("MEMO", "无", "remark", "0.40", "", false),
                new MappingTablePanel.MappingItem("KSBH", "12345", "card_no", "0.88",
                        "编码规则 + 字典定义", false));
        panel.setRows(rows);
    }

    @Test
    void confirmRejectOverrideThreeActions() {
        assertTrue(panel.confirmRow(0, "工程师甲"));
        assertEquals(MappingTablePanel.Status.CONFIRMED, panel.rows().get(0).status());
        assertEquals("工程师甲", panel.rows().get(0).operator());

        assertTrue(panel.rejectRow(1, "工程师甲"));
        assertEquals(MappingTablePanel.Status.REJECTED, panel.rows().get(1).status());

        assertTrue(panel.overrideRow(3, "工程师乙", "medical_card_no"));
        assertEquals("medical_card_no", panel.rows().get(3).effectiveField());
        assertEquals(MappingTablePanel.Status.CONFIRMED, panel.rows().get(3).status());

        assertFalse(panel.confirmRow(2, "工程师甲"), "依据缺失不允许确认");
        assertFalse(panel.confirmRow(99, "工程师甲"), "越界行号应返回 false");
    }

    @Test
    void batchConfirmExcludesAmbiguousAndNoBasisRows() {
        assertEquals(List.of(0, 3), panel.batchConfirmableRows());
        assertEquals(2, panel.batchConfirm("批处理"));
        assertEquals(MappingTablePanel.Status.CONFIRMED, panel.rows().get(0).status());
        assertEquals(MappingTablePanel.Status.CONFIRMED, panel.rows().get(3).status());
        assertTrue(panel.rows().get(1).ambiguous());
    }

    @Test
    void canCommitRequiresSelectedCursorAndAllRowsDisposed() {
        assertFalse(panel.canCommit(), "未选游标时投产不可用");
        panel.setCursorOptions(List.of(new Dtos.CursorOption(
                "seq", "BIGINT", true, 0.99, 1.0, "", 0.98)));
        assertTrue(panel.selectedCursor() != null);
        assertFalse(panel.canCommit(), "仍有未处置行");
        panel.confirmRow(0, "u");
        panel.choosePrimary(1, "u", "birth_date");
        panel.rejectRow(2, "u");
        panel.confirmRow(3, "u");
        assertTrue(panel.canCommit());
    }

    @Test
    void cursorOptionsShowSortBasisAndDictionaryOrderWarning() {
        Dtos.CursorOption warned = new Dtos.CursorOption(
                "code", "VARCHAR", false, 0.80, 0.75, "字典序不等于时间序", 0.40);
        String text = MappingTablePanel.cursorOptionText(warned);
        assertTrue(text.contains("单调=否"), text);
        assertTrue(text.contains("非空率=0.80"), text);
        assertTrue(text.contains("唯一率=0.75"), text);
        assertTrue(text.contains("排序得分=0.40"), text);
        assertTrue(text.contains("字典序不等于时间序"), text);

        Dtos.CursorOption safe = new Dtos.CursorOption(
                "seq", "BIGINT", true, 1.0, 1.0, "", 0.99);
        assertTrue(MappingTablePanel.cursorOptionText(safe).contains("注意：字典序不等于时间序"));
        panel.setCursorOptions(List.of(safe, warned));
        assertEquals(2, panel.cursorOptions().size());
    }

    @Test
    void basisTextExpandsEvidenceDefinitionAndVersion() {
        String text = panel.basisText(1);
        assertTrue(text.contains("样例值：19900101"), text);
        assertTrue(text.contains("字典定义：出生日期"), text);
        assertTrue(text.contains("字典版本：v3"), text);
        assertTrue(text.contains("候选：birth_date / visit_date"), text);
        assertEquals("", panel.basisText(99));
    }

    @Test
    void ambiguousRowActionsAndConversions() {
        assertTrue(panel.choosePrimary(1, "u", "birth_date"));
        assertEquals("birth_date", panel.rows().get(1).primaryField());
        assertTrue(panel.markSecondary(1, "u", "birth_date", List.of("visit_date")));
        assertEquals(List.of("visit_date"), panel.rows().get(1).secondaryFields());

        panel.setConversions(List.of("类型", "格式", "字符集", "编码"));
        assertEquals(4, panel.conversionCount());
        assertTrue(panel.confirmConversion(1));
        assertTrue(panel.conversionConfirmed(1));
        assertFalse(panel.conversionConfirmed(2));
        assertFalse(panel.confirmConversion(99));
    }
}
