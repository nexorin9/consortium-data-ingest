package io.chaosforge.consortium.review;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.common.Dtos.AttributionSource;
import io.chaosforge.consortium.common.Dtos.FailureRow;
import io.chaosforge.consortium.common.Dtos.RejectedRecord;
import io.chaosforge.consortium.util.Csv;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 失败清单构建测试：行数与拒收数一致，五要素齐备，未知 reason_code 保留原文。
 *
 * <p>失败清单生成在源产品中无对应模块，属本项目新建能力。
 */
class FailureListTest {

    private static List<RejectedRecord> rejects() {
        return List.of(
                new RejectedRecord(3, "诊断编码", "SY-004", "编码位数不符：实际 5 位"),
                new RejectedRecord(4, "备注", "UNKNOWN_REASON", "网关拒收，原因未分类"),
                new RejectedRecord(5, "姓名", "SY-002", "长度超限")
        );
    }

    @Test
    void rowCountEqualsRejectedCountAndOrderKept() {
        List<FailureRow> rows = FailureList.build(rejects());
        assertEquals(3, rows.size());
        assertEquals(3, rows.get(0).rowNo());
        assertEquals(4, rows.get(1).rowNo());
        assertEquals(5, rows.get(2).rowNo());
        assertEquals(List.of(), FailureList.build(List.of()));
    }

    @Test
    void fiveElementsPresentAndUnknownKeepsRawMessage() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put(FailureList.key(3, "诊断编码"), "A0001");
        values.put(FailureList.key(4, "备注"), "含,逗号的值");
        values.put(FailureList.key(5, "姓名"), "张三丰");

        List<FailureRow> rows = FailureList.build(rejects(), null, values);
        for (FailureRow r : rows) {
            assertTrue(r.rowNo() > 0);
            assertFalse(r.column().isBlank());
            assertFalse(r.sourceValue().isBlank());
            assertFalse(r.reasonCategory().isBlank());
            assertFalse(r.suggestion().isBlank());
            assertFalse(r.rawMessage().isBlank());
            assertEquals(FailureList.PENDING, r.disposition());
            assertEquals(AttributionSource.RULE, r.source());
        }
        FailureRow unknown = rows.get(1);
        assertEquals(RejectReason.OTHER.name(), unknown.reasonCategory());
        assertEquals("网关拒收，原因未分类", unknown.rawMessage());
        assertEquals("含,逗号的值", unknown.sourceValue());

        // 未给源值时保留空串，不臆造默认值。
        assertEquals("", FailureList.build(rejects()).get(0).sourceValue());
    }

    @Test
    void fromRejectionCodesAndDistribution() {
        List<FailureRow> rows = FailureList.from(new java.util.LinkedHashSet<>(List.of("SY-002", "BOGUS")));
        assertEquals(2, rows.size());
        assertEquals(RejectReason.OTHER.name(), rows.get(1).reasonCategory());
        Map<String, Integer> dist = FailureList.distribution(rows);
        assertEquals(1, dist.get("LENGTH_EXCEEDED"));
        assertEquals(1, dist.get("OTHER"));
        assertEquals(2, FailureList.pendingCount(rows));
        assertTrue(Csv.escape("a,b", ',').contains("\""));
    }
}
