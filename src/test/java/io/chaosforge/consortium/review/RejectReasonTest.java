package io.chaosforge.consortium.review;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 拒收原因受控枚举测试。
 *
 * <p>源产品（Airbyte source-asana）只有统一错误信封，没有原因分类；
 * 本测试覆盖的新建能力在源产品中无对应模块。
 */
class RejectReasonTest {

    @Test
    void sevenCategoriesMapFromGatewayCodes() {
        assertEquals(7, RejectReason.values().length);
        assertEquals(RejectReason.LENGTH_EXCEEDED, RejectReason.fromReasonCode("SY-002"));
        assertEquals(RejectReason.TYPE_MISMATCH, RejectReason.fromReasonCode("SY-003"));
        assertEquals(RejectReason.CODE_DIGITS, RejectReason.fromReasonCode("SY-004"));
        assertEquals(RejectReason.CHARSET_ERROR, RejectReason.fromReasonCode("SY-005"));
        assertEquals(RejectReason.REQUIRED_MISSING, RejectReason.fromReasonCode("MP-006"));
        assertEquals(RejectReason.DICTIONARY_MISMATCH, RejectReason.fromReasonCode("MP-005"));
        assertEquals(RejectReason.OTHER, RejectReason.fromReasonCode("RV-001"));
    }

    @Test
    void textualAliasesAndUnknownCodes() {
        assertEquals(RejectReason.LENGTH_EXCEEDED, RejectReason.fromReasonCode("length_exceeded"));
        assertEquals(RejectReason.DICTIONARY_MISMATCH, RejectReason.fromReasonCode("DICTIONARY_MISMATCH"));
        assertEquals(RejectReason.CHARSET_ERROR, RejectReason.fromReasonCode("  charset error  "));
        assertEquals(RejectReason.OTHER, RejectReason.fromReasonCode("NO_SUCH_CODE"));
        assertEquals(RejectReason.OTHER, RejectReason.fromReasonCode(null));
        assertEquals(RejectReason.OTHER, RejectReason.fromReasonCode(""));
        assertNull(RejectReason.tryParse("NO_SUCH_CODE"));
    }

    @Test
    void everyCategoryHasChineseDescriptionAndTemplate() {
        for (RejectReason reason : RejectReason.values()) {
            assertFalse(reason.description().isBlank(), reason.name());
            assertTrue(reason.suggestionTemplate().contains("{字段}"), reason.name());
            assertTrue(reason.suggestionTemplate().contains("{形态}"), reason.name());
            assertFalse(reason.uiText().isBlank(), reason.name());
        }
        String s = RejectReason.LENGTH_EXCEEDED.suggestion("诊断编码", "长度=20,全字母");
        assertTrue(s.contains("诊断编码"));
        assertTrue(s.contains("长度=20,全字母"));
    }
}
