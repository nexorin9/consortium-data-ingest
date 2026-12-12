package io.chaosforge.consortium;

import io.chaosforge.consortium.util.Errors;
import java.util.List;
import java.util.Map;

/**
 * 接入 6 态与同步 4 态状态机（task18）：合法迁移表显式声明，非法迁移拒绝并给出当前态/目标态。
 *
 * <p>闸门在代码路径内：未到「已投产」不产生任何写入调用，不只在 UI 禁用。
 */
public final class StateMachines {

    private StateMachines() {}

    /** 接入 6 态。 */
    public enum Access {
        PENDING("待接入"), CHECKED("试连通过"), MAPPING_PENDING("映射待确认"),
        MAPPING_CONFIRMED("映射已确认"), IN_PRODUCTION("已投产"), DISABLED("已停用");

        private final String zh;
        Access(String zh) { this.zh = zh; }
        public String zh() { return zh; }

        /** 是否允许写入（闸门）：只有「已投产」。 */
        public boolean canWrite() { return this == IN_PRODUCTION; }
    }

    /** 同步 4 态。 */
    public enum Sync {
        NOT_RUN("未运行"), RUNNING("运行中"), PARTIAL_OR_FAILED("部分成功/失败"), DONE("完成");

        private final String zh;
        Sync(String zh) { this.zh = zh; }
        public String zh() { return zh; }
    }

    private static final Map<Access, List<Access>> ACCESS_TRANSITIONS = Map.of(
            Access.PENDING, List.of(Access.CHECKED, Access.DISABLED),
            Access.CHECKED, List.of(Access.MAPPING_PENDING, Access.DISABLED),
            Access.MAPPING_PENDING, List.of(Access.MAPPING_CONFIRMED, Access.DISABLED),
            Access.MAPPING_CONFIRMED, List.of(Access.IN_PRODUCTION, Access.MAPPING_PENDING, Access.DISABLED),
            Access.IN_PRODUCTION, List.of(Access.DISABLED),
            Access.DISABLED, List.of(Access.PENDING)
    );

    private static final Map<Sync, List<Sync>> SYNC_TRANSITIONS = Map.of(
            Sync.NOT_RUN, List.of(Sync.RUNNING),
            Sync.RUNNING, List.of(Sync.DONE, Sync.PARTIAL_OR_FAILED),
            Sync.PARTIAL_OR_FAILED, List.of(Sync.RUNNING),
            Sync.DONE, List.of(Sync.RUNNING)
    );

    public static Access accessFromZh(String zh) {
        if (zh == null) return Access.PENDING;
        for (Access a : Access.values()) if (a.zh().equals(zh)) return a;
        return Access.PENDING;
    }

    public static Sync syncFromZh(String zh) {
        if (zh == null) return Sync.NOT_RUN;
        for (Sync s : Sync.values()) if (s.zh().equals(zh)) return s;
        return Sync.NOT_RUN;
    }

    /** 校验接入态迁移，非法抛异常（SY-009）。 */
    public static void requireAccessTransition(Access from, Access to, int line) {
        if (!ACCESS_TRANSITIONS.getOrDefault(from, List.of()).contains(to)) {
            throw new IllegalStateException("非法接入状态迁移：" + from.zh() + " → " + to.zh()
                    + "（行号 " + line + "，" + Errors.message("SY-009") + "）");
        }
    }

    /** 校验同步态迁移。 */
    public static void requireSyncTransition(Sync from, Sync to) {
        if (!SYNC_TRANSITIONS.getOrDefault(from, List.of()).contains(to)) {
            throw new IllegalStateException("非法同步状态迁移：" + from.zh() + " → " + to.zh());
        }
    }

    /** 写入闸门：未到「已投产」或映射未全部确认，一律拒绝写入并给出行号。 */
    public static void requireWriteGate(Access access, boolean catalogAllConfirmed, int line) {
        if (!access.canWrite()) {
            throw new IllegalStateException("写入闸门关闭：" + Errors.message("SY-009")
                    + "，当前接入态 " + access.zh() + "（行号 " + line + "）");
        }
        if (!catalogAllConfirmed) {
            throw new IllegalStateException("写入闸门关闭：映射/游标/编码尚未逐条确认（行号 " + line + "）");
        }
    }
}
