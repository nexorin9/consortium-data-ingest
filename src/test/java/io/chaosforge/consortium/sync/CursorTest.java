package io.chaosforge.consortium.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 游标单调性、绑定键与 state 单条语义。 */
class CursorTest {

    @Test
    void 游标只能前进() {
        assertEquals("2024-01-02", Cursor.advance("2024-01-01", "2024-01-02", "date"));
        assertEquals("2024-01-02", Cursor.advance("2024-01-02", "2024-01-02", "string"));
        assertEquals("10", Cursor.advance("9", "10", "number"));
        assertThrows(IllegalStateException.class,
                () -> Cursor.advance("2024-01-02", "2024-01-01", "date"));
    }

    @Test
    void 回退抛SY001() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> Cursor.advance("100", "99", "numeric"));
        assertTrue(ex.getMessage().contains("SY-001"), ex.getMessage());
    }

    @Test
    void 数值与时间按语义比较字符串按字典序() {
        assertEquals("9", Cursor.advance("10", "9", "string"));
        assertEquals("1700000001", Cursor.advance("1700000000", "1700000001", "unix"));
        assertEquals("2024-1-3", Cursor.advance("2024-01-02", "2024-1-3", "time"));
    }

    @Test
    void 游标与机构表名绑定且state只留一条() {
        Cursor a = new Cursor("INST-A", "settlement", "2024-01-01");
        Cursor b = new Cursor("INST-B", "settlement", "2024-01-01");
        assertEquals("INST-A|settlement", a.boundKey());
        assertNotEquals(a.boundKey(), b.boundKey());
        assertTrue(a.boundTo("INST-A", "settlement"));
        assertEquals("2024-01-02", a.advance("2024-01-02", "date").value());
        assertEquals("2024-01-01", a.value(), "原游标不可变");
        assertTrue(!a.toJson().containsKey("history"), "state 只保留最后一条，不留历史数组");
        assertTrue(a.toJson().containsKey("cursor"));
        assertTrue(a.toJson().containsKey("bound_key"));
    }

    @Test
    void 首次同步接受任意游标空值不回退() {
        assertEquals("2024-01-01", Cursor.advance(null, "2024-01-01", "date"));
        assertEquals("keep", Cursor.advance("keep", null, "string"));
    }
}
