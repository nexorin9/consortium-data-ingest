package io.chaosforge.consortium.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.util.Errors;
import org.junit.jupiter.api.Test;

/** 确认对话框文案测试：破坏性操作文案包含影响范围 / 行数 / 机构 / 批次，不实际弹窗。 */
class ConfirmDialogTest {

    @Test
    void destructiveTextContainsScopeRowsAndErrorCode() {
        String text = ConfirmDialog.buildDestructiveText("机构 A / 批次 B-2026", 12);
        assertTrue(text.contains("机构 A / 批次 B-2026"), text);
        assertTrue(text.contains("12 行"), text);
        assertTrue(text.contains("不可撤销"), text);
        assertTrue(text.contains(Errors.message("SY-009")), text);
    }

    @Test
    void destructiveTextHandlesNullAndNegativeRows() {
        String text = ConfirmDialog.buildDestructiveText(null, -3);
        assertTrue(text.contains("未指定"), text);
        assertTrue(text.contains("0 行"), text);
    }

    @Test
    void normalTextUsesGivenErrorCode() {
        String text = ConfirmDialog.buildText("批次 B-001", 30, "SY-010");
        assertTrue(text.contains("批次 B-001"), text);
        assertTrue(text.contains("30 行"), text);
        assertTrue(text.contains(Errors.message("SY-010")), text);
    }

    @Test
    void headlessConfirmDoesNotThrow() {
        // 无头环境安全返回 false，不尝试创建对话框。
        assertFalse(ConfirmDialog.confirm(null, "标题", "明细"));
        assertFalse(ConfirmDialog.confirmDestructive(null, "标题", "明细"));
    }
}
