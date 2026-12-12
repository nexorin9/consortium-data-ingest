package io.chaosforge.consortium.ui;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** 调度器测试：不重入判定、时间边界、回调计数（短周期 + 闸门放宽）。 */
class SchedulerTest {

    @Test
    void shouldSkipPreventsReentry() {
        assertFalse(Scheduler.shouldSkip(0L, 1000L, 1000L), "尚无上一趟起点");
        assertTrue(Scheduler.shouldSkip(1000L, 1500L, 1000L), "上一趟未结束");
        assertFalse(Scheduler.shouldSkip(1000L, 2500L, 1000L), "已超过最长时长");
        assertTrue(Scheduler.shouldSkip(2000L, 1000L, 1000L), "时钟回拨应跳过");
        assertFalse(Scheduler.shouldSkip(1000L, 1000L, 0L), "零阈值不跳过");
    }

    @Test
    void setTimeBoundaries() {
        Scheduler s = new Scheduler();
        assertEquals(7, s.hour());
        assertEquals(0, s.minute());
        s.setTime(23, 59);
        assertEquals(23, s.hour());
        assertEquals(59, s.minute());
        s.setTime(0, 0);
        assertEquals(0, s.hour());
        assertThrows(IllegalArgumentException.class, () -> s.setTime(24, 0));
        assertThrows(IllegalArgumentException.class, () -> s.setTime(-1, 0));
        assertThrows(IllegalArgumentException.class, () -> s.setTime(12, 60));
        assertThrows(IllegalArgumentException.class, () -> s.setTime(12, -1));
        assertThrows(IllegalArgumentException.class, () -> s.startEvery(0, () -> {}));
        long delay = Scheduler.millisUntilNext(7, 0);
        assertTrue(delay > 0 && delay <= TimeUnit.DAYS.toMillis(1));
    }

    @Test
    void triggerCountsInvocationsAndSkipsReentry() {
        Scheduler s = new Scheduler();
        s.setMaxRunMs(60_000L);
        AtomicInteger calls = new AtomicInteger();
        s.trigger(calls::incrementAndGet);
        assertEquals(1, calls.get());
        assertEquals(1, s.invocationCount());
        s.trigger(calls::incrementAndGet);
        assertEquals(1, calls.get());
        assertEquals(1, s.skippedCount());
        assertFalse(s.isRunning());
    }

    @Test
    void pauseResumeAndRunningFlag() {
        Scheduler s = new Scheduler();
        s.setMaxRunMs(0L);
        AtomicInteger calls = new AtomicInteger();
        s.pause();
        assertTrue(s.isPaused());
        s.trigger(calls::incrementAndGet);
        assertEquals(0, calls.get());
        s.resume();
        assertFalse(s.isPaused());
        s.trigger(calls::incrementAndGet);
        assertEquals(1, calls.get());
        assertFalse(s.isRunning());
    }

    @Test
    void scheduledTaskFiresRepeatedly() throws Exception {
        Scheduler s = new Scheduler();
        s.setMaxRunMs(0L);
        CountDownLatch latch = new CountDownLatch(3);
        AtomicInteger calls = new AtomicInteger();
        s.startEvery(20L, () -> {
            calls.incrementAndGet();
            latch.countDown();
        });
        try {
            assertTrue(latch.await(3, TimeUnit.SECONDS), "调度应在短周期内重复触发");
            assertTrue(s.invocationCount() >= 3, "实际触发 " + s.invocationCount());
            assertTrue(calls.get() >= 3);
        } finally {
            s.stop();
        }
        assertDoesNotThrow(s::stop);
    }
}
