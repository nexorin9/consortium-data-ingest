package io.chaosforge.consortium.ui;

import io.chaosforge.consortium.StateMachines;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.SwingConstants;

/**
 * 桌面主窗口：三栏框架（左机构树 / 中内容 / 右详情）+ 五个页签。
 *
 * <p>接入 6 态与同步 4 态以文字徽标可见（不只靠颜色）。关闭窗口不退出进程，
 * 改为隐藏并收进托盘。布局用 BorderLayout / JSplitPane + JScrollPane 包裹，
 * 1280 与 768 两档宽度不横向溢出。
 *
 * <p>为便于无头断言，页面结构由静态 {@link #buildContent()} 构造，
 * 不依赖 {@link JFrame} 显示。
 */
public class MainWindow extends JFrame {

    private static final long serialVersionUID = 1L;

    /** 页签索引：接入向导。 */
    public static final int TAB_WIZARD = 0;
    /** 页签索引：映射确认。 */
    public static final int TAB_MAPPING = 1;
    /** 页签索引：今日同步。 */
    public static final int TAB_SYNC = 2;
    /** 页签索引：失败清单。 */
    public static final int TAB_FAILURES = 3;
    /** 页签索引：台账占位。 */
    public static final int TAB_LEDGER = 4;

    /** 结构持有者：静态构造的面板与子组件引用。 */
    public static final class Content {
        private final JPanel root;
        private final InstitutionTree tree;
        private final JTabbedPane tabs;
        private final MappingTablePanel mapping;
        private final SyncDashboard sync;
        private final FailureListPanel failures;
        private final JLabel accessBadge;
        private final JLabel syncBadge;
        private final JPanel detail;

        private Content(JPanel root, InstitutionTree tree, JTabbedPane tabs,
                        MappingTablePanel mapping, SyncDashboard sync, FailureListPanel failures,
                        JLabel accessBadge, JLabel syncBadge, JPanel detail) {
            this.root = root;
            this.tree = tree;
            this.tabs = tabs;
            this.mapping = mapping;
            this.sync = sync;
            this.failures = failures;
            this.accessBadge = accessBadge;
            this.syncBadge = syncBadge;
            this.detail = detail;
        }

        /** 根面板。 */
        public JPanel root() { return root; }
        /** 机构树。 */
        public InstitutionTree tree() { return tree; }
        /** 页签。 */
        public JTabbedPane tabs() { return tabs; }
        /** 映射确认面板。 */
        public MappingTablePanel mapping() { return mapping; }
        /** 今日同步面板。 */
        public SyncDashboard sync() { return sync; }
        /** 失败清单面板。 */
        public FailureListPanel failures() { return failures; }
        /** 接入态徽标。 */
        public JLabel accessBadge() { return accessBadge; }
        /** 同步态徽标。 */
        public JLabel syncBadge() { return syncBadge; }
        /** 右侧详情占位。 */
        public JPanel detail() { return detail; }
    }

    private final Content content;

    /** 构造并显示前的窗口（调用方自行 setVisible）。 */
    public MainWindow() {
        super("医共体成员单位数据接入系统");
        this.content = buildContent();
        setContentPane(content.root());
        setDefaultCloseOperation(JFrame.HIDE_ON_CLOSE);
        setMinimumSize(new Dimension(768, 600));
        setSize(1280, 800);
        setLocationRelativeTo(null);
    }

    /** 无头构造页面结构（不创建 JFrame）。 */
    public static Content buildContent() {
        JPanel root = new JPanel(new BorderLayout(Theme.SPACE_2, Theme.SPACE_2));
        root.setBackground(Theme.color(Theme.C_WINDOW));

        JPanel header = new JPanel(new BorderLayout(Theme.SPACE_2, Theme.SPACE_2));
        header.setBorder(BorderFactory.createEmptyBorder(
                Theme.SPACE_3, Theme.SPACE_4, Theme.SPACE_2, Theme.SPACE_4));
        JLabel title = new JLabel("医共体成员单位数据接入", SwingConstants.LEFT);
        title.setFont(Theme.font(Theme.SIZE_TITLE, java.awt.Font.BOLD));
        title.setForeground(Theme.color(Theme.C_TEXT));
        header.add(title, BorderLayout.WEST);

        JLabel accessBadge = badge(StateMachines.Access.PENDING.zh());
        JLabel syncBadge = badge(StateMachines.Sync.NOT_RUN.zh());
        JPanel badges = new JPanel(new FlowLayout(FlowLayout.RIGHT, Theme.SPACE_2, 0));
        badges.setOpaque(false);
        badges.add(new JLabel("接入状态："));
        badges.add(accessBadge);
        badges.add(new JLabel("同步状态："));
        badges.add(syncBadge);
        header.add(badges, BorderLayout.EAST);
        root.add(header, BorderLayout.NORTH);

        InstitutionTree tree = new InstitutionTree();
        MappingTablePanel mapping = new MappingTablePanel();
        SyncDashboard sync = new SyncDashboard();
        FailureListPanel failures = new FailureListPanel();

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("接入向导", wizardPlaceholder());
        tabs.addTab("映射确认", new JScrollPane(mapping));
        tabs.addTab("今日同步", new JScrollPane(sync));
        tabs.addTab("失败清单", new JScrollPane(failures));
        tabs.addTab("台账占位", ledgerPlaceholder());

        JPanel detail = new JPanel(new BorderLayout());
        detail.setBackground(Theme.color(Theme.C_CARD));
        detail.setBorder(Theme.cardPadding());
        detail.add(new JLabel("详情：选中机构 / 行后在此展示依据与留痕。", SwingConstants.LEFT),
                BorderLayout.NORTH);

        JSplitPane inner = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                new JScrollPane(tabs), new JScrollPane(detail));
        inner.setDividerLocation(0.72);
        inner.setResizeWeight(0.72);
        JSplitPane outer = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                new JScrollPane(tree), inner);
        outer.setDividerLocation(240);
        outer.setResizeWeight(0.0);
        root.add(outer, BorderLayout.CENTER);

        return new Content(root, tree, tabs, mapping, sync, failures,
                accessBadge, syncBadge, detail);
    }

    private static JLabel badge(String zh) {
        JLabel label = new JLabel(zh, SwingConstants.CENTER);
        label.setFont(Theme.font(Theme.SIZE_LABEL, 0));
        label.setBorder(BorderFactory.createEmptyBorder(
                Theme.SPACE_1, Theme.SPACE_2, Theme.SPACE_1, Theme.SPACE_2));
        label.setBackground(Theme.color(Theme.C_SKELETON));
        label.setOpaque(true);
        return label;
    }

    private static JPanel wizardPlaceholder() {
        JPanel p = new JPanel(new BorderLayout(Theme.SPACE_3, Theme.SPACE_3));
        p.setBorder(Theme.cardPadding());
        JLabel hint = new JLabel("<html><body style='width:320px'>"
                + "把成员机构导出的样例表拖到这里，或选择源类型：JDBC / REST / 文件目录。<br>"
                + "① 试连 ② 看有哪些表和字段 ③ 逐条确认后固化"
                + "</body></html>", SwingConstants.CENTER);
        hint.setFont(Theme.font(Theme.SIZE_BODY, 0));
        hint.setForeground(Theme.color(Theme.C_MUTED));
        p.add(hint, BorderLayout.CENTER);
        JButton open = new JButton("打开接入向导");
        open.addActionListener(e -> Toast.show(p, "接入向导按四页逐段产出，先试连再发现。", false));
        JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER));
        south.add(open);
        p.add(south, BorderLayout.SOUTH);
        return p;
    }

    private static JPanel ledgerPlaceholder() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBorder(Theme.cardPadding());
        JLabel label = new JLabel("台账（占位）：接入与同步留痕将在此汇总。", SwingConstants.CENTER);
        label.setFont(Theme.font(Theme.SIZE_BODY, 0));
        label.setForeground(Theme.color(Theme.C_MUTED));
        p.add(label, BorderLayout.CENTER);
        return p;
    }

    /** 结构内容（供测试断言）。 */
    public JPanel content() {
        return content.root();
    }

    /** 结构持有者。 */
    public Content structure() {
        return content;
    }

    /** 更新接入态徽标（6 态之一，中文态名）。 */
    public void setAccessState(String zh) {
        content.accessBadge().setText(zh);
        content.accessBadge().setBackground(Theme.color(
                zh.contains("投产") || zh.contains("通过") ? Theme.C_SUCCESS_BG
                        : zh.contains("停用") ? Theme.C_DANGER_BG : Theme.C_SKELETON));
    }

    /** 更新同步态徽标（4 态之一，中文态名）。 */
    public void setSyncState(String zh) {
        content.syncBadge().setText(zh);
        content.syncBadge().setBackground(Theme.color(
                zh.contains("失败") || zh.contains("部分") ? Theme.C_DANGER_BG
                        : zh.contains("完成") ? Theme.C_SUCCESS_BG : Theme.C_SKELETON));
    }
}
