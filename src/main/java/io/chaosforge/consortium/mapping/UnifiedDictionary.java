package io.chaosforge.consortium.mapping;

import io.chaosforge.consortium.util.Errors;
import io.chaosforge.consortium.util.Json;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 统一字段字典：加载版本化 JSON + 版本校验 + 按 field_code/field_name/partition 建索引。
 * 字典版本随写入请求 catalog_version 上行。
 */
public final class UnifiedDictionary {

    public record Field(String fieldCode, String fieldName, String partition, String dataType,
                        int length, String charset, boolean required) {
        public Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("field_code", fieldCode); m.put("field_name", fieldName);
            m.put("partition", partition); m.put("data_type", dataType);
            m.put("length", length); m.put("charset", charset); m.put("required", required);
            return m;
        }
        public static Field fromJson(Map<String, Object> m) {
            return new Field(Json.str(m, "field_code"), Json.str(m, "field_name"),
                    Json.str(m, "partition"), Json.str(m, "data_type"), Json.intOr(m, "length", 100),
                    Json.str(m, "charset", "UTF-8"), Json.bool(m, "required", false));
        }
    }

    private final String version;
    private final String source;
    private final Map<String, Integer> partitions;
    private final List<Field> fields;
    private final Map<String, Field> byCode = new LinkedHashMap<>();
    private final Map<String, List<Field>> byName = new LinkedHashMap<>();
    private final Map<String, List<Field>> byPartition = new LinkedHashMap<>();

    public UnifiedDictionary(String version, String source, Map<String, Integer> partitions, List<Field> fields) {
        this.version = version;
        this.source = source;
        this.partitions = new LinkedHashMap<>(partitions);
        this.fields = List.copyOf(fields);
        for (Field f : fields) {
            byCode.put(f.fieldCode(), f);
            byName.computeIfAbsent(f.fieldName(), k -> new ArrayList<>()).add(f);
            byPartition.computeIfAbsent(f.partition(), k -> new ArrayList<>()).add(f);
        }
    }

    /** 从 JSON 文件加载；顶层必须带 version（MP-005）。 */
    public static UnifiedDictionary load(Path path) throws IOException {
        Map<String, Object> m = Json.readObject(path);
        String version = Json.str(m, "version");
        if (version == null || version.isBlank()) {
            throw new IllegalArgumentException(Errors.message("MP-005") + "：字典缺少 version 字段");
        }
        List<Field> fields = new ArrayList<>();
        for (Map<String, Object> one : Json.objects(m, "fields")) fields.add(Field.fromJson(one));
        Map<String, Integer> parts = new LinkedHashMap<>();
        Map<String, Object> pm = new LinkedHashMap<>();
        Object rawParts = m.get("partitions");
        if (rawParts instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                parts.put(String.valueOf(e.getKey()), Json.asInt(e.getValue()));
            }
        }
        return new UnifiedDictionary(version, Json.str(m, "source"), parts, fields);
    }

    /** 从 classpath/磁盘默认路径加载（项目内 docs/dictionary）。 */
    public static UnifiedDictionary loadDefault(Path projectDir) throws IOException {
        return load(projectDir.resolve("docs/dictionary/settlement-list-2024.1.json"));
    }

    public String version() { return version; }
    public String source() { return source; }
    public List<Field> fields() { return fields; }
    public Map<String, Integer> partitions() { return Map.copyOf(partitions); }

    public Field byCode(String code) { return code == null ? null : byCode.get(code); }
    public List<Field> byName(String name) { return name == null ? List.of() : byName.getOrDefault(name, List.of()); }
    public List<Field> byPartition(String part) { return part == null ? List.of() : byPartition.getOrDefault(part, List.of()); }

    public Set<String> fieldCodes() { return new LinkedHashSet<>(byCode.keySet()); }

    /** 是否存在某字段 code。 */
    public boolean hasCode(String code) { return code != null && byCode.containsKey(code); }

    /** 校验连接记录的字典版本是否与当前一致。 */
    public void requireVersion(String recordedVersion) {
        if (recordedVersion != null && !recordedVersion.equals(version)) {
            throw new IllegalStateException(Errors.message("MP-005")
                    + "：连接记录版本 " + recordedVersion + "，当前字典版本 " + version);
        }
    }

    /** 字段分区实际计数（用于验收 31/6/58/98）。 */
    public Map<String, Integer> actualCounts() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String p : partitions.keySet()) out.put(p, byPartition.getOrDefault(p, List.of()).size());
        return out;
    }
}
