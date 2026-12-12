package io.chaosforge.consortium.model;

import io.chaosforge.consortium.common.Dtos.ModelSuggestion;
import io.chaosforge.consortium.common.Dtos.Whitelist;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 受控输出校验器（映射建议与归因建议共用）。
 *
 * <p>模型输出一律是"建议"，不得直接当结论用。本校验器按四类白名单逐项判定：
 * <ol>
 *   <li>统一字段 ∈ {@link Whitelist#fieldCodes()}（来自 UnifiedDictionary 的 field_code 集合）</li>
 *   <li>转换类型 ∈ {@link Whitelist#conversions()}（受控枚举）</li>
 *   <li>游标候选 ∈ {@link Whitelist#cursorColumns()}（源列集合）</li>
 *   <li>归因 reason_code ∈ {@link Whitelist#reasonCodes()}（受控枚举）</li>
 * </ol>
 *
 * <p>任一违约即整条否决，不做"取部分字段凑合"。本类只做判定，
 * 校验失败重试 1 次的编排不在本类（由 mapping/ModelMapper、review/AttributionEngine 负责），
 * 失败结论由调用方映射为 MD-005 并写入 {@link ModelCallAudit}。
 *
 * <p>两种用途各有一套白名单定义：映射用途关注前三类，归因用途关注 reason_code，
 * 未出现在建议数据中的键自动跳过校验。
 */
public final class ControlledValidator {

    /** 建议数据中"统一字段"的键名。 */
    public static final String KEY_FIELD_CODES = "fieldCodes";
    /** 建议数据中"转换类型"的键名。 */
    public static final String KEY_CONVERSIONS = "conversions";
    /** 建议数据中"游标候选"的键名。 */
    public static final String KEY_CURSOR_COLUMNS = "cursorColumns";
    /** 建议数据中"归因 reason_code"的键名。 */
    public static final String KEY_REASON_CODES = "reasonCodes";

    /**
     * 校验判定结果。
     *
     * @param ok           是否全部通过白名单校验
     * @param rejectReason 否决原因（用于审计反查）；通过时为 null
     */
    public record ValidationResult(boolean ok, String rejectReason) {
        /** 通过判定。 */
        public static ValidationResult pass() { return new ValidationResult(true, null); }
        /** 否决判定。 */
        public static ValidationResult reject(String reason) { return new ValidationResult(false, reason); }
    }

    /**
     * 对一条模型建议执行四类白名单校验。
     *
     * @param s 模型建议（受控校验前的原始建议）
     * @param w 本次用途对应的白名单
     * @return 判定结果；任一键值违约即整条否决
     */
    public ValidationResult validate(ModelSuggestion s, Whitelist w) {
        if (s == null) return ValidationResult.reject("建议为空");
        if (!s.ok()) return ValidationResult.reject("建议本身为失败态：" + s.errorCode());
        Map<String, Object> data = s.data();
        if (data == null || data.isEmpty()) return ValidationResult.reject("建议数据为空");
        if (w == null) return ValidationResult.reject("白名单为空");

        ValidationResult r;
        if ((r = check(data, KEY_FIELD_CODES, w.fieldCodes(), "统一字段")) != null) return r;
        if ((r = check(data, KEY_CONVERSIONS, w.conversions(), "转换类型")) != null) return r;
        if ((r = check(data, KEY_CURSOR_COLUMNS, w.cursorColumns(), "游标候选")) != null) return r;
        if ((r = check(data, KEY_REASON_CODES, w.reasonCodes(), "归因 reason_code")) != null) return r;
        return ValidationResult.pass();
    }

    /**
     * 校验单个键下的所有取值是否都在白名单内。
     *
     * @return null 表示该键未出现或全部合法；否则返回否决原因
     */
    private static ValidationResult check(Map<String, Object> data, String key,
                                          Set<String> allowed, String label) {
        if (!data.containsKey(key)) return null;
        Set<String> safeAllowed = allowed == null ? Set.of() : allowed;
        for (String value : asStrings(data.get(key))) {
            if (!safeAllowed.contains(value)) {
                return ValidationResult.reject(label + "「" + value + "」不在白名单内");
            }
        }
        return null;
    }

    /** 把单值或集合统一读成字符串列表，便于逐项校验。 */
    private static List<String> asStrings(Object v) {
        if (v == null) return List.of();
        if (v instanceof String s) return List.of(s);
        if (v instanceof Iterable<?> it) {
            List<String> out = new ArrayList<>();
            for (Object o : it) out.add(o == null ? "" : String.valueOf(o));
            return out;
        }
        return List.of(String.valueOf(v));
    }
}
