package io.chaosforge.consortium.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.common.Dtos.DailyInspection;
import io.chaosforge.consortium.common.Dtos.LedgerRow;
import io.chaosforge.consortium.config.CatalogConfig;
import io.chaosforge.consortium.config.ConnectionConfig;
import io.chaosforge.consortium.config.StateStore;
import io.chaosforge.consortium.connect.ConnectionStore;
import io.chaosforge.consortium.util.WorkDir;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 接入台账测试：行数等于机构数、四组数字与待处置失败来自 runs/、巡检每趟一条。
 *
 * <p>接入台账在源产品中无对应模块，属本项目新建能力。
 */
class LedgerTest {

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private static void connect(ConnectionStore store, String id, String dataset) throws IOException {
        store.save(
                new ConnectionConfig(id, dataset, "JDBC", "t_visit", "visit_time", "DB_URL_ENV", 500),
                new CatalogConfig(id, dataset, "v3",
                        List.of(new CatalogConfig.Mapping("诊断编码", "diagnosis_code",
                                "主", List.of(), true, "甲", "2026-11-27T00:00:00Z")),
                        "visit_time", true),
                new StateStore(id, "100", "BATCH-1", "已接入", "未运行"));
    }

    @Test
    void ledgerRowsEqualInstitutionCountAndNumbersComeFromRuns(@TempDir Path temp) throws Exception {
        WorkDir wd = new WorkDir(temp);
        ConnectionStore store = new ConnectionStore(wd);
        connect(store, "inst-a", "门诊数据");
        connect(store, "inst-b", "住院数据");

        write(wd.runs().resolve("inst-a").resolve("run-summary.json"),
                "{\"readRows\":10,\"writtenRows\":7,\"rejectedRows\":3,\"reasonKinds\":2,"
                        + "\"at\":\"2026-11-28T10:00:00Z\"}");
        write(wd.runs().resolve("inst-a").resolve("failure-list.json"),
                "[{\"rowNo\":3,\"column\":\"诊断编码\",\"disposition\":\"待确认\"},"
                        + "{\"rowNo\":4,\"column\":\"备注\",\"disposition\":\"已处置\"}]");

        List<LedgerRow> rows = Ledger.build(store, wd);
        assertEquals(2, rows.size());
        LedgerRow a = rows.stream().filter(r -> "inst-a".equals(r.institutionId())).findFirst().orElseThrow();
        LedgerRow b = rows.stream().filter(r -> "inst-b".equals(r.institutionId())).findFirst().orElseThrow();
        assertEquals("门诊数据", a.dataset());
        assertEquals("住院数据", b.dataset());
        assertEquals("已接入", a.accessState());
        assertEquals("v3", a.catalogVersion());
        assertEquals("2026-11-28T10:00:00Z", a.lastSyncAt());
        assertEquals("读取10/写入7/拒收3/原因类别2", a.lastFourNumbers());
        assertEquals(3, a.cumulativeRejects());
        assertEquals(1, a.pendingFailures());
        assertEquals("读取0/写入0/拒收0/原因类别0", b.lastFourNumbers());
        assertEquals(0, b.pendingFailures());
    }

    @Test
    void dailyInspectionOnePerTrip(@TempDir Path temp) {
        WorkDir wd = new WorkDir(temp);
        Ledger.appendDaily(new DailyInspection("2026-11-28", "inst-a", 10, 3, 2,
                "100", 1200L, "成功"), wd);
        Ledger.appendDaily(new DailyInspection("2026-11-28", "inst-a", 8, 1, 1,
                "108", 900L, "成功"), wd);

        List<DailyInspection> all = Ledger.readDaily(wd);
        assertEquals(2, all.size());
        assertEquals(10, all.get(0).accepted());
        assertEquals("100", all.get(0).cursor());
        assertEquals(1200L, all.get(0).elapsedMs());
        assertEquals("成功", all.get(0).result());
        assertEquals(8, all.get(1).accepted());
        assertEquals("108", all.get(1).cursor());
        assertTrue(Files.exists(wd.dailyFile()));
    }
}
