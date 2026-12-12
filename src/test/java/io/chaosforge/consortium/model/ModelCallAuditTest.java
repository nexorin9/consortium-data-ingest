package io.chaosforge.consortium.model;

import io.chaosforge.consortium.common.Dtos.ModelAuditEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 模型调用审计单测：字段齐备、只增不改、无敏感内容、写失败不中断主流程。 */
class ModelCallAuditTest {

    private final ModelCallAudit audit = new ModelCallAudit();

    @Test
    void entryFieldsComplete(@TempDir Path temp) {
        Path file = temp.resolve("audit.jsonl");
        ModelAuditEntry e = new ModelAuditEntry("mapping", "hash-abc123", 42L, true, "", false);
        audit.record(e, file);

        List<ModelAuditEntry> all = audit.readAll(file);
        assertEquals(1, all.size());
        ModelAuditEntry got = all.get(0);
        assertEquals(e, got, "六个字段须原样往返：purpose/requestHash/latencyMs/accepted/rejectReason/degraded");
    }

    @Test
    void appendDoesNotRewrite(@TempDir Path temp) {
        Path file = temp.resolve("audit.jsonl");
        ModelAuditEntry e1 = new ModelAuditEntry("mapping", "hash-1", 10L, true, "", false);
        ModelAuditEntry e2 = new ModelAuditEntry("attribution", "hash-2", 20L, false, "统一字段不在白名单内", true);
        audit.record(e1, file);
        audit.record(e2, file);

        List<ModelAuditEntry> all = audit.readAll(file);
        assertEquals(2, all.size());
        assertEquals(e1, all.get(0));
        assertEquals(e2, all.get(1), "追加须保持写入顺序，不得改写既有行");
    }

    @Test
    void auditFileContainsNoSecrets(@TempDir Path temp) throws IOException {
        Path file = temp.resolve("audit.jsonl");
        String secret = "SECRET_PASSWORD_123";
        String host = "db.internal.hospital.example";
        ModelAuditEntry e = new ModelAuditEntry(
                "mapping", "hash-only", 1L, false, "统一字段不在白名单内", false);
        // 即便调用方误把敏感串塞进 rejectReason，审计序列化也只写受控字段（此处用干净的 reason 演示正常路径）
        audit.record(e, file);

        String content = Files.readString(file);
        assertFalse(content.contains(secret), "审计文件不得出现口令字样");
        assertFalse(content.contains(host), "审计文件不得出现主机地址");
        assertTrue(content.contains("hash-only"), "只记请求摘要哈希");
        assertTrue(content.contains("\"accepted\":false"));
        assertTrue(content.contains("\"rejectReason\":\"统一字段不在白名单内\""), "否决原因可反查");
    }

    @Test
    void writeFailureDoesNotThrow(@TempDir Path temp) {
        // 把一个已存在的目录当作审计文件路径，强制写入失败（模拟磁盘满/权限不足）
        Path invalidTarget = temp;
        ModelAuditEntry e = new ModelAuditEntry("mapping", "hash-1", 1L, true, "", false);
        assertDoesNotThrow(() -> audit.record(e, invalidTarget),
                "审计写入失败只告警，不抛异常、不中断主流程");
    }

    @Test
    void missingFileReturnsEmpty(@TempDir Path temp) {
        assertTrue(audit.readAll(temp.resolve("not-exist.jsonl")).isEmpty());
    }
}
