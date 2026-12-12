package io.chaosforge.consortium.ui;

import io.chaosforge.consortium.util.Errors;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.FlowLayout;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.SwingConstants;

/**
 * 三态面板基类：加载 / 空 / 错误（外加承载真实内容的 {@link State#CONTENT}）。
 *
 * <p>供机构树、映射表、今日同步页、失败清单复用。加载态有进度指示与骨架占位，
 * 空态有说明与行动入口，错误态有错误码（对齐 {@link Errors}）与重试按钮。
 */
public class ViewState extends JPanel {

    private static final long serialVersionUID = 1L;

    /** 面板状态。 */
    public enum State { LOADING, EMPTY, ERROR, CONTENT }

    private static final String LOADING_KEY = "loading";
    private static final String EMPTY_KEY = "empty";
    private static final String ERROR_KEY = "error";
    private static final String CONTENT_KEY = "content";

    private final CardLayout layout = new CardLayout();
    private final JPanel stage = new JPanel(layout);
    private final JPanel skeletonPanel = new JPanel();
    private final JLabel emptyText = new JLabel("", SwingConstants.CENTER);
    private final JLabel errorText = new JLabel("", SwingConstants.CENTER);
    private final JButton emptyAction = new JButton("开始接入");
    private final JButton retryButton = new JButton("重试");
    private final JPanel contentHost = new JPanel(new BorderLayout());

    private State state = State.EMPTY;
    private String text = "";
    private String errorCode = "";
    private Runnable retry;

    /** 构造三态面板。 */
    public ViewState() {
        super(new BorderLayout());
        setBackground(Theme.color(Theme.C_WINDOW));

        JPanel loading = new JPanel(new BorderLayout(Theme.SPACE_3, Theme.SPACE_3));
        loading.setBackground(Theme.color(Theme.C_CARD));
        JProgressBar bar = new JProgressBar();
        bar.setIndeterminate(true);
        bar.setBorder(BorderFactory.createEmptyBorder(Theme.SPACE_3, Theme.SPACE_8,
                Theme.SPACE_2, Theme.SPACE_8));
        skeletonPanel.setLayout(new java.awt.GridLayout(3, 1, 0, Theme.SPACE_2));
        skeletonPanel.setBorder(BorderFactory.createEmptyBorder(
                0, Theme.SPACE_8, Theme.SPACE_6, Theme.SPACE_8));
        for (int i = 0; i < 3; i++) {
            JPanel row = new JPanel();
            row.setBackground(Theme.color(Theme.C_SKELETON));
            skeletonPanel.add(row);
        }
        loading.add(bar, BorderLayout.NORTH);
        loading.add(skeletonPanel, BorderLayout.CENTER);
        loading.add(centered(new JLabel("正在加载，请稍候…", SwingConstants.CENTER)),
                BorderLayout.SOUTH);

        JPanel empty = new JPanel(new BorderLayout(Theme.SPACE_3, Theme.SPACE_3));
        empty.setBackground(Theme.color(Theme.C_CARD));
        emptyText.setFont(Theme.font(Theme.SIZE_BODY, 0));
        emptyText.setForeground(Theme.color(Theme.C_MUTED));
        empty.add(emptyText, BorderLayout.CENTER);
        empty.add(centered(emptyAction), BorderLayout.SOUTH);

        JPanel error = new JPanel(new BorderLayout(Theme.SPACE_3, Theme.SPACE_3));
        error.setBackground(Theme.color(Theme.C_CARD));
        errorText.setFont(Theme.font(Theme.SIZE_BODY, 0));
        errorText.setForeground(Theme.color(Theme.C_DANGER));
        error.add(errorText, BorderLayout.CENTER);
        error.add(centered(retryButton), BorderLayout.SOUTH);

        contentHost.setBackground(Theme.color(Theme.C_CARD));

        stage.add(loading, LOADING_KEY);
        stage.add(empty, EMPTY_KEY);
        stage.add(error, ERROR_KEY);
        stage.add(contentHost, CONTENT_KEY);
        add(stage, BorderLayout.CENTER);

        emptyAction.addActionListener(e -> fireRetry());
        retryButton.addActionListener(e -> fireRetry());
        layout.show(stage, EMPTY_KEY);
    }

    private static JPanel centered(JLabel label) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.CENTER));
        p.setOpaque(false);
        p.add(label);
        return p;
    }

    private static JPanel centered(JButton button) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.CENTER));
        p.setOpaque(false);
        button.setFont(Theme.font(Theme.SIZE_BODY, 0));
        p.add(button);
        return p;
    }

    /** 切换状态；text 为说明文案，errorCode 为错误码，retry 为行动/重试回调。 */
    public void setState(State s, String text, String errorCode, Runnable retry) {
        this.state = s == null ? State.EMPTY : s;
        this.text = text == null ? "" : text;
        this.errorCode = errorCode == null ? "" : errorCode;
        this.retry = retry;
        switch (this.state) {
            case LOADING -> {
                emptyAction.setVisible(false);
                layout.show(stage, LOADING_KEY);
            }
            case EMPTY -> {
                emptyText.setText(this.text.isBlank() ? "暂无数据" : this.text);
                emptyAction.setText("开始接入");
                emptyAction.setVisible(true);
                layout.show(stage, EMPTY_KEY);
            }
            case ERROR -> {
                String code = this.errorCode.isBlank() ? "RV-001" : this.errorCode;
                errorText.setText("错误码 " + code + "：" + Errors.message(code)
                        + (this.text.isBlank() ? "" : "；" + this.text));
                retryButton.setVisible(true);
                layout.show(stage, ERROR_KEY);
            }
            case CONTENT -> layout.show(stage, CONTENT_KEY);
        }
        revalidate();
        repaint();
    }

    /** 当前状态。 */
    public State state() {
        return state;
    }

    /** 当前说明文案。 */
    public String text() {
        return text;
    }

    /** 当前错误码（可能为空串）。 */
    public String errorCode() {
        return errorCode;
    }

    /** 设置内容态的真实内容组件。 */
    public void setContent(java.awt.Component content) {
        contentHost.removeAll();
        if (content != null) contentHost.add(content, BorderLayout.CENTER);
        contentHost.revalidate();
        contentHost.repaint();
    }

    /** 触发当前状态的行动 / 重试回调（供按钮与测试调用）。 */
    public void fireRetry() {
        if (retry != null) retry.run();
    }
}
