package io.chaosforge.consortium.sync;

import io.chaosforge.consortium.util.Text;
import java.util.Objects;

/**
 * 幂等键：sha256(institution_id + "|" + batch_ref)。
 *
 * <p>只由机构与批次决定，与时间戳、重试次数、进程实例无关；同一批次重放得到同一把键。
 * 机构号进入摘要，保证跨机构同号批次不互相命中。
 */
public final class IdempotencyKey {

    private IdempotencyKey() {}

    /**
     * 生成幂等键。
     *
     * @throws NullPointerException 机构号或批次号为空时拒绝
     */
    public static io.chaosforge.consortium.common.Dtos.IdempotencyKey of(String institutionId, String batchRef) {
        Objects.requireNonNull(institutionId, "institutionId 不能为 null");
        Objects.requireNonNull(batchRef, "batchRef 不能为 null");
        return new io.chaosforge.consortium.common.Dtos.IdempotencyKey(
                key(institutionId, batchRef), institutionId, batchRef);
    }

    /** 只取摘要字符串（供请求头使用）。 */
    public static String key(String institutionId, String batchRef) {
        return Text.sha256(institutionId + "|" + batchRef);
    }

    /** 校验给定键是否与机构/批次匹配（冲突时 SY-008）。 */
    public static void requireMatch(String institutionId, String batchRef, String presentedKey) {
        String expected = key(institutionId, batchRef);
        if (presentedKey != null && !expected.equals(presentedKey)) {
            throw new IllegalStateException("SY-008 "
                    + io.chaosforge.consortium.util.Errors.message("SY-008")
                    + "：机构 " + institutionId + " 批次 " + batchRef + " 的幂等键不匹配");
        }
    }
}
