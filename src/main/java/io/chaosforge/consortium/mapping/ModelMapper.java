package io.chaosforge.consortium.mapping;

import io.chaosforge.consortium.common.Dtos.MappingCandidate;
import io.chaosforge.consortium.common.Dtos.ModelRequest;
import io.chaosforge.consortium.common.Dtos.ModelSuggestion;
import io.chaosforge.consortium.common.Dtos.SampleTable;
import io.chaosforge.consortium.common.Dtos.Whitelist;
import io.chaosforge.consortium.model.ControlledValidator;
import io.chaosforge.consortium.model.ModelGateway;
import io.chaosforge.consortium.util.Errors;
import io.chaosforge.consortium.util.Text;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 模型语义映射：把受限句柄交给 {@link ModelGateway}，建议经 {@link ControlledValidator} 白名单校验后才进候选。
 *
 * <p>请求严格受限：purpose 固定 "mapping"；prompt 只含源列名、{@link Text#shapeOf} 脱敏后的样例形态
 * （最多 3 个样例值）、字典字段定义、字典版本、白名单与值形态判别规则；context 不含凭据与可识别明细。
 *
 * <p>值形态判别在 prompt 中显式提示模型，并在 basis 中写明依据：
 * 18 位身份证、23 位医保药品码（{@link Text.CodeKind#DRUG23}）、6/8 位科室码（DEPT6/DEPT8）、
 * yyyyMMdd（{@link Text.DateShape#YYYYMMDD}）与 Excel 序列号（{@link Text.DateShape#EXCEL_SERIAL}）。
 *
 * <p>校验失败携带错误提示重试 1 次，仍失败则无候选进结果；网关不可用时回落机械反推基线，
 * 且所有候选标为未确认（accepted=false），由人工复核后重试（MD-006）。
 */
public final class ModelMapper {

    /** 模型建议通过校验后的置信等级（仍须逐条人工确认）。 */
    public static final String CONF_MODEL = MechanicalInference.CONF_HIGH;

    /** 受控转换类型白名单。 */
    public static final Set<String> CONVERSIONS = Set.of(
            "TRIM", "UPPER", "LOWER", "PAD6", "PAD8",
            "EXCEL_SERIAL_TO_DATE", "DATE_TO_YYYYMMDD", "ID18_MASK", "ICD10_NORMALIZE");

    /** 受控归因 reason_code 白名单（映射用途不在建议中使用，仅为校验器接口完整性）。 */
    public static final Set<String> REASON_CODES = Set.of(
            "FORMAT", "LENGTH", "REQUIRED", "DUPLICATE", "ENCODING", "UNKNOWN");

    private static final String KEY_SOURCE_COLUMNS = "sourceColumns";

    private final ModelGateway gateway;
    private final UnifiedDictionary dict;
    private final ControlledValidator validator;

    /** 构造映射器；只依赖 ModelGateway 接口，不依赖任何厂商实现。 */
    public ModelMapper(ModelGateway gateway, UnifiedDictionary dict) {
        this.gateway = gateway;
        this.dict = dict;
        this.validator = new ControlledValidator();
    }

    /**
     * 对一个样例表给出模型语义映射候选（全部 accepted=true，仍须人工逐条确认）。
     * 网关不可用时回落机械基线并全部标未确认；校验两次失败则无建议进结果，不臆断、不静默。
     */
    public List<MappingCandidate> map(SampleTable sample, String institutionId) {
        // 网关不可用：机械反推兜底，且全部标未确认
        if (gateway == null || !gateway.available() || dict == null || sample == null) {
            return degradedToMechanical(sample, dict);
        }

        Whitelist whitelist = whitelist(sample);
        ModelRequest first = new ModelRequest("mapping", buildPrompt(sample, institutionId, null),
                whitelist, context(sample, institutionId));
        ModelSuggestion suggestion = gateway.suggest(first);
        ControlledValidator.ValidationResult result = validator.validate(suggestion, whitelist);

        if (!result.ok()) {
            String rejectReason = result.rejectReason();
            ModelRequest retry = new ModelRequest("mapping", buildPrompt(sample, institutionId, rejectReason),
                    whitelist, context(sample, institutionId));
            suggestion = gateway.suggest(retry);
            result = validator.validate(suggestion, whitelist);
            if (!result.ok()) return List.of();
        }
        return toCandidates(sample, suggestion, whitelist);
    }

    /** 本次请求的白名单：字段来自字典，游标候选只来自源列集合，转换与 reason 为受控枚举。 */
    private Whitelist whitelist(SampleTable sample) {
        Set<String> columns = new LinkedHashSet<>();
        for (String column : sample.header()) if (column != null) columns.add(column);
        return new Whitelist(dict.fieldCodes(), CONVERSIONS, columns, REASON_CODES);
    }

    private static Map<String, Object> context(SampleTable sample, String institutionId) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("institutionId", institutionId == null ? "" : institutionId);
        context.put("rowCount", sample.rowCount());
        context.put("columnCount", sample.columnCount());
        return Map.copyOf(context);
    }

    /** 构造受限 prompt：只含脱敏形态与字典定义，不含原值、不含凭据。 */
    private String buildPrompt(SampleTable sample, String institutionId, String previousReject) {
        StringBuilder p = new StringBuilder();
        p.append("用途：mapping。机构：").append(institutionId == null ? "" : institutionId)
                .append("。请为源列建议统一字段 field_code，只能从白名单选取；机构间同一列名语义可能不同，禁止沿用其他机构结论。\n");
        p.append("字典版本=").append(dict.version()).append("\n");
        p.append("白名单 field_code：").append(String.join(", ", dict.fieldCodes())).append("\n");
        p.append("字典字段定义：\n");
        for (UnifiedDictionary.Field f : dict.fields()) {
            p.append("- ").append(fieldDef(f)).append("\n");
        }
        p.append("源列与样例值形态（已脱敏，最多 3 个样例值，不含原值）：\n");
        for (int c = 0; c < sample.header().size(); c++) {
            p.append("- 源列「").append(sample.header().get(c)).append("」：")
                    .append(sampleShapes(sample, c))
                    .append("；形态判别=").append(valueShapes(sample, c)).append("\n");
        }
        p.append("值形态判别规则（影响 field_code 判定）：\n");
        p.append("- 18位身份证形态 → 患者身份标识类字段；\n");
        p.append("- 23位医保药品码（X + 22 位字母数字）→ 医保药品编码字段；\n");
        p.append("- 6位纯数字或月日非法的 8 位数字 → 科室编码字段；\n");
        p.append("- yyyyMMdd（8位且月 01-12、日 01-31 合法）与 Excel 序列号（4-6位）均为日期形态，后者需转换；\n");
        p.append("- 无法判别时不得猜测，留空并说明。\n");
        p.append("输出：data.fieldCodes=建议的 field_code 列表；data.sourceColumns=对应源列列表（须属于源列集合）；")
                .append("可选 data.conversions / data.cursorColumns。\n");
        if (previousReject != null && !previousReject.isBlank()) {
            p.append("上次校验否决原因：").append(previousReject)
                    .append("。请重新给出严格在白名单内的建议（MD-005 ").append(Errors.message("MD-005")).append("）。\n");
        }
        return p.toString();
    }

    /** 受控校验通过后，把建议 data 转成候选；basis 缺项或缺样例形态的候选不进结果。 */
    private List<MappingCandidate> toCandidates(SampleTable sample, ModelSuggestion suggestion, Whitelist whitelist) {
        List<MappingCandidate> out = new ArrayList<>();
        Map<String, Object> data = suggestion.data() == null ? Map.of() : suggestion.data();
        List<String> codes = strings(data.get(ControlledValidator.KEY_FIELD_CODES));
        List<String> columns = strings(data.get(KEY_SOURCE_COLUMNS));
        for (int i = 0; i < codes.size(); i++) {
            String code = codes.get(i);
            if (!whitelist.fieldCodes().contains(code)) continue;
            UnifiedDictionary.Field field = dict.byCode(code);
            if (field == null) continue;
            String column = i < columns.size() ? columns.get(i)
                    : (i < sample.header().size() ? sample.header().get(i) : "");
            int index = sample.header().indexOf(column);
            if (index < 0) continue;
            String shapes = sampleShapes(sample, index);
            if (shapes.equals("空")) continue; // 缺依据（无样例形态）不进候选
            String basis = buildBasis(shapes, field, valueShapes(sample, index), dict.version());
            if (!hasBasis(basis)) continue;
            out.add(new MappingCandidate(column, code, CONF_MODEL, basis, true));
        }
        return out;
    }

    /** basis 固定引用：具体样例值形态 + 字典字段定义 + 字典版本 + 值形态判别依据。 */
    private static String buildBasis(String shapes, UnifiedDictionary.Field field, String valueShapes,
                                     String version) {
        return "样例值形态=" + shapes + "；值形态判别=" + valueShapes
                + "；字典字段定义=" + fieldDef(field) + "；字典版本=" + version
                + "；依据=模型语义建议经白名单校验（字段定义匹配 + 样例形态判别），仍须人工逐条确认";
    }

    /** basis 三项必备依据是否齐全。 */
    private static boolean hasBasis(String basis) {
        return basis.contains("样例值形态=") && basis.contains("字典字段定义=")
                && basis.contains("字典版本=") && !basis.contains("字典版本=空");
    }

    private static String fieldDef(UnifiedDictionary.Field f) {
        return "field_code=" + f.fieldCode() + ",field_name=" + f.fieldName() + ",partition=" + f.partition()
                + ",data_type=" + f.dataType() + ",length=" + f.length() + ",charset=" + f.charset()
                + ",required=" + f.required();
    }

    /** 最多 3 个样例值的脱敏形态（shapeOf 不保留原值）。 */
    private static String sampleShapes(SampleTable sample, int col) {
        List<String> shapes = new ArrayList<>();
        int limit = Math.min(3, sample.rowCount());
        for (int r = 0; r < limit && shapes.size() < 3; r++) {
            String cell = sample.cell(r, col);
            if (cell == null || cell.isBlank()) continue;
            shapes.add(Text.shapeOf(cell));
        }
        return shapes.isEmpty() ? "空" : String.join(" / ", shapes);
    }

    /** 值形态判别：身份证/药品码/科室码/日期形态，写入 prompt 与 basis（不含原值）。 */
    private static String valueShapes(SampleTable sample, int col) {
        List<String> marks = new ArrayList<>();
        int limit = Math.min(3, sample.rowCount());
        for (int r = 0; r < limit && marks.size() < 3; r++) {
            String cell = sample.cell(r, col);
            if (cell == null || cell.isBlank()) continue;
            String s = cell.trim();
            Text.CodeKind kind = Text.detectCodeKind(s);
            Text.DateShape date = Text.detectDateShape(s);
            String mark;
            if (s.length() == 18 && (s.chars().allMatch(Character::isDigit)
                    || (s.substring(0, 17).chars().allMatch(Character::isDigit)
                    && (s.charAt(17) == 'X' || s.charAt(17) == 'x')))) {
                mark = "18位身份证形态";
            } else if (date == Text.DateShape.YYYYMMDD && plausibleYmd(s)) {
                mark = "dateShape=YYYYMMDD";
            } else if (kind != Text.CodeKind.UNKNOWN) {
                mark = "codeKind=" + kind;
            } else if (date != Text.DateShape.UNKNOWN) {
                mark = "dateShape=" + date;
            } else {
                mark = "codeKind=UNKNOWN,dateShape=UNKNOWN";
            }
            if (!marks.contains(mark)) marks.add(mark);
        }
        return marks.isEmpty() ? "无" : String.join(" / ", marks);
    }

    /** 8 位数字月日是否合法：合法优先判 yyyyMMdd 日期，非法视为科室码。 */
    private static boolean plausibleYmd(String s) {
        if (s.length() != 8) return false;
        try {
            int month = Integer.parseInt(s.substring(4, 6));
            int day = Integer.parseInt(s.substring(6, 8));
            return month >= 1 && month <= 12 && day >= 1 && day <= 31;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    /** 网关不可用：回落机械反推基线，全部标未确认（MD-006）。 */
    private static List<MappingCandidate> degradedToMechanical(SampleTable sample, UnifiedDictionary dict) {
        List<MappingCandidate> base = MechanicalInference.infer(sample, dict);
        List<MappingCandidate> out = new ArrayList<>();
        for (MappingCandidate c : base) {
            out.add(new MappingCandidate(c.sourceColumn(), c.fieldCode(), c.confidence(),
                    c.basis() + "；依据=模型不可用（MD-006 " + Errors.message("MD-006") + "），机械反推且未确认",
                    false));
        }
        return out;
    }

    private static List<String> strings(Object value) {
        List<String> out = new ArrayList<>();
        if (value == null) return out;
        if (value instanceof String s) {
            out.add(s);
        } else if (value instanceof Iterable<?> it) {
            for (Object o : it) out.add(o == null ? "" : String.valueOf(o));
        } else {
            out.add(String.valueOf(value));
        }
        return out;
    }
}
