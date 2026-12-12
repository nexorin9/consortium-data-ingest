package io.chaosforge.consortium.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.common.Dtos;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 今日同步页测试：四张数字卡取自真实结果、刷新一致、批次标识可见。 */
class SyncDashboardTest {

    private static Dtos.SyncOutcome outcome() {
        Dtos.RunSummary summary = new Dtos.RunSummary("inst-1", "B-20261110", 1200,
                1860, 1842, 12, 3, "1000", "1842", 1, "完成",
                "日期格式不符=7;编码位数不足=4;主键重复=1");
        return new Dtos.SyncOutcome("inst-1", "B-20261110", "完成",
                1842, 12, 3, "seq=1842", List.of(), summary);
    }

    @Test
    void fourCardsExistAfterConstruction() {
        SyncDashboard d = new SyncDashboard();
        assertEquals(4, d.numberCards().size());
        assertEquals("接收行数", d.numberCards().get(0).title());
        assertEquals("拒收行数", d.numberCards().get(1).title());
        assertEquals("拒收原因类别", d.numberCards().get(2).title());
        assertEquals("游标位置", d.numberCards().get(3).title());
    }

    @Test
    void updateRefreshesRealNumbers() {
        SyncDashboard d = new SyncDashboard();
        d.update(outcome());
        int[] n = d.currentNumbers();
        assertEquals(1842, n[0]);
        assertEquals(12, n[1]);
        assertEquals(3, n[2]);
        assertEquals(1842, n[3]);
        assertEquals("B-20261110", d.batchRef());
        Map<String, Integer> dist = d.chart().getData();
        assertEquals(3, dist.size());
        assertEquals(7, dist.get("日期格式不符"));
        assertEquals(4, dist.get("编码位数不足"));
        assertEquals(1, dist.get("主键重复"));
    }

    @Test
    void updateCanChangeNumbersAndNullResets() {
        SyncDashboard d = new SyncDashboard();
        d.update(outcome());
        Dtos.SyncOutcome next = new Dtos.SyncOutcome("inst-1", "B-2", "完成",
                9, 0, 0, "seq=9", List.of(), null);
        d.update(next);
        assertArrayEquals(new int[]{9, 0, 0, 9}, d.currentNumbers());
        assertEquals("B-2", d.batchRef());
        assertTrue(d.chart().getData().isEmpty());
        d.update((Dtos.SyncOutcome) null);
        assertArrayEquals(new int[]{0, 0, 0, 0}, d.currentNumbers());
        assertEquals("", d.batchRef());
    }

    @Test
    void cursorNumberParsesLastDigits() {
        assertEquals(1842, SyncDashboard.cursorNumber("seq=1842"));
        assertEquals(7, SyncDashboard.cursorNumber("2026-11-07"));
        assertEquals(0, SyncDashboard.cursorNumber("无游标"));
        assertEquals(0, SyncDashboard.cursorNumber(null));
    }
}
