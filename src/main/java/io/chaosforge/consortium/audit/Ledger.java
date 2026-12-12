package io.chaosforge.consortium.audit;

import io.chaosforge.consortium.common.Dtos.DailyInspection;
import io.chaosforge.consortium.common.Dtos.LedgerRow;
import io.chaosforge.consortium.config.CatalogConfig;
import io.chaosforge.consortium.config.ConnectionConfig;
import io.chaosforge.consortium.config.StateStore;
import io.chaosforge.consortium.connect.ConnectionStore;
import io.chaosforge.consortium.util.Errors;
import io.chaosforge.consortium.util.Json;
import io.chaosforge.consortium.util.WorkDir;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 接入台账与每日巡检台账。
 *
 * <p>源产品（Airbyte source-asana）没有"接入台账"概念；
 * <b>本类在源产品中无对应模块，属本项目新建能力</b>。
 *
 * <p>核心原则：<b>不另建第二套账</b>。机构、数据集、字典版本、接入状态来自
 * {@link ConnectionStore} 的三份 JSON；四组数字、累计拒收、待处置失败来自
 * {@code runs/} 下的回执/清单与审计留痕；每日巡检逐趟追加到独立的 jsonl。
 */
public final class Ledger {

    /** 待处置失败的固定状态标记（与失败清单初稿一致）。 */
    public static final String PENDING = "待确认";

    private Ledger() {}

    /**
     * 构建接入台账：机构+数据集为一行，行数等于已建立的机构数。
     *
     * <p>读取失败不静默吞掉：列举机构失败抛显式错误，单个机构的三份 JSON 损坏则告警并跳过该行。
     */
    public static List<LedgerRow> build(ConnectionStore store, WorkDir wd) {
        if (store == null || wd == null) return List.of();
        List<String> ids;
        try {
            ids = store.listInstitutions();
        } catch (IOException ex) {
            throw new IllegalStateException(Errors.message("AU-002") + "：无法列举机构", ex);
        }
        List<LedgerRow> out = new ArrayList<>();
        for (String id : ids) {
            try {
                ConnectionConfig cfg = store.loadConfig(id);
                CatalogConfig catalog = store.loadCatalog(id);
                StateStore state = store.loadState(id);
                RunStats stats = collectRuns(wd, id);
                int pending = countPendingFailures(wd, id);
                String four = "读取" + stats.read + "/写入" + stats.written
                        + "/拒收" + stats.rejected + "/原因类别" + stats.reasonKinds;
                out.add(new LedgerRow(id, cfg.dataset(), state.accessState(),
                        catalog.catalogVersion(), stats.lastSyncAt, four,
                        stats.cumulativeRejects, pending));
            } catch (IOException | RuntimeException ex) {
                System.err.println(Errors.message("AU-002") + "：机构 " + id
                        + " 的台账数据不完整，已跳过：" + ex.getMessage());
            }
        }
        return out;
    }

    /** runs/ 汇总结果（最近一趟四组数字 + 累计拒收 + 最近同步时间）。 */
    private record RunStats(int read, int written, int rejected, int reasonKinds,
                            int cumulativeRejects, String lastSyncAt) {}

    private static final RunStats EMPTY_STATS = new RunStats(0, 0, 0, 0, 0, "");

    /** 扫描 runs/机构/ 下所有 JSON，聚合数字并取最近一趟。 */
    private static RunStats collectRuns(WorkDir wd, String institutionId) {
        List<Path> files = jsonFiles(wd.runs().resolve(WorkDir.safe(institutionId)));
        int cumulative = 0;
        RunStats latest = EMPTY_STATS;
        long latestTime = -1L;
        for (Path file : files) {
            for (Map<String, Object> parsed : parseObjects(file)) {
                for (Map<String, Object> m : runRecords(parsed)) {
                    int read = intOf(m, "readRows", "read_rows");
                    int written = intOf(m, "writtenRows", "written_rows");
                    int rejected = intOf(m, "rejectedRows", "rejected_rows", "records_rejected");
                    int kinds = intOf(m, "reasonKinds", "reason_kinds");
                    if (read == 0 && written == 0 && rejected == 0 && kinds == 0) continue;
                    cumulative += rejected;
                    long stamp = fileStamp(file);
                    if (stamp >= latestTime) {
                        latestTime = stamp;
                        latest = new RunStats(read, written, rejected, kinds, cumulative,
                                strOf(m, "at", "lastSyncAt", "finishedAt", "timestamp", "syncAt"));
                    }
                }
            }
        }
        if (latest == EMPTY_STATS) return EMPTY_STATS;
        String at = latest.lastSyncAt().isEmpty()
                ? Instant.ofEpochMilli(Math.max(latestTime, 0L)).toString() : latest.lastSyncAt();
        return new RunStats(latest.read(), latest.written(), latest.rejected(),
                latest.reasonKinds(), cumulative, at);
    }

    /** 待处置失败数：从失败清单 JSON 中统计 disposition 为"待确认"的行。 */
    private static int countPendingFailures(WorkDir wd, String institutionId) {
        int pending = 0;
        for (Path file : jsonFiles(wd.runs().resolve(WorkDir.safe(institutionId)))) {
            for (Map<String, Object> parsed : parseObjects(file)) {
                for (Map<String, Object> m : allRecords(parsed)) {
                    if (PENDING.equals(Json.str(m, "disposition"))) pending++;
                }
            }
        }
        return pending;
    }

    /** 按路径排序的 JSON 文件列表（确定性输出）。 */
    private static List<Path> jsonFiles(Path dir) {
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) return out;
        try (var stream = Files.walk(dir)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(Path::toString))
                    .forEach(out::add);
        } catch (IOException ex) {
            System.err.println(Errors.message("AU-001") + "：扫描运行目录失败：" + ex.getMessage());
        }
        return out;
    }

    /** 解析 JSON 文件里的全部对象：顶层对象或对象数组都支持，损坏文件返回空列表。 */
    private static List<Map<String, Object>> parseObjects(Path file) {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            Object o = Json.parse(Files.readString(file, StandardCharsets.UTF_8));
            if (o instanceof Map<?, ?> map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> typed = (Map<String, Object>) map;
                out.add(typed);
            } else if (o instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> map) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> typed = (Map<String, Object>) map;
                        out.add(typed);
                    }
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // 非 JSON 或损坏文件跳过，不影响台账其余行。
        }
        return out;
    }

    /** 四组数字可能在顶层，也可能嵌在 summary 对象里。 */
    private static List<Map<String, Object>> runRecords(Map<String, Object> m) {
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(m);
        Object summary = m.get("summary");
        if (summary instanceof Map<?, ?> sm) {
            @SuppressWarnings("unchecked")
            Map<String, Object> typed = (Map<String, Object>) sm;
            out.add(typed);
        }
        return out;
    }

    /** 顶层对象、failures 数组、rows 数组里的所有记录。 */
    private static List<Map<String, Object>> allRecords(Map<String, Object> m) {
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(m);
        out.addAll(Json.objects(m, "failures"));
        out.addAll(Json.objects(m, "rows"));
        return out;
    }

    private static long fileStamp(Path file) {
        try { return Files.getLastModifiedTime(file).toMillis(); }
        catch (IOException ignored) { return 0L; }
    }

    private static int intOf(Map<String, Object> m, String... keys) {
        for (String k : keys) {
            Object v = m.get(k);
            if (v != null) {
                try { return Json.asInt(v); }
                catch (RuntimeException ignored) { /* 尝试下一个别名 */ }
            }
        }
        return 0;
    }

    private static String strOf(Map<String, Object> m, String... keys) {
        for (String k : keys) {
            String v = Json.str(m, k);
            if (v != null && !v.isBlank()) return v;
        }
        return "";
    }

    /** 每日巡检：每趟一条，只追加不改写。 */
    public static void appendDaily(DailyInspection d, WorkDir wd) {
        if (d == null || wd == null) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("date", d.date() == null ? "" : d.date());
        m.put("institution_id", d.institutionId() == null ? "" : d.institutionId());
        m.put("accepted", d.accepted());
        m.put("rejected", d.rejected());
        m.put("reason_kinds", d.reasonKinds());
        m.put("cursor", d.cursor() == null ? "" : d.cursor());
        m.put("elapsed_ms", d.elapsedMs());
        m.put("result", d.result() == null ? "" : d.result());
        Path file = wd.dailyFile();
        try {
            Path parent = file.getParent();
            if (parent != null) Files.createDirectories(parent);
            Files.writeString(file, Json.stringify(m) + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            System.err.println(Errors.message("AU-001") + "：巡检写入失败（" + file
                    + "）：" + ex.getMessage());
        }
    }

    /** 顺序读回每日巡检；按日期、机构排序保证可复现。 */
    public static List<DailyInspection> readDaily(WorkDir wd) {
        List<DailyInspection> out = new ArrayList<>();
        if (wd == null) return out;
        Path file = wd.dailyFile();
        if (!Files.isRegularFile(file)) return out;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                try {
                    Map<String, Object> m = Json.parseObject(line);
                    out.add(new DailyInspection(
                            Json.str(m, "date", ""), Json.str(m, "institution_id", ""),
                            Json.intOr(m, "accepted", 0), Json.intOr(m, "rejected", 0),
                            Json.intOr(m, "reason_kinds", 0), Json.str(m, "cursor", ""),
                            Json.intOr(m, "elapsed_ms", 0), Json.str(m, "result", "")));
                } catch (RuntimeException bad) {
                    System.err.println(Errors.message("AU-001") + "：跳过损坏的巡检行：" + bad.getMessage());
                }
            }
        } catch (IOException ex) {
            System.err.println(Errors.message("AU-001") + "：巡检读取失败：" + ex.getMessage());
        }
        out.sort(Comparator.comparing(DailyInspection::date).thenComparing(DailyInspection::institutionId));
        return out;
    }
}
