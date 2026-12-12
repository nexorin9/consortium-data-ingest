package io.chaosforge.consortium.obs;

import io.chaosforge.consortium.util.Errors;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 全局错误码表的界面文案视图：错误码与界面文案一一对应。
 *
 * <p>源产品（Airbyte source-asana）把原始异常文本直接放进 TRACE 信封，
 * 没有错误码到用户文案的映射；<b>本类在源产品中无对应模块，属本项目新建能力</b>。
 *
 * <p>界面只展示 {@link #uiText(String)}，不展示堆栈；文案固定为
 * "错误码消息：排查建议"，保证同一错误码在任何界面位置文案完全一致。
 */
public final class ErrorCatalogView {

    private ErrorCatalogView() {}

    /** 错误码对应的完整界面文案。 */
    public static String uiText(String code) {
        return Errors.message(code) + "：" + Errors.hint(code);
    }

    /** 判断一段文案是否与错误码表严格一一对应（允许首尾空白）。 */
    public static boolean matchesUiCopy(String code, String uiText) {
        return uiText != null && uiText(code).equals(uiText.trim());
    }

    /** 全部错误码到界面文案的映射（保序，便于界面逐条渲染与断言）。 */
    public static Map<String, String> allUiTexts() {
        Map<String, String> out = new LinkedHashMap<>();
        for (String code : Errors.all().keySet()) out.put(code, uiText(code));
        return out;
    }
}
