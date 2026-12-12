package io.chaosforge.consortium.ui;

import io.chaosforge.consortium.common.Dtos;
import java.awt.BorderLayout;
import java.awt.GridLayout;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;

/**
 * 今日同步页：标题区 + 主操作「立即跑一趟」+ 四张数字卡 + 拒收原因分布横条。
 *
 * <p>四组数字来自本趟真实结果 {@link Dtos.SyncOutcome}，不显示静态样例；
 * 更新后通过 {@link #currentNumbers()} 可核对。
 */
public class SyncDashboard extends JPanel {

    private static final long serialVersionUID = 1L;

    private static final Pattern DIGITS = Pattern.compile("[0-9]+");

    private final JLabel batchLabel = new JLabel("批次：-", SwingConstants.LEFT);
    private final JLabel cursorLabel = new JLabel("游标位置：-", SwingConstants.LEFT);
    private final CardPanel cardAccepted = CardPanel.of("接收行数", CardPanel.numberLabel("0", "行"));
    private final CardPanel cardRejected = CardPanel.of("拒收行数", CardPanel.numberLabel("0", "行"));
    private final CardPanel cardKinds = CardPanel.of("拒收原因类别", CardPanel.numberLabel("0", "类"));
    private final CardPanel cardCursor = CardPanel.of("游标位置", CardPanel.numberLabel("-", ""));
    private final BarChartPanel chart = new BarChartPanel();
    private final JButton runButton = new JButton("立即跑一趟");

    private Dtos.SyncOutcome outcome;

    /** 构造今日同步页。 */
    public SyncDashboard() {
        super(new BorderLayout(Theme.SPACE_3, Theme.SPACE_3));
        setBackground(Theme.color(Theme.C_WINDOW));
        setBorder(BorderFactory.createEmptyBorder(
                Theme.SPACE_6, Theme.SPACE_6, Theme.SPACE_6, Theme.SPACE_6));

        JPanel header = new JPanel(new BorderLayout(Theme.SPACE_2, Theme.SPACE_2));
        JLabel title = new JLabel("今日同步", SwingConstants.LEFT);
        title.setFont(Theme.font(Theme.SIZE_PAGE_TITLE, java.awt.Font.BOLD));
        title.setForeground(Theme.color(Theme.C_TEXT));
        JLabel desc = new JLabel("每天早上那趟跑完后，先看接进来多少、卡住多少；点开拒收逐行归因。");
        desc.setFont(Theme.font(Theme.SIZE_BODY, 0));
        desc.setForeground(Theme.color(Theme.C_MUTED));
        header.add(title, BorderLayout.NORTH);
        header.add(desc, BorderLayout.CENTER);
        runButton.setFont(Theme.font(Theme.SIZE_BODY, java.awt.Font.BOLD));
        runButton.setBackground(Theme.color(Theme.C_PRIMARY));
        runButton.setForeground(Theme.color(Theme.C_CARD));
        header.add(runButton, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        JPanel cards = new JPanel(new GridLayout(1, 4, Theme.SPACE_3, Theme.SPACE_3));
        cards.add(cardAccepted);
        cards.add(cardRejected);
        cards.add(cardKinds);
        cards.add(cardCursor);
        add(cards, BorderLayout.CENTER);

        JPanel lower = new JPanel(new BorderLayout(Theme.SPACE_3, Theme.SPACE_3));
        JPanel chartCard = CardPanel.of("拒收原因分布", chart);
        lower.add(chartCard, BorderLayout.CENTER);
        JPanel meta = new JPanel(new GridLayout(2, 1, 0, Theme.SPACE_2));
        batchLabel.setFont(Theme.font(Theme.SIZE_LABEL, 0));
        batchLabel.setForeground(Theme.color(Theme.C_MUTED));
        cursorLabel.setFont(Theme.font(Theme.SIZE_LABEL, 0));
        cursorLabel.setForeground(Theme.color(Theme.C_MUTED));
        meta.add(batchLabel);
        meta.add(cursorLabel);
        lower.add(meta, BorderLayout.PAGE_END);
        add(lower, BorderLayout.SOUTH);
    }

    /** 用真实趟次结果刷新四张卡与分布图。 */
    public void update(Dtos.SyncOutcome value) {
        this.outcome = value;
        int accepted = value == null ? 0 : Math.max(0, value.accepted());
        int rejected = value == null ? 0 : Math.max(0, value.rejected());
        int kinds = value == null ? 0 : Math.max(0, value.reasonKinds());
        String cursor = value == null ? "-" : nvl(value.cursorAfter(), "-");
        setNumber(cardAccepted, accepted, "行");
        setNumber(cardRejected, rejected, "行");
        setNumber(cardKinds, kinds, "类");
        setNumber(cardCursor, cursorNumber(cursor), "");
        batchLabel.setText("批次：" + (value == null ? "-" : nvl(value.batchRef(), "-")));
        cursorLabel.setText("游标位置：" + cursor
                + (value == null ? "" : " · 机构 " + nvl(value.institutionId(), "-")));
        chart.setData(value == null ? Map.of() : parseDistribution(value.summary()));
        revalidate();
        repaint();
    }

    private static String nvl(String s, String fallback) {
        return s == null || s.isBlank() ? fallback : s;
    }

    private static void setNumber(CardPanel card, int v, String unit) {
        ((JLabel) card.content()).setText(String.valueOf(v) + " " + unit);
    }

    private static void setNumber(CardPanel card, String v, String unit) {
        ((JLabel) card.content()).setText(v + (unit.isEmpty() ? "" : " " + unit));
    }

    /** 从游标文本取最后一组数字（如 seq=1842 取 1842）；无数字取 0。 */
    static int cursorNumber(String cursor) {
        if (cursor == null) return 0;
        Matcher m = DIGITS.matcher(cursor);
        String last = null;
        while (m.find()) last = m.group();
        if (last == null) return 0;
        try {
            return Integer.parseInt(last);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 解析运行摘要的原因分布文本（形如「日期格式不符=7;编码位数不足=4」）。 */
    static Map<String, Integer> parseDistribution(Dtos.RunSummary summary) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (summary == null || summary.reasonDistribution() == null) return out;
        String text = summary.reasonDistribution();
        for (String part : text.split("[;；,，]")) {
            String[] kv = part.split("[:=：]", 2);
            if (kv.length != 2) continue;
            try {
                int v = Integer.parseInt(kv[1].trim());
                out.put(kv[0].trim(), v);
            } catch (NumberFormatException ignored) {
                // 非数值片段忽略，不让分布图崩掉。
            }
        }
        return out;
    }

    /** 四组数字：接收 / 拒收 / 原因类别数 / 游标位置数值。 */
    public int[] currentNumbers() {
        return new int[]{numberOf(cardAccepted), numberOf(cardRejected),
                numberOf(cardKinds), numberOf(cardCursor)};
    }

    private static int numberOf(CardPanel card) {
        String text = ((JLabel) card.content()).getText();
        return cursorNumber(text);
    }

    /** 四张数字卡（只读，供断言存在性）。 */
    public List<CardPanel> numberCards() {
        return List.of(cardAccepted, cardRejected, cardKinds, cardCursor);
    }

    /** 当前批次标识。 */
    public String batchRef() {
        return outcome == null ? "" : nvl(outcome.batchRef(), "");
    }

    /** 分布图面板。 */
    public BarChartPanel chart() {
        return chart;
    }

    /** 主操作按钮。 */
    public JButton runButton() {
        return runButton;
    }

    /** 注册「立即跑一趟」回调。 */
    public void onRun(Runnable action) {
        for (java.awt.event.ActionListener l : runButton.getActionListeners()) {
            runButton.removeActionListener(l);
        }
        if (action != null) runButton.addActionListener(e -> action.run());
    }
}
