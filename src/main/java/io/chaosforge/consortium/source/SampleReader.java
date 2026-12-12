package io.chaosforge.consortium.source;

import io.chaosforge.consortium.common.Dtos.SampleTable;
import io.chaosforge.consortium.util.Csv;
import io.chaosforge.consortium.util.Text;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 文件样例读取器：判编码 → 判分隔符 → 原样解析成「表头 + 数据行」。
 *
 * <p>机制来源（task5 溯源）：{@code tools/schema_generator/schema_generator/infer_schemas.py:37-52,77}
 * 的 {@code NoRequiredObj} 策略不生成 required 字段、保留 {@code additionalProperties}，
 * 且对每条 RECORD 逐条 {@code builder.add_object}。本类据此确立三条不变量：
 * <ol>
 *   <li>空值保留为空字段，不填默认值、不因缺失而删列；</li>
 *   <li>重复主键行逐条保留，不折叠、不去重；</li>
 *   <li>表头列名与超长字段原文不改名、不截断，解析结果直接返回给上层规则处理。</li>
 * </ol>
 *
 * <p>分隔符自动判定：只取首行，统计双引号之外逗号与制表符的出现次数，出现多者胜出；
 * 平局或首行为空时默认逗号。
 */
public final class SampleReader {

    private SampleReader() {}

    /** 从字节数组读取样例表（用于内存样本与单测造 GB18030 样本）。 */
    public static SampleTable read(byte[] bytes) {
        if (bytes == null) throw new SourceErrors.SourceFailure("CN-008");
        Text.CharsetResult cr = Text.detectCharset(bytes);
        String text = Text.stripBom(new String(bytes, cr.charset()));
        char delim = detectDelimiter(text);
        Csv.Table table = Csv.parseTable(text, delim);
        // 防御性复制：Csv 返回的 header/rows 为可变列表，避免上层修改污染调用方缓存。
        List<String> header = new ArrayList<>(table.header());
        List<List<String>> rows = new ArrayList<>();
        for (List<String> row : table.rows()) rows.add(new ArrayList<>(row));
        return new SampleTable(header, rows, cr.label(), cr.confidence());
    }

    /** 从磁盘文件读取样例表；文件编码按 BOM → UTF-8 → GB18030 链判定。 */
    public static SampleTable read(Path path) throws IOException {
        if (path == null) throw new SourceErrors.SourceFailure("CN-008");
        return read(Files.readAllBytes(path));
    }

    /** 首行按引号外出现次数判定分隔符；平局默认逗号。 */
    private static char detectDelimiter(String text) {
        int end = text.length();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r') { end = i; break; }
        }
        int commas = 0;
        int tabs = 0;
        boolean inQuotes = false;
        for (int i = 0; i < end; i++) {
            char c = text.charAt(i);
            if (c == '"') {
                if (inQuotes && i + 1 < end && text.charAt(i + 1) == '"') { i++; continue; }
                inQuotes = !inQuotes;
            } else if (!inQuotes && c == ',') {
                commas++;
            } else if (!inQuotes && c == '\t') {
                tabs++;
            }
        }
        return tabs > commas ? '\t' : ',';
    }
}
