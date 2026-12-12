package io.chaosforge.consortium.model;

import io.chaosforge.consortium.common.Dtos.ModelRequest;
import io.chaosforge.consortium.common.Dtos.ModelSuggestion;

/**
 * 不可达降级用的模型网关实现：模型端点不可达/超时/连续失败时的兜底。
 *
 * <p>本实现不发起任何网络调用，恒定返回"模型不可用"信号（MD-006，degraded=true），
 * 供映射层、归因层的降级路径复用。调用方收到该信号后应回落到机械反推基线，
 * 把所有建议标"未确认"，保持写入闸门关闭、游标不前移。
 *
 * <p>这是"模型服务可替换性"的另一种配置形态：同一套业务用例在
 * "OpenAI-compatible 端点"与"不可达端点"下分别跑通，业务代码零改动。
 */
public final class UnavailableGateway implements ModelGateway {

    /** 降级提示文案：界面显红所需的固定信号。 */
    public static final String DEGRADED_REASON = "模型不可用，映射未确认";

    /** 降级单例，便于业务层复用而不重复创建对象。 */
    public static final UnavailableGateway INSTANCE = new UnavailableGateway();

    @Override
    public ModelSuggestion suggest(ModelRequest request) {
        return ModelSuggestion.degraded(DEGRADED_REASON);
    }

    @Override
    public boolean available() {
        return false;
    }
}
