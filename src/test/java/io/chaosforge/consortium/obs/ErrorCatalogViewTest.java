package io.chaosforge.consortium.obs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.util.Errors;
import org.junit.jupiter.api.Test;

/**
 * 错误码与界面文案一一对应（遍历 {@link Errors#all()}）。
 *
 * <p>错误码到用户文案的映射在源产品中无对应模块，属本项目新建能力。
 */
class ErrorCatalogViewTest {

    @Test
    void everyErrorCodeHasOneUiCopy() {
        assertEquals(Errors.all().size(), ErrorCatalogView.allUiTexts().size());
        for (String code : Errors.all().keySet()) {
            String text = ErrorCatalogView.uiText(code);
            assertEquals(Errors.message(code) + "：" + Errors.hint(code), text, code);
            assertTrue(ErrorCatalogView.matchesUiCopy(code, text), code);
            assertTrue(ErrorCatalogView.matchesUiCopy(code, "  " + text + "  "), code);
            assertFalse(ErrorCatalogView.matchesUiCopy(code, text + "（已改写）"), code);
            assertFalse(ErrorCatalogView.matchesUiCopy(code, null), code);
            assertFalse(text.contains("堆栈"), code);
            assertTrue(text.contains(Errors.hint(code)), code);
        }
    }

    @Test
    void rv001IsBoundToOtherCategory() {
        assertEquals("未知拒收原因：1.保留原始 message 2.归「其他」人工复核",
                ErrorCatalogView.uiText("RV-001"));
    }
}
