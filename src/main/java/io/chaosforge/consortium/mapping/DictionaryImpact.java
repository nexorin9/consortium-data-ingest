package io.chaosforge.consortium.mapping;

import io.chaosforge.consortium.common.Dtos.DictionaryDelta;
import io.chaosforge.consortium.util.Csv;
import io.chaosforge.consortium.util.Errors;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 字典版本升级影响分析（task17）：从字典差异推导受影响连接，并输出逐条可执行项。
 *
 * <p>四类差异：FIELD_REMOVED（删除字段）、FIELD_ADDED（新增字段）、
 * FIELD_TIGHTENED（类型/长度/字符集收紧）、REQUIRED_CHANGED（required 变化）。
 *
 * <p>影响映射：删除字段 → 映射失效（删映射或改指统一字段）；
 * 收紧 → 转换链复核（类型→格式→字符集→编码）；
 * 新增必填 → 源列缺列检查（MP-006）。版本不匹配统一以 MP-005 提示。
 */
public final class DictionaryImpact {

    /** 删除字段。 */
    public static final String FIELD_REMOVED = "FIELD_REMOVED";
    /** 新增字段。 */
    public static final String FIELD_ADDED = "FIELD_ADDED";
    /** 类型/长度/字符集收紧。 */
    public static final String FIELD_TIGHTENED = "FIELD_TIGHTENED";
    /** required 变化。 */
    public static final String REQUIRED_CHANGED = "REQUIRED_CHANGED";

    private DictionaryImpact() {}

    /**
     * 对比新旧字典，返回四类差异（按旧字段顺序 → 新增字段顺序，结果确定可复现）。
     */
    public static List<DictionaryDelta> diff(UnifiedDictionary old, UnifiedDictionary now) {
        List<DictionaryDelta> out = new ArrayList<>();
        if (old == null || now == null) return out;
        Map<String, UnifiedDictionary.Field> oldByCode = index(old.fields());
        Map<String, UnifiedDictionary.Field> nowByCode = index(now.fields());

        for (UnifiedDictionary.Field f : old.fields()) {
            if (!nowByCode.containsKey(f.fieldCode())) {
                out.add(new DictionaryDelta(FIELD_REMOVED, f.fieldCode(),
                        "旧版字段「" + f.fieldName() + "」在新版不存在，引用它的映射将失效"));
            }
        }
        for (UnifiedDictionary.Field f : now.fields()) {
            if (!oldByCode.containsKey(f.fieldCode())) {
                out.add(new DictionaryDelta(FIELD_ADDED, f.fieldCode(),
                        "新版新增字段「" + f.fieldName() + "」" + (f.required() ? "（必填）" : "（非必填）")));
            }
        }
        for (UnifiedDictionary.Field f : now.fields()) {
            UnifiedDictionary.Field o = oldByCode.get(f.fieldCode());
            if (o == null) continue;
            List<String> changes = new ArrayList<>();
            if (!Objects.equals(o.dataType(), f.dataType()))
                changes.add("类型 " + o.dataType() + " → " + f.dataType());
            if (f.length() < o.length())
                changes.add("长度 " + o.length() + " → " + f.length());
            if (!Objects.equals(o.charset(), f.charset()))
                changes.add("字符集 " + o.charset() + " → " + f.charset());
            if (!changes.isEmpty()) {
                out.add(new DictionaryDelta(FIELD_TIGHTENED, f.fieldCode(), String.join("；", changes)));
            }
            if (o.required() != f.required()) {
                out.add(new DictionaryDelta(REQUIRED_CHANGED, f.fieldCode(),
                        "required " + o.required() + " → " + f.required()));
            }
        }
        return out;
    }

    /**
     * 按连接记录的字典版本推导受影响连接。两参数版本从 now.source() 所在目录按版本号定位旧字典文件
     * （文件名中把 now.version() 替换为记录版本）；旧字典不可用时输出 MP-005 人工比对项，绝不静默跳过。
     *
     * @param connectionVersions 连接 id → 连接记录的字典版本
     * @param now                当前字典
     * @return 逐条可执行项
     */
    public static List<String> analyze(Map<String, String> connectionVersions, UnifiedDictionary now) {
        if (connectionVersions == null || now == null) return List.of();
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> e : connectionVersions.entrySet()) {
            String connection = e.getKey();
            String recorded = e.getValue();
            if (recorded == null || recorded.equals(now.version())) continue;
            UnifiedDictionary old = loadHistorical(now, recorded);
            if (old == null) {
                out.add(connection + "：版本不匹配（记录 " + recorded + "，当前 " + now.version()
                        + "），旧字典不可用，须人工比对差异后重评映射（" + Errors.message("MP-005") + " MP-005）");
                continue;
            }
            out.addAll(analyze(connection, old, now));
        }
        return out;
    }

    /** 显式给定新旧字典的 analyze 重载（供测试与已有旧字典对象的调用方使用）。 */
    public static List<String> analyze(String connection, UnifiedDictionary old, UnifiedDictionary now) {
        List<String> out = new ArrayList<>();
        if (old == null || now == null) return out;
        for (DictionaryDelta d : diff(old, now)) {
            switch (d.kind()) {
                case FIELD_REMOVED -> out.add(connection + "：字段 " + d.fieldCode()
                        + " 已删除，映射失效；须删除该映射或改指统一字段（" + d.detail() + "）");
                case FIELD_TIGHTENED -> out.add(connection + "：字段 " + d.fieldCode()
                        + " 收紧，须复核转换链「类型→格式→字符集→编码」（" + d.detail() + "）");
                case REQUIRED_CHANGED -> {
                    UnifiedDictionary.Field f = now.byCode(d.fieldCode());
                    if (f != null && f.required()) {
                        out.add(connection + "：字段 " + d.fieldCode()
                                + " 新增必填，须检查源列是否缺失（MP-006 " + Errors.message("MP-006") + "；"
                                + d.detail() + "）");
                    } else {
                        out.add(connection + "：字段 " + d.fieldCode()
                                + " 取消必填，复核写入闸门配置（" + d.detail() + "）");
                    }
                }
                default -> {
                    // FIELD_ADDED 非必填无强制动作；新增必填已在 REQUIRED_CHANGED 中覆盖
                }
            }
        }
        return out;
    }

    /** 把影响项导出为单列 CSV（表头「影响项」，逐行 Csv.line 转义）。 */
    public static String toCsv(List<String> impacts) {
        StringBuilder sb = new StringBuilder();
        sb.append(Csv.line(List.of("影响项"), ',')).append('\n');
        if (impacts == null) return sb.toString();
        for (String impact : impacts) {
            sb.append(Csv.line(List.of(impact == null ? "" : impact), ',')).append('\n');
        }
        return sb.toString();
    }

    private static Map<String, UnifiedDictionary.Field> index(List<UnifiedDictionary.Field> fields) {
        Map<String, UnifiedDictionary.Field> m = new LinkedHashMap<>();
        for (UnifiedDictionary.Field f : fields) m.put(f.fieldCode(), f);
        return m;
    }

    /** 从当前字典的 source 路径推导旧版本字典文件并加载；失败返回 null（调用方输出 MP-005）。 */
    private static UnifiedDictionary loadHistorical(UnifiedDictionary now, String version) {
        String source = now.source();
        if (source == null || source.isBlank()) return null;
        try {
            Path path = Path.of(source);
            Path parent = path.getParent();
            String name = path.getFileName().toString();
            if (!name.contains(now.version())) return null;
            String oldName = name.replace(now.version(), version);
            Path resolved = parent == null ? Path.of(oldName) : parent.resolve(oldName);
            if (!Files.exists(resolved)) return null;
            return UnifiedDictionary.load(resolved);
        } catch (Exception ignored) {
            return null;
        }
    }
}
