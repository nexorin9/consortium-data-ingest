package io.chaosforge.consortium.audit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.common.Dtos.AuditEntry;
import io.chaosforge.consortium.util.WorkDir;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 审计日志测试：顺序一致、只增不改、写失败不阻断主流程。
 *
 * <p>业务审计留痕在源产品中无对应模块，属本项目新建能力。
 */
class AuditLogTest {

    @Test
    void appendAndReadKeepSameOrder(@TempDir Path temp) {
        WorkDir wd = new WorkDir(temp);
        AuditLog log = new AuditLog();
        log.append(new AuditEntry("2026-11-28T09:00:00Z", "甲", "字段映射", "诊断编码", "确认", "采纳模型建议"), wd);
        log.append(new AuditEntry("2026-11-28T10:00:00Z", "乙", "失败处置", "BATCH-1", "SKIP", "跳过该行"), wd);

        List<AuditEntry> all = log.readAll(wd);
        assertEquals(2, all.size());
        assertEquals("甲", all.get(0).operator());
        assertEquals("字段映射", all.get(0).objectType());
        assertEquals("诊断编码", all.get(0).objectId());
        assertEquals("采纳模型建议", all.get(0).resultSummary());
        assertEquals("乙", all.get(1).operator());
        assertEquals("SKIP", all.get(1).action());
    }

    @Test
    void appendNeverRewritesPreviousBytes(@TempDir Path temp) throws Exception {
        WorkDir wd = new WorkDir(temp);
        AuditLog log = new AuditLog();
        log.append(new AuditEntry("t1", "甲", "确认留痕", "列一", "采纳", "第一条"), wd);
        byte[] first = Files.readAllBytes(wd.auditFile());
        log.append(new AuditEntry("t2", "乙", "确认留痕", "列二", "驳回", "第二条"), wd);
        byte[] second = Files.readAllBytes(wd.auditFile());

        assertTrue(second.length > first.length);
        for (int i = 0; i < first.length; i++) assertEquals(first[i], second[i]);
        String text = new String(second, StandardCharsets.UTF_8);
        assertTrue(text.indexOf("t1") < text.indexOf("t2"));
        assertFalse(text.contains("堆栈"));
    }

    @Test
    void writeFailureDoesNotBlockMainFlow(@TempDir Path temp) throws Exception {
        WorkDir wd = new WorkDir(temp);
        Files.createDirectories(wd.audit());
        Files.createDirectories(wd.auditFile()); // 目标路径是目录，必然写失败
        AuditLog log = new AuditLog();
        assertDoesNotThrow(() -> log.append(
                new AuditEntry("t1", "甲", "确认留痕", "列一", "采纳", "第一条"), wd));
        assertTrue(log.readAll(wd).isEmpty());
    }
}
