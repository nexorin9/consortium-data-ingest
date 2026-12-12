package io.chaosforge.consortium.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.common.Dtos.AuditEntry;
import io.chaosforge.consortium.util.WorkDir;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 三类确认留痕测试：谁/何时/哪一列/采纳模型还是人工改写逐条齐备。
 *
 * <p>人工确认留痕在源产品中无对应模块，属本项目新建能力。
 */
class MappingConfirmationTest {

    @Test
    void threeKindsRecordAllFields(@TempDir Path temp) {
        WorkDir wd = new WorkDir(temp);
        MappingConfirmation confirmation = new MappingConfirmation();
        confirmation.record(MappingConfirmation.KIND_MAPPING, "诊断编码", "映射至统一字段 diagnosis_code",
                true, "操作员甲", "2026-11-28T09:00:00Z", wd);
        confirmation.record(MappingConfirmation.KIND_CURSOR, "就诊时间", "采纳游标候选",
                true, "操作员甲", "2026-11-28T09:05:00Z", wd);
        confirmation.record(MappingConfirmation.KIND_CONVERSION, "医保编码", "人工补零规则",
                false, "操作员乙", "2026-11-28T09:10:00Z", wd);
        confirmation.record(MappingConfirmation.KIND_MAPPING, "患者姓名", "驳回模型建议，保留原列",
                false, "复核员", "2026-11-28T09:15:00Z", wd);

        List<AuditEntry> history = confirmation.history(wd);
        assertEquals(4, history.size());
        assertEquals("操作员甲", history.get(0).operator());
        assertEquals("2026-11-28T09:00:00Z", history.get(0).at());
        assertEquals("诊断编码", history.get(0).objectId());
        assertEquals(MappingConfirmation.KIND_MAPPING, history.get(0).action());
        assertTrue(history.get(0).resultSummary().contains("采纳模型建议"));
        assertTrue(history.get(1).resultSummary().contains("采纳模型建议"));
        assertTrue(history.get(2).resultSummary().contains("人工改写"));
        assertTrue(history.get(3).resultSummary().contains("人工改写"));
        assertTrue(history.get(3).resultSummary().contains("驳回模型建议"));
        assertEquals("确认留痕", history.get(0).objectType());
    }
}
