package io.chaosforge.consortium.common;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 跨模块数据传输对象契约（集中定义，避免并行实现的接口漂移）。
 * 所有业务模块统一使用本类内的 record 作为输入输出形状。
 */
public final class Dtos {

    private Dtos() {}

    // ---- 源接入 ----

    public record ColumnMeta(String table, String column, String jdbcType, boolean nullable) {}
    public record CheckResult(boolean ok, String errorCode, String message, String driverVersion) {}
    public record SourceEnvelope(String code, String message, String rawFragment, boolean retryable) {}

    public record SampleTable(List<String> header, List<List<String>> rows,
                              String charsetLabel, String charsetConfidence) {
        public int rowCount() { return rows.size(); }
        public int columnCount() { return header.size(); }
        public String cell(int r, int c) {
            List<String> row = rows.get(r);
            return c < row.size() ? row.get(c) : "";
        }
    }

    /** 源能力矩阵（四能力）。 */
    public record SourceCapabilities(boolean check, boolean listTables, boolean listColumns, boolean sample) {
        public static SourceCapabilities jdbc() { return new SourceCapabilities(true, true, true, true); }
        public static SourceCapabilities rest() { return new SourceCapabilities(true, false, true, true); }
        public static SourceCapabilities file() { return new SourceCapabilities(true, false, false, true); }
    }

    // ---- 模型 ----

    public record Whitelist(Set<String> fieldCodes, Set<String> conversions,
                            Set<String> cursorColumns, Set<String> reasonCodes) {}

    /** 模型请求：只含受限句柄，不含凭据与患者可识别明细。 */
    public record ModelRequest(String purpose, String prompt, Whitelist whitelist, Map<String, Object> context) {}

    /** 模型响应（受控校验前的原始建议）。 */
    public record ModelSuggestion(boolean ok, String errorCode, Map<String, Object> data,
                                  String rawJson, long latencyMs, boolean degraded, String rejectReason) {
        public static ModelSuggestion degraded(String reason) {
            return new ModelSuggestion(false, "MD-006", Map.of(), "", 0, true, reason);
        }
        public static ModelSuggestion error(String code, String reason) {
            return new ModelSuggestion(false, code, Map.of(), "", 0, false, reason);
        }
    }

    /** 审计条目（模型调用）。 */
    public record ModelAuditEntry(String purpose, String requestHash, long latencyMs,
                                  boolean accepted, String rejectReason, boolean degraded) {}

    // ---- 映射 ----

    /** 机械/模型映射候选：一条"源列 → 统一字段候选"。 */
    public record MappingCandidate(String sourceColumn, String fieldCode, String confidence,
                                   String basis, boolean accepted) {}

    /** 歧义条目。 */
    public record Ambiguity(String sourceColumn, List<String> candidateFieldCodes,
                            String conflictType, String basisA, String basisB, String suggestDirection) {}

    /** 游标候选。 */
    public record CursorOption(String column, String type, boolean monotonic,
                               double nonNullRate, double uniqueRate, String warning, double score) {}

    /** 字典版本差异（task17）。 */
    public record DictionaryDelta(String kind, String fieldCode, String detail) {}

    // ---- 校验与转换 ----

    public record ValidationIssue(int rowNo, String column, String rawValue,
                                  String code, String message) {}

    public record ConversionChange(String step, String from, String to) {}

    public record ConversionResult(String value, List<ConversionChange> changes, boolean nullPassed) {}

    /** 幂等键。 */
    public record IdempotencyKey(String key, String institutionId, String batchRef) {}

    // ---- 网关回执 ----

    public record RejectedRecord(int index, String field, String reasonCode, String message) {}
    public record IngestReceipt(int recordsAccepted, List<RejectedRecord> recordsRejected, String nextCursor) {}
    public record IngestRequest(String institutionId, String batchRef, String catalogVersion,
                                List<Map<String, Object>> records, String idempotencyKey) {}

    // ---- 同步 ----

    public record SegmentResult(String segmentRef, boolean success, String code,
                                int readRows, int writtenRows, int rejectedRows) {}

    public record RunSummary(String institutionId, String batchRef, long elapsedMs,
                             int readRows, int writtenRows, int rejectedRows, int reasonKinds,
                             String cursorBefore, String cursorAfter, int retries, String finalState,
                             String reasonDistribution) {
        /** 可一键复制为纯文本（供贴工单或发成员单位）。 */
        public String asText() {
            return String.join("\n",
                    "机构：" + institutionId,
                    "批次：" + batchRef,
                    "耗时：" + elapsedMs + " ms",
                    "读取行数：" + readRows,
                    "写出行数：" + writtenRows,
                    "拒收行数：" + rejectedRows,
                    "拒收原因类别：" + reasonKinds,
                    "游标：" + cursorBefore + " → " + cursorAfter,
                    "重试次数：" + retries,
                    "最终状态：" + finalState,
                    "原因分布：" + reasonDistribution);
        }
    }

    /** 趟次结果（含四组数字）。 */
    public record SyncOutcome(String institutionId, String batchRef, String finalState,
                              int accepted, int rejected, int reasonKinds, String cursorAfter,
                              List<SegmentResult> segments, RunSummary summary) {}

    // ---- 归因与处置 ----

    public enum AttributionSource { RULE, MODEL }

    public record FailureRow(int rowNo, String column, String sourceValue, String reasonCategory,
                             String suggestion, AttributionSource source, String rawMessage,
                             String disposition) {}

    public record Disposition(String batchRef, int rowNo, String action, String operator,
                              String at, int affectedRows) {}

    // ---- 审计与台账 ----

    public record AuditEntry(String at, String operator, String objectType, String objectId,
                             String action, String resultSummary) {}

    public record LedgerRow(String institutionId, String dataset, String accessState,
                            String catalogVersion, String lastSyncAt, String lastFourNumbers,
                            int cumulativeRejects, int pendingFailures) {}

    public record DailyInspection(String date, String institutionId, int accepted, int rejected,
                                  int reasonKinds, String cursor, long elapsedMs, String result) {}

    // ---- 结构化日志事件 ----

    public record LogEvent(String at, String level, String module, String eventCode, String fields) {}
}
