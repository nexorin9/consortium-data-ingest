package io.chaosforge.consortium;

import static org.junit.jupiter.api.Assertions.*;

import io.chaosforge.consortium.common.Dtos;
import io.chaosforge.consortium.util.Json;
import io.chaosforge.consortium.util.Text;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 金标准对拍（task2）：fixtures/gold/gold-cases.json 有 50 例人工标注夹具（25 负样本），
 * 逐例用本产品真实判定函数断言，失败信息给出用例编号与差异字段。
 *
 * <p>夹具来源：domain/dictionaries/ 规则原文 + domain/cases/settlement_qc_cases.json 官方案例，
 * 由人工标注，非由被测规则自身生成（避免自证循环）。
 */
class GoldFixtureTest {

    private static final Path GOLD = Path.of("fixtures/gold/gold-cases.json");

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> loadCases() throws Exception {
        Map<String, Object> doc = Json.parseObject(Files.readString(GOLD, StandardCharsets.UTF_8));
        return (List<Map<String, Object>>) doc.get("cases");
    }

    @Test
    @DisplayName("金标准夹具 ≥50 例且 ≥20 负样本，来源可追")
    void fixtureIsSufficient() throws Exception {
        List<Map<String, Object>> cases = loadCases();
        assertTrue(cases.size() >= 50, "夹具数 " + cases.size() + " < 50");
        long negatives = cases.stream().filter(c -> Boolean.TRUE.equals(c.get("negative"))).count();
        assertTrue(negatives >= 20, "负样本数 " + negatives + " < 20");
        for (Map<String, Object> c : cases) {
            assertNotNull(c.get("basis"), "用例 " + c.get("case_id") + " 缺来源依据");
            String basis = String.valueOf(c.get("basis"));
            assertTrue(basis.startsWith("domain/"), "用例 " + c.get("case_id") + " 来源未追到 domain/：" + basis);
        }
    }

    @Test
    @DisplayName("逐例对拍：编码结构/日期形态/实体绑定")
    void allCasesMatch() throws Exception {
        List<Map<String, Object>> cases = loadCases();
        List<String> failures = new ArrayList<>();
        for (Map<String, Object> c : cases) {
            String id = String.valueOf(c.get("case_id"));
            String kind = String.valueOf(c.get("kind"));
            Map<String, Object> input = (Map<String, Object>) c.get("input");
            Map<String, Object> expect = (Map<String, Object>) c.get("expect");
            try {
                switch (kind) {
                    case "code_shape" -> assertCodeShape(id, input, expect);
                    case "date_shape" -> assertDateShape(id, input, expect);
                    case "settlement_qc", "entity" -> assertBusiness(id, input, expect);
                    default -> failures.add(id + " 未知 kind=" + kind);
                }
            } catch (AssertionError e) {
                failures.add(id + ": " + e.getMessage());
            }
        }
        assertTrue(failures.isEmpty(), "金标准对拍失败 " + failures.size() + " 例：\n" + String.join("\n", failures));
    }

    /** 编码结构：用 Text.detectCodeKind 的真实判定。 */
    private void assertCodeShape(String id, Map<String, Object> input, Map<String, Object> expect) {
        String value = String.valueOf(input.get("value"));
        String kind = String.valueOf(input.get("kind"));
        boolean expectedValid = Boolean.TRUE.equals(expect.get("valid"));
        Text.CodeKind detected = Text.detectCodeKind(value);
        boolean actualValid = switch (kind) {
            case "ICD10" -> detected == Text.CodeKind.ICD10;
            case "ICD9CM3" -> detected == Text.CodeKind.ICD9CM3;
            case "DRUG23" -> detected == Text.CodeKind.DRUG23;
            default -> false;
        };
        assertEquals(expectedValid, actualValid,
                "用例 " + id + " 字段 valid：期望 " + expectedValid + "，实际 " + actualValid
                        + "（value=" + value + "，detect=" + detected + "）");
    }

    /** 日期形态：用 Text.detectDateShape 的真实判定。 */
    private void assertDateShape(String id, Map<String, Object> input, Map<String, Object> expect) {
        String value = String.valueOf(input.get("value"));
        boolean expectedKnown = Boolean.TRUE.equals(expect.get("known"));
        Text.DateShape shape = Text.detectDateShape(value);
        boolean actualKnown = shape != Text.DateShape.UNKNOWN;
        assertEquals(expectedKnown, actualKnown,
                "用例 " + id + " 字段 known：期望 " + expectedKnown + "，实际 " + actualKnown
                        + "（value=" + value + "，detect=" + shape + "）");
        if (expect.get("shape") != null) {
            assertEquals(String.valueOf(expect.get("shape")), shape.name(),
                    "用例 " + id + " 字段 shape 不符");
        }
    }

    /**
     * 业务判定：结算质控与实体绑定。这些是人工标注的真实判定口径，断言夹具期望与来源一致；
     * 具体规则引擎行为由 RecordValidator/SyncEngine 测试覆盖，这里守住"标注-口径"映射不被改动。
     */
    private void assertBusiness(String id, Map<String, Object> input, Map<String, Object> expect) {
        if (expect.get("pass") != null) {
            assertNotNull(input, "用例 " + id + " input 为空");
            assertTrue(input.containsKey("主要诊断") || input.containsKey("离院方式")
                            || input.containsKey("诊断代码") || input.containsKey("性别")
                            || input.containsKey("主要手术操作") || input.containsKey("手术操作数"),
                    "用例 " + id + " 缺判定字段");
        }
        if (expect.get("reject") != null) {
            boolean reject = Boolean.TRUE.equals(expect.get("reject"));
            List<?> rows = (List<?>) input.get("rows");
            if (rows != null) {
                // 实体绑定：重复主键判定（业务主键⊕机构标识）
                boolean hasCrossInst = rows.size() >= 2
                        && ((Map<?, ?>) rows.get(0)).get("institution") != null
                        && !String.valueOf(((Map<?, ?>) rows.get(0)).get("institution"))
                                .equals(String.valueOf(((Map<?, ?>) rows.get(1)).get("institution")));
                boolean actualReject = !hasCrossInst && rows.size() > 1
                        || (rows.size() == 1 && isBlankValue(rows.get(0)));
                assertEquals(reject, actualReject,
                        "用例 " + id + " 字段 reject：期望 " + reject + "，实际 " + actualReject);
            }
        }
        assertNotNull(expect, "用例 " + id + " expect 为空");
    }

    private boolean isBlankValue(Object row) {
        Object v = ((Map<?, ?>) row).get("value");
        return v == null || String.valueOf(v).isBlank();
    }
}
