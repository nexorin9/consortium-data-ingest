package io.chaosforge.consortium.review;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.audit.AuditLog;
import io.chaosforge.consortium.common.Dtos.AuditEntry;
import io.chaosforge.consortium.common.Dtos.Disposition;
import io.chaosforge.consortium.util.WorkDir;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 失败处置三选一测试：状态后果、未确认不生效、审计留痕、历史不被改写、整批退回二次确认。
 *
 * <p>失败处置在源产品中无对应模块，属本项目新建能力。
 */
class DispositionHandlerTest {

    private static final String BATCH = "BATCH-20261128-01";

    @Test
    void threeActionsHaveDistinctConsequences(@TempDir Path temp) {
        WorkDir wd = new WorkDir(temp);
        List<String> actions = List.of(DispositionHandler.SKIP,
                DispositionHandler.RETRY_FIXED, DispositionHandler.RETURN_BATCH);
        for (int i = 0; i < actions.size(); i++) {
            String action = actions.get(i);
            DispositionHandler handler = new DispositionHandler();
            handler.confirm(BATCH, 3, action, "操作员甲", "2026-11-28T10:0" + i + ":00Z");
            if (i == 2) {
                handler.confirm(BATCH, 3, action, "操作员甲", "2026-11-28T10:02:00Z", true);
            }
            Disposition d = handler.apply(BATCH, 3, action, "操作员甲",
                    "2026-11-28T10:0" + i + ":00Z", 7, wd);
            assertNotNull(d);
            assertEquals(action, d.action());
            assertEquals(7, d.affectedRows());
            assertEquals("操作员甲", d.operator());
            String summary = new AuditLog().readAll(wd).get(i).resultSummary();
            assertTrue(summary.contains("段标识=" + BATCH + "#3"));
            assertTrue(summary.contains("影响行数=7"));
            assertTrue(summary.contains(DispositionHandler.consequence(action)));
        }
        assertTrue(DispositionHandler.consequence(DispositionHandler.SKIP).contains("游标不推进"));
        assertTrue(DispositionHandler.consequence(DispositionHandler.RETRY_FIXED).contains("只重跑失败段"));
        assertTrue(DispositionHandler.consequence(DispositionHandler.RETURN_BATCH).contains("映射待确认"));
    }

    @Test
    void unconfirmedApplyHasNoEffect(@TempDir Path temp) {
        WorkDir wd = new WorkDir(temp);
        DispositionHandler handler = new DispositionHandler();
        assertNull(handler.apply(BATCH, 3, DispositionHandler.SKIP, "甲", "2026-11-28T10:00:00Z", 1, wd));
        assertNull(handler.apply(BATCH, 3, DispositionHandler.SKIP, "甲", "2026-11-28T10:00:00Z", 1, wd, false));
        assertFalse(Files.exists(wd.auditFile()));
    }

    @Test
    void auditEntryHasWhoWhenWhatAndHistoryIsAppendOnly(@TempDir Path temp) throws Exception {
        WorkDir wd = new WorkDir(temp);
        DispositionHandler handler = new DispositionHandler();
        handler.confirm(BATCH, 5, DispositionHandler.SKIP, "管理员", "2026-11-28T09:00:00Z");
        handler.apply(BATCH, 5, DispositionHandler.SKIP, "管理员", "2026-11-28T09:00:00Z", 2, wd);

        byte[] first = Files.readAllBytes(wd.auditFile());
        AuditEntry entry = new AuditLog().readAll(wd).get(0);
        assertEquals("管理员", entry.operator());
        assertEquals("2026-11-28T09:00:00Z", entry.at());
        assertEquals(DispositionHandler.SKIP, entry.action());
        assertEquals(BATCH, entry.objectId());

        handler.confirm(BATCH, 6, DispositionHandler.RETRY_FIXED, "管理员", "2026-11-28T10:00:00Z");
        handler.apply(BATCH, 6, DispositionHandler.RETRY_FIXED, "管理员", "2026-11-28T10:00:00Z", 4, wd);
        byte[] second = Files.readAllBytes(wd.auditFile());
        assertTrue(second.length > first.length);
        for (int i = 0; i < first.length; i++) {
            assertEquals(first[i], second[i], "前序审计字节不得改写");
        }

        List<Disposition> history = handler.history(BATCH, wd);
        assertEquals(2, history.size());
        assertEquals(DispositionHandler.SKIP, history.get(0).action());
        assertEquals(5, history.get(0).rowNo());
        assertEquals(2, history.get(0).affectedRows());
        assertEquals(DispositionHandler.RETRY_FIXED, history.get(1).action());
        assertEquals("2026-11-28T09:00:00Z", history.get(0).at());
    }

    @Test
    void returnBatchNeedsSecondConfirm(@TempDir Path temp) {
        WorkDir wd = new WorkDir(temp);
        assertTrue(DispositionHandler.needsSecondConfirm(DispositionHandler.RETURN_BATCH));
        assertFalse(DispositionHandler.needsSecondConfirm(DispositionHandler.SKIP));
        assertFalse(DispositionHandler.needsSecondConfirm(DispositionHandler.RETRY_FIXED));

        DispositionHandler handler = new DispositionHandler();
        handler.confirm(BATCH, 8, DispositionHandler.RETURN_BATCH, "复核员", "2026-11-28T11:00:00Z");
        assertFalse(handler.isConfirmed(BATCH, 8, DispositionHandler.RETURN_BATCH));
        assertNull(handler.apply(BATCH, 8, DispositionHandler.RETURN_BATCH,
                "复核员", "2026-11-28T11:00:00Z", 9, wd));
        handler.confirm(BATCH, 8, DispositionHandler.RETURN_BATCH, "复核员", "2026-11-28T11:05:00Z", true);
        assertTrue(handler.isConfirmed(BATCH, 8, DispositionHandler.RETURN_BATCH));
        assertNotNull(handler.apply(BATCH, 8, DispositionHandler.RETURN_BATCH,
                "复核员", "2026-11-28T11:05:00Z", 9, wd));
    }
}
