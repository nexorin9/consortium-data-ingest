package io.chaosforge.consortium.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.util.Text;
import org.junit.jupiter.api.Test;

/** 幂等键只依赖机构与批次，与时间戳、重试次数无关。 */
class IdempotencyKeyTest {

    @Test
    void 同批同键() {
        var a = IdempotencyKey.of("INST-A", "BATCH-2024-01-01");
        var b = IdempotencyKey.of("INST-A", "BATCH-2024-01-01");
        assertEquals(a.key(), b.key());
        assertEquals(Text.sha256("INST-A|BATCH-2024-01-01"), a.key());
        assertEquals(64, a.key().length());
    }

    @Test
    void 跨机构不同键() {
        assertNotEquals(IdempotencyKey.of("INST-A", "BATCH-1").key(),
                IdempotencyKey.of("INST-B", "BATCH-1").key());
        assertNotEquals(IdempotencyKey.of("INST-A", "BATCH-1").key(),
                IdempotencyKey.of("INST-A", "BATCH-2").key());
    }

    @Test
    void 无时间戳依赖() throws Exception {
        String first = IdempotencyKey.of("INST-A", "BATCH-1").key();
        Thread.sleep(5);
        String second = IdempotencyKey.of("INST-A", "BATCH-1").key();
        assertEquals(first, second);
    }

    @Test
    void 键不匹配抛SY008() {
        String key = IdempotencyKey.of("INST-A", "BATCH-1").key();
        IdempotencyKey.requireMatch("INST-A", "BATCH-1", key);
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> IdempotencyKey.requireMatch("INST-A", "BATCH-1", "deadbeef"));
        assertTrue(ex.getMessage().contains("SY-008"));
    }
}
