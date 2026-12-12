package io.chaosforge.consortium.mapping;

import io.chaosforge.consortium.common.Dtos.DictionaryDelta;
import io.chaosforge.consortium.util.Csv;
import io.chaosforge.consortium.util.Json;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 字典版本升级影响分析单元测试。 */
class DictionaryImpactTest {

    private static UnifiedDictionary.Field f(String code, String name, String type, int len, boolean required) {
        return new UnifiedDictionary.Field(code, name, "A", type, len, "UTF-8", required);
    }

    private static UnifiedDictionary oldDict() {
        return new UnifiedDictionary("2024.0", "", Map.of(), List.of(
                f("F1", "字段一", "VARCHAR", 50, false),
                f("F2", "字段二", "VARCHAR", 50, false),
                f("F3", "字段三", "VARCHAR", 50, false),
                f("F4", "字段四", "VARCHAR", 50, false)));
    }

    private static UnifiedDictionary nowDict() {
        return new UnifiedDictionary("2024.1", "", Map.of(), List.of(
                f("F2", "字段二", "INT", 50, true),
                f("F3", "字段三", "VARCHAR", 20, false),
                f("F4", "字段四", "VARCHAR", 50, false),
                f("F5", "字段五", "VARCHAR", 50, false)));
    }

    private static boolean has(List<DictionaryDelta> deltas, String kind, String code) {
        return deltas.stream().anyMatch(d -> d.kind().equals(kind) && d.fieldCode().equals(code));
    }

    @Test
    void allFourDeltaKindsAreDetected() {
        List<DictionaryDelta> deltas = DictionaryImpact.diff(oldDict(), nowDict());

        assertTrue(has(deltas, DictionaryImpact.FIELD_REMOVED, "F1"), "删除字段");
        assertTrue(has(deltas, DictionaryImpact.FIELD_ADDED, "F5"), "新增字段");
        assertTrue(has(deltas, DictionaryImpact.FIELD_TIGHTENED, "F2"), "类型收紧");
        assertTrue(has(deltas, DictionaryImpact.FIELD_TIGHTENED, "F3"), "长度收紧");
        assertTrue(has(deltas, DictionaryImpact.REQUIRED_CHANGED, "F2"), "required 变化");
        assertTrue(deltas.stream().noneMatch(d -> d.fieldCode().equals("F4")), "不变字段不报差异");
    }

    @Test
    void noChangeReturnsEmptyList() {
        UnifiedDictionary d = oldDict();
        assertTrue(DictionaryImpact.diff(d, d).isEmpty());
    }

    @Test
    void analyzeProducesExecutableItems() {
        List<String> impacts = DictionaryImpact.analyze("连接A", oldDict(), nowDict());

        assertTrue(impacts.stream().anyMatch(x -> x.contains("F1") && x.contains("映射失效")));
        assertTrue(impacts.stream().anyMatch(x -> x.contains("F2") && x.contains("转换链")));
        assertTrue(impacts.stream().anyMatch(x -> x.contains("F2") && x.contains("新增必填")));
    }

    @Test
    void analyzeByConnectionVersionsLoadsHistoricalDictionary(@TempDir Path dir) throws IOException {
        UnifiedDictionary old = oldDict();
        UnifiedDictionary now = nowDict();
        Path nowFile = dir.resolve("settlement-list-2024.1.json");
        Path oldFile = dir.resolve("settlement-list-2024.0.json");
        writeDict(nowFile, now);
        writeDict(oldFile, old);
        UnifiedDictionary nowWithSource = new UnifiedDictionary("2024.1", nowFile.toString(),
                Map.of(), now.fields());

        List<String> impacts = DictionaryImpact.analyze(Map.of("连接B", "2024.0"), nowWithSource);
        List<String> sameVersion = DictionaryImpact.analyze(Map.of("连接B", "2024.1"), nowWithSource);

        assertTrue(impacts.stream().anyMatch(x -> x.contains("连接B") && x.contains("映射失效")));
        assertTrue(sameVersion.isEmpty(), "版本一致时无影响项");
    }

    @Test
    void toCsvExportsOneRowPerImpact() {
        String csv = DictionaryImpact.toCsv(List.of("连接A：字段 F1 映射失效", "连接B：字段 F2 复核转换链"));

        List<List<String>> rows = Csv.parse(csv, ',');
        assertEquals(3, rows.size());
        assertEquals("影响项", rows.get(0).get(0));
        assertEquals("连接A：字段 F1 映射失效", rows.get(1).get(0));
        assertEquals("连接B：字段 F2 复核转换链", rows.get(2).get(0));
    }

    private static void writeDict(Path path, UnifiedDictionary d) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("version", d.version());
        m.put("source", d.source());
        m.put("fields", d.fields().stream().map(UnifiedDictionary.Field::toJson).toList());
        Json.write(path, m);
    }
}
