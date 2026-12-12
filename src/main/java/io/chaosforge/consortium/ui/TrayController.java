package io.chaosforge.consortium.ui;

import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.event.ActionEvent;
import java.awt.image.BufferedImage;
import java.awt.MenuItem;
import java.awt.PopupMenu;

/**
 * 系统托盘常驻：图标 + 菜单（打开主窗口 / 立即跑一趟 / 导出失败清单 / 退出）。
 *
 * <p>无 AWT 托盘支持（含无头环境）时 {@link #supported()} 返回 false、
 * {@link #install} 返回 null，不抛异常。气泡通知固定四组数字；拒收为 0 时文案简化。
 */
public final class TrayController {

    private static final String TITLE = "医共体数据接入";

    private final TrayIcon trayIcon;
    private final Runnable onQuit;

    private TrayController(TrayIcon trayIcon, Runnable onQuit) {
        this.trayIcon = trayIcon;
        this.onQuit = onQuit;
    }

    /** 当前环境是否支持 AWT 系统托盘。 */
    public static boolean supported() {
        try {
            return !GraphicsEnvironment.isHeadless() && SystemTray.isSupported();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 气泡通知文案：接收 / 拒收 / 原因类别数 / 游标位置 + 主操作入口。 */
    public static String bubbleText(int accepted, int rejected, int kinds, String cursor) {
        String c = cursor == null || cursor.isBlank() ? "-" : cursor;
        StringBuilder sb = new StringBuilder();
        sb.append("同步完成：接收 ").append(Math.max(0, accepted)).append(" 行");
        if (rejected > 0) {
            sb.append(" · 拒收 ").append(rejected).append(" 行")
                    .append(" · 原因 ").append(Math.max(0, kinds)).append(" 类");
        } else {
            sb.append(" · 无拒收");
        }
        sb.append(" · 游标 = ").append(c)
                .append("（主操作：打开失败清单）");
        return sb.toString();
    }

    /** 安装托盘图标与菜单；不支持时返回 null。 */
    public static TrayController install(Runnable openMain, Runnable runNow,
                                         Runnable exportFailures, Runnable quit) {
        if (!supported()) return null;
        try {
            TrayIcon icon = new TrayIcon(iconImage(), TITLE, popup(openMain, runNow, exportFailures, quit));
            icon.setImageAutoSize(true);
            SystemTray.getSystemTray().add(icon);
            return new TrayController(icon, quit);
        } catch (Throwable t) {
            return null;
        }
    }

    private static PopupMenu popup(Runnable openMain, Runnable runNow,
                                   Runnable exportFailures, Runnable quit) {
        PopupMenu menu = new PopupMenu(TITLE);
        addItem(menu, "打开主窗口", openMain);
        addItem(menu, "立即跑一趟", runNow);
        addItem(menu, "导出失败清单", exportFailures);
        addItem(menu, "退出", quit);
        return menu;
    }

    private static void addItem(PopupMenu menu, String label, Runnable action) {
        MenuItem item = new MenuItem(label);
        item.addActionListener((ActionEvent e) -> {
            if (action != null) action.run();
        });
        menu.add(item);
    }

    /** 运行时自绘齿轮形托盘图标（不依赖外部图片资源，不用表情符号）。 */
    private static BufferedImage iconImage() {
        int size = 16;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(Theme.color(Theme.C_PRIMARY));
            g.fillOval(2, 2, 12, 12);
            g.setColor(Theme.color(Theme.C_CARD));
            g.fillOval(6, 6, 4, 4);
            g.setStroke(new java.awt.BasicStroke(1.5f));
            g.setColor(Theme.color(Theme.C_PRIMARY));
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4;
                int x1 = 8 + (int) Math.round(5 * Math.cos(a));
                int y1 = 8 + (int) Math.round(5 * Math.sin(a));
                int x2 = 8 + (int) Math.round(7 * Math.cos(a));
                int y2 = 8 + (int) Math.round(7 * Math.sin(a));
                g.drawLine(x1, y1, x2, y2);
            }
        } finally {
            g.dispose();
        }
        return img;
    }

    /** 弹出气泡通知（四组数字）。 */
    public void notify(int accepted, int rejected, int kinds, String cursor) {
        notify(bubbleText(accepted, rejected, kinds, cursor));
    }

    /** 弹出自定义气泡通知。 */
    public void notify(String message) {
        if (trayIcon == null) return;
        try {
            trayIcon.displayMessage(TITLE, message == null ? "" : message,
                    TrayIcon.MessageType.INFO);
        } catch (Throwable ignored) {
            // 系统通知失败不能影响同步主流程。
        }
    }

    /** 执行退出钩子（供菜单或外部调用）。 */
    public void quit() {
        if (onQuit != null) onQuit.run();
    }

    /** 底层托盘图标（可供扩展，可能为空）。 */
    public TrayIcon trayIcon() {
        return trayIcon;
    }
}
