package io.chaosforge.consortium.sync;

import io.chaosforge.consortium.common.Dtos.ConversionChange;
import io.chaosforge.consortium.common.Dtos.ConversionResult;
import io.chaosforge.consortium.util.Errors;
import io.chaosforge.consortium.util.Text;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 字段级转换链：按「类型 → 格式 → 字符集 → 编码」的有序子集折叠出最终落库值。
 *
 * <p>机制对应 MapperPipeline.kt:30-36：源产品用 runningFold 折叠 schema、
 * 用 fold 把值折叠成 {@code Pair<AirbyteValue, List<Change>>}。本产品把这一机制
 * 改写为字段级的转换链：逐步折叠值，同时逐步累积 {@link ConversionChange} 变更集，
 * 供审计与复核使用。
 *
 * <p>顺序敏感：阶段下标必须严格递增；声明了「格式」却没有「类型」属缺步，
 * 一律抛 SY-007，不给出「看起来对」的错误结果。编码位数不符抛 SY-004。
 * 空值直接透传，标记 {@code nullPassed=true}，不变成 0 或空串。
 */
public final class ConversionChain {

    private ConversionChain() {}

    private static final String TYPE = "type";
    private static final String FORMAT = "format";
    private static final String CHARSET = "charset";
    private static final String CODE = "code";

    private static final Map<String, String> ALIASES = stageAliases();
    private static final Map<String, Integer> ORDER = Map.of(TYPE, 0, FORMAT, 1, CHARSET, 2, CODE, 3);

    private static Map<String, String> stageAliases() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("type", TYPE); m.put("类型", TYPE);
        m.put("format", FORMAT); m.put("格式", FORMAT);
        m.put("charset", CHARSET); m.put("字符集", CHARSET);
        m.put("code", CODE); m.put("编码", CODE);
        return Map.copyOf(m);
    }

    /**
     * 折叠转换链。
     *
     * @param value 原值（原样保留在变更记录中）
     * @param steps 步骤列表，形如 type:date / format:yyyyMMdd / charset / code:dept8
     * @return 最终值与逐步变更集
     * @throws IllegalStateException 顺序错或缺步（SY-007）、编码位数不符（SY-004）
     */
    public static ConversionResult convert(String value, List<String> steps) {
        return apply(-1, value, steps);
    }

    /**
     * 带行号的转换：失败时错误码、原值、失败步骤、行号一次性给出，便于进失败清单。
     */
    public static ConversionResult convert(int rowNo, String value, List<String> steps) {
        return apply(rowNo, value, steps);
    }

    /** 某步骤序列是否合法（不执行转换）。 */
    public static boolean validOrder(List<String> steps) {
        try {
            parse(steps);
            return true;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    private static ConversionResult apply(int rowNo, String value, List<String> steps) {
        if (value == null) {
            return new ConversionResult(null,
                    List.of(new ConversionChange("null(空值跳过转换)", null, null)), true);
        }
        List<ParsedStep> parsed = parse(steps);
        List<ConversionChange> changes = new ArrayList<>();
        String current = value;
        for (ParsedStep step : parsed) {
            String next = switch (step.stage()) {
                case TYPE -> applyType(current, step.detail());
                case FORMAT -> applyFormat(current, step.detail());
                case CHARSET -> applyCharset(current);
                case CODE -> applyCode(rowNo, current, step.detail(), step.raw());
                default -> current;
            };
            changes.add(new ConversionChange(step.raw(), current, next));
            current = next;
        }
        return new ConversionResult(current, List.copyOf(changes), false);
    }

    /** 解析并校验步骤顺序，返回按序排列的步骤。 */
    private static List<ParsedStep> parse(List<String> steps) {
        List<ParsedStep> out = new ArrayList<>();
        if (steps == null || steps.isEmpty()) return out;
        boolean hasType = false;
        int lastRank = -1;
        for (String raw : steps) {
            if (raw == null || raw.isBlank()) {
                throw orderError("空步骤", raw);
            }
            String trimmed = raw.trim();
            String head = headOf(trimmed);
            String stage = ALIASES.get(head.toLowerCase(Locale.ROOT));
            if (stage == null) {
                throw orderError("未知步骤", raw);
            }
            int rank = ORDER.get(stage);
            if (rank <= lastRank) {
                throw orderError("步骤顺序错误", raw);
            }
            if (FORMAT.equals(stage) && !hasType) {
                throw orderError("声明了格式却没有类型（缺步）", raw);
            }
            hasType |= TYPE.equals(stage);
            lastRank = rank;
            out.add(new ParsedStep(stage, detailOf(trimmed), trimmed));
        }
        return out;
    }

    private static String headOf(String step) {
        for (int i = 0; i < step.length(); i++) {
            char c = step.charAt(i);
            if (c == ':' || c == '：' || c == '=' || c == '(' || c == '（') return step.substring(0, i).trim();
        }
        return step.trim();
    }

    private static String detailOf(String step) {
        for (int i = 0; i < step.length(); i++) {
            char c = step.charAt(i);
            if (c == ':' || c == '：' || c == '=') return step.substring(i + 1).trim();
        }
        return "";
    }

    private static IllegalStateException orderError(String reason, String step) {
        return new IllegalStateException("SY-007 " + Errors.message("SY-007")
                + "：" + reason + "（步骤 " + step + "）");
    }

    /** 类型步骤：确认目标类型，不改变原值（值变换由格式/编码步骤负责）。 */
    private static String applyType(String value, String detail) {
        if (detail == null || detail.isBlank()) return value;
        String t = detail.toLowerCase(Locale.ROOT);
        if (t.contains("int") || t.contains("number") || t.contains("decimal") || t.contains("数字")) {
            try {
                return new java.math.BigDecimal(value.trim()).stripTrailingZeros().toPlainString();
            } catch (NumberFormatException e) {
                return value;
            }
        }
        return value;
    }

    /** 格式步骤：日期形态归一化（yyyyMMdd、Excel 序列号、Unix 时间等）。 */
    private static String applyFormat(String value, String detail) {
        String v = value.trim();
        Text.DateShape shape = Text.detectDateShape(v);
        String d = detail == null ? "" : detail.toLowerCase(Locale.ROOT);
        boolean excel = d.contains("excel") || d.contains("序列号") || d.contains("serial");
        if (excel && shape == Text.DateShape.EXCEL_SERIAL) {
            return excelSerialToDate(v);
        }
        // 显式声明了日期格式时不猜 Excel 序列号，避免把 6 位科室码当日期改写。
        if (!d.isBlank() && shape == Text.DateShape.EXCEL_SERIAL) return value;
        return switch (shape) {
            case YYYYMMDD -> v.substring(0, 4) + "-" + v.substring(4, 6) + "-" + v.substring(6, 8);
            case YYYY_DASH_MM_DD -> normalizeDashedDate(v);
            case YYYY_MM_DD_HHMMSS -> normalizeDateTime(v);
            case EXCEL_SERIAL -> excelSerialToDate(v);
            case UNIX_SECONDS -> DateTimeFormatter.ofPattern("yyyy-MM-dd")
                    .format(Instant.ofEpochSecond(Long.parseLong(v)).atZone(ZoneId.systemDefault()));
            case UNIX_MILLIS -> DateTimeFormatter.ofPattern("yyyy-MM-dd")
                    .format(Instant.ofEpochMilli(Long.parseLong(v)).atZone(ZoneId.systemDefault()));
            case UNKNOWN -> value;
        };
    }

    private static String normalizeDashedDate(String v) {
        String[] parts = v.split("-");
        return String.format("%04d-%02d-%02d", Integer.parseInt(parts[0]),
                Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
    }

    private static String normalizeDateTime(String v) {
        String[] parts = v.split("[ T]");
        String[] date = parts[0].split("-");
        String[] time = parts.length > 1 ? parts[1].split(":") : new String[]{"0", "0", "0"};
        return String.format("%04d-%02d-%02d %02d:%02d:%02d", Integer.parseInt(date[0]),
                Integer.parseInt(date[1]), Integer.parseInt(date[2]),
                Integer.parseInt(time[0]), Integer.parseInt(time[1]), Integer.parseInt(time[2]));
    }

    /** Excel 序列号以 1899-12-30 为第 0 天（兼容 1900 闰年历史错误）。 */
    private static String excelSerialToDate(String v) {
        double serial = Double.parseDouble(v);
        LocalDate date = LocalDate.of(1899, 12, 30).plusDays((long) Math.floor(serial));
        return date.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
    }

    /** 字符集步骤：去掉 BOM 与不可见字符，保留可见文本原样。 */
    private static String applyCharset(String value) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isISOControl(c) || c == 0x200B || c == 0x200C || c == 0x200D) continue;
            sb.append(c);
        }
        return Text.stripBom(sb.toString());
    }

    /** 编码步骤：位数规整。6 位科室码补 "00" 到 8 位；位数不符抛 SY-004。 */
    private static String applyCode(int rowNo, String value, String detail, String rawStep) {
        String v = value.trim();
        String d = detail == null ? "" : detail.toLowerCase(Locale.ROOT);
        if (d.contains("icd")) {
            if (!v.matches("[A-Za-z]\\d{5}")) throw codeError(rowNo, rawStep, value);
            return v.substring(0, 1).toUpperCase(Locale.ROOT) + v.substring(1);
        }
        if (d.contains("dept6") || d.contains("pad6")) {
            if (!v.matches("\\d{8}|\\d{6}")) throw codeError(rowNo, rawStep, value);
            return v.length() == 8 ? v.substring(2) : v;
        }
        if (!v.matches("\\d{6}|\\d{8}")) throw codeError(rowNo, rawStep, value);
        return v.length() == 6 ? "00" + v : v;
    }

    private static IllegalStateException codeError(int rowNo, String step, String raw) {
        String location = rowNo > 0 ? "（行号 " + rowNo + "）" : "";
        return new IllegalStateException("SY-004 " + Errors.message("SY-004")
                + "：步骤 " + step + "，原值 " + raw + location);
    }

    private record ParsedStep(String stage, String detail, String raw) {}
}
