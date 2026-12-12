package io.chaosforge.consortium.sync;

import io.chaosforge.consortium.common.Dtos.SegmentResult;
import io.chaosforge.consortium.util.Json;
import io.chaosforge.consortium.util.WorkDir;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 幂等登记：批次级与段级的已完成结果落盘，供重放与崩溃恢复查询。
 *
 * <p>键由「机构 + 批次」共同构成，跨机构同号批次互不干扰。登记写入采用临时文件
 * 加原子移动，失败时抛显式异常；编排层必须遵守「登记成功才推进游标」的顺序纪律。
 */
public final class BatchRegistry {

    private final Path file;

    public BatchRegistry(Path file) {
        this.file = Objects.requireNonNull(file, "file 不能为 null").toAbsolutePath().normalize();
    }

    /** 使用默认工作目录的 batch-registry.json。 */
    public BatchRegistry(WorkDir workDir) {
        this(workDir.batchRegistry());
    }

    /** 登记文件路径。 */
    public Path file() { return file; }

    /** 该批次是否已成功完成（成功则不产生任何新的写出站请求）。 */
    public synchronized boolean isBatchDone(String institutionId, String batchRef) {
        Map<String, Object> batch = batch(institutionId, batchRef);
        return batch != null && Json.bool(batch, "batch_done", false);
    }

    /** 该批次中已成功的段（续跑时跳过）。 */
    public synchronized Set<String> doneSegments(String institutionId, String batchRef) {
        Map<String, Object> batch = batch(institutionId, batchRef);
        Set<String> out = new LinkedHashSet<>();
        if (batch == null) return out;
        for (Map.Entry<String, Object> e : segments(batch).entrySet()) {
            if (e.getValue() instanceof Map<?, ?> one && Json.bool(cast(one), "success", false)) {
                out.add(e.getKey());
            }
        }
        return out;
    }

    /** 登记一段结果；写入失败时抛异常，调用方不得推进游标。 */
    public synchronized void markSegment(String institutionId, String batchRef,
                                         String segmentRef, SegmentResult result) {
        Objects.requireNonNull(segmentRef, "segmentRef 不能为 null");
        Map<String, Object> root = load();
        Map<String, Object> batch = ensureBatch(root, institutionId, batchRef);
        ensureSegments(batch);
        Map<String, Object> segments = segments(batch);
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("segment_ref", segmentRef);
        entry.put("success", result != null && result.success());
        entry.put("code", result == null ? null : result.code());
        entry.put("read_rows", result == null ? 0 : result.readRows());
        entry.put("written_rows", result == null ? 0 : result.writtenRows());
        entry.put("rejected_rows", result == null ? 0 : result.rejectedRows());
        segments.put(segmentRef, entry);
        save(root);
    }

    /** 登记整批成功。 */
    public synchronized void markBatchDone(String institutionId, String batchRef) {
        Map<String, Object> root = load();
        Map<String, Object> batch = ensureBatch(root, institutionId, batchRef);
        batch.put("batch_done", true);
        batch.put("finished_at", java.time.Instant.now().toString());
        save(root);
    }

    /** 登记整批成功并附结果摘要（摘要用于工单复制）。 */
    public synchronized void markBatchDone(String institutionId, String batchRef, String summary) {
        Map<String, Object> root = load();
        Map<String, Object> batch = ensureBatch(root, institutionId, batchRef);
        batch.put("batch_done", true);
        batch.put("finished_at", java.time.Instant.now().toString());
        batch.put("summary", summary);
        save(root);
    }

    /** 读取某批次的登记摘要（不存在返回 null）。 */
    public synchronized Map<String, Object> batch(String institutionId, String batchRef) {
        Map<String, Object> root = load();
        Object v = root.get(key(institutionId, batchRef));
        return v instanceof Map ? cast((Map<?, ?>) v) : null;
    }

    /** 全部登记（只读副本）。 */
    public synchronized Map<String, Object> snapshot() {
        return Collections.unmodifiableMap(load());
    }

    /** 机构与批次的绑定键。 */
    public static String key(String institutionId, String batchRef) {
        return institutionId + "|" + batchRef;
    }

    private Map<String, Object> load() {
        if (!Files.isRegularFile(file)) return new LinkedHashMap<>();
        try {
            return Json.readObject(file);
        } catch (Exception e) {
            throw new IllegalStateException("幂等登记文件不可解析：" + file + "（" + e.getMessage() + "）", e);
        }
    }

    private void save(Map<String, Object> root) {
        Path parent = file.getParent();
        Path tmp = parent == null
                ? file.resolveSibling(file.getFileName() + ".tmp")
                : parent.resolve(file.getFileName() + ".tmp");
        try {
            if (parent != null) Files.createDirectories(parent);
            Json.write(tmp, root);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException fallback) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new IllegalStateException("幂等登记写失败，游标不得推进：" + file + "（" + e.getMessage() + "）", e);
        }
    }

    private static Map<String, Object> ensureBatch(Map<String, Object> root, String institutionId, String batchRef) {
        String k = key(institutionId, batchRef);
        Object existing = root.get(k);
        if (existing instanceof Map) return cast((Map<?, ?>) existing);
        Map<String, Object> batch = new LinkedHashMap<>();
        batch.put("institution_id", institutionId);
        batch.put("batch_ref", batchRef);
        batch.put("batch_done", false);
        root.put(k, batch);
        return batch;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> m) { return (Map<String, Object>) m; }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> segments(Map<String, Object> batch) {
        Object v = batch.get("segments");
        return v instanceof Map ? (Map<String, Object>) v : new LinkedHashMap<>();
    }

    private static void ensureSegments(Map<String, Object> batch) {
        if (!(batch.get("segments") instanceof Map)) batch.put("segments", new LinkedHashMap<String, Object>());
    }
}
