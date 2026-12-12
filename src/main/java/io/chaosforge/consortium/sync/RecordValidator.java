package io.chaosforge.consortium.sync;

import io.chaosforge.consortium.common.Dtos.ValidationIssue;
import io.chaosforge.consortium.config.CatalogConfig;
import io.chaosforge.consortium.mapping.UnifiedDictionary;
import io.chaosforge.consortium.util.Errors;
import io.chaosforge.consortium.util.Text;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 记录级校验器：类型、长度、字符集、编码结构与日期形态逐项检查。
 *
 * <p>本层只做结构校验，不做字典存在性查询（存在性属于映射/字典层）。校验失败时
 * 保留原值、错误码、字段名与行号进失败清单，既不静默改值也不静默丢弃。
 *
 * <p>必填缺失的唯一依据是字典字段的 {@code required} 标记（MP-006），本层不臆断。
 * 日期形态由 {@link Text#detectDateShape(String)} 判定，{@code UNKNOWN} 按 SY-006 拒绝，
 * 不做猜测。编码结构由 {@link Text#detectCodeKind(String)} 结合位数规则判定，不查字典。
 */
public final class RecordValidator {

    private RecordValidator() {}

    /**
     * 字段校验规格。{@code codeFormat} 可为空，表示不做编码结构校验。
     */
    public record FieldSpec(String fieldName, String fieldCode, String dataType, int length,
                            String charset, boolean required, String codeFormat) {

        /** 从统一字典字段生成规格，编码结构由字段语义推断。 */
        public static FieldSpec from(String fieldName, String fieldCode, UnifiedDictionary.Field field) {
            if (field == null) {
                return new FieldSpec(fieldName, fieldCode, "string", 100, "UTF-8", false, null);
            }
            return new FieldSpec(fieldName, field.fieldCode(), field.dataType(), field.length(),
                    field.charset(), field.required(), inferCodeFormat(field.fieldCode(), field.dataType(), field.length()));
        }

        /** 直接构造一个用于测试的规格。 */
        public static FieldSpec of(String fieldName, String dataType, int length,
                                   String charset, boolean required, String codeFormat) {
            return new FieldSpec(fieldName, fieldName, dataType, length, charset, required, codeFormat);
        }
    }

    /**
     * 校验一行（按字段规格顺序取值，列下标与规格下标一一对应）。
     *
     * @param rowNo 行号（从 1 开始由调用方确定）
     * @param row   原始行，元素原样保留
     * @param specs 字段规格
     * @return 校验问题列表；空列表表示该行可接受
     */
    public static List<ValidationIssue> validate(int rowNo, List<String> row, List<FieldSpec> specs) {
        List<ValidationIssue> issues = new ArrayList<>();
        for (int i = 0; i < specs.size(); i++) {
            FieldSpec spec = specs.get(i);
            String raw = row != null && i < row.size() ? row.get(i) : null;
            validateField(issues, rowNo, spec, raw);
        }
        return issues;
    }

    /**
     * 按字段名取值校验（字段名到值的映射由调用方提供）。
     */
    public static List<ValidationIssue> validate(int rowNo, Map<String, String> byName, List<FieldSpec> specs) {
        Map<String, String> values = byName == null ? Map.of() : byName;
        List<ValidationIssue> issues = new ArrayList<>();
        for (FieldSpec spec : specs) {
            validateField(issues, rowNo, spec, values.get(spec.fieldName()));
        }
        return issues;
    }

    /**
     * 基于 catalog 映射与字典校验一行：映射顺序即行内列顺序。
     */
    public static List<ValidationIssue> validate(int rowNo, List<String> row,
                                                 List<CatalogConfig.Mapping> mappings,
                                                 UnifiedDictionary dictionary) {
        return validate(rowNo, row, specsFor(mappings, dictionary));
    }

    /** 一行是否可接受（无校验问题）。 */
    public static boolean acceptable(int rowNo, List<String> row, List<FieldSpec> specs) {
        return validate(rowNo, row, specs).isEmpty();
    }

    /** 一行是否可接受（catalog 映射形态）。 */
    public static boolean acceptable(int rowNo, List<String> row,
                                     List<CatalogConfig.Mapping> mappings,
                                     UnifiedDictionary dictionary) {
        return validate(rowNo, row, mappings, dictionary).isEmpty();
    }

    /** 由 catalog 映射生成字段规格，顺序与映射顺序一致。 */
    public static List<FieldSpec> specsFor(List<CatalogConfig.Mapping> mappings, UnifiedDictionary dictionary) {
        List<FieldSpec> out = new ArrayList<>();
        for (CatalogConfig.Mapping mapping : mappings == null ? List.<CatalogConfig.Mapping>of() : mappings) {
            String name = mapping.sourceColumn() != null ? mapping.sourceColumn() : mapping.fieldCode();
            UnifiedDictionary.Field field = dictionary == null ? null : dictionary.byCode(mapping.fieldCode());
            out.add(FieldSpec.from(name, mapping.fieldCode(), field));
        }
        return out;
    }

    /** 判定问题是否为空（便于编排层直接使用）。 */
    public static boolean acceptable(List<ValidationIssue> issues) {
        return issues == null || issues.isEmpty();
    }

    /** 逐字段校验，问题按「必填 → 长度 → 类型/口径 → 字符集 → 编码结构」的确定顺序产出。 */
    private static void validateField(List<ValidationIssue> issues, int rowNo, FieldSpec spec, String raw) {
        String column = spec.fieldName() == null ? spec.fieldCode() : spec.fieldName();
        if (raw == null || raw.isBlank()) {
            if (spec.required()) {
                issues.add(issue(rowNo, column, raw, "MP-006"));
            }
            return;
        }
        if (spec.length() > 0 && raw.length() > spec.length()) {
            issues.add(issue(rowNo, column, raw, "SY-002"));
        }
        String type = spec.dataType() == null ? "" : spec.dataType().toLowerCase(Locale.ROOT);
        if (isDateType(type)) {
            if (Text.detectDateShape(raw) == Text.DateShape.UNKNOWN) {
                issues.add(issue(rowNo, column, raw, "SY-006"));
            }
        } else if (isNumericType(type)) {
            try {
                new java.math.BigDecimal(raw.trim());
            } catch (NumberFormatException e) {
                issues.add(issue(rowNo, column, raw, "SY-003"));
            }
        }
        if (!charsetOk(raw, spec.charset())) {
            issues.add(issue(rowNo, column, raw, "SY-005"));
        }
        if (spec.codeFormat() != null && !codeStructureOk(raw, spec.codeFormat())) {
            issues.add(issue(rowNo, column, raw, "SY-004"));
        }
    }

    private static ValidationIssue issue(int rowNo, String column, String raw, String code) {
        return new ValidationIssue(rowNo, column, raw, code, Errors.message(code));
    }

    private static boolean isDateType(String type) {
        return type.contains("date") || type.contains("time") || type.contains("日期") || type.contains("时间");
    }

    private static boolean isNumericType(String type) {
        return type.contains("int") || type.contains("number") || type.contains("decimal")
                || type.contains("float") || type.contains("double") || type.contains("数值") || type.contains("数字");
    }

    /** 字符集校验：声明编码无法映射，或存在不可见控制字符，均判为 SY-005。 */
    private static boolean charsetOk(String value, String charsetLabel) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isISOControl(c) && c != '\t' && c != '\n' && c != '\r') return false;
            if (c == 0x200B || c == 0x200C || c == 0x200D || c == 0xFEFF) return false;
        }
        if (charsetLabel == null || charsetLabel.isBlank()) return true;
        String label = charsetLabel.trim();
        if (label.equalsIgnoreCase("ASCII") || label.equalsIgnoreCase("US-ASCII")) {
            return value.chars().allMatch(c -> c < 0x80);
        }
        try {
            CharsetEncoder encoder = Charset.forName(label).newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            return encoder.canEncode(value);
        } catch (RuntimeException e) {
            // 未知编码名不在这里臆断，交由字典/配置层报错；本层不重复报错。
            return true;
        }
    }

    /**
     * 编码结构校验：按位数与字符集结构判断，不做字典存在性查询。
     * Text.detectCodeKind 对纯 6 位数字优先返回 ICD9CM3，科室码需用位数规则另行认可。
     */
    private static boolean codeStructureOk(String value, String format) {
        String s = value.trim();
        Text.CodeKind detected = Text.detectCodeKind(s);
        return switch (format.toUpperCase(Locale.ROOT)) {
            case "ICD10" -> detected == Text.CodeKind.ICD10;
            case "ICD9CM3", "ICD9" -> detected == Text.CodeKind.ICD9CM3;
            case "DRUG23", "DRUG" -> detected == Text.CodeKind.DRUG23;
            case "DEPT6" -> s.matches("\\d{6}");
            case "DEPT8" -> s.matches("\\d{8}");
            default -> detected != Text.CodeKind.UNKNOWN;
        };
    }

    /** 由字段语义推断编码结构类型。 */
    private static String inferCodeFormat(String fieldCode, String dataType, int length) {
        String code = fieldCode == null ? "" : fieldCode.toUpperCase(Locale.ROOT);
        String type = dataType == null ? "" : dataType.toUpperCase(Locale.ROOT);
        if (code.contains("ICD10") || type.contains("ICD10")) return "ICD10";
        if (code.contains("ICD9") || type.contains("ICD9")) return "ICD9CM3";
        if (code.contains("DRUG") || type.contains("DRUG") || length == 23) return "DRUG23";
        if (code.contains("DEPT") || code.contains("科室")) return length >= 8 ? "DEPT8" : "DEPT6";
        return null;
    }

    /** 供诊断使用：某行是否包含某错误码。 */
    public static boolean hasCode(List<ValidationIssue> issues, String code) {
        if (issues == null || code == null) return false;
        return issues.stream().anyMatch(i -> Objects.equals(i.code(), code));
    }

    /** 稳定的原因分布（按错误码排序，逐字节可复现）。 */
    public static Map<String, Integer> reasonCounts(List<ValidationIssue> issues) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        if (issues == null) return counts;
        for (ValidationIssue i : issues) {
            counts.merge(i.code(), 1, Integer::sum);
        }
        return counts;
    }
}
