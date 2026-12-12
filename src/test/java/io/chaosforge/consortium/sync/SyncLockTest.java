package io.chaosforge.consortium.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.util.Json;
import io.chaosforge.consortium.util.WorkDir;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 连接级互斥、陈旧锁与释放留痕。 */
class SyncLockTest {

    @TempDir
    java.nio.file.Path temp;

    @Test
    void 同机构第二把锁被拒() {
        WorkDir wd = new WorkDir(temp.resolve("a"));
        SyncLock first = SyncLock.tryLock("INST-A", "manual", wd);
        try {
            assertTrue(Files.isRegularFile(SyncLock.lockPath(wd, "INST-A")));
            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> SyncLock.tryLock("INST-A", "scheduler", wd));
            assertTrue(ex.getMessage().contains("SY-010"), ex.getMessage());
            assertTrue(ex.getMessage().contains("manual"), ex.getMessage());
            assertTrue(SyncLock.isLocked(wd, "INST-A", 60000));
        } finally {
            first.release();
        }
        assertFalse(SyncLock.isLocked(wd, "INST-A", 60000));
    }

    @Test
    void 陈旧锁判定与回收() throws Exception {
        WorkDir wd = new WorkDir(temp.resolve("b"));
        java.nio.file.Path path = SyncLock.lockPath(wd, "INST-B");
        Files.createDirectories(path.getParent());
        Map<String, Object> stale = new LinkedHashMap<>();
        stale.put("institution_id", "INST-B");
        stale.put("holder", "crashed-process");
        stale.put("started_at", System.currentTimeMillis() - 30 * 60 * 1000L);
        Json.write(path, stale);
        assertTrue(SyncLock.isStale(path, 60000));
        SyncLock lock = SyncLock.tryLock("INST-B", "recover", wd);
        try {
            assertEquals("recover", Json.str(Json.readObject(path), "holder"));
        } finally {
            lock.release();
        }
    }

    @Test
    void 释放留痕到审计文件与回调() {
        WorkDir wd = new WorkDir(temp.resolve("c"));
        AtomicReference<String> audit = new AtomicReference<>();
        SyncLock lock = SyncLock.tryLock("INST-C", "manual", wd);
        lock.release(audit::set);
        assertTrue(audit.get().contains("释放同步锁"));
        assertTrue(audit.get().contains("INST-C"));
        try {
            String text = Files.readString(wd.auditFile(), StandardCharsets.UTF_8);
            assertTrue(text.contains("\"action\":\"release\""), text);
            assertTrue(text.contains("INST-C"), text);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void 调度不重入与多机构隔离() {
        WorkDir wd = new WorkDir(temp.resolve("d"));
        SyncLock a = SyncLock.tryLock("INST-D1", "manual", wd);
        SyncLock b = SyncLock.tryLock("INST-D2", "manual", wd);
        try {
            assertTrue(SyncLock.shouldSkipScheduled(wd, "INST-D1"));
            assertFalse(SyncLock.shouldSkipScheduled(wd, "INST-D3"));
            assertFalse(SyncLock.lockPath(wd, "INST-D1").equals(SyncLock.lockPath(wd, "INST-D2")));
        } finally {
            a.release();
            b.release();
        }
    }
}
