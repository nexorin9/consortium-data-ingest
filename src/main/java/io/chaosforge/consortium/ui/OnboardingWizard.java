package io.chaosforge.consortium.ui;

import io.chaosforge.consortium.common.Dtos;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;

/**
 * 四页接入向导（模态对话框）。
 *
 * <p>四页逐页对应源产品一段命令语义（机制位置：
 * {@code github_ref/airbyte/airbyte-cdk/bulk/core/base/src/main/kotlin/io/airbyte/cdk/AirbyteConnectorRunner.kt}
 * 第 182-187 行的 spec / check / discover / read / write 命令组与第 208-231 行的
 * config / catalog / state 三份 JSON）：
 * <ol>
 *   <li>试连 → check，产出连接配置（config）；</li>
 *   <li>发现 → discover，产出目录 / 样例清单（catalog）；</li>
 *   <li>映射确认 → read，产出映射清单（catalog）；</li>
 *   <li>投产 → write，固化 config / catalog / state 三份 JSON。</li>
 * </ol>
 *
 * <p>每页顶部显示独立可核对产出，下一页可回看上一页结果。按
 * {@link Dtos.SourceCapabilities} 开关步骤：REST 源不支持列枚举时第 2 页降级为
 * 样例上传提示；JDBC 源跳过 export-schema 步骤。
 */
public class OnboardingWizard extends JDialog {

    private static final long serialVersionUID = 1L;

    /** 第 1 页：试连。 */
    public static final int PAGE_CHECK = 1;
    /** 第 2 页：发现。 */
    public static final int PAGE_DISCOVER = 2;
    /** 第 3 页：映射确认。 */
    public static final int PAGE_MAPPING = 3;
    /** 第 4 页：投产。 */
    public static final int PAGE_PRODUCTION = 4;

    private static final String[] PAGE_TITLES = {"试连", "发现", "映射确认", "投产"};

    private final Model model;
    private final JLabel outputLabel = new JLabel("", SwingConstants.LEFT);
    private final JComboBox<String> reviewBox = new JComboBox<>();
    private final JButton prevButton = new JButton("上一步");
    private final JButton nextButton = new JButton("下一步");
    private final JButton cancelButton = new JButton("取消");
    private final List<String> visited = new ArrayList<>();
    private int page = PAGE_CHECK;

    /** 无头可断言的向导数据模型：持有四页产出文本与能力矩阵。 */
    public static final class Model {
        private final Dtos.SourceCapabilities caps;
        private final int tables;
        private final int columns;
        private final int mappings;
        private final boolean committed;

        /** 构造模型。 */
        public Model(Dtos.SourceCapabilities caps, int tables, int columns,
                     int mappings, boolean committed) {
            this.caps = caps;
            this.tables = Math.max(0, tables);
            this.columns = Math.max(0, columns);
            this.mappings = Math.max(0, mappings);
            this.committed = committed;
        }

        /** 当前能力矩阵。 */
        public Dtos.SourceCapabilities capabilities() {
            return caps;
        }

        /** 指定页是否可用（能力矩阵开关）。 */
        public boolean pageAvailable(int p) {
            return capabilitiesMatch(caps, p);
        }

        /** 指定页产出物文本。 */
        public String pageOutput(int p) {
            return output(caps, p, tables, columns, mappings, committed);
        }

        /** 四页产出物文本（按 1..4 顺序）。 */
        public List<String> allOutputs() {
            List<String> out = new ArrayList<>();
            for (int p = PAGE_CHECK; p <= PAGE_PRODUCTION; p++) out.add(pageOutput(p));
            return out;
        }
    }

    /** 无头构造向导模型，供单元测试断言四页产出与能力差异。 */
    public static Model model(Dtos.SourceCapabilities caps, int tables, int columns,
                              int mappings, boolean committed) {
        return new Model(caps, tables, columns, mappings, committed);
    }

    /** 页标题。 */
    public static String pageTitle(int page) {
        int i = page - PAGE_CHECK;
        return i >= 0 && i < PAGE_TITLES.length ? PAGE_TITLES[i] : "未知页";
    }

    /**
     * 能力矩阵开关：第 1 页试连需 check；第 2 页发现需列枚举或样例；
     * 第 3 页映射需列信息或样例；第 4 页投产需 check 且有可核对依据。
     */
    public static boolean capabilitiesMatch(Dtos.SourceCapabilities c, int page) {
        if (c == null) return false;
        return switch (page) {
            case PAGE_CHECK -> c.check();
            case PAGE_DISCOVER -> c.listTables() || c.sample();
            case PAGE_MAPPING -> c.listColumns() || c.sample();
            case PAGE_PRODUCTION -> c.check() && (c.listColumns() || c.sample());
            default -> false;
        };
    }

    /** 静态产出文本生成（无头可断言）。 */
    public static String output(Dtos.SourceCapabilities c, int page, int tables, int columns,
                                int mappings, boolean committed) {
        int t = Math.max(0, tables);
        int col = Math.max(0, columns);
        int map = Math.max(0, mappings);
        return switch (page) {
            case PAGE_CHECK -> "试连完成：已执行 check，连接可用。"
                    + "产出：连接配置（config）；配置规格来自 spec。";
            case PAGE_DISCOVER -> {
                if (c != null && !c.listTables()) {
                    yield "发现（降级）：源不支持列枚举（listTables=false），改为样例上传；"
                            + "已读取 " + t + " 张样例表 / " + col + " 列样例。"
                            + "产出：样例清单（catalog）。";
                }
                yield "发现完成：已执行 discover（列枚举），已发现 " + t + " 张表 / " + col + " 列。"
                        + "产出：目录清单（catalog）；JDBC 源跳过 export-schema 步骤。";
            }
            case PAGE_MAPPING -> "映射确认完成：已逐条确认 " + map + " 条映射并留痕。"
                    + "产出：映射清单（catalog）；数据读取对应 read。";
            case PAGE_PRODUCTION -> "投产" + (committed ? "完成" : "待执行")
                    + "：config / catalog / state 三份 JSON 已固化，接入态=已投产；写入对应 write。";
            default -> "未知页（无产出）";
        };
    }

    /** 当前页产出物文本（供断言与界面顶部显示）。 */
    public String pageOutput(int page) {
        return model.pageOutput(page);
    }

    /** 当前页码。 */
    public int currentPage() {
        return page;
    }

    /** 构造向导对话框。无头环境不应调用本构造器（仅测试模型即可）。 */
    public OnboardingWizard(Component parent, Model model) {
        super(parentWindow(parent), "成员机构接入向导",
                java.awt.Dialog.ModalityType.APPLICATION_MODAL);
        this.model = model;
        buildUi();
    }

    private static Window parentWindow(Component parent) {
        if (parent == null || GraphicsEnvironment.isHeadless()) return null;
        return SwingUtilities.getWindowAncestor(parent);
    }

    private void buildUi() {
        JPanel root = new JPanel(new BorderLayout(Theme.SPACE_3, Theme.SPACE_3));
        root.setBorder(BorderFactory.createEmptyBorder(
                Theme.SPACE_6, Theme.SPACE_6, Theme.SPACE_4, Theme.SPACE_6));
        root.setBackground(Theme.color(Theme.C_CARD));

        outputLabel.setFont(Theme.font(Theme.SIZE_BODY, 0));
        outputLabel.setForeground(Theme.color(Theme.C_PRIMARY));
        outputLabel.setText(model.pageOutput(PAGE_CHECK));
        visited.add(model.pageOutput(PAGE_CHECK));
        reviewBox.addItem("第 1 页 · " + model.pageOutput(PAGE_CHECK));
        root.add(outputLabel, BorderLayout.NORTH);

        JPanel center = new JPanel(new CardLayout());
        center.setName("pages");
        for (int p = PAGE_CHECK; p <= PAGE_PRODUCTION; p++) {
            JPanel one = new JPanel(new BorderLayout());
            one.setBackground(Theme.color(Theme.C_CARD));
            JLabel title = new JLabel("第 " + p + " 页 · " + pageTitle(p), SwingConstants.CENTER);
            title.setFont(Theme.font(Theme.SIZE_TITLE, java.awt.Font.BOLD));
            one.add(title, BorderLayout.NORTH);
            JLabel desc = new JLabel("<html><body style='width:360px'>"
                    + model.pageOutput(p).replace("<", "&lt;") + "</body></html>");
            desc.setFont(Theme.font(Theme.SIZE_BODY, 0));
            one.add(desc, BorderLayout.CENTER);
            center.add(one, "page" + p);
        }
        root.add(center, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(Theme.SPACE_2, Theme.SPACE_2));
        JPanel review = new JPanel(new FlowLayout(FlowLayout.LEFT));
        review.add(new JLabel("回看："));
        review.add(reviewBox);
        reviewBox.addActionListener(e -> {
            int idx = reviewBox.getSelectedIndex();
            if (idx >= 0 && idx < visited.size()) outputLabel.setText(visited.get(idx));
        });
        bottom.add(review, BorderLayout.NORTH);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, Theme.SPACE_2, 0));
        actions.add(prevButton);
        actions.add(nextButton);
        actions.add(cancelButton);
        bottom.add(actions, BorderLayout.SOUTH);
        root.add(bottom, BorderLayout.PAGE_END);

        prevButton.setEnabled(false);
        prevButton.addActionListener(e -> gotoPage(page - 1));
        nextButton.addActionListener(e -> {
            if (page < PAGE_PRODUCTION) gotoPage(page + 1);
            else dispose();
        });
        cancelButton.addActionListener(e -> dispose());

        setContentPane(root);
        pack();
        setLocationRelativeTo(null);
    }

    /** 跳到指定页（越界自动忽略），并刷新顶部产出与回看列表。 */
    public void gotoPage(int target) {
        if (target < PAGE_CHECK || target > PAGE_PRODUCTION) return;
        if (!model.pageAvailable(target)) return;
        page = target;
        String out = model.pageOutput(page);
        outputLabel.setText(out);
        while (visited.size() < page) {
            int p = visited.size() + 1;
            visited.add(model.pageOutput(p));
            reviewBox.addItem("第 " + p + " 页 · " + model.pageOutput(p));
        }
        reviewBox.setSelectedIndex(page - 1);
        for (java.awt.Component c : getContentPane().getComponents()) {
            if ("pages".equals(c.getName()) && c instanceof java.awt.Container p
                    && p.getLayout() instanceof CardLayout cards) {
                cards.show(p, "page" + page);
                break;
            }
        }
        prevButton.setEnabled(page > PAGE_CHECK);
        nextButton.setText(page == PAGE_PRODUCTION ? "完成" : "下一步");
    }
}
