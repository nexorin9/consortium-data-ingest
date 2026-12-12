package io.chaosforge.consortium.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.common.Dtos.SegmentResult;
import io.chaosforge.consortium.util.WorkDir;
import java.nio.file.Files;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 批次/段级登记与跨机构隔离。 */
class BatchRegistryTest {

    @TempDir
    java.nio.file.Path temp;

    @Test
    void 批次与段登记可重放查询() {
        BatchRegistry reg = new BatchRegistry(new WorkDir(temp.resolve("a")).batchRegistry());
        assertFalse(reg.isBatchDone("INST-A", "B1"));
        reg.markSegment("INST-A", "B1", "B1-s1", new SegmentResult("B1-s1", true, null, 2, 2, 0));
        reg.markSegment("INST-A", "B1", "B1-s2", new SegmentResult("B1-s2", false, "SY-013", 2, 0, 2));
        assertEquals(Set.of("B1-s1"), reg.doneSegments("INST-A", "B1"));
        reg.markBatchDone("INST-A", "B1");
        assertTrue(reg.isBatchDone("INST-A", "B1"));
        assertTrue(Files.isRegularFile(reg.file()));
    }

    @Test
    void 跨机构同号批次不串() {
        BatchRegistry reg = new BatchRegistry(new WorkDir(temp.resolve("b")).batchRegistry());
        reg.markBatchDone("INST-A", "BATCH-1");
        assertTrue(reg.isBatchDone("INST-A", "BATCH-1"));
        assertFalse(reg.isBatchDone("INST-B", "BATCH-1"));
        assertEquals("INST-A|BATCH-1", BatchRegistry.key("INST-A", "BATCH-1"));
    }

    @Test
    void 登记写失败显式抛错供游标纪律使用() throws Exception {
        java.nio.file.Path base = temp.resolve("c");
        Files.createDirectories(base);
        java.nio.file.Path blocker = base.resolve("blocker");
        Files.writeString(blocker, "not a directory");
        BatchRegistry reg = new BatchRegistry(blocker.resolve("registry"));
        assertThrows(IllegalStateException.class,
                () -> reg.markSegment("INST-A", "B1", "B1-s1",
                        new SegmentResult("B1-s1", true, null, 1, 1, 0)));
    }
}
