package io.chaosforge.consortium.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.common.Dtos.ValidationIssue;
import io.chaosforge.consortium.mapping.UnifiedDictionary;
import io.chaosforge.consortium.sync.RecordValidator.FieldSpec;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 记录校验：长度、类型、日期形态、编码结构、必填与字符集。 */
class RecordValidatorTest {

    private static UnifiedDictionary dict() {
        return new UnifiedDictionary("v1", "test", Map.of(), List.of(
                new UnifiedDictionary.Field("dept_code", "科室编码", "基础", "string", 8, "UTF-8", false),
                new UnifiedDictionary.Field("visit_date", "就诊日期", "就诊", "date", 20, "UTF-8", false)));
    }

    @Test
    void 长度超限保留原值与错误码() {
        List<ValidationIssue> issues = RecordValidator.validate(7,
                List.of("123456"), List.of(FieldSpec.of("编码", "string", 5, "UTF-8", false, null)));
        assertEquals(1, issues.size());
        assertEquals("SY-002", issues.get(0).code());
        assertEquals("123456", issues.get(0).rawValue());
        assertEquals("编码", issues.get(0).column());
        assertEquals(7, issues.get(0).rowNo());
    }

    @Test
    void 类型不符() {
        List<ValidationIssue> issues = RecordValidator.validate(1,
                List.of("abc"), List.of(FieldSpec.of("金额", "number", 20, "UTF-8", false, null)));
        assertTrue(issues.stream().anyMatch(i -> "SY-003".equals(i.code())));
    }

    @Test
    void 日期四种形态可识别未知形态拒绝() {
        FieldSpec spec = FieldSpec.of("日期", "date", 20, "UTF-8", false, null);
        assertTrue(RecordValidator.acceptable(1, List.of("20240101"), List.of(spec)));
        assertTrue(RecordValidator.acceptable(1, List.of("2024-01-01"), List.of(spec)));
        assertTrue(RecordValidator.acceptable(1, List.of("2024-01-01 12:30:00"), List.of(spec)));
        assertTrue(RecordValidator.acceptable(1, List.of("1700000000"), List.of(spec)));
        List<ValidationIssue> issues = RecordValidator.validate(3, List.of("2024/01/01"), List.of(spec));
        assertEquals("SY-006", issues.get(0).code());
        assertEquals("2024/01/01", issues.get(0).rawValue());
    }

    @Test
    void Excel序列号日期可通过() {
        FieldSpec spec = FieldSpec.of("日期", "date", 20, "UTF-8", false, null);
        assertTrue(RecordValidator.acceptable(1, List.of("45000"), List.of(spec)));
        assertTrue(RecordValidator.acceptable(1, List.of("45000.5"), List.of(spec)));
    }

    @Test
    void 编码位数不符与字典推断() {
        FieldSpec spec = FieldSpec.of("科室", "string", 8, "UTF-8", false, "DEPT8");
        List<ValidationIssue> issues = RecordValidator.validate(5, List.of("123456"), List.of(spec));
        assertEquals("SY-004", issues.get(0).code());
        assertTrue(RecordValidator.acceptable(5, List.of("00123456"), List.of(spec)));
        FieldSpec inferred = FieldSpec.from("科室编码", "dept_code", dict().byCode("dept_code"));
        assertEquals("DEPT8", inferred.codeFormat());
    }

    @Test
    void 空值必填缺失只依据字典required() {
        FieldSpec required = FieldSpec.of("姓名", "string", 20, "UTF-8", true, null);
        List<ValidationIssue> issues = RecordValidator.validate(9,
                java.util.Arrays.asList((String) null), List.of(required));
        assertEquals("MP-006", issues.get(0).code());
        assertNull(issues.get(0).rawValue());
        FieldSpec optional = FieldSpec.of("备注", "string", 20, "UTF-8", false, null);
        assertTrue(RecordValidator.acceptable(9, List.of(""), List.of(optional)));
    }

    @Test
    void 字符集异常与原因分布() {
        FieldSpec spec = FieldSpec.of("姓名", "string", 20, "ASCII", false, null);
        List<ValidationIssue> issues = RecordValidator.validate(2, List.of("张三"), List.of(spec));
        assertTrue(RecordValidator.hasCode(issues, "SY-005"));
        assertFalse(RecordValidator.acceptable(issues));
        assertEquals(1, RecordValidator.reasonCounts(issues).get("SY-005"));
    }
}
