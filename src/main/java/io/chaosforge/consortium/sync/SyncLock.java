package io.chaosforge.consortium.sync;

import io.chaosforge.consortium.util.Errors;
import io.chaosforge.consortium.util.Json;
import io.chaosforge.consortium.util.WorkDir;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 连接级互斥锁：同一机构的同步不得并行，抢占失败直接拒绝、不排队。
 *
 * <p>双重防护：进程内 {@link ConcurrentHashMap} 挡住同 JVM 的重入，
 * 原子创建锁文件挡住同机多窗口/多进程。锁文件带持有者与起始时间，
 * 异常退出后可判定为陈旧锁并显式释放；释放动作写审计回调并留痕到 audit.jsonl。
 *
 * <p>锁只保护并发，不承载业务状态；已完成趟次以 runs/ 与 state 为准。
 */
public final class SyncLock implements AutoCloseable {

    /** 默认陈旧锁阈值：十分钟。 */
    public static final long DEFAULT_STALE_MS = 10 * 60 * 1000L;

    private static final ConcurrentHashMap<String, SyncLock> HELD = new ConcurrentHashMap<>();

    private final WorkDir workDir;
    private final String institutionId;
    private final String holder;
    private final long startedAt;
    private boolean released;

    private SyncLock(WorkDir workDir, String institutionId, String holder, long startedAt) {
        this.workDir = workDir;
        this.institutionId = institutionId;
        this.holder = holder;
        this.startedAt = startedAt;
    }

    /** 构造一个未持有的锁门面（供编排层注入）。 */
    public SyncLock(WorkDir workDir) {
        this(workDir, "", "", -1);
    }

    /** 构造一个未持有的锁门面（静态工厂别名）。 */
    public static SyncLock of(WorkDir workDir) {
        return new SyncLock(workDir);
    }

    /** 通过注入的门面抢占锁。 */
    public SyncLock acquire(String institutionId, String holder) {
        SyncLock held = tryLock(institutionId, holder, workDir);
        HELD.put(WorkDir.safe(institutionId), held);
        return held;
    }

    /** 锁文件路径。 */
    public static Path lockPath(WorkDir workDir, String institutionId) {
        return workDir.lockRoot().resolve(WorkDir.safe(institutionId) + ".lock.json");
    }

    public String institutionId() { return institutionId; }
    public String holder() { return holder; }
    public long startedAt() { return startedAt; }
    public boolean released() { return released; }
    public Path path() { return lockPath(workDir, institutionId); }

    /**
     * 抢占锁：成功返回可释放的句柄；已有活锁则抛 SY-010，消息带持有者与起始时间。
     */
    public static SyncLock tryLock(String institutionId, String holder, WorkDir workDir) {
        if (institutionId == null || institutionId.isBlank()) {
            throw new IllegalArgumentException("institutionId 不能为空");
        }
        if (holder == null || holder.isBlank()) {
            throw new IllegalArgumentException("holder 不能为空");
        }
        String key = WorkDir.safe(institutionId);
        SyncLock inProcess = HELD.get(key);
        if (inProcess != null && !inProcess.released) {
            throw alreadyLocked(institutionId, inProcess.holder, inProcess.startedAt);
        }
        Path path = lockPath(workDir, institutionId);
        try {
            Files.createDirectories(path.getParent());
            Files.createFile(path);
        } catch (java.nio.file.FileAlreadyExistsException e) {
            Map<String, Object> info = readInfo(path);
            long started = info == null ? -1 : parseLong(info.get("started_at"));
            if (isStale(path, DEFAULT_STALE_MS)) {
                try {
                    Files.deleteIfExists(path);
                    Files.createFile(path);
                } catch (java.nio.file.FileAlreadyExistsException retry) {
                    Map<String, Object> again = readInfo(path);
                    throw alreadyLocked(institutionId,
                            again == null ? "未知" : Json.str(again, "holder", "未知"),
                            again == null ? -1 : parseLong(again.get("started_at")));
                } catch (IOException ex) {
                    throw new IllegalStateException(Errors.message("SY-010") + "：锁文件无法重建", ex);
                }
            } else {
                throw alreadyLocked(institutionId,
                        info == null ? "未知" : Json.str(info, "holder", "未知"), started);
            }
        } catch (IOException e) {
            throw new IllegalStateException(Errors.message("SY-010") + "：锁文件创建失败", e);
        }
        long startedAt = System.currentTimeMillis();
        SyncLock lock = new SyncLock(workDir, institutionId, holder, startedAt);
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("institution_id", institutionId);
        json.put("holder", holder);
        json.put("started_at", startedAt);
        json.put("batch_lock", true);
        try {
            Json.write(path, json);
        } catch (IOException e) {
            try { Files.deleteIfExists(path); } catch (IOException ignored) { }
            throw new IllegalStateException(Errors.message("SY-010") + "：锁内容写入失败", e);
        }
        HELD.put(key, lock);
        return lock;
    }

    /** 锁文件是否陈旧（起始时间缺失、非法、超前或超过阈值）。 */
    public static boolean isStale(Path lockFile, long timeoutMs) {
        if (lockFile == null || !Files.isRegularFile(lockFile)) return true;
        Map<String, Object> info = readInfo(lockFile);
        long started = info == null ? -1 : parseLong(info.get("started_at"));
        if (started <= 0) return true;
        long now = System.currentTimeMillis();
        return started > now || now - started > timeoutMs;
    }

    /** 当前是否有活锁（供调度器判断「上一趟未完成则跳过本轮」）。 */
    public static boolean isLocked(WorkDir workDir, String institutionId, long timeoutMs) {
        String key = WorkDir.safe(institutionId);
        SyncLock inProcess = HELD.get(key);
        if (inProcess != null && !inProcess.released) return true;
        Path path = lockPath(workDir, institutionId);
        return Files.isRegularFile(path) && !isStale(path, timeoutMs);
    }

    /** 调度不重入：上一趟未完成返回 true。 */
    public static boolean shouldSkipScheduled(WorkDir workDir, String institutionId) {
        return isLocked(workDir, institutionId, DEFAULT_STALE_MS);
    }

    /** 读取锁信息（不存在返回 null）。 */
    public static Map<String, Object> info(WorkDir workDir, String institutionId) {
        return readInfo(lockPath(workDir, institutionId));
    }

    /**
     * 释放锁并留痕：删除锁文件，追加审计记录，再调用审计回调。
     */
    public void release(Consumer<String> audit) {
        if (released) return;
        released = true;
        HELD.remove(WorkDir.safe(institutionId), this);
        try {
            Files.deleteIfExists(path());
        } catch (IOException e) {
            throw new IllegalStateException(Errors.message("SY-011") + "：锁文件删除失败", e);
        }
        long heldMs = Math.max(0, System.currentTimeMillis() - startedAt);
        String text = "释放同步锁：机构 " + institutionId + "，持有者 " + holder + "，持有 " + heldMs + " ms";
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("at", java.time.Instant.now().toString());
        entry.put("operator", holder);
        entry.put("object_type", "sync_lock");
        entry.put("object_id", institutionId);
        entry.put("action", "release");
        entry.put("result_summary", text);
        try {
            Path auditFile = workDir.auditFile();
            Files.createDirectories(auditFile.getParent());
            Files.writeString(auditFile, Json.stringify(entry) + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new IllegalStateException(Errors.message("AU-001") + "：锁释放审计写入失败", e);
        }
        if (audit != null) audit.accept(text);
    }

    /** 默认释放：只留痕到审计文件。 */
    public void release() { release(null); }

    /** 静态释放（用于异常退出的显式清理）。 */
    public static void release(WorkDir workDir, String institutionId, String holder, Consumer<String> audit) {
        HELD.remove(WorkDir.safe(institutionId));
        Path path = lockPath(workDir, institutionId);
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            throw new IllegalStateException(Errors.message("SY-011") + "：锁文件删除失败", e);
        }
        String text = "显式释放同步锁：机构 " + institutionId + "，持有者 " + holder;
        if (audit != null) audit.accept(text);
    }

    @Override
    public void close() { release(); }

    private static IllegalStateException alreadyLocked(String institutionId, String holder, long startedAt) {
        return new IllegalStateException("SY-010 " + Errors.message("SY-010") + "：机构 " + institutionId
                + " 正在同步（持有者 " + holder + "，起始 " + startedAt + "）");
    }

    private static Map<String, Object> readInfo(Path path) {
        try {
            return Json.readObject(path);
        } catch (Exception e) {
            return null;
        }
    }

    private static long parseLong(Object v) {
        if (v == null) return -1;
        try { return Json.asLong(v); } catch (RuntimeException e) { return -1; }
    }
}
