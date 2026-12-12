package io.chaosforge.consortium.ui;

import io.chaosforge.consortium.common.Dtos;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.event.ListSelectionEvent;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

/**
 * 失败清单面板：逐行拒收原因、归因抽屉、处置三选一、导出失败清单与整改清单。
 *
 * <p>归因抽屉区分「规则归因」与「模型归因」，展示规则依据 / 模型建议 +
 * 受控校验结论 + 原始 message。处置入口确认前不生效（走 {@link ConfirmDialog}）。
 * 导出优先委托 {@code review.RemediationExporter}（若类与方法可用），否则
 * 使用本地等价实现适配，避免编译期强耦合。
 */
public class FailureListPanel extends JPanel {

    private static final long serialVersionUID = 1L;

    /** 处置三选一。 */
    public static final String[] DISPOSITIONS = {"确认整改", "暂缓处理", "转人工复核"};

    /** 失败行 + 机构 / 批次上下文。 */
    public static final class FailureEntry {
        private final Dtos.FailureRow row;
        private final String institutionId;
        private final String batchRef;

        /** 构造失败条目。 */
        public FailureEntry(Dtos.FailureRow row, String institutionId, String batchRef) {
            this.row = row;
            this.institutionId = institutionId == null ? "" : institutionId;
            this.batchRef = batchRef == null ? "" : batchRef;
        }

        /** 便捷构造。 */
        public static FailureEntry of(Dtos.FailureRow row, String institutionId, String batchRef) {
            return new FailureEntry(row, institutionId, batchRef);
        }

        /** 原始失败行。 */
        public Dtos.FailureRow row() { return row; }
        /** 机构 id。 */
        public String institutionId() { return institutionId; }
        /** 批次标识。 */
        public String batchRef() { return batchRef; }

        /** 带新处置状态的副本（FailureRow 是不可变 record）。 */
        FailureEntry withDisposition(String value) {
            Dtos.FailureRow r = new Dtos.FailureRow(row.rowNo(), row.column(), row.sourceValue(),
                    row.reasonCategory(), row.suggestion(), row.source(), row.rawMessage(), value);
            return new FailureEntry(r, institutionId, batchRef);
        }
    }

    private final class Model extends AbstractTableModel {
        private static final long serialVersionUID = 1L;
        private final String[] headers =
                {"源行号", "列名", "源值", "归因类别", "修复建议", "处置状态"};

        @Override public int getRowCount() { return filtered.size(); }
        @Override public int getColumnCount() { return headers.length; }
        @Override public String getColumnName(int c) { return headers[c]; }

        @Override
        public Object getValueAt(int r, int c) {
            Dtos.FailureRow x = filtered.get(r).row();
            return switch (c) {
                case 0 -> x.rowNo();
                case 1 -> x.column();
                case 2 -> x.sourceValue();
                case 3 -> x.reasonCategory();
                case 4 -> x.suggestion();
                case 5 -> x.disposition();
                default -> "";
            };
        }
    }

    private final List<FailureEntry> entries = new ArrayList<>();
    private final List<FailureEntry> filtered = new ArrayList<>();
    private final Model model = new Model();
    private final JTable table = new JTable(model);
    private final JComboBox<String> reasonFilter = new JComboBox<>();
    private final JComboBox<String> instFilter = new JComboBox<>();
    private final JComboBox<String> batchFilter = new JComboBox<>();
    private final JLabel drawer = new JLabel("", SwingConstants.LEFT);
    private final JButton exportFailureButton = new JButton("导出失败清单");
    private final JButton exportRemediationButton = new JButton("导出《接入整改清单》");
    private final JButton disposeButton = new JButton("处置所选行");

    private String lastFailureCsv = "";
    private String lastRemediationCsv = "";

    /** 构造失败清单面板。 */
    public FailureListPanel() {
        super(new BorderLayout(Theme.SPACE_2, Theme.SPACE_2));
        setBackground(Theme.color(Theme.C_WINDOW));

        JPanel filterBar = new JPanel(new FlowLayout(FlowLayout.LEFT, Theme.SPACE_2, 0));
        filterBar.add(new JLabel("归因："));
        filterBar.add(reasonFilter);
        filterBar.add(new JLabel("机构："));
        filterBar.add(instFilter);
        filterBar.add(new JLabel("批次："));
        filterBar.add(batchFilter);
        add(filterBar, BorderLayout.NORTH);

        table.setRowHeight(Theme.ROW_HEIGHT);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean sel,
                                                           boolean focus, int row, int col) {
                Component c = super.getTableCellRendererComponent(t, value, sel, focus, row, col);
                setBorder(Theme.cellPadding());
                setFont(Theme.font(Theme.SIZE_BODY, 0));
                if (!sel) {
                    Dtos.FailureRow r = filtered.get(row).row();
                    setForeground(r.source() == Dtos.AttributionSource.RULE
                            ? Theme.color(Theme.C_MUTED) : Theme.color(Theme.C_PRIMARY));
                }
                return c;
            }
        });
        table.getSelectionModel().addListSelectionListener((ListSelectionEvent e) -> {
            if (e.getValueIsAdjusting()) return;
            int row = table.getSelectedRow();
            drawer.setText(row >= 0 && row < filtered.size() ? drawerText(row) : "");
        });
        add(new JScrollPane(table), BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(Theme.SPACE_2, Theme.SPACE_2));
        drawer.setFont(Theme.font(Theme.SIZE_LABEL, 0));
        drawer.setForeground(Theme.color(Theme.C_TEXT));
        drawer.setBorder(Theme.cardPadding());
        bottom.add(drawer, BorderLayout.CENTER);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, Theme.SPACE_2, 0));
        actions.add(disposeButton);
        actions.add(exportFailureButton);
        actions.add(exportRemediationButton);
        bottom.add(actions, BorderLayout.PAGE_END);
        add(bottom, BorderLayout.PAGE_END);

        for (JComboBox<String> box : List.of(reasonFilter, instFilter, batchFilter)) {
            box.addActionListener(e -> applyFilter());
        }
        exportFailureButton.addActionListener(e -> exportFailure());
        exportRemediationButton.addActionListener(e -> exportRemediation());
        disposeButton.addActionListener(e -> {
            int row = table.getSelectedRow();
            if (row >= 0) dispose(row, DISPOSITIONS[0], "现场工程师");
        });
    }

    /** 载入失败清单（含机构 / 批次上下文）。 */
    public void setFailures(List<FailureEntry> input) {
        entries.clear();
        if (input != null) entries.addAll(input);
        refreshFilters();
        applyFilter();
    }

    /** 用纯失败行载入（机构 / 批次为空）。 */
    public void setRows(List<Dtos.FailureRow> rows) {
        List<FailureEntry> list = new ArrayList<>();
        if (rows != null) for (Dtos.FailureRow r : rows) list.add(FailureEntry.of(r, "", ""));
        setFailures(list);
    }

    /** 重填三个过滤下拉（保留「全部」选项）。 */
    private void refreshFilters() {
        fill(reasonFilter, entries.stream().map(x -> x.row().reasonCategory()).toList());
        fill(instFilter, entries.stream().map(FailureEntry::institutionId).toList());
        fill(batchFilter, entries.stream().map(FailureEntry::batchRef).toList());
    }

    private static void fill(JComboBox<String> box, List<String> values) {
        Object keep = box.getSelectedItem();
        DefaultComboBoxModel<String> m = new DefaultComboBoxModel<>();
        m.addElement("全部");
        values.stream().filter(v -> v != null && !v.isBlank()).distinct()
                .sorted().forEach(m::addElement);
        box.setModel(m);
        if (keep != null) m.setSelectedItem(keep);
    }

    /** 按归因类别 / 机构 / 批次过滤（「全部」或空表示不过滤）。 */
    public void setFilter(String reason, String institution, String batch) {
        select(reasonFilter, reason);
        select(instFilter, institution);
        select(batchFilter, batch);
        applyFilter();
    }

    private static void select(JComboBox<String> box, String value) {
        if (value == null || value.isBlank() || "全部".equals(value) || box.getItemCount() == 0) {
            box.setSelectedIndex(0);
        } else {
            box.setSelectedItem(value);
            if (box.getSelectedIndex() < 0) box.setSelectedIndex(0);
        }
    }

    /** 应用过滤并刷新表格。 */
    public void applyFilter() {
        String reason = selected(reasonFilter);
        String inst = selected(instFilter);
        String batch = selected(batchFilter);
        filtered.clear();
        for (FailureEntry x : entries) {
            Dtos.FailureRow r = x.row();
            if (!reason.isEmpty() && !reason.equals(r.reasonCategory())) continue;
            if (!inst.isEmpty() && !inst.equals(x.institutionId())) continue;
            if (!batch.isEmpty() && !batch.equals(x.batchRef())) continue;
            filtered.add(x);
        }
        model.fireTableDataChanged();
    }

    private static String selected(JComboBox<String> box) {
        Object v = box.getSelectedItem();
        if (v == null || "全部".equals(v)) return "";
        return String.valueOf(v);
    }

    /** 当前过滤后的行（只读副本）。 */
    public List<FailureEntry> filteredRows() {
        return List.copyOf(filtered);
    }

    /** 归因抽屉文本（区分规则归因与模型归因）。 */
    public String drawerText(int row) {
        if (row < 0 || row >= filtered.size()) return "";
        FailureEntry entry = filtered.get(row);
        Dtos.FailureRow r = entry.row();
        boolean rule = r.source() == Dtos.AttributionSource.RULE;
        StringBuilder sb = new StringBuilder();
        sb.append("归因详情（").append(rule ? "规则归因" : "模型归因").append("）")
                .append("\n源行号：").append(r.rowNo())
                .append("；列名：").append(nvl(r.column()))
                .append("；源值：").append(nvl(r.sourceValue()));
        if (rule) {
            sb.append("\n规则依据：").append(nvl(r.suggestion()))
                    .append("\n受控校验结论：命中确定性规则，未调用模型，结论可直接用于整改。");
        } else {
            sb.append("\n模型建议：").append(nvl(r.suggestion()))
                    .append("\n受控校验结论：模型建议已过白名单与字典版本校验，需人工复核。");
        }
        sb.append("\n原始 message：").append(nvl(r.rawMessage()))
                .append("\n批次：").append(nvl(entry.batchRef()))
                .append("；机构：").append(nvl(entry.institutionId()));
        return sb.toString();
    }

    private static String nvl(String s) { return s == null || s.isBlank() ? "（空）" : s; }

    /** 处置所选行（确认前不生效）。 */
    public boolean dispose(int row, String action, String operator) {
        if (row < 0 || row >= filtered.size()) return false;
        FailureEntry entry = filtered.get(row);
        String scope = "机构 " + entry.institutionId() + " / 批次 " + entry.batchRef()
                + " / 源行号 " + entry.row().rowNo();
        if (!ConfirmDialog.confirm(this, "处置失败行",
                ConfirmDialog.buildText(scope, 1, "SY-009"))) return false;
        int index = entries.indexOf(entry);
        if (index >= 0) entries.set(index, entry.withDisposition(action + "（" + operator + "）"));
        applyFilter();
        return true;
    }

    /** 导出失败清单（生成 CSV 文本并缓存）。 */
    public void exportFailure() {
        List<Dtos.FailureRow> rows = filtered.stream().map(FailureEntry::row).toList();
        lastFailureCsv = toFailureCsv(rows);
    }

    /** 导出《接入整改清单》（生成 CSV 文本并缓存）。 */
    public void exportRemediation() {
        List<Dtos.FailureRow> rows = filtered.stream().map(FailureEntry::row).toList();
        lastRemediationCsv = toRemediationCsv(rows);
    }

    /** 最近一次导出的失败清单 CSV。 */
    public String lastFailureCsv() { return lastFailureCsv; }

    /** 最近一次导出的整改清单 CSV。 */
    public String lastRemediationCsv() { return lastRemediationCsv; }

    /** 导出按钮（供交互）。 */
    public JButton exportFailureButton() { return exportFailureButton; }
    /** 整改清单导出按钮（供交互）。 */
    public JButton exportRemediationButton() { return exportRemediationButton; }
    /** 处置按钮（供交互）。 */
    public JButton disposeButton() { return disposeButton; }

    /** 失败清单 CSV：优先委托 review.RemediationExporter，失败时本地适配。 */
    public static String toFailureCsv(List<Dtos.FailureRow> rows) {
        String delegated = delegate("toFailureCsv", rows);
        if (delegated != null) return delegated;
        StringBuilder sb = new StringBuilder("源行号,列名,源值,归因类别,修复建议,处置状态\n");
        for (Dtos.FailureRow r : rows) {
            sb.append(r.rowNo()).append(',').append(csv(r.column())).append(',')
                    .append(csv(r.sourceValue())).append(',').append(csv(r.reasonCategory()))
                    .append(',').append(csv(r.suggestion())).append(',')
                    .append(csv(r.disposition())).append('\n');
        }
        return sb.toString();
    }

    /** 整改清单 CSV：优先委托 review.RemediationExporter，失败时本地适配。 */
    public static String toRemediationCsv(List<Dtos.FailureRow> rows) {
        String delegated = delegate("toRemediationCsv", rows);
        if (delegated != null) return delegated;
        StringBuilder sb = new StringBuilder("源行号,列名,源值,归因类别,整改建议,归因来源,处置状态\n");
        for (Dtos.FailureRow r : rows) {
            sb.append(r.rowNo()).append(',').append(csv(r.column())).append(',')
                    .append(csv(r.sourceValue())).append(',').append(csv(r.reasonCategory()))
                    .append(',').append(csv(r.suggestion())).append(',')
                    .append(r.source() == Dtos.AttributionSource.RULE ? "规则归因" : "模型归因")
                    .append(',').append(csv(r.disposition())).append('\n');
        }
        return sb.toString();
    }

    /** 反射委托外部导出器（签名不符或类缺失时返回 null，走本地实现）。 */
    private static String delegate(String methodName, List<Dtos.FailureRow> rows) {
        try {
            Class<?> exporter = Class.forName("io.chaosforge.consortium.review.RemediationExporter");
            Method m = exporter.getMethod(methodName, List.class);
            Object result = m.invoke(null, rows);
            return result instanceof String s ? s : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String csv(String s) {
        String v = s == null ? "" : s;
        if (v.contains(",") || v.contains("\"") || v.contains("\n")) {
            return "\"" + v.replace("\"", "\"\"") + "\"";
        }
        return v;
    }
}
