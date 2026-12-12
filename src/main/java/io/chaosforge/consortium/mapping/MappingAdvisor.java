package io.chaosforge.consortium.mapping;

import io.chaosforge.consortium.common.Dtos.Ambiguity;
import io.chaosforge.consortium.common.Dtos.MappingCandidate;
import io.chaosforge.consortium.config.CatalogConfig;
import io.chaosforge.consortium.util.Errors;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 映射歧义检测与拒绝：任何歧义源列一律不进入已确认集与 catalog，禁止自动取一。
 *
 * <p>四类歧义（conflictType 直接采用 Errors 表错误码）：
 * <ol>
 *   <li>MP-001 一对多：同一源列映射到多个不同 fieldCode；</li>
 *   <li>MP-002 多对一：多源列映射到同一 fieldCode 且未标主/次；</li>
 *   <li>MP-003 同名跨机构：同一列名在不同机构指向不同 fieldCode；</li>
 *   <li>MP-004 置信并列：同一源列两条候选置信相同且 fieldCode 不同。</li>
 * </ol>
 *
 * <p><b>主/次解除多对一</b>：人工在候选 basis 中标注 {@link #PRIMARY_MARK} 或 {@link #SECONDARY_MARK}，
 * 或仅将其中一条候选置为 accepted=true（视为已标主）；据此 {@link #detect} 不再报 MP-002，
 * {@link #buildCatalog} 将该标记落到 {@link CatalogConfig.Mapping#primary()}（"主"/"次"）字段。
 * 未标注时多对一必须报歧义，不得由程序自动选主。
 */
public final class MappingAdvisor {

    /** 一对多歧义错误码。 */
    public static final String ONE_TO_MANY = "MP-001";
    /** 多对一歧义错误码。 */
    public static final String MANY_TO_ONE = "MP-002";
    /** 同名跨机构歧义错误码。 */
    public static final String CROSS_INSTITUTION = "MP-003";
    /** 置信并列歧义错误码。 */
    public static final String CONFIDENCE_TIE = "MP-004";

    /** 人工标主标记（写入 candidate.basis）。 */
    public static final String PRIMARY_MARK = "[primary=主]";
    /** 人工标次标记（写入 candidate.basis）。 */
    public static final String SECONDARY_MARK = "[primary=次]";

    private MappingAdvisor() {}

    /**
     * 检测四类歧义。④置信并列与①一对多可能同时命中同一源列，这是有意的：
     * 两条同置信的不同 fieldCode 本身就是一对多且置信并列，供界面分别展示两个否决原因。
     *
     * @param merged           当前机构合并后的候选（机械基线 + 模型建议）
     * @param crossInstitution 各机构候选，key 为机构 id，value 为该机构候选列表；可为 null
     * @return 歧义清单（按检测顺序，结果确定可复现）
     */
    public static List<Ambiguity> detect(List<MappingCandidate> merged,
                                         Map<String, List<MappingCandidate>> crossInstitution) {
        List<Ambiguity> out = new ArrayList<>();
        List<MappingCandidate> safeMerged = merged == null ? List.of() : merged;

        LinkedHashMap<String, List<MappingCandidate>> byColumn = new LinkedHashMap<>();
        for (MappingCandidate c : safeMerged) {
            byColumn.computeIfAbsent(c.sourceColumn() == null ? "" : c.sourceColumn(), k -> new ArrayList<>()).add(c);
        }

        // ①一对多 + ④置信并列
        for (Map.Entry<String, List<MappingCandidate>> e : byColumn.entrySet()) {
            List<MappingCandidate> group = e.getValue();
            List<String> codes = distinctNonBlankCodes(group);
            if (codes.size() > 1) {
                out.add(ambiguity(e.getKey(), codes, ONE_TO_MANY, group,
                        "同一源列映射到多个统一字段：" + String.join(" / ", codes)
                                + "；" + Errors.hint(ONE_TO_MANY)));
            }
            for (int i = 0; i < group.size(); i++) {
                for (int j = i + 1; j < group.size(); j++) {
                    MappingCandidate a = group.get(i);
                    MappingCandidate b = group.get(j);
                    if (sameConfidence(a, b) && differentNonBlankCode(a, b)) {
                        List<String> pair = List.of(codeOf(a), codeOf(b));
                        out.add(new Ambiguity(e.getKey(), pair, CONFIDENCE_TIE,
                                a.basis(), b.basis(),
                                "两条候选置信同为 " + a.confidence() + " 但字段不同；"
                                        + Errors.hint(CONFIDENCE_TIE)));
                        break;
                    }
                }
            }
        }

        // ②多对一（未标主/次才报）
        LinkedHashMap<String, List<MappingCandidate>> byCode = new LinkedHashMap<>();
        for (MappingCandidate c : safeMerged) {
            String code = codeOf(c);
            if (code.isEmpty()) continue;
            byCode.computeIfAbsent(code, k -> new ArrayList<>()).add(c);
        }
        for (Map.Entry<String, List<MappingCandidate>> e : byCode.entrySet()) {
            List<MappingCandidate> group = e.getValue();
            if (distinctColumns(group).size() <= 1) continue;
            if (hasPrimaryMark(group) || exactlyOneAccepted(group)) continue;
            List<String> columns = distinctColumns(group);
            out.add(new Ambiguity(columns.get(0), List.of(e.getKey()), MANY_TO_ONE,
                    group.get(0).basis(), group.get(1).basis(),
                    "多源列指向同一字段 " + e.getKey() + "：" + String.join(" / ", columns)
                            + "；" + Errors.hint(MANY_TO_ONE)));
        }

        // ③同名跨机构：同一列名在不同机构指向不同 fieldCode（禁止沿用其他机构结论）
        if (crossInstitution != null) {
            LinkedHashMap<String, LinkedHashMap<String, String>> codeByColumnAndInst = new LinkedHashMap<>();
            for (Map.Entry<String, List<MappingCandidate>> ie : crossInstitution.entrySet()) {
                String inst = ie.getKey() == null ? "" : ie.getKey();
                for (MappingCandidate c : ie.getValue() == null ? List.<MappingCandidate>of() : ie.getValue()) {
                    String code = codeOf(c);
                    if (code.isEmpty()) continue;
                    codeByColumnAndInst
                            .computeIfAbsent(c.sourceColumn() == null ? "" : c.sourceColumn(), k -> new LinkedHashMap<>())
                            .putIfAbsent(inst, code);
                }
            }
            for (Map.Entry<String, LinkedHashMap<String, String>> e : codeByColumnAndInst.entrySet()) {
                LinkedHashSet<String> codes = new LinkedHashSet<>(e.getValue().values());
                if (codes.size() <= 1) continue;
                String instA = e.getValue().keySet().iterator().next();
                String instB = new ArrayList<>(e.getValue().keySet()).get(1);
                out.add(new Ambiguity(e.getKey(), List.copyOf(codes), CROSS_INSTITUTION,
                        instA + " → " + e.getValue().get(instA), instB + " → " + e.getValue().get(instB),
                        "同一列名在机构间语义不同（"
                                + String.join(" / ", e.getValue().entrySet().stream()
                                .map(x -> x.getKey() + "=" + x.getValue()).toList())
                                + "）；" + Errors.hint(CROSS_INSTITUTION)));
            }
        }
        return out;
    }

    /**
     * 过滤出已确认候选：<b>歧义源列一律不进入</b>，且候选本身必须 accepted=true。
     */
    public static List<MappingCandidate> filterAccepted(List<MappingCandidate> merged,
                                                        List<Ambiguity> ambiguities) {
        Set<String> blocked = new LinkedHashSet<>();
        if (ambiguities != null) {
            for (Ambiguity a : ambiguities) if (a.sourceColumn() != null) blocked.add(a.sourceColumn());
        }
        List<MappingCandidate> out = new ArrayList<>();
        if (merged == null) return out;
        for (MappingCandidate c : merged) {
            if (c.accepted() && !blocked.contains(c.sourceColumn())) out.add(c);
        }
        return out;
    }

    /**
     * 用已确认候选构造 catalog：只含 confirmed 的映射，字典版本取自 dict。
     * 断言：confirmed 中不得残留歧义源列（同一源列出现多个不同 fieldCode 视为 MP-001 未拦截）；
     * confirmed 必须均为 accepted=true，且 fieldCode 必须在字典中存在（否则 MP-005）。
     */
    public static CatalogConfig buildCatalog(String inst, String dataset, UnifiedDictionary dict,
                                             List<MappingCandidate> confirmed, String cursorColumn,
                                             boolean cursorConfirmed, String operator, String at) {
        List<MappingCandidate> safe = confirmed == null ? List.of() : confirmed;
        LinkedHashMap<String, String> codeByColumn = new LinkedHashMap<>();
        for (MappingCandidate c : safe) {
            String column = c.sourceColumn() == null ? "" : c.sourceColumn();
            String previous = codeByColumn.putIfAbsent(column, codeOf(c));
            if (previous != null && !previous.equals(codeOf(c))) {
                throw new IllegalStateException(Errors.message(ONE_TO_MANY) + "：歧义源列 " + column
                        + " 不得进入 catalog（请先调用 filterAccepted）");
            }
            if (!c.accepted()) {
                throw new IllegalStateException("未确认候选不得进入 catalog：" + column);
            }
            String code = codeOf(c);
            if (code.isEmpty() || dict == null || !dict.hasCode(code)) {
                throw new IllegalStateException(Errors.message("MP-005") + "：字段 " + code
                        + " 不属于字典版本 " + (dict == null ? "（无字典）" : dict.version()));
            }
        }

        LinkedHashMap<String, Integer> codeSeen = new LinkedHashMap<>();
        List<CatalogConfig.Mapping> mappings = new ArrayList<>();
        for (MappingCandidate c : safe) {
            String code = codeOf(c);
            int seq = codeSeen.merge(code, 1, Integer::sum);
            String basis = c.basis() == null ? "" : c.basis();
            String primary;
            if (basis.contains(SECONDARY_MARK)) primary = "次";
            else if (basis.contains(PRIMARY_MARK)) primary = "主";
            else primary = seq == 1 ? "主" : "次";
            mappings.add(new CatalogConfig.Mapping(c.sourceColumn(), code, primary,
                    List.of(), true, operator, at));
        }
        return new CatalogConfig(inst, dataset, dict == null ? "" : dict.version(),
                mappings, cursorColumn, cursorConfirmed);
    }

    /** 候选 basis 中是否出现人工主/次标记。 */
    private static boolean hasPrimaryMark(List<MappingCandidate> group) {
        for (MappingCandidate c : group) {
            String basis = c.basis() == null ? "" : c.basis();
            if (basis.contains(PRIMARY_MARK) || basis.contains(SECONDARY_MARK)) return true;
        }
        return false;
    }

    private static boolean exactlyOneAccepted(List<MappingCandidate> group) {
        return group.stream().filter(MappingCandidate::accepted).count() == 1;
    }

    private static Ambiguity ambiguity(String column, List<String> codes, String type,
                                       List<MappingCandidate> group, String direction) {
        return new Ambiguity(column, codes, type,
                group.get(0).basis(), group.get(1).basis(), direction);
    }

    private static List<String> distinctNonBlankCodes(List<MappingCandidate> group) {
        LinkedHashSet<String> codes = new LinkedHashSet<>();
        for (MappingCandidate c : group) {
            String code = codeOf(c);
            if (!code.isEmpty()) codes.add(code);
        }
        return List.copyOf(codes);
    }

    private static List<String> distinctColumns(List<MappingCandidate> group) {
        LinkedHashSet<String> columns = new LinkedHashSet<>();
        for (MappingCandidate c : group) columns.add(c.sourceColumn() == null ? "" : c.sourceColumn());
        return List.copyOf(columns);
    }

    private static boolean sameConfidence(MappingCandidate a, MappingCandidate b) {
        String x = a.confidence() == null ? "" : a.confidence();
        String y = b.confidence() == null ? "" : b.confidence();
        return x.equals(y);
    }

    private static boolean differentNonBlankCode(MappingCandidate a, MappingCandidate b) {
        String x = codeOf(a);
        String y = codeOf(b);
        return !x.isEmpty() && !y.isEmpty() && !x.equals(y);
    }

    private static String codeOf(MappingCandidate c) {
        return c.fieldCode() == null ? "" : c.fieldCode();
    }
}
