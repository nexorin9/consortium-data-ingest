package io.chaosforge.consortium.ui;

import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.JPanel;

/**
 * 自绘横条图：分类标签 + 深浅横条 + 右对齐数值 + 中文说明。
 *
 * <p>用于拒收原因分布。空数据、单类别、多类别三种输入均不抛异常；
 * 颜色全部取自 {@link Theme}，不引入任何图表库。
 */
public class BarChartPanel extends JPanel {

    private static final long serialVersionUID = 1L;

    private Map<String, Integer> data = new LinkedHashMap<>();

    /** 构造空数据横条面板。 */
    public BarChartPanel() {
        setBackground(Theme.color(Theme.C_CARD));
        setOpaque(true);
    }

    /** 设置分类数据（保持插入顺序，复制入内部以免外部改动）。 */
    public void setData(Map<String, Integer> input) {
        LinkedHashMap<String, Integer> copy = new LinkedHashMap<>();
        if (input != null) {
            for (Map.Entry<String, Integer> e : input.entrySet()) {
                copy.put(String.valueOf(e.getKey()), e.getValue() == null ? 0 : e.getValue());
            }
        }
        this.data = copy;
        revalidate();
        repaint();
    }

    /** 当前分类数据（只读副本）。 */
    public Map<String, Integer> getData() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(data));
    }

    /** 自绘横条：条目按数据顺序自上而下排列。 */
    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            if (data.isEmpty()) {
                g2.setFont(Theme.font(Theme.SIZE_BODY, 0));
                g2.setColor(Theme.color(Theme.C_MUTED));
                FontMetrics fm = g2.getFontMetrics();
                String empty = "暂无数据";
                g2.drawString(empty, (w - fm.stringWidth(empty)) / 2, h / 2 + fm.getAscent() / 2);
                return;
            }

            int rows = data.size();
            int rowH = Math.max(Theme.ROW_HEIGHT, h / Math.max(1, rows));
            int labelW = Math.min(w / 3, 160);
            int valueW = Math.max(48, w / 6);
            int barX = labelW + Theme.SPACE_2;
            int barWMax = Math.max(1, w - barX - valueW - Theme.SPACE_2);
            int max = 1;
            for (int v : data.values()) max = Math.max(max, Math.max(0, v));

            int y = Theme.SPACE_2;
            int index = 0;
            for (Map.Entry<String, Integer> e : data.entrySet()) {
                if (y >= h - Theme.SPACE_2) break;
                String label = e.getKey();
                int value = Math.max(0, e.getValue());
                g2.setFont(Theme.font(Theme.SIZE_LABEL, 0));
                g2.setColor(Theme.color(Theme.C_MUTED));
                FontMetrics fm = g2.getFontMetrics();
                String shortLabel = clip(g2, label, labelW - Theme.SPACE_2);
                g2.drawString(shortLabel, Theme.SPACE_2,
                        y + rowH / 2 + fm.getAscent() / 2 - 2);

                int barH = Math.max(6, rowH / 3);
                int barY = y + (rowH - barH) / 2;
                g2.setColor(Theme.color(Theme.C_SKELETON));
                g2.fillRect(barX, barY, barWMax, barH);
                int filled = Math.round(barWMax * (value / (float) max));
                g2.setColor(Theme.color(index % 2 == 0 ? Theme.C_PRIMARY : Theme.C_SUCCESS));
                g2.fillRect(barX, barY, Math.max(0, Math.min(barWMax, filled)), barH);

                g2.setFont(Theme.monoFont(Theme.SIZE_LABEL, java.awt.Font.BOLD));
                g2.setColor(Theme.color(Theme.C_TEXT));
                FontMetrics vm = g2.getFontMetrics();
                String valueText = String.valueOf(value);
                g2.drawString(valueText, w - valueW - Theme.SPACE_2,
                        y + rowH / 2 + vm.getAscent() / 2 - 2);
                y += rowH;
                index++;
            }
        } finally {
            g2.dispose();
        }
    }

    /** 中文长标签截断（基线要求长文本截断 + tooltip，此处给绘制层兜底）。 */
    private static String clip(Graphics2D g2, String text, int maxWidth) {
        if (text == null || text.isEmpty()) return "";
        FontMetrics fm = g2.getFontMetrics();
        if (fm.stringWidth(text) <= maxWidth) return text;
        StringBuilder sb = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (fm.stringWidth(sb.toString() + c) > maxWidth - fm.stringWidth("…")) break;
            sb.append(c);
        }
        return sb.append('…').toString();
    }
}
