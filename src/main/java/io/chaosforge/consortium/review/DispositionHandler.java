package io.chaosforge.consortium.review;

import io.chaosforge.consortium.audit.AuditLog;
import io.chaosforge.consortium.common.Dtos.AuditEntry;
import io.chaosforge.consortium.common.Dtos.Disposition;
import io.chaosforge.consortium.util.Errors;
import io.chaosforge.consortium.util.WorkDir;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 失败处置三选一：SKIP / RETRY_FIXED / RETURN_BATCH。
 *
 * <p>源产品（Airbyte source-asana）没有"失败行处置"概念；
 * <b>本类在源产品中无对应模块，属本项目新建能力</b>。
 *
 * <p>三选一的后果固定为：
 * <ul>
 *   <li>{@link #SKIP}：跳过，本趟不重试，游标不推进到该行；</li>
 *   <li>{@link #RETRY_FIXED}：修正后重试，只重跑失败段；</li>
 *   <li>{@link #RETURN_BATCH}：整批退回，状态退回"映射待确认"，写入闸门关闭。</li>
 * </ul>
 *
 * <p>未经确认的处置不生效（返回 {@code null} 且不写审计）。整批退回需要二次确认：
 * 先 {@link #confirm(String, int, String, String, String)}，再以 {@code secondConfirm=true}
 * 调 {@link #confirm(String, int, String, String, String, boolean)}。
 * 确认后写审计到 {@code audit.jsonl}，历史从审计只读回读，前序条目永不被改写。
 */
public final class DispositionHandler {

    /** 跳过：本趟不重试，游标不推进到该行。 */
    public static final String SKIP = "SKIP";
    /** 修正后重试：只重跑失败段。 */
    public static final String RETRY_FIXED = "RETRY_FIXED";
    /** 整批退回：状态退回映射待确认，写入闸门关闭，需二次确认。 */
    public static final String RETURN_BATCH = "RETURN_BATCH";
    /** 归因初稿的处置状态。 */
    public static final String PENDING = "待确认";

    private static final String OBJECT_TYPE = "失败处置";
    private static final Set<String> ACTIONS = Set.of(SKIP, RETRY_FIXED, RETURN_BATCH);

    private record ConfirmKey(String batchRef, int rowNo, String action) {}

    private final Set<ConfirmKey> confirmed = new LinkedHashSet<>();
    private final Set<ConfirmKey> secondConfirmed = new LinkedHashSet<>();
    private final AuditLog audit = new AuditLog();

    /** 是否需要二次确认：仅整批退回为 true。 */
    public static boolean needsSecondConfirm(String action) {
        return RETURN_BATCH.equals(action);
    }

    /** 受控动作集合快照。 */
    public static Set<String> actions() { return Set.copyOf(ACTIONS); }

    private static void requireAction(String action) {
        if (action == null || !ACTIONS.contains(action)) {
            throw new IllegalArgumentException(Errors.message("RV-001") + "：未知处置动作 " + action);
        }
    }

    /** 单步确认：整批退回时这只是第一次确认，仍需二次确认。 */
    public void confirm(String batchRef, int rowNo, String action, String operator, String at) {
        confirm(batchRef, rowNo, action, operator, at, false);
    }

    /** 确认留痕：{@code secondConfirm=true} 表示整批退回的第二次确认。 */
    public void confirm(String batchRef, int rowNo, String action, String operator, String at,
                        boolean secondConfirm) {
        requireAction(action);
        ConfirmKey key = new ConfirmKey(batchRef, rowNo, action);
        if (secondConfirm) secondConfirmed.add(key);
        else confirmed.add(key);
    }

    /** 当前确认状态（供 UI 回显）。 */
    public boolean isConfirmed(String batchRef, int rowNo, String action) {
        ConfirmKey key = new ConfirmKey(batchRef, rowNo, action);
        return confirmed.contains(key) && (!needsSecondConfirm(action) || secondConfirmed.contains(key));
    }

    /** 预演调用：未走确认流程时一律不生效（返回 null）。 */
    public Disposition apply(String batchRef, int rowNo, String action, String operator, String at,
                             int affectedRows, WorkDir wd) {
        return apply(batchRef, rowNo, action, operator, at, affectedRows, wd,
                isConfirmed(batchRef, rowNo, action));
    }

    /**
     * 执行处置：确认后才写审计并返回 {@link Disposition}。
     *
     * @param confirmed 外部显式确认标志；true 时无需本实例内的 confirm 留痕
     * @return 未确认返回 null；确认后返回已落审计的处置对象
     */
    public Disposition apply(String batchRef, int rowNo, String action, String operator, String at,
                             int affectedRows, WorkDir wd, boolean confirmed) {
        requireAction(action);
        if (!confirmed) return null;
        if (wd == null) throw new IllegalArgumentException("工作目录为空");

        String segment = batchRef + "#" + rowNo;
        String summary = "段标识=" + segment + "；影响行数=" + affectedRows + "；后果=" + consequence(action);
        audit.append(new AuditEntry(at, operator, OBJECT_TYPE, batchRef, action, summary), wd);
        return new Disposition(batchRef, rowNo, action, operator, at, affectedRows);
    }

    /** 处置后果的业务说明（写入审计，供工单与界面回显）。 */
    public static String consequence(String action) {
        requireAction(action);
        return switch (action) {
            case SKIP -> "跳过，本趟不重试，游标不推进到该行";
            case RETRY_FIXED -> "修正后重试，只重跑失败段";
            case RETURN_BATCH -> "整批退回，状态退回映射待确认，写入闸门关闭";
            default -> throw new IllegalArgumentException(Errors.message("RV-001") + "：未知处置动作 " + action);
        };
    }

    /**
     * 处置历史：从 audit.jsonl 只读回读，按时间升序。
     * 不保存第二份状态账，因此不会被后续 append 改写。
     */
    public List<Disposition> history(String batchRef, WorkDir wd) {
        List<Disposition> out = new ArrayList<>();
        if (wd == null) return out;
        for (AuditEntry e : audit.readAll(wd)) {
            if (!OBJECT_TYPE.equals(e.objectType())) continue;
            if (!batchRef.equals(e.objectId())) continue;
            String sum = e.resultSummary() == null ? "" : e.resultSummary();
            String segment = between(sum, "段标识=", "；");
            int rowNo = lastRowNo(segment);
            int affected = parseAffected(sum);
            out.add(new Disposition(e.objectId(), rowNo, e.action(), e.operator(), e.at(), affected));
        }
        out.sort(Comparator.comparing(Disposition::at));
        return out;
    }

    private static String between(String text, String start, String end) {
        int i = text.indexOf(start);
        if (i < 0) return "";
        int from = i + start.length();
        int j = text.indexOf(end, from);
        return j < 0 ? text.substring(from) : text.substring(from, j);
    }

    private static int parseAffected(String sum) {
        String value = between(sum, "影响行数=", "；");
        try { return Integer.parseInt(value.trim()); }
        catch (NumberFormatException ignored) { return 0; }
    }

    private static int lastRowNo(String segment) {
        if (segment == null) return 0;
        int i = segment.lastIndexOf('#');
        if (i < 0 || i == segment.length() - 1) return 0;
        try { return Integer.parseInt(segment.substring(i + 1)); }
        catch (NumberFormatException ignored) { return 0; }
    }
}
