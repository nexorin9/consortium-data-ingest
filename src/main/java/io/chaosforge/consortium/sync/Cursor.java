package io.chaosforge.consortium.sync;

import io.chaosforge.consortium.util.Errors;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 增量游标：值与「机构 + 表名」绑定，且只允许前进。
 *
 * <p>对应源产品 extract-state.py 只保留最后一条 STATE 供下次 replay 的语义：
 * 本类的 {@link #toJson()} 只输出当前最后一条游标，不输出历史列表。
 * 回退一律显式报错（SY-001），不静默接受，避免源表被重置后把已经写过的数据再写一遍。
 *
 * <p>比较规则由 {@code type} 决定：数值按 {@link BigDecimal} 比较；时间按去分隔符后的
 * 数字序列比较（兼容 yyyyMMdd 与 yyyy-MM-dd）；其余按字符串字典序比较。
 */
public final class Cursor {

    /** 数值型游标类型别名。 */
    private static final java.util.Set<String> NUMERIC = java.util.Set.of(
            "number", "numeric", "int", "integer", "long", "decimal", "数字", "数值");

    /** 时间型游标类型别名。 */
    private static final java.util.Set<String> TEMPORAL = java.util.Set.of(
            "date", "time", "datetime", "timestamp", "日期", "时间");

    private final String institutionId;
    private final String table;
    private final String value;

    public Cursor(String institutionId, String table, String value) {
        this.institutionId = Objects.requireNonNull(institutionId, "institutionId 不能为 null");
        this.table = Objects.requireNonNull(table, "table 不能为 null");
        this.value = value;
    }

    public String institutionId() { return institutionId; }
    public String table() { return table; }
    public String value() { return value; }

    /**
     * 游标的绑定键：机构与表名共同确定一把游标，跨机构/跨表不得混用。
     */
    public String boundKey() { return institutionId + "|" + table; }

    /** 是否与给定机构、表名匹配。 */
    public boolean boundTo(String otherInstitutionId, String otherTable) {
        return institutionId.equals(otherInstitutionId) && table.equals(otherTable);
    }

    /**
     * 前进到新游标，返回新的游标对象（本对象不可变）。
     *
     * @param next 新游标值
     * @param type 比较类型（数值/时间/字符串），见类注释
     * @throws IllegalStateException 新值小于当前值时抛 SY-001
     */
    public Cursor advance(String next, String type) {
        String advanced = advance(value, next, type);
        return new Cursor(institutionId, table, advanced);
    }

    /**
     * 单调性核心：只允许前进。
     *
     * <p>{@code current} 为空表示首次同步，接受任意 {@code next}；
     * {@code next} 为空表示本次没有可推进的值，原样返回 {@code current}。
     *
     * @return 应写入 state 的游标值
     * @throws IllegalStateException 回退时抛 SY-001
     */
    public static String advance(String current, String next, String type) {
        if (next == null || next.isBlank()) return current;
        if (current == null || current.isBlank()) return next;
        int cmp = compare(current, next, type);
        if (cmp > 0) {
            throw new IllegalStateException("SY-001 " + Errors.message("SY-001")
                    + "：当前游标 " + current + "，试图回退到 " + next + "（类型 " + type + "）");
        }
        return next;
    }

    /** 比较两者大小：负数表示 current 更小，正数表示 current 更大。 */
    private static int compare(String current, String next, String type) {
        String t = type == null ? "" : type.trim().toLowerCase(java.util.Locale.ROOT);
        if (NUMERIC.contains(t)) {
            try {
                return new BigDecimal(current.trim()).compareTo(new BigDecimal(next.trim()));
            } catch (NumberFormatException e) {
                throw new IllegalStateException("SY-001 " + Errors.message("SY-001")
                        + "：数值游标无法解析（" + current + " / " + next + "）", e);
            }
        }
        if (TEMPORAL.contains(t)) {
            int cmp = compareTemporal(current, next);
            if (cmp != Integer.MIN_VALUE) return cmp;
        }
        return current.compareTo(next);
    }

    /**
     * 时间比较：按分隔符切出数字段逐段比较（年、月、日、时、分、秒），
     * 因此 2024-01-02 与 2024-1-3 也能正确比较。无法解析返回哨兵值。
     */
    private static int compareTemporal(String a, String b) {
        String[] ga = a.trim().split("\\D+");
        String[] gb = b.trim().split("\\D+");
        if (ga.length == 0 || gb.length == 0 || ga[0].isEmpty() || gb[0].isEmpty()) {
            return Integer.MIN_VALUE;
        }
        try {
            int n = Math.max(ga.length, gb.length);
            for (int i = 0; i < n; i++) {
                BigDecimal x = i < ga.length && !ga[i].isEmpty()
                        ? new BigDecimal(ga[i]) : BigDecimal.ZERO;
                BigDecimal y = i < gb.length && !gb[i].isEmpty()
                        ? new BigDecimal(gb[i]) : BigDecimal.ZERO;
                int cmp = x.compareTo(y);
                if (cmp != 0) return cmp;
            }
            return 0;
        } catch (NumberFormatException e) {
            return Integer.MIN_VALUE;
        }
    }

    /**
     * state 只保留最后一条：序列化为单条记录，不含历史数组。
     */
    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("institution_id", institutionId);
        m.put("table", table);
        m.put("bound_key", boundKey());
        m.put("cursor", value);
        return m;
    }

    @Override
    public String toString() {
        return "Cursor{" + boundKey() + ", value=" + value + "}";
    }
}
