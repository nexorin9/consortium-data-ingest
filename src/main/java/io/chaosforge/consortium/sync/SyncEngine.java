package io.chaosforge.consortium.sync;

import io.chaosforge.consortium.StateMachines;
import io.chaosforge.consortium.common.Dtos.ConversionResult;
import io.chaosforge.consortium.common.Dtos.IngestReceipt;
import io.chaosforge.consortium.common.Dtos.IngestRequest;
import io.chaosforge.consortium.common.Dtos.RejectedRecord;
import io.chaosforge.consortium.common.Dtos.RunSummary;
import io.chaosforge.consortium.common.Dtos.SegmentResult;
import io.chaosforge.consortium.common.Dtos.SyncOutcome;
import io.chaosforge.consortium.common.Dtos.ValidationIssue;
import io.chaosforge.consortium.config.CatalogConfig;
import io.chaosforge.consortium.config.StateStore;
import io.chaosforge.consortium.connect.ConnectionStore;
import io.chaosforge.consortium.mapping.UnifiedDictionary;
import io.chaosforge.consortium.util.Errors;
import io.chaosforge.consortium.util.Json;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * 一趟同步的编排器：分段取数 → 校验转换 → 写出站 → 解析回执 → 登记 → 推进游标。
 *
 * <p>核心不变量：
 * <ol>
 *   <li>游标只推进到最后一个连续成功位；中间段失败则停在该段起点之前，宁可重拉不漏拉。</li>
 *   <li>失败行不进入写出站请求，也不推进游标，保留原值+错误码进失败清单。</li>
 *   <li>先写登记再推进游标；登记写失败时游标不动。</li>
 *   <li>已成功批次重放零出站；已成功段续跑跳过；跨机构互不干扰。</li>
 *   <li>三数一致：读取数 = 写出行数 + 拒收行数。</li>
 * </ol>
 *
 * <p> lifecycle：未运行 → 运行中 → 完成 / 部分成功或失败，结果写回 state。
 */
public final class SyncEngine {

    /** 默认分段大小（catalog 未声明 page_size 时）。 */
    public static final int DEFAULT_PAGE_SIZE = 500;

    private final ConnectionStore connections;
    private final IngestClient client;
    private final BatchRegistry registry;
    private final SyncLock lock;
    private final UnifiedDictionary dictionary;

    public SyncEngine(ConnectionStore connections, IngestClient client, BatchRegistry registry,
                      SyncLock lock, UnifiedDictionary dictionary) {
        this.connections = Objects.requireNonNull(connections, "connections 不能为 null");
        this.client = Objects.requireNonNull(client, "client 不能为 null");
        this.registry = Objects.requireNonNull(registry, "registry 不能为 null");
        this.lock = Objects.requireNonNull(lock, "lock 不能为 null");
        this.dictionary = dictionary;
    }

    /**
     * 执行一趟同步，分段大小优先取连接配置的 page_size，否则 500。
     */
    public SyncOutcome run(String institutionId, String batchRef, List<List<String>> sourceRows,
                           CatalogConfig catalog, StateStore state) {
        return run(institutionId, batchRef, sourceRows, catalog, state,
                resolvePageSize(institutionId));
    }

    /**
     * 执行一趟同步（可显式指定分段大小，便于测试与调度）。
     */
    public SyncOutcome run(String institutionId, String batchRef, List<List<String>> sourceRows,
                           CatalogConfig catalog, StateStore state, int pageSize) {
        long start = System.currentTimeMillis();
        String cursorBefore = state == null ? null : state.cursorValue();
        String cursorAfter = cursorBefore;
        List<List<String>> rows = sourceRows == null ? List.of() : sourceRows;
        List<SegmentResult> segments = new ArrayList<>();
        Map<String, Integer> reasons = new TreeMap<>();
        String note = "";
        String finalState;
        int readTotal = 0;
        int writtenTotal = 0;
        int rejectedTotal = 0;

        SyncLock held;
        try {
            held = lock.acquire(institutionId, batchRef + "@" + Thread.currentThread().getName());
        } catch (IllegalStateException e) {
            reasons.merge("SY-010", 1, Integer::sum);
            note = e.getMessage();
            finalState = StateMachines.Sync.PARTIAL_OR_FAILED.zh();
            RunSummary summary = summary(institutionId, batchRef, start, 0, 0, 0, reasons,
                    cursorBefore, cursorAfter, 0, finalState, note);
            return new SyncOutcome(institutionId, batchRef, finalState, 0, 0, reasons.size(),
                    cursorAfter, List.of(), summary);
        }

        try {
            enterRunning(institutionId, batchRef, state, cursorBefore);

            if (catalog == null || !catalog.allConfirmed()) {
                reasons.merge("SY-009", 1, Integer::sum);
                note = "写入闸门关闭：映射/游标/编码尚未逐条确认";
                finalState = StateMachines.Sync.PARTIAL_OR_FAILED.zh();
            } else if (registry.isBatchDone(institutionId, batchRef)) {
                note = "该批次已成功，跳过";
                finalState = StateMachines.Sync.DONE.zh();
            } else {
                int size = pageSize > 0 ? pageSize : DEFAULT_PAGE_SIZE;
                Set<String> done = registry.doneSegments(institutionId, batchRef);
                boolean registrationFailed = false;
                int lastGoodEnd = 0;
                int retries = 0;
                int index = 0;

                while (index < rows.size()) {
                    int fromIndex = index;
                    int toIndex = Math.min(rows.size(), fromIndex + size);
                    List<List<String>> page = rows.subList(fromIndex, toIndex);
                    String segmentRef = batchRef + "-s" + (segments.size() + 1);
                    index = toIndex;

                    if (done.contains(segmentRef)) {
                        // 崩溃恢复：该段已在上一趟成功写出，直接跳过，不产生出站请求。
                        segments.add(new SegmentResult(segmentRef, true, null,
                                page.size(), page.size(), 0));
                        lastGoodEnd = toIndex;
                        continue;
                    }

                    Processed processed = processSegment(institutionId, batchRef, catalog,
                            page, fromIndex, segmentRef, reasons);
                    retries += processed.retries();

                    SegmentResult result = processed.result();
                    try {
                        registry.markSegment(institutionId, batchRef, segmentRef, result);
                    } catch (IllegalStateException e) {
                        registrationFailed = true;
                        note = "幂等登记写失败，游标不推进：" + e.getMessage();
                        reasons.merge("SY-008", 1, Integer::sum);
                        segments.add(result);
                        break;
                    }

                    segments.add(result);
                    if (result.success()) {
                        lastGoodEnd = toIndex;
                    } else {
                        // 中间段失败：游标停在失败段起点之前。
                        break;
                    }
                }

                readTotal = segments.stream().mapToInt(SegmentResult::readRows).sum();
                writtenTotal = segments.stream().mapToInt(SegmentResult::writtenRows).sum();
                rejectedTotal = Math.max(0, readTotal - writtenTotal);

                boolean allSuccess = !registrationFailed && segments.stream().allMatch(SegmentResult::success)
                        && segments.size() == (rows.size() + size - 1) / size;
                if (allSuccess && !rows.isEmpty()) {
                    try {
                        registry.markBatchDone(institutionId, batchRef);
                    } catch (IllegalStateException e) {
                        registrationFailed = true;
                        note = "批次登记写失败，游标不推进：" + e.getMessage();
                        reasons.merge("SY-008", 1, Integer::sum);
                    }
                }

                if (lastGoodEnd > 0 && !registrationFailed) {
                    String candidate = cursorCandidate(rows.get(lastGoodEnd - 1), catalog);
                    String type = cursorType(catalog);
                    try {
                        cursorAfter = Cursor.advance(cursorBefore, candidate, type);
                    } catch (IllegalStateException e) {
                        reasons.merge("SY-001", 1, Integer::sum);
                        note = e.getMessage();
                        cursorAfter = cursorBefore;
                    }
                }

                finalState = allSuccess && !registrationFailed
                        ? StateMachines.Sync.DONE.zh()
                        : StateMachines.Sync.PARTIAL_OR_FAILED.zh();
                persistState(institutionId, batchRef, state, cursorAfter, finalState, reasons, note);
                RunSummary summary = summary(institutionId, batchRef, start, readTotal, writtenTotal,
                        rejectedTotal, reasons, cursorBefore, cursorAfter, retries, finalState, note);
                return new SyncOutcome(institutionId, batchRef, finalState,
                        writtenTotal, rejectedTotal, reasons.size(), cursorAfter,
                        List.copyOf(segments), summary);
            }

            persistState(institutionId, batchRef, state, cursorAfter, finalState, reasons, note);
            RunSummary summary = summary(institutionId, batchRef, start, readTotal, writtenTotal,
                    rejectedTotal, reasons, cursorBefore, cursorAfter, 0, finalState, note);
            return new SyncOutcome(institutionId, batchRef, finalState, 0, 0, reasons.size(),
                    cursorAfter, List.of(), summary);
        } finally {
            held.release();
        }
    }

    /** 校验、转换、发送一段，并落该段的运行分片。 */
    private Processed processSegment(String institutionId, String batchRef, CatalogConfig catalog,
                                     List<List<String>> page, int fromIndex, String segmentRef,
                                     Map<String, Integer> reasons) {
        List<Map<String, Object>> records = new ArrayList<>();
        List<ValidationIssue> issues = new ArrayList<>();
        int rowOffset = fromIndex + 1;

        for (int j = 0; j < page.size(); j++) {
            int rowNo = rowOffset + j;
            List<String> row = page.get(j);
            List<ValidationIssue> rowIssues = new ArrayList<>(
                    RecordValidator.validate(rowNo, row, catalog.mappings(), dictionary));
            Map<String, Object> record = new LinkedHashMap<>();
            for (int k = 0; k < catalog.mappings().size(); k++) {
                CatalogConfig.Mapping mapping = catalog.mappings().get(k);
                String raw = row != null && k < row.size() ? row.get(k) : null;
                try {
                    ConversionResult converted = ConversionChain.convert(rowNo, raw, mapping.conversions());
                    record.put(mapping.fieldCode(), converted.value());
                } catch (IllegalStateException e) {
                    String code = e.getMessage() != null && e.getMessage().contains(Errors.message("SY-004"))
                            ? "SY-004" : "SY-007";
                    rowIssues.add(new ValidationIssue(rowNo, mapping.sourceColumn(), raw, code, e.getMessage()));
                }
            }
            if (rowIssues.isEmpty()) {
                records.add(record);
            } else {
                issues.addAll(rowIssues);
            }
        }

        int validationRejected = page.size() - records.size();
        for (ValidationIssue issue : issues) reasons.merge(issue.code(), 1, Integer::sum);
        writeArtifacts(institutionId, batchRef, segmentRef, page, records, issues);

        int retries = 0;
        if (records.isEmpty()) {
            String code = issues.isEmpty() ? "SY-003" : issues.get(0).code();
            reasons.merge(code, 1, Integer::sum);
            return new Processed(new SegmentResult(segmentRef, false, code, page.size(), 0,
                    page.size()), retries);
        }

        IngestRequest request = new IngestRequest(institutionId, batchRef, catalog.catalogVersion(),
                records, IdempotencyKey.key(institutionId, batchRef));
        IngestReceipt receipt;
        while (true) {
            try {
                receipt = client.send(request);
                break;
            } catch (IngestClient.IngestException e) {
                reasons.merge(e.code(), 1, Integer::sum);
                if (retries < 3 && e.retryable() && Errors.retryable(e.code())) {
                    retries++;
                    backoff(retries);
                    continue;
                }
                return new Processed(new SegmentResult(segmentRef, false, e.code(),
                        page.size(), 0, page.size()), retries);
            }
        }

        int gatewayRejected = receipt.recordsRejected().size();
        for (RejectedRecord r : receipt.recordsRejected()) {
            reasons.merge(r.reasonCode(), 1, Integer::sum);
        }
        int accepted = Math.max(0, receipt.recordsAccepted());
        boolean success = gatewayRejected == 0 && accepted == records.size();
        return new Processed(new SegmentResult(segmentRef, success,
                success ? null : (gatewayRejected > 0 ? "SY-013" : "SY-012"),
                page.size(), accepted, validationRejected + gatewayRejected), retries);
    }

    /** 取某行上游标列的值；找不到游标列时取该行最后一列。 */
    private String cursorCandidate(List<String> row, CatalogConfig catalog) {
        if (row == null || row.isEmpty()) return null;
        int column = -1;
        if (catalog != null && catalog.cursorColumn() != null) {
            List<CatalogConfig.Mapping> mappings = catalog.mappings();
            for (int i = 0; i < mappings.size(); i++) {
                if (catalog.cursorColumn().equals(mappings.get(i).sourceColumn())) {
                    column = i;
                    break;
                }
            }
        }
        if (column < 0) column = row.size() - 1;
        return column < row.size() ? row.get(column) : null;
    }

    /** 游标比较类型取自字典字段的 dataType。 */
    private String cursorType(CatalogConfig catalog) {
        if (catalog != null && dictionary != null && catalog.cursorColumn() != null) {
            for (CatalogConfig.Mapping mapping : catalog.mappings()) {
                if (catalog.cursorColumn().equals(mapping.sourceColumn())) {
                    UnifiedDictionary.Field field = dictionary.byCode(mapping.fieldCode());
                    return field == null ? "string" : field.dataType();
                }
            }
        }
        return "string";
    }

    /** 生命周期：校验迁移并写回运行中。 */
    private void enterRunning(String institutionId, String batchRef, StateStore state, String cursor) {
        StateMachines.Sync from = state == null ? StateMachines.Sync.NOT_RUN
                : StateMachines.syncFromZh(state.syncState());
        StateMachines.requireSyncTransition(from, StateMachines.Sync.RUNNING);
        persistState(institutionId, batchRef, state, cursor, StateMachines.Sync.RUNNING.zh(),
                new TreeMap<>(), "");
    }

    /** 写回 state（游标只保留最后一条）。 */
    private void persistState(String institutionId, String batchRef, StateStore state, String cursor,
                              String syncState, Map<String, Integer> reasons, String note) {
        String access = state == null ? StateMachines.Access.IN_PRODUCTION.zh() : state.accessState();
        StateStore next = new StateStore(institutionId, cursor, batchRef, access, syncState);
        try {
            connections.saveState(institutionId, next);
        } catch (IOException e) {
            throw new IllegalStateException("state 写回失败，趟次结果不可信：" + e.getMessage(), e);
        }
    }

    /** 运行分片：取数记录、请求摘要、回执/失败清单，按段落盘。 */
    private void writeArtifacts(String institutionId, String batchRef, String segmentRef,
                                List<List<String>> page, List<Map<String, Object>> records,
                                List<ValidationIssue> issues) {
        try {
            Path dir = connections.workDir().run(institutionId, batchRef);
            Files.createDirectories(dir);
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("segment_ref", segmentRef);
            one.put("source_rows", page);
            one.put("request_records", records);
            one.put("request_fields", List.of("institution_id", "batch_ref", "catalog_version", "records"));
            one.put("validation_issues", issues.stream().map(i -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("row_no", i.rowNo());
                m.put("column", i.column());
                m.put("raw_value", i.rawValue());
                m.put("code", i.code());
                m.put("message", i.message());
                return m;
            }).toList());
            Json.write(dir.resolve(segmentRef + ".json"), one);
        } catch (Exception e) {
            // 分片留痕失败不改写业务结果，但错误码进入原因分布由调用方合并。
        }
    }

    /** 分段大小来自连接配置 page_size；读不到时用默认值。 */
    private int resolvePageSize(String institutionId) {
        Path path = connections.workDir().config(institutionId);
        if (!Files.isRegularFile(path)) return DEFAULT_PAGE_SIZE;
        try {
            int size = Json.intOr(Json.readObject(path), "page_size", DEFAULT_PAGE_SIZE);
            return size > 0 ? size : DEFAULT_PAGE_SIZE;
        } catch (Exception e) {
            return DEFAULT_PAGE_SIZE;
        }
    }

    private static RunSummary summary(String institutionId, String batchRef, long start,
                                      int read, int written, int rejected, Map<String, Integer> reasons,
                                      String cursorBefore, String cursorAfter, int retries,
                                      String finalState, String note) {
        StringBuilder dist = new StringBuilder();
        for (Map.Entry<String, Integer> e : new TreeMap<>(reasons).entrySet()) {
            if (dist.length() > 0) dist.append(", ");
            dist.append(e.getKey()).append(':').append(e.getValue());
        }
        if (note != null && !note.isBlank()) {
            if (dist.length() > 0) dist.append("; ");
            dist.append(note);
        }
        return new RunSummary(institutionId, batchRef, System.currentTimeMillis() - start,
                read, written, rejected, reasons.size(), cursorBefore, cursorAfter,
                retries, finalState, dist.toString());
    }

    private static void backoff(int attempt) {
        try {
            Thread.sleep(10L << Math.min(attempt - 1, 6));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 单段处理结果：段结果 + 本段引擎层重试次数。 */
    private record Processed(SegmentResult result, int retries) {}
}
