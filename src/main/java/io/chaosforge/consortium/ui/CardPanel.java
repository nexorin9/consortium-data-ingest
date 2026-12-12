package io.chaosforge.consortium.ui;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;

/**
 * 通用白底卡片：圆角 + 细边框 + 轻微投影。
 *
 * <p>视觉基线要求「靠 hairline 与轻微阴影分层，不靠大色块」，因此本组件
 * 自绘圆角背景与投影，颜色全部取自 {@link Theme}，不散落裸色值。
 */
public class CardPanel extends JPanel {

    private static final long serialVersionUID = 1L;

    private final String title;
    private final JComponent content;

    private CardPanel(String title, JComponent content) {
        this.title = title == null ? "" : title;
        this.content = content == null ? new JPanel() : content;
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setBorder(Theme.cardPadding());
        setOpaque(false);
        if (!this.title.isEmpty()) {
            JLabel label = new JLabel(this.title);
            label.setFont(Theme.font(Theme.SIZE_LABEL, 0));
            label.setForeground(Theme.color(Theme.C_MUTED));
            label.setAlignmentX(LEFT_ALIGNMENT);
            label.setBorder(BorderFactory.createEmptyBorder(0, 0, Theme.SPACE_2, 0));
            add(label);
        }
        this.content.setAlignmentX(LEFT_ALIGNMENT);
        add(this.content);
    }

    /** 工厂方法：用标题与内容构造一张卡片。 */
    public static CardPanel of(String title, JComponent content) {
        return new CardPanel(title, content);
    }

    /** 卡片标题（可为空串）。 */
    public String title() {
        return title;
    }

    /** 卡片内容组件。 */
    public JComponent content() {
        return content;
    }

    /** 自绘圆角白底 + 投影 + hairline。 */
    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int arc = Theme.radius(2);
            int off = Theme.shadowOffset(2);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            // 投影：用令牌中的半透明色，只画一层，避免「重阴影」。
            Color shadow = Theme.color(Theme.C_SHADOW);
            g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER,
                    shadow.getAlpha() / 255.0f));
            g2.setColor(new Color(shadow.getRed(), shadow.getGreen(), shadow.getBlue()));
            g2.fillRoundRect(off, off, w - off, h - off, arc, arc);
            g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 1.0f));
            // 卡片底与 hairline。
            g2.setColor(Theme.color(Theme.C_CARD));
            g2.fillRoundRect(0, 0, w - off, h - off, arc, arc);
            g2.setColor(Theme.color(Theme.C_DIVIDER));
            g2.drawRoundRect(0, 0, w - off - 1, h - off - 1, arc, arc);
        } finally {
            g2.dispose();
        }
    }

    /** 数值卡内容标签：等宽大号数字 + 单位，右对齐由布局保证。 */
    public static JLabel numberLabel(String value, String unit) {
        JLabel label = new JLabel(value + (unit == null ? "" : " " + unit), SwingConstants.LEFT);
        label.setFont(Theme.monoFont(Theme.SIZE_NUMBER, java.awt.Font.BOLD));
        label.setForeground(Theme.color(Theme.C_TEXT));
        label.setAlignmentX(LEFT_ALIGNMENT);
        return label;
    }
}
