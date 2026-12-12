package io.chaosforge.consortium.review;

import io.chaosforge.consortium.util.Errors;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 拒收原因受控枚举：把网关回执的 {@code reason_code} 收敛为七类可解释原因。
 *
 * <p>源产品（Airbyte source-asana 的 {@code run.py}）只提供统一错误信封
 * {@code message + stack_trace}，没有"拒收原因分类""修复建议模板"这一层；
 * <b>本枚举及后续归因、整改清单生成在源产品中无对应模块，属本项目新建能力</b>。
 *
 * <p>每一类都绑定一个 {@link Errors} 表中的用户可见错误码、一句中文说明和一条
 * 可填充的修复建议模板，避免把堆栈或原始报文直接暴露给成员单位。
 */
public enum RejectReason {

    /** 长度超限：源值长度超过统一字段上限。 */
    LENGTH_EXCEEDED("SY-002", "长度超限：源值长度超过统一字段上限",
            "请成员单位核实「{字段}」原值长度（当前形态：{形态}），按统一字段上限裁剪或改字段后重传。"),

    /** 类型不符：源值与统一字段的期望类型不一致，或缺少必要转换步骤。 */
    TYPE_MISMATCH("SY-003", "类型不符：源值与统一字段期望类型不一致",
            "请核对「{字段}」的期望类型与源值（当前形态：{形态}），补充或修正转换步骤后重传。"),

    /** 编码位数不符：编码类字段的位数/规则与字典定义不一致。 */
    CODE_DIGITS("SY-004", "编码位数不符：编码位数或编码规则与定义不一致",
            "请按编码规则核对「{字段}」（当前形态：{形态}），补零或规整后再传。"),

    /** 字符集异常：源文件编码不一致、乱码或含非法字符。 */
    CHARSET_ERROR("SY-005", "字符集异常：编码不一致或出现非法字符",
            "请确认源文件编码并核查「{字段}」生僻字（当前形态：{形态}），转码后重传。"),

    /** 必填缺失：统一字段要求必填但源端未提供或为空。 */
    REQUIRED_MISSING("MP-006", "必填缺失：必填字段未取值",
            "请补充「{字段}」源列（当前形态：{形态}），或申请豁免并留痕后重传。"),

    /** 字典不匹配：取值不在当前字典版本的定义域内。 */
    DICTIONARY_MISMATCH("MP-005", "字典不匹配：取值不在当前字典版本定义域内",
            "请核对字典版本与「{字段}」取值（当前形态：{形态}），按字典规整后重传。"),

    /** 其他：无法自动归类，保留原始 message 交人工复核。 */
    OTHER("RV-001", "其他：原因未知，保留原始信息人工复核",
            "「{字段}」的原始拒收原因无法自动归类（当前形态：{形态}），请保留原始 message 人工复核。");

    private final String errorCode;
    private final String description;
    private final String suggestionTemplate;

    RejectReason(String errorCode, String description, String suggestionTemplate) {
        this.errorCode = errorCode;
        this.description = description;
        this.suggestionTemplate = suggestionTemplate;
    }

    /** 绑定的用户可见错误码（来自 {@link Errors} 表）。 */
    public String errorCode() { return errorCode; }

    /** 中文说明（不展示堆栈）。 */
    public String description() { return description; }

    /** 修复建议模板，含占位符「{字段}」「{形态}」。 */
    public String suggestionTemplate() { return suggestionTemplate; }

    /** 用字段名与脱敏值形态填充模板，生成成员单位看得懂的整改建议。 */
    public String suggestion(String field, String shape) {
        String f = (field == null || field.isBlank()) ? "未知列" : field;
        String s = (shape == null || shape.isBlank()) ? "未知形态" : shape;
        return suggestionTemplate.replace("{字段}", f).replace("{形态}", s);
    }

    /** 该类别对应的错误码文案（错误码表视图底层数据）。 */
    public String uiText() { return Errors.message(errorCode) + "：" + Errors.hint(errorCode); }

    /** 归一化别名：统一大写、连字符与空格转下划线，便于网关多种写法兼容。 */
    private static String normalize(String code) {
        if (code == null) return "";
        return code.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
    }

    private static final Map<String, RejectReason> ALIASES = new LinkedHashMap<>();

    private static void alias(String key, RejectReason reason) {
        ALIASES.put(normalize(key), reason);
    }

    static {
        alias("LENGTH_EXCEEDED", LENGTH_EXCEEDED);
        alias("LENGTH", LENGTH_EXCEEDED);
        alias("TOO_LONG", LENGTH_EXCEEDED);
        alias("MAX_LENGTH", LENGTH_EXCEEDED);
        alias("SY-002", LENGTH_EXCEEDED);
        alias("长度超限", LENGTH_EXCEEDED);
        alias("超长", LENGTH_EXCEEDED);

        alias("TYPE_MISMATCH", TYPE_MISMATCH);
        alias("TYPE", TYPE_MISMATCH);
        alias("WRONG_TYPE", TYPE_MISMATCH);
        alias("SY-003", TYPE_MISMATCH);
        alias("类型不符", TYPE_MISMATCH);
        alias("类型错误", TYPE_MISMATCH);

        alias("CODE_DIGITS", CODE_DIGITS);
        alias("DIGITS", CODE_DIGITS);
        alias("CODE_LENGTH", CODE_DIGITS);
        alias("SY-004", CODE_DIGITS);
        alias("编码位数不符", CODE_DIGITS);
        alias("编码位数", CODE_DIGITS);

        alias("CHARSET_ERROR", CHARSET_ERROR);
        alias("CHARSET", CHARSET_ERROR);
        alias("ENCODING", CHARSET_ERROR);
        alias("SY-005", CHARSET_ERROR);
        alias("字符集异常", CHARSET_ERROR);
        alias("乱码", CHARSET_ERROR);

        alias("REQUIRED_MISSING", REQUIRED_MISSING);
        alias("REQUIRED", REQUIRED_MISSING);
        alias("MISSING", REQUIRED_MISSING);
        alias("NOT_NULL", REQUIRED_MISSING);
        alias("MP-006", REQUIRED_MISSING);
        alias("必填缺失", REQUIRED_MISSING);
        alias("必填", REQUIRED_MISSING);

        alias("DICTIONARY_MISMATCH", DICTIONARY_MISMATCH);
        alias("DICTIONARY", DICTIONARY_MISMATCH);
        alias("NOT_IN_DICTIONARY", DICTIONARY_MISMATCH);
        alias("MP-005", DICTIONARY_MISMATCH);
        alias("字典不匹配", DICTIONARY_MISMATCH);
        alias("字典", DICTIONARY_MISMATCH);

        alias("OTHER", OTHER);
        alias("UNKNOWN", OTHER);
        alias("RV-001", OTHER);
        alias("其他", OTHER);
        alias("未知", OTHER);
    }

    /** 别名表快照（规则版本化时可查看当前受控映射）。 */
    public static Map<String, RejectReason> aliasTable() { return new LinkedHashMap<>(ALIASES); }

    /**
     * 严格解析：只接受受控枚举名与已登记别名；无法识别返回 {@code null}。
     * 引擎的模型输出校验使用本方法，避免未知码被宽松地当作 OTHER 接受。
     */
    public static RejectReason tryParse(String code) {
        if (code == null) return null;
        String key = normalize(code);
        if (key.isEmpty()) return null;
        RejectReason alias = ALIASES.get(key);
        if (alias != null) return alias;
        for (RejectReason r : values()) {
            if (r.name().equals(key)) return r;
        }
        return null;
    }

    /**
     * 网关 reason_code 到受控类别的宽松映射：未知一律归 {@link #OTHER}，并保留原始 message。
     */
    public static RejectReason fromReasonCode(String code) {
        RejectReason r = tryParse(code);
        return r == null ? OTHER : r;
    }
}
