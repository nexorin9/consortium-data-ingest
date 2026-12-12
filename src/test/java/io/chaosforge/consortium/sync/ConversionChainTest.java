package io.chaosforge.consortium.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.common.Dtos.ConversionResult;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 转换链折叠：单步、多步、顺序错、缺步、空值透传、编码位数不符。 */
class ConversionChainTest {

    @Test
    void 单步转换() {
        ConversionResult r = ConversionChain.convert("123456", List.of("code:dept8"));
        assertEquals("00123456", r.value());
        assertEquals(1, r.changes().size());
        assertTrue(ConversionChain.validOrder(List.of("type:date", "format:yyyyMMdd")));
        assertFalse(ConversionChain.validOrder(List.of("charset", "type:date")));
    }

    @Test
    void 多步折叠产出逐步变更集() {
        ConversionResult r = ConversionChain.convert("20240101",
                List.of("type:date", "format:yyyyMMdd", "charset"));
        assertEquals("2024-01-01", r.value());
        assertEquals(3, r.changes().size());
        assertEquals("type:date", r.changes().get(0).step());
        assertEquals("20240101", r.changes().get(0).from());
        assertEquals("2024-01-01", r.changes().get(1).to());
        assertFalse(r.nullPassed());
    }

    @Test
    void 顺序错抛SY007() {
        assertThrows(IllegalStateException.class,
                () -> ConversionChain.convert("20240101", List.of("charset", "type:date")));
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> ConversionChain.convert("20240101", List.of("type", "code:dept8", "charset")));
        assertTrue(ex.getMessage().contains("SY-007"), ex.getMessage());
    }

    @Test
    void 缺步抛SY007() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> ConversionChain.convert("20240101", List.of("format:yyyyMMdd")));
        assertTrue(ex.getMessage().contains("SY-007"), ex.getMessage());
        assertTrue(ex.getMessage().contains("缺步"), ex.getMessage());
    }

    @Test
    void 空值透传不改写成零或空串() {
        ConversionResult r = ConversionChain.convert(null, List.of("type", "format", "code"));
        assertNull(r.value());
        assertTrue(r.nullPassed());
        assertEquals(1, r.changes().size());
        assertEquals("null(空值跳过转换)", r.changes().get(0).step());
    }

    @Test
    void 编码位数不符抛SY004并带原值行号() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> ConversionChain.convert(12, "12345", List.of("code:dept8")));
        assertTrue(ex.getMessage().contains("SY-004"), ex.getMessage());
        assertTrue(ex.getMessage().contains("12345"), ex.getMessage());
        assertTrue(ex.getMessage().contains("12"), ex.getMessage());
        assertEquals("00123456", ConversionChain.convert("123456", List.of("code:dept8")).value());
    }

    @Test
    void Excel序列号与字符集规整() {
        assertEquals("2023-01-01",
                ConversionChain.convert("44927", List.of("type:date", "format:excel")).value());
        assertEquals("AB", ConversionChain.convert("A\u200BB", List.of("charset")).value());
    }
}
