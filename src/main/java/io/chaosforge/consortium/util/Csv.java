package io.chaosforge.consortium.util;

import java.util.ArrayList;
import java.util.List;

/**
 * 自研 CSV/TSV 解析器 —— 带引号转义（引号内含分隔符、换行、引号双写）。
 *
 * <p>不引第三方库，才能控制：表头列名原文不改名、空值保留、重复主键不折叠、超长字段不截断。
 * 所有解析结果原样返回，任何"清洗"都交给上层显式规则处理。
 */
public final class Csv {

    private Csv() {}

    /**
     * 解析 CSV/TSV 文本为行列表（每行是可变长字段列表），保留空行与空字段。
     *
     * @param text  文本
     * @param delim 分隔符（',' 或 '\t'）
     */
    public static List<List<String>> parse(String text, char delim) {
        List<List<String>> rows = new ArrayList<>();
        if (text == null || text.isEmpty()) return rows;
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        boolean fieldStarted = false;
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i += 2;
                        continue;
                    }
                    inQuotes = false;
                    i++;
                    continue;
                }
                field.append(c);
                i++;
                continue;
            }
            if (c == '"' && field.length() == 0 && !fieldStarted) {
                inQuotes = true;
                fieldStarted = true;
                i++;
                continue;
            }
            if (c == delim) {
                row.add(field.toString());
                field.setLength(0);
                fieldStarted = false;
                i++;
                continue;
            }
            if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                row.add(field.toString());
                rows.add(row);
                row = new ArrayList<>();
                field.setLength(0);
                fieldStarted = false;
                i++;
                continue;
            }
            field.append(c);
            fieldStarted = true;
            i++;
        }
        // 末行无换行符时也要收尾；只有"完全空文本"才不产生行（上面已提前返回）
        if (fieldStarted || !row.isEmpty() || field.length() > 0) {
            row.add(field.toString());
            rows.add(row);
        }
        return rows;
    }

    /** 解析为「表头 + 数据行」的二维表：第一行为表头（原文不改名）。 */
    public static Table parseTable(String text, char delim) {
        List<List<String>> rows = parse(text, delim);
        if (rows.isEmpty()) return new Table(List.of(), List.of());
        List<String> header = rows.get(0);
        List<List<String>> data = new ArrayList<>();
        for (int i = 1; i < rows.size(); i++) data.add(rows.get(i));
        return new Table(header, data);
    }

    /** 字段转义输出：含分隔符、引号、换行时用双引号包裹，内部引号双写。 */
    public static String escape(String value, char delim) {
        if (value == null) value = "";
        boolean needQuote = value.indexOf(delim) >= 0 || value.indexOf('"') >= 0
                || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0;
        if (!needQuote) return value;
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    /** 拼一行 CSV。 */
    public static String line(List<String> fields, char delim) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) sb.append(delim);
            sb.append(escape(fields.get(i), delim));
        }
        return sb.toString();
    }

    /** 二维表值对象：表头 + 数据行。 */
    public record Table(List<String> header, List<List<String>> rows) {
        public int columnCount() { return header.size(); }
        public String cell(int row, int col) {
            List<String> r = rows.get(row);
            return col < r.size() ? r.get(col) : "";
        }
    }
}
