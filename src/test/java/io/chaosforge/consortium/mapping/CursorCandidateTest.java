package io.chaosforge.consortium.mapping;

import io.chaosforge.consortium.common.Dtos.CursorOption;
import io.chaosforge.consortium.common.Dtos.SampleTable;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 游标候选枚举单元测试。 */
class CursorCandidateTest {

    private static SampleTable sample(List<String> header, List<List<String>> rows) {
        return new SampleTable(header, rows, "UTF-8", "高");
    }

    private static CursorOption byColumn(List<CursorOption> list, String column) {
        return list.stream().filter(o -> o.column().equals(column)).findFirst().orElseThrow();
    }

    @Test
    void numericCursorIsDetectedAndMonotonic() {
        SampleTable s = sample(List.of("序号"), List.of(List.of("1"), List.of("2"), List.of("3")));

        List<CursorOption> result = CursorCandidate.enumerate(s, null);

        assertEquals(1, result.size());
        CursorOption c = result.get(0);
        assertEquals("序号", c.column());
        assertEquals(CursorCandidate.TYPE_NUMBER, c.type());
        assertTrue(c.monotonic());
        assertEquals(1.0, c.nonNullRate());
        assertEquals(1.0, c.uniqueRate());
        assertEquals("", c.warning());
    }

    @Test
    void threeTimeShapesAreRecognizedAsTime() {
        SampleTable s = sample(List.of("紧凑日期", "横线日期", "Excel序列"), List.of(
                List.of("20260101", "2026-01-01", "45000"),
                List.of("20260102", "2026-01-02", "45001"),
                List.of("20260103", "2026-01-03", "45002")));

        List<CursorOption> result = CursorCandidate.enumerate(s, null);

        for (String column : List.of("紧凑日期", "横线日期", "Excel序列")) {
            CursorOption c = byColumn(result, column);
            assertEquals(CursorCandidate.TYPE_TIME, c.type(), column);
            assertTrue(c.monotonic(), column);
            assertTrue(c.score() > 150, column);
        }
        assertTrue(byColumn(result, "Excel序列").warning().contains("Excel 序列号"));
    }

    @Test
    void stringLexicographicCursorCarriesWarning() {
        SampleTable s = sample(List.of("批次号"), List.of(List.of("A001"), List.of("A002"), List.of("A010")));

        List<CursorOption> result = CursorCandidate.enumerate(s, null);

        CursorOption c = result.get(0);
        assertEquals(CursorCandidate.TYPE_STRING, c.type());
        assertTrue(c.monotonic(), "字典序单调");
        assertTrue(c.warning().contains("字典序不等于时间序"));
        assertTrue(c.warning().contains("人工确认"));
    }

    @Test
    void lowNonNullRateIsPenalized() {
        SampleTable s = sample(List.of("高非空", "低非空"), List.of(
                List.of("1", ""),
                List.of("2", ""),
                List.of("3", "9")));

        List<CursorOption> result = CursorCandidate.enumerate(s, null);

        CursorOption high = byColumn(result, "高非空");
        CursorOption low = byColumn(result, "低非空");
        assertEquals(1.0, high.nonNullRate());
        assertTrue(low.nonNullRate() < 0.5);
        assertTrue(high.score() > low.score(), "非空率高应排在前面");
        assertEquals("高非空", result.get(0).column());
    }

    @Test
    void lowUniquenessIsPenalized() {
        SampleTable s = sample(List.of("高唯一", "低唯一"), List.of(
                List.of("1", "5"),
                List.of("2", "5"),
                List.of("3", "5")));

        List<CursorOption> result = CursorCandidate.enumerate(s, null);

        CursorOption high = byColumn(result, "高唯一");
        CursorOption low = byColumn(result, "低唯一");
        assertEquals(1.0, high.uniqueRate());
        assertTrue(low.uniqueRate() < 0.5);
        assertTrue(high.score() > low.score(), "唯一性高应排在前面");
    }

    @Test
    void crossInstitutionSemanticsAreNotReused() {
        SampleTable s = sample(List.of("就诊日期"), List.of(List.of("A001"), List.of("A002")));
        Map<String, Set<String>> semantics = Map.of("就诊日期", Set.of("INST_A:时间", "INST_B:字符串"));

        List<CursorOption> withCross = CursorCandidate.enumerate(s, semantics);
        List<CursorOption> withoutCross = CursorCandidate.enumerate(s, null);

        assertTrue(withCross.get(0).warning().contains("MP-003"));
        assertTrue(withCross.get(0).warning().contains("不沿用"));
        assertTrue(withCross.get(0).warning().contains("INST_B"));
        assertFalse(withoutCross.get(0).warning().contains("MP-003"),
                "无跨机构语义信息时不得臆造结论");
    }
}
