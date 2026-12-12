package io.chaosforge.consortium.ui;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 系统托盘测试：气泡四组数字、拒收 0 简化文案、无托盘支持不崩溃。 */
class TrayControllerTest {

    @Test
    void bubbleTextIncludesFourNumbers() {
        String text = TrayController.bubbleText(1842, 12, 3, "seq=1842");
        assertTrue(text.contains("接收 1842 行"), text);
        assertTrue(text.contains("拒收 12 行"), text);
        assertTrue(text.contains("原因 3 类"), text);
        assertTrue(text.contains("seq=1842"), text);
        assertTrue(text.contains("打开失败清单"), text);
    }

    @Test
    void zeroRejectedSimplifiesText() {
        String text = TrayController.bubbleText(1842, 0, 0, "seq=1842");
        assertTrue(text.contains("无拒收"), text);
        assertFalse(text.contains("原因 0 类"), text);
        assertFalse(text.contains("拒收 0 行"), text);
        assertTrue(text.contains("接收 1842 行"), text);
        assertTrue(text.contains("seq=1842"), text);
    }

    @Test
    void supportedNeverThrowsAndInstallDegrades() {
        assertDoesNotThrow(TrayController::supported);
        assertDoesNotThrow(() -> TrayController.install(() -> {}, () -> {}, () -> {}, () -> {}));
    }

    @Test
    void nullCursorFallsBack() {
        assertTrue(TrayController.bubbleText(1, 2, 3, null).contains("游标 = -"));
    }
}
