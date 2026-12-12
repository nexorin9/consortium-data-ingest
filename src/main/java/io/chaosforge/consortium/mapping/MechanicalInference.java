package io.chaosforge.consortium.mapping;

import io.chaosforge.consortium.common.Dtos.MappingCandidate;
import io.chaosforge.consortium.common.Dtos.SampleTable;
import io.chaosforge.consortium.util.Csv;
import io.chaosforge.consortium.util.Errors;
import io.chaosforge.consortium.util.Text;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 机械反推基线：只按列名与字典字段定义做确定性匹配，不调用模型、不臆断必填。
 *
 * <p>置信分级：①列名与字典 field_name 或 field_code 严格相等 → 高置信；
 * ②中文分词模糊匹配（单字与二字词双维度，按字典 field_name 的子串/包含）→ 中置信；
 * ③无任何命中 → 低置信且 fieldCode 为空，交由人工指定。
 *
 * <p><b>不臆断必填</b>：本基线沿用源产品 infer_schemas.py 的 NoRequiredObj 机制
 * （additionalProperties=True、不写 required），以及 configure_catalog.py「结构描述即 catalog」的约定：
 * 只给出源列 → 统一字段的候选与依据，绝不替用户生成 required 列表、绝不施加 additionalProperties 限制。
 * 字典标记 required=true 但源表缺失的字段，仅以 MP-006 在依据文本中提示，由人工决定是否补列或申请豁免。
 *
 * <p>歧义不自动取一：同一源列命中多个不同 fieldCode 时返回多条候选，
 * 由 {@link MappingAdvisor} 报歧义并拦截，不在此处擅自选取。
 */
public final class MechanicalInference {

    /** 高置信（列名严格相等）。 */
    public static final String CONF_HIGH = "高";
    /** 中置信（中文分词模糊命中）。 */
    public static final String CONF_MEDIUM = "中";
    /** 低置信（无命中，fieldCode 为空）。 */
    public static final String CONF_LOW = "低";

    private static final Pattern VERSION_PATTERN = Pattern.compile("字典版本[=:]([^;|]+)");

    private MechanicalInference() {}

    /**
     * 对一个样例表做机械反推。每个源列至少产出一条候选（无命中时为低置信空 fieldCode），
     * 因此候选条数大于等于源列数；同一源列多条候选代表歧义，须由人工裁决。
     *
     * @param sample 样例表（表头列名原文不改名）
     * @param dict   统一字段字典
     * @return 候选列表（按源列顺序、字典字段顺序，结果确定可复现）
     */
    public static List<MappingCandidate> infer(SampleTable sample, UnifiedDictionary dict) {
        List<MappingCandidate> out = new ArrayList<>();
        if (sample == null || dict == null) return out;
        List<String> header = sample.header();
        Set<String> matchedCodes = new LinkedHashSet<>();

        for (int c = 0; c < header.size(); c++) {
            String column = header.get(c);
            String shape = sampleShape(sample, c);
            LinkedHashMap<String, MappingCandidate> hits = new LinkedHashMap<>();

            // ① 精确匹配：field_name 相等或 field_code 相等（同名字段多条时全部保留，供歧义检测处理）
            for (UnifiedDictionary.Field f : dict.fields()) {
                boolean nameEq = Objects.equals(column, f.fieldName());
                boolean codeEq = Objects.equals(column, f.fieldCode());
                if (nameEq || codeEq) {
                    String rule = nameEq && codeEq ? "列名同时精确匹配 field_name 与 field_code"
                            : nameEq ? "列名精确匹配 field_name" : "列名精确匹配 field_code";
                    addHit(hits, column, f, CONF_HIGH, shape, dict, rule);
                }
            }

            // ② 分词模糊匹配：单字与二字词双维度，按字典 field_name 的子串/包含关系
            if (hits.isEmpty()) {
                Set<String> colTokens = tokens(column);
                for (UnifiedDictionary.Field f : dict.fields()) {
                    Set<String> common = intersect(colTokens, tokens(f.fieldName()));
                    if (!common.isEmpty()) {
                        String best = bestToken(common);
                        String rule = "分词模糊匹配 field_name（共同词元=" + best + "，单字与二字词双维度）";
                        addHit(hits, column, f, CONF_MEDIUM, shape, dict, rule);
                    }
                }
            }

            if (hits.isEmpty()) {
                String basis = "样例值形态=" + shape + "; 字典字段定义=无命中; 字典版本=" + dict.version()
                        + "; 依据=机械基线无法定位统一字段（不猜测、不自动取一），请人工指定";
                out.add(new MappingCandidate(column, "", CONF_LOW, basis, false));
            } else {
                out.addAll(hits.values());
                matchedCodes.addAll(hits.keySet());
            }
        }

        // ③ 字典要求必填但源列缺失：只报告（MP-006），不替用户补 required / 不施加 additionalProperties 限制
        List<String> missingRequired = new ArrayList<>();
        for (UnifiedDictionary.Field f : dict.fields()) {
            if (f.required() && !matchedCodes.contains(f.fieldCode())) missingRequired.add(f.fieldCode());
        }
        if (!missingRequired.isEmpty() && !out.isEmpty()) {
            String note = "[" + Errors.get("MP-006").code() + " " + Errors.message("MP-006")
                    + "：字典要求必填但源列缺失=" + String.join(",", missingRequired) + "; 人工决定是否补列或申请豁免] ";
            MappingCandidate first = out.get(0);
            out.set(0, new MappingCandidate(first.sourceColumn(), first.fieldCode(), first.confidence(),
                    note + first.basis(), first.accepted()));
        }
        return out;
    }

    /**
     * 导出"源列 → 统一字段候选 + 置信 + 依据"对照表 CSV。
     * 数据行数等于源列数：同一源列的多条候选合并进同一行的"候选字段/置信/依据"单元格，
     * "字典版本"从依据文本中原样提取。所有行经 {@link Csv#line} 转义。
     */
    public static String toCsv(List<MappingCandidate> candidates) {
        StringBuilder sb = new StringBuilder();
        sb.append(Csv.line(List.of("源列名", "候选字段", "置信", "依据", "字典版本"), ',')).append('\n');
        if (candidates == null || candidates.isEmpty()) return sb.toString();
        LinkedHashMap<String, List<MappingCandidate>> groups = new LinkedHashMap<>();
        for (MappingCandidate c : candidates) {
            groups.computeIfAbsent(c.sourceColumn() == null ? "" : c.sourceColumn(), k -> new ArrayList<>()).add(c);
        }
        for (Map.Entry<String, List<MappingCandidate>> e : groups.entrySet()) {
            List<String> codes = new ArrayList<>();
            List<String> confs = new ArrayList<>();
            List<String> bases = new ArrayList<>();
            String version = "";
            for (MappingCandidate c : e.getValue()) {
                codes.add(c.fieldCode() == null ? "" : c.fieldCode());
                confs.add(c.confidence() == null ? "" : c.confidence());
                String basis = c.basis() == null ? "" : c.basis();
                bases.add(basis);
                if (version.isEmpty()) version = versionOf(basis);
            }
            List<String> row = List.of(e.getKey(), String.join(" | ", codes), String.join(" | ", confs),
                    String.join(" || ", bases), version);
            sb.append(Csv.line(row, ',')).append('\n');
        }
        return sb.toString();
    }

    /** 从依据文本提取字典版本（toCsv 用）。 */
    static String versionOf(String basis) {
        if (basis == null) return "";
        Matcher m = VERSION_PATTERN.matcher(basis);
        return m.find() ? m.group(1).trim() : "";
    }

    /** 构造一条候选，basis 固定包含：样例值形态 + 字典字段定义 + 字典版本 + 匹配依据。 */
    private static void addHit(LinkedHashMap<String, MappingCandidate> hits, String column, UnifiedDictionary.Field f,
                               String confidence, String shape, UnifiedDictionary dict, String rule) {
        String basis = "样例值形态=" + shape + "; 字典字段定义=" + fieldDef(f) + "; 字典版本=" + dict.version()
                + "; 依据=" + rule;
        hits.putIfAbsent(f.fieldCode(), new MappingCandidate(column, f.fieldCode(), confidence, basis, false));
    }

    /** 字段定义摘要（供对照表导出对照）。 */
    private static String fieldDef(UnifiedDictionary.Field f) {
        return "field_code=" + f.fieldCode() + ",field_name=" + f.fieldName() + ",partition=" + f.partition()
                + ",data_type=" + f.dataType() + ",length=" + f.length() + ",charset=" + f.charset()
                + ",required=" + f.required();
    }

    /** 该源列前 3 个非空样例值的脱敏形态（shapeOf 不保留原值）。 */
    private static String sampleShape(SampleTable sample, int col) {
        List<String> shapes = new ArrayList<>();
        int limit = Math.min(3, sample.rowCount());
        for (int r = 0; r < limit && shapes.size() < 3; r++) {
            String cell = sample.cell(r, col);
            if (cell == null || cell.isBlank()) continue;
            shapes.add(Text.shapeOf(cell));
        }
        return shapes.isEmpty() ? "空" : String.join(" / ", shapes);
    }

    /** 中文分词：单字 + 二字词双维度；英文/数字段整体小写作为一个词元。 */
    static Set<String> tokens(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null) return out;
        String s = text.trim();
        StringBuilder segment = new StringBuilder();
        for (int i = 0; i <= s.length(); i++) {
            char ch = i < s.length() ? s.charAt(i) : '\0';
            boolean cjk = i < s.length() && Character.isIdeographic(ch);
            if (i < s.length() && (cjk || Character.isLetterOrDigit(ch))) {
                segment.append(cjk ? ch : Character.toLowerCase(ch));
                continue;
            }
            flushSegment(segment, out);
        }
        return out;
    }

    private static void flushSegment(StringBuilder segment, Set<String> out) {
        if (segment.length() == 0) return;
        String seg = segment.toString();
        if (seg.length() == 1) {
            out.add(seg);
        } else if (seg.chars().allMatch(Character::isIdeographic)) {
            for (int i = 0; i < seg.length(); i++) out.add(String.valueOf(seg.charAt(i)));
            for (int i = 0; i + 1 < seg.length(); i++) out.add(seg.substring(i, i + 2));
        } else {
            out.add(seg);
            for (int i = 0; i < seg.length(); i++) out.add(String.valueOf(seg.charAt(i)));
        }
        segment.setLength(0);
    }

    private static Set<String> intersect(Set<String> a, Set<String> b) {
        Set<String> out = new LinkedHashSet<>(a);
        out.retainAll(b);
        return out;
    }

    /** 优先取二字词作为模糊匹配依据，其次单字。 */
    private static String bestToken(Set<String> common) {
        for (String t : common) if (t.length() >= 2) return t;
        return common.iterator().next();
    }
}
