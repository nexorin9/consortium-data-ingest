package io.chaosforge.consortium.mapping;

import io.chaosforge.consortium.common.Dtos.MappingCandidate;
import io.chaosforge.consortium.common.Dtos.SampleTable;
import io.chaosforge.consortium.util.Csv;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 机械反推基线单元测试。 */
class MechanicalInferenceTest {

    private static UnifiedDictionary.Field field(String code, String name, String partition, boolean required) {
        return new UnifiedDictionary.Field(code, name, partition, "VARCHAR", 50, "UTF-8", required);
    }

    private static UnifiedDictionary dict(UnifiedDictionary.Field... fields) {
        return new UnifiedDictionary("2024.1", "unit-test", Map.of("诊断", 100), List.of(fields));
    }

    private static SampleTable sample(List<String> header, List<List<String>> rows) {
        return new SampleTable(header, rows, "UTF-8", "高");
    }

    @Test
    void exactHitByFieldNameIsHighConfidenceWithFullBasis() {
        UnifiedDictionary d = dict(field("F001", "患者姓名", "患者", false));
        SampleTable s = sample(List.of("患者姓名"), List.of(List.of("张三"), List.of("李四")));

        List<MappingCandidate> result = MechanicalInference.infer(s, d);

        assertEquals(1, result.size());
        MappingCandidate c = result.get(0);
        assertEquals("患者姓名", c.sourceColumn());
        assertEquals("F001", c.fieldCode());
        assertEquals(MechanicalInference.CONF_HIGH, c.confidence());
        assertFalse(c.accepted(), "机械基线只给建议，不自动确认");
        assertTrue(c.basis().contains("样例值形态="));
        assertTrue(c.basis().contains("字典字段定义="));
        assertTrue(c.basis().contains("field_code=F001"));
        assertTrue(c.basis().contains("字典版本=2024.1"));
    }

    @Test
    void exactHitByFieldCodeIsHighConfidence() {
        UnifiedDictionary d = dict(field("F001", "患者姓名", "患者", false));
        SampleTable s = sample(List.of("F001"), List.of(List.of("张三")));

        List<MappingCandidate> result = MechanicalInference.infer(s, d);

        assertEquals(1, result.size());
        assertEquals("F001", result.get(0).fieldCode());
        assertEquals(MechanicalInference.CONF_HIGH, result.get(0).confidence());
    }

    @Test
    void fuzzyHitIsMediumConfidence() {
        UnifiedDictionary d = dict(field("D001", "诊断代码", "诊断", false));
        SampleTable s = sample(List.of("诊断编码"), List.of(List.of("A00001")));

        List<MappingCandidate> result = MechanicalInference.infer(s, d);

        assertEquals(1, result.size());
        assertEquals("D001", result.get(0).fieldCode());
        assertEquals(MechanicalInference.CONF_MEDIUM, result.get(0).confidence());
        assertTrue(result.get(0).basis().contains("单字与二字词双维度"));
    }

    @Test
    void sameNameDifferentMeaningNotAutoPicked() {
        UnifiedDictionary d = dict(
                field("D001", "诊断编码", "诊断", false),
                field("D002", "诊断编码", "费用", false));
        SampleTable s = sample(List.of("诊断编码"), List.of(List.of("A00001")));

        List<MappingCandidate> result = MechanicalInference.infer(s, d);

        assertEquals(2, result.size(), "同名不同义保留两条候选，禁止自动取一");
        assertEquals("D001", result.get(0).fieldCode());
        assertEquals("D002", result.get(1).fieldCode());
        assertEquals(result.get(0).confidence(), result.get(1).confidence());
    }

    @Test
    void noHitReturnsLowConfidenceWithEmptyFieldCode() {
        UnifiedDictionary d = dict(field("F001", "患者姓名", "患者", false));
        SampleTable s = sample(List.of("未知列XYZ"), List.of(List.of("abc")));

        List<MappingCandidate> result = MechanicalInference.infer(s, d);

        assertEquals(1, result.size());
        assertEquals("未知列XYZ", result.get(0).sourceColumn());
        assertEquals("", result.get(0).fieldCode(), "无命中 fieldCode 必须为空，不得臆断");
        assertEquals(MechanicalInference.CONF_LOW, result.get(0).confidence());
    }

    @Test
    void doesNotInventRequiredOnlyReportsMp006() {
        UnifiedDictionary d = dict(
                field("F001", "患者姓名", "患者", false),
                field("F002", "就诊日期", "就诊", true));
        SampleTable s = sample(List.of("患者姓名"), List.of(List.of("张三")));

        List<MappingCandidate> result = MechanicalInference.infer(s, d);

        assertEquals(1, result.size(), "不得因必填缺失额外生成行或写入 required");
        assertTrue(result.get(0).basis().contains("MP-006"), "必填缺失仅报告 MP-006");
        assertTrue(result.get(0).basis().contains("F002"));
        assertFalse(result.get(0).basis().contains("additionalProperties=false"));
    }

    @Test
    void confidenceTieReturnsBothCandidates() {
        UnifiedDictionary d = dict(
                field("A1", "诊断编码", "诊断", false),
                field("A2", "诊断编码", "费用", false));
        SampleTable s = sample(List.of("诊断编码"), List.of(List.of("A00001")));

        List<MappingCandidate> result = MechanicalInference.infer(s, d);

        assertEquals(2, result.size());
        assertEquals(MechanicalInference.CONF_HIGH, result.get(0).confidence());
        assertEquals(MechanicalInference.CONF_HIGH, result.get(1).confidence());
        assertFalse(result.get(0).fieldCode().equals(result.get(1).fieldCode()));
    }

    @Test
    void toCsvHasOneDataRowPerSourceColumn() {
        UnifiedDictionary d = dict(field("F001", "患者姓名", "患者", false));
        SampleTable s = sample(List.of("患者姓名", "未知列XYZ"), List.of(List.of("张三", "abc")));

        String csv = MechanicalInference.toCsv(MechanicalInference.infer(s, d));
        List<List<String>> rows = Csv.parse(csv, ',');

        assertEquals(3, rows.size(), "表头 1 行 + 源列 2 行");
        assertEquals(List.of("源列名", "候选字段", "置信", "依据", "字典版本"), rows.get(0));
        assertEquals("患者姓名", rows.get(1).get(0));
        assertEquals("未知列XYZ", rows.get(2).get(0));
        assertEquals("2024.1", rows.get(1).get(4));
    }
}
