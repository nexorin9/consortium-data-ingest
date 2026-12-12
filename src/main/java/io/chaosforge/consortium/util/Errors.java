package io.chaosforge.consortium.util;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 全局错误码表（模块前缀 + 序号）：错误码 ↔ 中文文案 ↔ 建议排查顺序 ↔ 是否可重试。
 *
 * <p>界面文案与日志错误码一一对应；界面只显示 {@link #message(String)}，不显示堆栈。
 * 每张错误码表条目对应 task35「全局错误码表」的交付要求。
 */
public final class Errors {

    private Errors() {}

    public record Code(String code, String message, String hint, boolean retryable) {}

    private static final Map<String, Code> TABLE = new LinkedHashMap<>();

    private static void add(String code, String message, String hint, boolean retryable) {
        TABLE.put(code, new Code(code, message, hint, retryable));
    }

    static {
        // ---- 连接层（CN）----
        add("CN-001", "连接超时", "1.确认网络可达 2.确认端口开放 3.调大连接超时配置", true);
        add("CN-002", "认证失败", "1.确认账号密码 2.确认是否锁定 3.确认认证方式", false);
        add("CN-003", "只读权限不足", "1.申请 SELECT 权限 2.确认库/表授权 3.联系 DBA", false);
        add("CN-004", "源表不存在", "1.核对表名拼写 2.确认 schema 3.确认账号可见范围", false);
        add("CN-005", "源列不存在", "1.核对列名 2.确认列名含空格/全角字符时原样填写", false);
        add("CN-006", "游标列缺失", "1.确认游标列存在 2.确认为单调列 3.重新选择游标候选", false);
        add("CN-007", "驱动不可用", "1.确认驱动 jar 到位 2.确认驱动类名 3.确认 JDK 版本", false);
        add("CN-008", "字符集无法判定", "1.确认文件编码 2.检查是否混编 3.人工指定编码", false);
        add("CN-009", "凭据缺失", "1.设置环境变量 2.运行 --doctor 自检", false);
        add("CN-010", "SSL/握手失败", "1.确认证书链 2.确认 TLS 版本 3.联系网络管理员", true);

        // ---- 模型层（MD）----
        add("MD-001", "模型连接失败", "1.确认 base_url 2.确认网络 3.稍后重试", true);
        add("MD-002", "模型超时", "1.调大 timeout 2.缩小请求上下文 3.稍后重试", true);
        add("MD-003", "模型返回非 2xx", "1.确认 api_key 2.确认模型名 3.查看 4xx 具体含义", false);
        add("MD-004", "模型响应不可解析", "1.查看原始响应 2.确认结构化输出支持", false);
        add("MD-005", "模型结构校验失败", "1.查看否决原因 2.确认白名单 3.检查字典版本", false);
        add("MD-006", "模型不可用（已降级）", "1.确认端点恢复 2.当前为机械反推且未确认 3.人工复核后重试", true);

        // ---- 映射层（MP）----
        add("MP-001", "映射歧义：一对多", "1.人工选择统一字段 2.禁止自动取一", false);
        add("MP-002", "映射歧义：多对一", "1.人工标主/次 2.禁止自动取一", false);
        add("MP-003", "映射歧义：同名跨机构", "1.按机构分别确认 2.禁止沿用其他机构结论", false);
        add("MP-004", "映射歧义：置信并列", "1.人工裁决 2.禁止自动取一", false);
        add("MP-005", "字典版本不匹配", "1.升级字典 2.重新评估映射影响", false);
        add("MP-006", "必填字段缺失", "1.补源列 2.或申请豁免", false);

        // ---- 同步层（SY）----
        add("SY-001", "游标回退", "1.检查源表是否被重置 2.人工确认游标", false);
        add("SY-002", "长度超限", "1.查看原值长度与上限 2.联系成员单位改字段", false);
        add("SY-003", "类型不符", "1.查看原值与期望类型 2.补转换步骤", false);
        add("SY-004", "编码位数不符", "1.核对编码规则 2.补零或规整 3.联系成员单位", false);
        add("SY-005", "字符集异常", "1.确认源文件编码 2.检查生僻字", false);
        add("SY-006", "日期格式未知", "1.确认日期形态 2.补格式转换", false);
        add("SY-007", "转换顺序错误", "1.按 类型→格式→字符集→编码 排序", false);
        add("SY-008", "幂等键冲突", "1.核对 institution_id 与 batch_ref", false);
        add("SY-009", "写入闸门关闭", "1.确认映射/游标/编码已逐条确认 2.确认已投产", false);
        add("SY-010", "连接正在同步", "1.等待当前趟结束 2.不要并行启动同机构", true);
        add("SY-011", "陈旧锁", "1.确认持有者已退出 2.显式释放并留痕", false);
        add("SY-012", "网关 5xx", "1.稍后重试 2.联系底座方", true);
        add("SY-013", "网关 4xx", "1.检查请求字段规范 2.不重试", false);

        // ---- 归因层（RV）----
        add("RV-001", "未知拒收原因", "1.保留原始 message 2.归「其他」人工复核", false);

        // ---- 审计/配置（AU）----
        add("AU-001", "审计写入失败", "1.检查磁盘与权限 2.主流程继续但告警", true);
        add("AU-002", "连接配置不完整", "1.确认 config/catalog/state 三份齐全", false);
    }

    public static Code get(String code) {
        Code c = TABLE.get(code);
        if (c == null) return new Code(code, "未知错误（" + code + "）", "查看结构化日志事件码", false);
        return c;
    }

    public static String message(String code) { return get(code).message(); }
    public static String hint(String code) { return get(code).hint(); }
    public static boolean retryable(String code) { return get(code).retryable(); }
    public static Map<String, Code> all() { return new LinkedHashMap<>(TABLE); }
}
