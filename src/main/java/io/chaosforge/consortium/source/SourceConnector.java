package io.chaosforge.consortium.source;

import io.chaosforge.consortium.common.Dtos.CheckResult;
import io.chaosforge.consortium.common.Dtos.ColumnMeta;
import io.chaosforge.consortium.common.Dtos.SourceCapabilities;
import java.util.List;

/**
 * 源接入端口：把「成员单位源」统一成四个只读动作加一个能力矩阵。
 *
 * <p>机制来源（task5/6/7 溯源）：源产品的 {@code source-asana/run.py:32-47} 把源侧异常包装成
 * 带可读 message 的错误事件；本端口沿用「只暴露可读内容」的约定，所有读动作仅返回
 * {@link io.chaosforge.consortium.common.Dtos} 内的 record，不暴露驱动对象、连接句柄或口令。
 *
 * <p>实现方必须满足：
 * <ul>
 *   <li>全部动作只读，代码路径内不出现任何写语句；</li>
 *   <li>{@link #capabilities()} 如实声明是否支持表枚举，REST 源返回 {@code rest()}；</li>
 *   <li>失败时抛出 {@link SourceErrors.SourceFailure} 或由 {@link SourceErrors#from(Exception)}
 *       映射成院内可读错误码，不回显堆栈、主机地址或凭据。</li>
 * </ul>
 */
public interface SourceConnector {

    /** 只读探测：确认可达性与驱动/协议版本，失败时返回错误码而非抛出原始异常。 */
    CheckResult check();

    /** 枚举指定表（或 REST 流）的列元数据；列名原样保留，含空格与全角字符时不改名。 */
    List<ColumnMeta> listColumns(String table);

    /** 枚举可访问的表；能力矩阵声明不支持时抛 {@code UnsupportedOperationException}。 */
    List<String> listTables();

    /**
     * 按游标分页读取样例行，每行序列化为一条 CSV 文本。
     *
     * <p>空值保留为空字段，重复主键行不去重，超长字段不截断。
     */
    List<String> sample(String table, int limit);

    /** 返回该源实际支持的能力矩阵（探测/表枚举/列枚举/取样）。 */
    SourceCapabilities capabilities();
}
