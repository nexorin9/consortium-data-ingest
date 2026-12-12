package io.chaosforge.consortium.ui;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.event.ActionEvent;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JWindow;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/**
 * 统一反馈组件：非模态、4 秒自动消失、同一时刻最多一个、可给撤销入口。
 *
 * <p>对齐 {@code uis/UI_BASELINE.md}「提示」一节。无头环境下只记录最后一条
 * 文案供断言，不创建 {@link JWindow}，避免 {@code HeadlessException}。
 */
public final class Toast {

    /** 自动消失时长（毫秒）。 */
    public static final int DURATION_MS = 4000;

    private static volatile JWindow currentWindow;
    private static volatile Timer currentTimer;
    private static volatile String lastMessage = "";
    private static volatile boolean lastError;

    private Toast() {}

    /** 显示一条提示（不带头像、不用表情符号，用几何符号区分成功与错误）。 */
    public static void show(Component parent, String message, boolean error) {
        show(parent, message, error, null);
    }

    /** 显示一条提示，可附带「撤销」动作。 */
    public static void show(Component parent, String message, boolean error, Runnable undo) {
        String text = message == null ? "" : message;
        lastMessage = text;
        lastError = error;
        if (GraphicsEnvironment.isHeadless()) return;
        dismiss();
        try {
            JPanel panel = new JPanel(new BorderLayout(Theme.SPACE_2, 0));
            panel.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(
                            Theme.color(error ? Theme.C_DANGER : Theme.C_SUCCESS), 1),
                    Theme.cardPadding()));
            panel.setBackground(Theme.color(Theme.C_CARD));
            String mark = error ? "[X] " : "[OK] ";
            JLabel label = new JLabel(mark + text, SwingConstants.LEFT);
            label.setFont(Theme.font(Theme.SIZE_BODY, 0));
            label.setForeground(Theme.color(error ? Theme.C_DANGER : Theme.C_TEXT));
            panel.add(label, BorderLayout.CENTER);
            if (undo != null) {
                JButton undoButton = new JButton("撤销");
                undoButton.setFont(Theme.font(Theme.SIZE_BODY, 0));
                undoButton.addActionListener((ActionEvent e) -> {
                    dismiss();
                    undo.run();
                });
                panel.add(undoButton, BorderLayout.EAST);
            }
            JWindow window = new JWindow();
            window.setContentPane(panel);
            window.pack();
            Point at = parent == null ? new Point(0, 0) : parent.getLocationOnScreen();
            int x = at.x + Math.max(0, parent == null ? 0 : parent.getWidth() - window.getWidth()) / 2;
            int y = at.y + (parent == null ? 0 : parent.getHeight()) - window.getHeight() - Theme.SPACE_6;
            window.setLocation(Math.max(0, x), Math.max(0, y));
            window.setVisible(true);
            currentWindow = window;
            Timer timer = new Timer(DURATION_MS, e -> dismiss());
            timer.setRepeats(false);
            currentTimer = timer;
            timer.start();
        } catch (Throwable ignored) {
            // 桌面环境不支持时降级为静默，不影响主流程。
            dismiss();
        }
    }

    /** 立即关闭当前提示（供撤销动作或新提示调用）。 */
    public static void dismiss() {
        Timer timer = currentTimer;
        if (timer != null) {
            timer.stop();
            currentTimer = null;
        }
        JWindow window = currentWindow;
        if (window != null) {
            final JWindow toClose = window;
            currentWindow = null;
            SwingUtilities.invokeLater(() -> {
                toClose.setVisible(false);
                toClose.dispose();
            });
        }
    }

    /** 最后一条提示文案（无头断言用）。 */
    public static String lastMessage() {
        return lastMessage;
    }

    /** 最后一条提示是否为错误（无头断言用）。 */
    public static boolean lastError() {
        return lastError;
    }
}
