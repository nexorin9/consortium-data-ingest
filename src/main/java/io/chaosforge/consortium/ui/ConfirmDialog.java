package io.chaosforge.consortium.ui;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;

/**
 * 统一模态确认对话框。
 *
 * <p>禁止直接使用 {@code JOptionPane.showConfirmDialog}：本类自建模态
 * {@link JDialog}，保证焦点、文案与破坏性操作的二次确认一致。
 * 文案必须写明影响范围（行数 / 机构 / 批次）。无头环境返回 {@code false}
 * 作为安全默认，不抛异常。
 */
public final class ConfirmDialog {

    private ConfirmDialog() {}

    /** 普通确认（默认同意按钮为主色）。 */
    public static boolean confirm(Component parent, String title, String detail) {
        return open(parent, title, detail, false, null);
    }

    /** 破坏性操作二次确认：红色警告样式 + 必须勾选「我已了解影响」。 */
    public static boolean confirmDestructive(Component parent, String title, String detail) {
        return open(parent, title, detail, true, null);
    }

    /** 供破坏性操作复用的文案生成器（无头可断言）。 */
    public static String buildDestructiveText(String scope, int rows) {
        return "此操作不可撤销。影响范围：" + (scope == null ? "未指定" : scope)
                + "，涉及 " + Math.max(0, rows) + " 行。"
                + io.chaosforge.consortium.util.Errors.message("SY-009");
    }

    /** 供普通确认复用的文案生成器（带错误码对齐）。 */
    public static String buildText(String scope, int rows, String errorCode) {
        String code = errorCode == null || errorCode.isBlank() ? "SY-009" : errorCode;
        return "影响范围：" + (scope == null ? "未指定" : scope)
                + "，涉及 " + Math.max(0, rows) + " 行。"
                + io.chaosforge.consortium.util.Errors.message(code);
    }

    private static boolean open(Component parent, String title, String detail,
                                boolean destructive, Runnable afterConfirm) {
        if (GraphicsEnvironment.isHeadless()) return false;
        try {
            Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
            JDialog dialog = new JDialog(owner, title,
                    java.awt.Dialog.ModalityType.APPLICATION_MODAL);
            JPanel root = new JPanel(new BorderLayout(Theme.SPACE_3, Theme.SPACE_3));
            root.setBorder(BorderFactory.createEmptyBorder(
                    Theme.SPACE_6, Theme.SPACE_6, Theme.SPACE_4, Theme.SPACE_6));
            root.setBackground(Theme.color(Theme.C_CARD));

            JLabel message = new JLabel("<html><body style='width:320px'>"
                    + escape(String.valueOf(detail)) + "</body></html>", SwingConstants.LEFT);
            message.setFont(Theme.font(Theme.SIZE_BODY, 0));
            message.setForeground(Theme.color(destructive ? Theme.C_DANGER : Theme.C_TEXT));
            root.add(message, BorderLayout.CENTER);

            JCheckBox ackBox = null;
            if (destructive) {
                ackBox = new JCheckBox("我已了解影响范围，确认继续");
                ackBox.setFont(Theme.font(Theme.SIZE_BODY, 0));
                root.add(ackBox, BorderLayout.SOUTH);
            }
            final JCheckBox ack = ackBox;

            JButton ok = new JButton(destructive ? "确认删除 / 停用" : "确认");
            JButton cancel = new JButton("取消");
            ok.setFont(Theme.font(Theme.SIZE_BODY, 0));
            cancel.setFont(Theme.font(Theme.SIZE_BODY, 0));
            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, Theme.SPACE_2, 0));
            buttons.setOpaque(false);
            buttons.add(ok);
            buttons.add(cancel);
            root.add(buttons, BorderLayout.PAGE_END);

            AtomicBoolean result = new AtomicBoolean(false);
            ok.addActionListener(e -> {
                if (destructive && (ack == null || !ack.isSelected())) return;
                result.set(true);
                dialog.dispose();
            });
            cancel.addActionListener(e -> dialog.dispose());
            dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
            dialog.setContentPane(root);
            dialog.pack();
            dialog.setLocationRelativeTo(parent);
            dialog.setVisible(true);
            if (result.get() && afterConfirm != null) afterConfirm.run();
            return result.get();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
