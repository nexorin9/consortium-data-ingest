package io.chaosforge.consortium.model;

import io.chaosforge.consortium.common.Dtos.ModelRequest;
import io.chaosforge.consortium.common.Dtos.ModelSuggestion;

/**
 * 模型网关：业务层唯一的模型入口（provider-neutral，与厂商协议解耦）。
 *
 * <p>映射层（mapping/）、归因层（review/）等业务代码只依赖本接口，
 * 不得直接依赖 {@link OpenAiCompatibleClient} 或任何厂商 SDK 类型，
 * 从而保证院内自建端点与云端模型服务可互换而不动业务代码。
 *
 * <p>本接口只负责"把受限请求送给模型并取回建议"这一段：
 * 受控输出校验见 {@link ControlledValidator}，不可达降级见 {@link UnavailableGateway}，
 * 调用审计见 {@link ModelCallAudit}。
 */
public interface ModelGateway {

    /**
     * 执行一次模型建议请求。
     *
     * @param request 只含受限句柄的模型请求（不含凭据与患者可识别明细）
     * @return 受控校验前的原始建议；成功时 {@code ok=true}，失败时携带 MD-* 错误码
     */
    ModelSuggestion suggest(ModelRequest request);

    /**
     * 当前网关是否可达/可用。默认可用；
     * 降级实现覆写为 {@code false}，供调用方决定是否走机械反推基线。
     */
    default boolean available() { return true; }
}
