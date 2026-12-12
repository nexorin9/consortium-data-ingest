package io.chaosforge.consortium.ui;

import io.chaosforge.consortium.common.Dtos;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;

/**
 * 映射确认表：模型给建议，人逐条拍板，拍板结果落 catalog 并留痕。
 *
 * <p>列 = 源列 / 源值样例 / 建议统一字段 / 置信 / 依据 / 状态 / 操作。
 * 支持确认 / 驳回 / 改判三动作；依据可展开；歧义行高亮并给「选主 / 标主次 /
 * 驳回」三动作；游标候选下拉显示排序依据与字典序警告；编码转换项逐行确认；
 * 批量确认仅对「无歧义且有依据」行开放；未人工选定游标时投产不可用。
 */
public class MappingTablePanel extends JPanel {

    private static final long serialVersionUID = 1L;

    /** 单条映射的确认状态。 */
    public enum Status { PENDING("未确认"), CONFIRMED("已确认"), REJECTED("已驳回"), AMBIGUOUS("有歧义");

        private final String zh;
        Status(String zh) { this.zh = zh; }
        /** 中文状态名。 */
        public String zh() { return zh; }
    }

    /** 可变的映射行（包含人工裁决结果）。 */
    public static final class MappingItem {
        private final String sourceColumn;
        private final String sample;
        private final String suggestedField;
        private final String confidence;
        private final String basis;
        private final boolean ambiguous;
        private final List<String> candidates;
        private final String sampleEvidence;
        private final String dictionaryDefinition;
        private final String dictionaryVersion;
        private Status status;
        private String operator = "";
        private String overrideField = "";
        private String primaryField = "";
        private List<String> secondaryFields = new ArrayList<>();

        /** 简化构造（其余依据字段自动置空，适合内存测试数据）。 */
        public MappingItem(String sourceColumn, String sample, String suggestedField,
                           String confidence, String basis, boolean ambiguous) {
            this(sourceColumn, sample, suggestedField, confidence, basis, ambiguous,
                    List.of(suggestedField), "", "", "");
        }

        /** 完整构造。 */
        public MappingItem(String sourceColumn, String sample, String suggestedField,
                           String confidence, String basis, boolean ambiguous,
                           List<String> candidates, String sampleEvidence,
                           String dictionaryDefinition, String dictionaryVersion) {
            this.sourceColumn = nvl(sourceColumn);
            this.sample = nvl(sample);
            this.suggestedField = nvl(suggestedField);
            this.confidence = nvl(confidence);
            this.basis = nvl(basis);
            this.ambiguous = ambiguous;
            this.candidates = candidates == null ? List.of() : List.copyOf(candidates);
            this.sampleEvidence = nvl(sampleEvidence);
            this.dictionaryDefinition = nvl(dictionaryDefinition);
            this.dictionaryVersion = nvl(dictionaryVersion);
            this.status = ambiguous ? Status.AMBIGUOUS : Status.PENDING;
        }

        private static String nvl(String s) { return s == null ? "" : s; }

        /** 源列名。 */
        public String sourceColumn() { return sourceColumn; }
        /** 源值样例。 */
        public String sample() { return sample; }
        /** 建议统一字段。 */
        public String suggestedField() { return suggestedField; }
        /** 置信描述。 */
        public String confidence() { return confidence; }
        /** 建议依据（空表示依据缺失）。 */
        public String basis() { return basis; }
        /** 是否歧义行。 */
        public boolean ambiguous() { return ambiguous; }
        /** 候选字段集。 */
        public List<String> candidates() { return candidates; }
        /** 样例证据。 */
        public String sampleEvidence() { return sampleEvidence; }
        /** 字典字段定义。 */
        public String dictionaryDefinition() { return dictionaryDefinition; }
        /** 字典版本。 */
        public String dictionaryVersion() { return dictionaryVersion; }
        /** 当前状态。 */
        public Status status() { return status; }
        /** 操作人。 */
        public String operator() { return operator; }

        /** 最终字段（改判后取改判值，否则取建议值）。 */
        public String effectiveField() {
            return overrideField.isEmpty() ? suggestedField : overrideField;
        }

        /** 确认行（依据缺失时返回 false，不允许进入确认态）。 */
        boolean doConfirm(String who) {
            if (basis.isBlank()) return false;
            status = Status.CONFIRMED;
            operator = who == null ? "" : who;
            return true;
        }

        /** 改判并确认。 */
        boolean doOverride(String who, String fieldCode) {
            if (fieldCode == null || fieldCode.isBlank()) return false;
            overrideField = fieldCode;
            status = Status.CONFIRMED;
            operator = who == null ? "" : who;
            return true;
        }

        /** 驳回行。 */
        boolean doReject(String who) {
            status = Status.REJECTED;
            operator = who == null ? "" : who;
            return true;
        }

        /** 选主映射（歧义行专用）。 */
        boolean choosePrimary(String who, String fieldCode) {
            if (fieldCode == null || fieldCode.isBlank()) return false;
            primaryField = fieldCode;
            overrideField = fieldCode;
            status = Status.CONFIRMED;
            operator = who == null ? "" : who;
            return true;
        }

        /** 标主次（歧义行专用：主字段保留，其余为次）。 */
        boolean markSecondary(String who, String primary, List<String> secondary) {
            if (primary == null || primary.isBlank()) return false;
            primaryField = primary;
            overrideField = primary;
            secondaryFields = secondary == null ? new ArrayList<>() : new ArrayList<>(secondary);
            status = Status.CONFIRMED;
            operator = who == null ? "" : who;
            return true;
        }

        /** 主字段（未裁决返回空串）。 */
        public String primaryField() { return primaryField; }
        /** 次字段列表。 */
        public List<String> secondaryFields() { return List.copyOf(secondaryFields); }
    }

    /** 一张表的表模型。 */
    private final class Model extends AbstractTableModel {
        private static final long serialVersionUID = 1L;
        private final String[] headers = {"源列", "源值样例", "建议统一字段", "置信", "依据", "状态", "操作"};

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return headers.length; }
        @Override public String getColumnName(int column) { return headers[column]; }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            MappingItem x = rows.get(rowIndex);
            return switch (columnIndex) {
                case 0 -> x.sourceColumn();
                case 1 -> x.sample();
                case 2 -> x.effectiveField();
                case 3 -> x.confidence();
                case 4 -> x.basis();
                case 5 -> x.status().zh();
                case 6 -> "确认 / 驳回 / 改判";
                default -> "";
            };
        }
    }

    private final Model model = new Model();
    private final JTable table = new JTable(model);
    private final List<MappingItem> rows = new ArrayList<>();
    private final JComboBox<String> cursorBox = new JComboBox<>();
    private final List<Dtos.CursorOption> cursorOptions = new ArrayList<>();
    private Dtos.CursorOption selectedCursor;
    private final JLabel basisDetail = new JLabel("");
    private final List<Map<String, String>> conversions = new ArrayList<>();
    private final List<Boolean> conversionConfirmed = new ArrayList<>();

    /** 构造映射确认表面板。 */
    public MappingTablePanel() {
        super(new BorderLayout(Theme.SPACE_2, Theme.SPACE_2));
        setBackground(Theme.color(Theme.C_WINDOW));
        table.setRowHeight(Theme.ROW_HEIGHT);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.setDefaultRenderer(Object.class, new MappingRenderer());
        table.getSelectionModel().addListSelectionListener(e -> {
            int row = table.getSelectedRow();
            basisDetail.setText(row >= 0 && row < rows.size() ? basisText(row) : "");
        });
        add(new JScrollPane(table), BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(Theme.SPACE_2, Theme.SPACE_2));
        JPanel cursorRow = new JPanel(new FlowLayout(FlowLayout.LEFT, Theme.SPACE_2, 0));
        cursorRow.add(new JLabel("增量游标候选："));
        cursorRow.add(cursorBox);
        cursorBox.addActionListener(e -> {
            int i = cursorBox.getSelectedIndex();
            selectedCursor = i >= 0 && i < cursorOptions.size() ? cursorOptions.get(i) : null;
        });
        bottom.add(cursorRow, BorderLayout.NORTH);
        basisDetail.setFont(Theme.font(Theme.SIZE_LABEL, 0));
        basisDetail.setForeground(Theme.color(Theme.C_MUTED));
        bottom.add(basisDetail, BorderLayout.CENTER);
        add(bottom, BorderLayout.PAGE_END);
    }

    /** 载入映射行（复制内部列表，不持有外部引用）。 */
    public void setRows(List<MappingItem> input) {
        rows.clear();
        if (input != null) rows.addAll(input);
        model.fireTableDataChanged();
    }

    /** 当前映射行（只读副本）。 */
    public List<MappingItem> rows() {
        return List.copyOf(rows);
    }

    /** 确认一行；依据缺失或行号越界返回 false。 */
    public boolean confirmRow(int row, String operator) {
        if (!valid(row)) return false;
        boolean ok = rows.get(row).doConfirm(operator);
        changed(row);
        return ok;
    }

    /** 驳回一行。 */
    public boolean rejectRow(int row, String operator) {
        if (!valid(row)) return false;
        boolean ok = rows.get(row).doReject(operator);
        changed(row);
        return ok;
    }

    /** 改判一行的统一字段（改判即完成确认）。 */
    public boolean overrideRow(int row, String operator, String fieldCode) {
        if (!valid(row)) return false;
        boolean ok = rows.get(row).doOverride(operator, fieldCode);
        changed(row);
        return ok;
    }

    /** 歧义行「选主」。 */
    public boolean choosePrimary(int row, String operator, String fieldCode) {
        if (!valid(row)) return false;
        boolean ok = rows.get(row).choosePrimary(operator, fieldCode);
        changed(row);
        return ok;
    }

    /** 歧义行「标主次」。 */
    public boolean markSecondary(int row, String operator, String primary, List<String> secondary) {
        if (!valid(row)) return false;
        boolean ok = rows.get(row).markSecondary(operator, primary, secondary);
        changed(row);
        return ok;
    }

    private boolean valid(int row) { return row >= 0 && row < rows.size(); }

    private void changed(int row) {
        model.fireTableRowsUpdated(row, row);
    }

    /** 批量确认可处理的行：无歧义、有依据、且仍未确认/驳回。 */
    public List<Integer> batchConfirmableRows() {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            MappingItem x = rows.get(i);
            if (!x.ambiguous() && !x.basis().isBlank() && x.status() == Status.PENDING) out.add(i);
        }
        return out;
    }

    /** 批量确认所有满足条件的行（歧义行必须逐条处理）。 */
    public int batchConfirm(String operator) {
        int count = 0;
        for (int i : batchConfirmableRows()) if (confirmRow(i, operator)) count++;
        return count;
    }

    /** 展开依据：样例值 + 字典字段定义 + 字典版本；歧义行额外列候选。 */
    public String basisText(int row) {
        if (!valid(row)) return "";
        MappingItem x = rows.get(row);
        StringBuilder sb = new StringBuilder();
        sb.append("样例值：").append(x.sample().isEmpty() ? "（无）" : x.sample())
                .append("；字典定义：").append(x.dictionaryDefinition().isEmpty()
                        ? x.basis() : x.dictionaryDefinition())
                .append("；字典版本：").append(x.dictionaryVersion().isEmpty()
                        ? "（未标注）" : x.dictionaryVersion());
        if (x.ambiguous() && !x.candidates().isEmpty()) {
            sb.append("；候选：").append(String.join(" / ", x.candidates()));
        }
        return sb.toString();
    }

    /** 设置游标候选（下拉列出排序依据与字典序警告）。 */
    public void setCursorOptions(List<Dtos.CursorOption> options) {
        cursorOptions.clear();
        if (options != null) cursorOptions.addAll(options);
        DefaultComboBoxModel<String> cm = new DefaultComboBoxModel<>();
        for (Dtos.CursorOption o : cursorOptions) cm.addElement(cursorOptionText(o));
        cursorBox.setModel(cm);
        selectedCursor = cursorOptions.isEmpty() ? null : cursorOptions.get(0);
        if (!cursorOptions.isEmpty()) cursorBox.setSelectedIndex(0);
    }

    /** 游标候选的展示文本：单调性 / 非空率 / 唯一率 / 得分 + 字典序警告。 */
    public static String cursorOptionText(Dtos.CursorOption o) {
        if (o == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append(o.column()).append("｜单调=").append(o.monotonic() ? "是" : "否")
                .append("｜非空率=").append(String.format("%.2f", o.nonNullRate()))
                .append("｜唯一率=").append(String.format("%.2f", o.uniqueRate()))
                .append("｜排序得分=").append(String.format("%.2f", o.score()));
        if (o.warning() != null && !o.warning().isBlank()) {
            sb.append("｜警告：").append(o.warning());
        } else {
            sb.append("｜注意：字典序不等于时间序，需人工确认单调性");
        }
        return sb.toString();
    }

    /** 当前游标候选（未选返回 null）。 */
    public Dtos.CursorOption selectedCursor() {
        return selectedCursor;
    }

    /** 游标候选列表（只读副本）。 */
    public List<Dtos.CursorOption> cursorOptions() {
        return List.copyOf(cursorOptions);
    }

    /** 编码转换项逐行登记（类型 / 格式 / 字符集 / 编码）。 */
    public void setConversions(List<String> steps) {
        conversions.clear();
        conversionConfirmed.clear();
        if (steps != null) {
            for (String s : steps) {
                Map<String, String> one = new LinkedHashMap<>();
                one.put("step", s);
                conversions.add(one);
                conversionConfirmed.add(false);
            }
        }
    }

    /** 逐行确认一个编码转换步骤。 */
    public boolean confirmConversion(int index) {
        if (index < 0 || index >= conversionConfirmed.size()) return false;
        conversionConfirmed.set(index, true);
        return true;
    }

    /** 编码转换步骤数。 */
    public int conversionCount() { return conversions.size(); }

    /** 指定转换步骤是否已确认。 */
    public boolean conversionConfirmed(int index) {
        return index >= 0 && index < conversionConfirmed.size() && conversionConfirmed.get(index);
    }

    /**
     * 投产闸门：必须已人工选定游标、存在映射行、所有行均已处置（确认或驳回）、
     * 且所有确认行都有依据。
     */
    public boolean canCommit() {
        if (selectedCursor == null || rows.isEmpty()) return false;
        for (MappingItem x : rows) {
            if (x.status() != Status.CONFIRMED && x.status() != Status.REJECTED) return false;
            if (x.status() == Status.CONFIRMED && x.basis().isBlank()) return false;
        }
        return true;
    }

    /** 底层表格（供交互与外部扩展）。 */
    public JTable table() { return table; }

    /** 歧义行高亮 + 状态色渲染；数值列右对齐（本表置信为文本，保持左对齐）。 */
    private final class MappingRenderer extends DefaultTableCellRenderer {
        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            Component c = super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
            setBorder(Theme.cellPadding());
            setFont(Theme.font(Theme.SIZE_BODY, 0));
            if (!isSelected && row >= 0 && row < rows.size()) {
                MappingItem x = rows.get(row);
                if (x.ambiguous()) {
                    setBackground(Theme.color(Theme.C_WARNING_BG));
                } else if (column == 5) {
                    setBackground(x.status() == Status.CONFIRMED
                            ? Theme.color(Theme.C_SUCCESS_BG)
                            : x.status() == Status.REJECTED
                                    ? Theme.color(Theme.C_DANGER_BG) : Theme.color(Theme.C_CARD));
                } else {
                    setBackground(Theme.color(Theme.C_CARD));
                }
                setForeground(column == 3 && !x.basis().isBlank()
                        ? Theme.color(Theme.C_WARNING) : Theme.color(Theme.C_TEXT));
            } else if (!isSelected) {
                setBackground(Theme.color(Theme.C_CARD));
                setForeground(Theme.color(Theme.C_TEXT));
            }
            return c;
        }
    }
}
