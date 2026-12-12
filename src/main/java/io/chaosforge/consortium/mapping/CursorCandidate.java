package io.chaosforge.consortium.mapping;

import io.chaosforge.consortium.common.Dtos.CursorOption;
import io.chaosforge.consortium.common.Dtos.SampleTable;
import io.chaosforge.consortium.util.Errors;
import io.chaosforge.consortium.util.Text;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 增量游标候选枚举：只在样例表的源列集合内枚举，不自动选定。
 *
 * <p>每列识别类型（数值/时间/字符串，时间形态含 yyyyMMdd、yyyy-MM-dd、Excel 序列号），
 * 依据抽样行判定 monotonic（单调不减）、nonNullRate、uniqueRate，并给出 warning 与 score；
 * 返回按 score 降序排列的候选清单，<b>最终游标一律人工确认</b>（对应 SY-009 写入闸门）。
 *
 * <p>字符串游标按字典序单调，<b>字典序不等于时间序</b>（如 "2026-1-10" 小于 "2026-1-2"），
 * 因此字符串候选必须带 warning 提示人工确认。
 *
 * <p><b>跨机构语义不复用</b>：semanticByInstitution 以列名为 key 记录各机构语义标签集合
 * （如 就诊日期 → {INST_A:时间, INST_B:字符串}）。同一列名在 B 机构绝不沿用 A 机构的类型/游标结论，
 * 语义标签不止一种时追加 MP-003 警告；这与 {@link MappingAdvisor} 的同名跨机构歧义拒绝保持一致。
 */
public final class CursorCandidate {

    /** 数值游标类型。 */
    public static final String TYPE_NUMBER = "数值";
    /** 时间游标类型。 */
    public static final String TYPE_TIME = "时间";
    /** 字符串游标类型。 */
    public static final String TYPE_STRING = "字符串";

    private CursorCandidate() {}

    /**
     * 枚举游标候选（只来自 sample.header 中的源列，不臆造列）。
     *
     * @param sample               样例表
     * @param semanticByInstitution 列名 → 各机构语义标签集合；可为 null
     * @return 按 score 降序的候选列表（monotonic 优先 + nonNullRate 高 + uniqueRate 高）
     */
    public static List<CursorOption> enumerate(SampleTable sample,
                                               Map<String, Set<String>> semanticByInstitution) {
        List<CursorOption> out = new ArrayList<>();
        if (sample == null) return out;
        for (int index = 0; index < sample.header().size(); index++) {
            String column = sample.header().get(index);
            List<String> values = new ArrayList<>();
            int nonNull = 0;
            for (int r = 0; r < sample.rowCount(); r++) {
                String cell = sample.cell(r, index);
                if (cell != null && !cell.isBlank()) {
                    values.add(cell.trim());
                    nonNull++;
                }
            }
            int total = sample.rowCount();
            double nonNullRate = total == 0 ? 0.0 : round((double) nonNull / total);
            double uniqueRate = nonNull == 0 ? 0.0 : round((double) new LinkedHashSet<>(values).size() / nonNull);
            String type = detectType(values, nonNull);
            boolean monotonic = isMonotonic(values, type);
            String warning = warning(column, type, values, semanticByInstitution);
            double score = round((monotonic ? 100.0 : 0.0) + 60.0 * nonNullRate + 40.0 * uniqueRate);
            out.add(new CursorOption(column, type, monotonic, nonNullRate, uniqueRate, warning, score));
        }
        out.sort(Comparator.comparingDouble(CursorOption::score).reversed());
        return out;
    }

    /** 类型判定：时间形态优先（含 Excel 序列号），其次纯数值，其余为字符串。 */
    private static String detectType(List<String> values, int nonNull) {
        if (nonNull == 0) return TYPE_STRING;
        int time = 0;
        int numeric = 0;
        for (String v : values) {
            if (Text.detectDateShape(v) != Text.DateShape.UNKNOWN) time++;
            else if (isNumeric(v)) numeric++;
        }
        if (time == nonNull) return TYPE_TIME;
        if (numeric == nonNull) return TYPE_NUMBER;
        return TYPE_STRING;
    }

    /** 数值判定：可带正负号的数字（含小数）。 */
    private static boolean isNumeric(String value) {
        if (value == null || value.isBlank()) return false;
        return value.trim().matches("[+-]?\\d+(\\.\\d+)?");
    }

    /** 归一化可比较键：数值与时间统一成定长数字串，字符串保留原文（字典序）。 */
    private static String compareKey(String value, String type) {
        if (TYPE_STRING.equals(type)) return value;
        Text.DateShape shape = Text.detectDateShape(value);
        if (TYPE_TIME.equals(type) && shape == Text.DateShape.YYYY_DASH_MM_DD) {
            String[] parts = value.split("-");
            return String.format("%04d%02d%02d", Integer.parseInt(parts[0]),
                    Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
        }
        if (TYPE_TIME.equals(type) && shape == Text.DateShape.YYYYMMDD) return value;
        try {
            return String.format("%020.6f", new BigDecimal(value));
        } catch (NumberFormatException ignored) {
            return value;
        }
    }

    /** 单调不减（允许相等）；无可比较值时返回 false（空列不得当游标）。 */
    private static boolean isMonotonic(List<String> values, String type) {
        if (values.isEmpty()) return false;
        String previous = null;
        for (String v : values) {
            String key = compareKey(v, type);
            if (previous != null && key.compareTo(previous) < 0) return false;
            previous = key;
        }
        return true;
    }

    /** 警告：字符串字典序、Excel 序列号基准、跨机构语义不同不复用。 */
    private static String warning(String column, String type, List<String> values,
                                  Map<String, Set<String>> semanticByInstitution) {
        List<String> warnings = new ArrayList<>();
        if (TYPE_STRING.equals(type) && isMonotonic(values, type)) {
            warnings.add("字符串游标按字典序单调，字典序不等于时间序，须人工确认是否可作增量游标");
        }
        boolean excel = false;
        for (String v : values) {
            if (Text.detectDateShape(v) == Text.DateShape.EXCEL_SERIAL) { excel = true; break; }
        }
        if (excel) warnings.add("时间形态为 Excel 序列号，须确认基准日期与转换规则（SY-006）");
        if (semanticByInstitution != null) {
            Set<String> semantics = semanticByInstitution.get(column);
            if (semantics != null && semantics.size() > 1) {
                warnings.add(Errors.get("MP-003").code() + " 跨机构语义不同（" + String.join(" / ", semantics)
                        + "）：B 机构不沿用 A 机构结论，须按机构分别确认");
            }
        }
        return warnings.isEmpty() ? "" : String.join("；", warnings);
    }

    private static double round(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
