package io.chaosforge.consortium.review;

import io.chaosforge.consortium.common.Dtos.AttributionSource;
import io.chaosforge.consortium.common.Dtos.FailureRow;
import io.chaosforge.consortium.common.Dtos.ModelRequest;
import io.chaosforge.consortium.common.Dtos.ModelSuggestion;
import io.chaosforge.consortium.common.Dtos.RejectedRecord;
import io.chaosforge.consortium.common.Dtos.Whitelist;
import io.chaosforge.consortium.model.ModelGateway;
import io.chaosforge.consortium.util.Json;
import io.chaosforge.consortium.util.Text;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 拒收归因引擎：规则优先，模型只在规则判不了时介入，且输出过受控校验。
 *
 * <p>源产品（Airbyte source-asana 的 {@code run.py}）只把异常装进统一错误信封
 * {@code message + stack_trace}，没有归因层；<b>本引擎在源产品中无对应模块，属新建能力</b>。
 *
 * <p>流程：
 * <ol>
 *   <li>按「错误码 + 字段名 + 脱敏值形态 + message 关键词」走规则表；规则判得了直接用规则结论；</li>
 *   <li>规则判不了（OTHER 或跨机构语义不明）才经 {@link ModelGateway} 请求归因，
 *       请求只含错误码、字段名、{@link Text#shapeOf(String)} 形态、字典定义与白名单 reasonCodes，
 *       不含原值与凭据；</li>
 *   <li>模型输出必须落在 {@link RejectReason} 受控集合与白名单交集内，否则整条否决，
 *       回落规则归因 OTHER 并保留原始 message；模型不可达（{@code available()==false}）
 *       或网关为空时全部走规则，并标记"规则归因结果仅供参考"；</li>
 *   <li>归因只产生初稿，处置状态恒为"待确认"，绝不改变既有处置。</li>
 * </ol>
 */
public final class AttributionEngine {

    /** 网关不可达时的固定标记，附在建议尾部提示人工复核。 */
    public static final String RULE_ONLY_NOTICE = "（规则归因结果仅供参考）";

    /** 模型建议中 reason_code 的主键名。 */
    public static final String KEY_REASON_CODE = "reason_code";

    private static final Set<String> CONTROLLED = Arrays.stream(RejectReason.values())
            .map(Enum::name).collect(Collectors.toCollection(LinkedHashSet::new));

    private final ModelGateway gateway;

    /** 构造器：传入 {@code null} 表示只用规则，不发起模型请求。 */
    public AttributionEngine(ModelGateway gateway) { this.gateway = gateway; }

    /** 无模型构造器：纯规则归因。 */
    public AttributionEngine() { this(null); }

    /** 当前是否会尝试模型请求。 */
    public boolean modelEnabled() { return gateway != null && gateway.available(); }

    /**
     * 版本化规则表：规则 id（这里是用户可见错误码）到修复建议模板。
     * 返回可变副本，便于后续按字典版本增删规则而不改枚举定义。
     */
    public static Map<String, String> ruleTable() {
        Map<String, String> table = new LinkedHashMap<>();
        for (RejectReason reason : RejectReason.values()) {
            table.put(reason.errorCode(), reason.suggestionTemplate());
        }
        return table;
    }

    /** 只传回执：源值视为空，字典与白名单为空。 */
    public FailureRow attribute(RejectedRecord record) {
        return attribute(record, "", Map.of(), Set.of());
    }

    /** 带回执与源值：字典与白名单为空。 */
    public FailureRow attribute(RejectedRecord record, String sourceValue) {
        return attribute(record, sourceValue, Map.of(), Set.of());
    }

    /**
     * 完整归因。
     *
     * @param record            网关拒收记录
     * @param sourceValue       源值（只用于规则形态判定，不进模型请求）
     * @param dictionary        当前字典定义（脱敏，仅字段名/版本/取值域等句柄）
     * @param allowedReasonCodes 允许的 reason_code 白名单；空集合表示只用受控枚举约束
     * @return 归因初稿，处置状态为"待确认"
     */
    public FailureRow attribute(RejectedRecord record, String sourceValue,
                                Map<String, Object> dictionary, Set<String> allowedReasonCodes) {
        if (record == null) throw new IllegalArgumentException("拒收记录为空");
        String shape = Text.shapeOf(sourceValue);
        boolean ruleOnly = !modelEnabled();

        RuleVerdict rule = ruleAttribute(record, sourceValue);
        if (rule.confident()) {
            return row(record, sourceValue, rule.reason(),
                    decorate(rule.reason().suggestion(record.field(), shape), ruleOnly), AttributionSource.RULE);
        }

        if (!ruleOnly) {
            RejectReason modelReason = askModel(record, sourceValue, shape, dictionary, allowedReasonCodes);
            if (modelReason != null) {
                return row(record, sourceValue, modelReason,
                        modelReason.suggestion(record.field(), shape), AttributionSource.MODEL);
            }
        }

        // 规则判不了且模型被否决/不可达：回落 OTHER，原始 message 始终保留在 rawMessage。
        return row(record, sourceValue, RejectReason.OTHER,
                decorate(RejectReason.OTHER.suggestion(record.field(), shape), ruleOnly), AttributionSource.RULE);
    }

    private static String decorate(String suggestion, boolean ruleOnly) {
        return ruleOnly ? suggestion + RULE_ONLY_NOTICE : suggestion;
    }

    private static FailureRow row(RejectedRecord record, String sourceValue, RejectReason reason,
                                  String suggestion, AttributionSource source) {
        return new FailureRow(record.index(), record.field(),
                sourceValue == null ? "" : sourceValue,
                reason.name(), suggestion, source,
                record.message() == null ? "" : record.message(),
                FailureList.PENDING);
    }

    /** 规则判定结果：原因类别与是否有把握（false 表示需要模型介入）。 */
    private record RuleVerdict(RejectReason reason, boolean confident) {}

    /** 规则优先判定：错误码 → message 关键词 → 字段名与值形态组合。 */
    private static RuleVerdict ruleAttribute(RejectedRecord r, String value) {
        RejectReason byCode = RejectReason.tryParse(r.reasonCode());
        if (byCode != null && byCode != RejectReason.OTHER) {
            return new RuleVerdict(byCode, true);
        }

        String message = lower(r.message());
        String field = lower(r.field());
        String shape = Text.shapeOf(value);

        // 关键词表按确定性顺序检查；字符集与必填优先，避免被泛化的"类型/格式"抢先命中。
        if (hits(message, "乱码", "字符集", "charset", "encoding", "illegal char", "malformed")) {
            return new RuleVerdict(RejectReason.CHARSET_ERROR, true);
        }
        if (hits(message, "必填", "required", "非空", "not null", "missing", "缺失")) {
            return new RuleVerdict(RejectReason.REQUIRED_MISSING, true);
        }
        if (hits(message, "字典", "dictionary", "不在字典", "code not found")) {
            return new RuleVerdict(RejectReason.DICTIONARY_MISMATCH, true);
        }
        if (hits(message, "位数", "digits", "编码规则", "code format", "编码位数")) {
            return new RuleVerdict(RejectReason.CODE_DIGITS, true);
        }
        if (hits(message, "长度", "length", "too long", "truncat", "超长")) {
            return new RuleVerdict(RejectReason.LENGTH_EXCEEDED, true);
        }
        if (hits(message, "类型", "type mismatch", "wrong type", "格式", "转换", "convert")) {
            return new RuleVerdict(RejectReason.TYPE_MISMATCH, true);
        }

        // 字段名 + 脱敏值形态的机械判定：message 为空时仍有可解释的规则结论。
        if (hits(field, "编码", "code", "icd", "drug")) {
            if (shape.contains("全数字") || Text.detectCodeKind(value) != Text.CodeKind.UNKNOWN) {
                return new RuleVerdict(RejectReason.CODE_DIGITS, true);
            }
        }
        if (hits(field, " charset", "charset", "编码格式", "字符集")) {
            return new RuleVerdict(RejectReason.CHARSET_ERROR, true);
        }
        return new RuleVerdict(RejectReason.OTHER, false);
    }

    private static String lower(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT); }

    private static boolean hits(String text, String... keywords) {
        for (String k : keywords) {
            if (!k.isEmpty() && text.contains(k)) return true;
        }
        return false;
    }

    /** 受限模型请求：只送错误码、字段名、脱敏形态、字典定义与白名单 reasonCodes。 */
    private RejectReason askModel(RejectedRecord r, String sourceValue, String shape,
                                  Map<String, Object> dictionary, Set<String> allowedReasonCodes) {
        try {
            Collection<String> allowed = allowedReasonCodes == null
                    ? List.of() : new ArrayList<>(allowedReasonCodes);
            Map<String, Object> context = Json.obj();
            context.put(KEY_REASON_CODE, r.reasonCode());
            context.put("field", r.field());
            context.put("value_shape", shape);
            context.put("dictionary", dictionary == null ? Map.of() : dictionary);
            context.put("allowed_reason_codes", allowed);

            Set<String> controlled = allowed.isEmpty() ? CONTROLLED : new LinkedHashSet<>(allowed);
            Whitelist whitelist = new Whitelist(Set.of(), Set.of(), Set.of(), controlled);
            ModelRequest request = new ModelRequest("拒收归因",
                    "仅依据受限信息判定拒收原因类别，只输出受控 reason_code；不得输出原值或凭据。",
                    whitelist, context);

            ModelSuggestion suggestion = gateway.suggest(request);
            if (suggestion == null || !suggestion.ok() || suggestion.degraded()) return null;
            if (suggestion.data() == null || suggestion.data().isEmpty()) return null;

            Object raw = suggestion.data().get(KEY_REASON_CODE);
            if (raw == null) raw = suggestion.data().get("reasonCode");
            if (raw == null) raw = suggestion.data().get("reasonCodes");
            if (raw instanceof Collection<?> c && !c.isEmpty()) raw = c.iterator().next();
            String code = raw == null ? "" : String.valueOf(raw);

            // 受控校验：必须在受控枚举集内，且必须落在白名单交集内；OTHER 视为无信息，回落规则。
            RejectReason parsed = RejectReason.tryParse(code);
            if (parsed == null || parsed == RejectReason.OTHER || !CONTROLLED.contains(parsed.name())) return null;
            if (!allowed.isEmpty()
                    && !allowed.contains(code) && !allowed.contains(parsed.name())) return null;
            return parsed;
        } catch (RuntimeException ex) {
            // 模型任何异常都不阻断主流程：回落规则归因 OTHER。
            return null;
        }
    }
}
