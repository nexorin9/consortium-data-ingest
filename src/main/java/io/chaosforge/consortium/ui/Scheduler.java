package io.chaosforge.consortium.ui;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 每日定点调度（默认 07:00），基于 {@link ScheduledExecutorService}。
 *
 * <p>调度触发时只调用传入的 {@link Runnable} 钩子（由上层复用同步引擎），
 * 本类不另起同步路径、不接触凭据。支持改时间、暂停 / 恢复、不重入
 * （上一趟未完跳过并记一次）。
 */
public class Scheduler {

    /** 默认定点小时。 */
    public static final int DEFAULT_HOUR = 7;
    /** 默认定点分钟。 */
    public static final int DEFAULT_MINUTE = 0;
    /** 默认单趟最长时长（毫秒）：超过才允许下一趟。 */
    public static final long DEFAULT_MAX_RUN_MS = 10L * 60L * 1000L;

    private final AtomicBoolean paused = new AtomicBoolean(false);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean inFlight = new AtomicBoolean(false);
    private final AtomicInteger invocations = new AtomicInteger();
    private final AtomicInteger skipped = new AtomicInteger();
    private final AtomicLong lastStartMs = new AtomicLong(0L);
    private final AtomicLong maxRunMs = new AtomicLong(DEFAULT_MAX_RUN_MS);

    private volatile int hour = DEFAULT_HOUR;
    private volatile int minute = DEFAULT_MINUTE;
    private volatile ScheduledExecutorService executor;
    private volatile ScheduledFuture<?> dailyFuture;
    private volatile Runnable currentTask;

    /** 不重入判定：上一趟起点距今不足 maxRunMs（或时钟回拨）则跳过。 */
    public static boolean shouldSkip(long lastStartMs, long nowMs, long maxRunMs) {
        if (lastStartMs <= 0L) return false;
        if (nowMs < lastStartMs) return true;
        return (nowMs - lastStartMs) < Math.max(0L, maxRunMs);
    }

    /** 当前定点小时。 */
    public int hour() { return hour; }

    /** 当前定点分钟。 */
    public int minute() { return minute; }

    /** 设置每日定点时间（小时 0-23，分钟 0-59）；已启动的每日任务会重排。 */
    public synchronized void setTime(int h, int m) {
        if (h < 0 || h > 23) throw new IllegalArgumentException("小时必须在 0-23 之间：" + h);
        if (m < 0 || m > 59) throw new IllegalArgumentException("分钟必须在 0-59 之间：" + m);
        this.hour = h;
        this.minute = m;
        if (dailyFuture != null) {
            dailyFuture.cancel(false);
            dailyFuture = null;
            if (currentTask != null) scheduleDaily(currentTask);
        }
    }

    /** 设置单趟最长时长（用于不重入判定）。 */
    public void setMaxRunMs(long value) {
        maxRunMs.set(Math.max(0L, value));
    }

    /** 启动每日定点调度。 */
    public synchronized void startDaily(Runnable task) {
        ensureExecutor();
        this.currentTask = task;
        if (dailyFuture != null) dailyFuture.cancel(false);
        scheduleDaily(task);
    }

    private void scheduleDaily(Runnable task) {
        if (executor == null || executor.isShutdown()) return;
        long delay = millisUntilNext(hour, minute);
        dailyFuture = executor.scheduleAtFixedRate(
                () -> fire(task), delay, TimeUnit.DAYS.toMillis(1), TimeUnit.MILLISECONDS);
    }

    /** 计算到下一次 hh:mm 的毫秒数。 */
    static long millisUntilNext(int h, int m) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime next = now.toLocalDate().atTime(h, m);
        if (!next.isAfter(now)) next = next.plusDays(1);
        return Math.max(0L, Duration.between(now, next).toMillis());
    }

    /**
     * 以短周期启动调度（供测试与临时高频巡检）。初始立即触发一次。
     *
     * @param periodMs 周期（毫秒），须大于 0
     * @param task     调度回调
     */
    public synchronized void startEvery(long periodMs, Runnable task) {
        if (periodMs <= 0) throw new IllegalArgumentException("周期必须大于 0：" + periodMs);
        ensureExecutor();
        this.currentTask = task;
        executor.scheduleAtFixedRate(() -> fire(task), 0, periodMs, TimeUnit.MILLISECONDS);
    }

    private void ensureExecutor() {
        if (executor == null || executor.isShutdown()) {
            executor = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "consortium-scheduler");
                t.setDaemon(true);
                return t;
            });
        }
    }

    /** 触发一次回调：暂停 / 不重入时跳过并计数。 */
    private void fire(Runnable task) {
        if (task == null || paused.get()) return;
        long now = System.currentTimeMillis();
        if (shouldSkip(lastStartMs.get(), now, maxRunMs.get())) {
            skipped.incrementAndGet();
            return;
        }
        if (!inFlight.compareAndSet(false, true)) {
            skipped.incrementAndGet();
            return;
        }
        lastStartMs.set(now);
        running.set(true);
        try {
            task.run();
            invocations.incrementAndGet();
        } catch (Throwable ignored) {
            // 回调内部负责记录错误；这里只保证调度线程不中断。
        } finally {
            running.set(false);
            inFlight.set(false);
        }
    }

    /** 手动触发一次（供测试与「立即跑一趟」复用同一闸门）。 */
    public void trigger(Runnable task) {
        fire(task);
    }

    /** 暂停调度（后续触发直接跳过）。 */
    public void pause() {
        paused.set(true);
    }

    /** 恢复调度。 */
    public void resume() {
        paused.set(false);
    }

    /** 当前是否暂停。 */
    public boolean isPaused() {
        return paused.get();
    }

    /** 当前是否有一趟正在执行。 */
    public boolean isRunning() {
        return running.get();
    }

    /** 成功触发的回调次数。 */
    public int invocationCount() {
        return invocations.get();
    }

    /** 因不重入 / 暂停跳过的次数。 */
    public int skippedCount() {
        return skipped.get();
    }

    /** 停止调度并释放线程（幂等）。 */
    public synchronized void stop() {
        paused.set(true);
        if (dailyFuture != null) {
            dailyFuture.cancel(false);
            dailyFuture = null;
        }
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }
}
