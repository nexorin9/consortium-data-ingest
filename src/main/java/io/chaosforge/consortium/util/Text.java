package io.chaosforge.consortium.util;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** 编码判定、日期形态、脱敏与通用文本工具。 */
public final class Text {

    private Text() {}

    public record CharsetResult(Charset charset, String label, String confidence) {}

    /**
     * 编码判定链：BOM → UTF-8 严格试解码 → GB18030 试解码。
     * UTF-8 严格解码失败回落 GB18030；两者都失败抛出显式错误（CN-008）。
     */
    public static CharsetResult detectCharset(byte[] bytes) {
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            return new CharsetResult(StandardCharsets.UTF_8, "UTF-8(BOM)", "高：BOM 明确标识");
        }
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE) {
            return new CharsetResult(Charset.forName("UTF-16LE"), "UTF-16LE(BOM)", "高：BOM 明确标识");
        }
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
            return new CharsetResult(Charset.forName("UTF-16BE"), "UTF-16BE(BOM)", "高：BOM 明确标识");
        }
        try {
            strictDecode(bytes, StandardCharsets.UTF_8);
            return new CharsetResult(StandardCharsets.UTF_8, "UTF-8", "中：严格试解码通过，建议人工核对列名是否乱码");
        } catch (RuntimeException ignored) {
            // 回落 GB18030
        }
        Charset gb18030 = Charset.forName("GB18030");
        try {
            strictDecode(bytes, gb18030);
            return new CharsetResult(gb18030, "GB18030", "中：UTF-8 解码失败后回落，建议人工核对");
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException(Errors.message("CN-008") + "：UTF-8 与 GB18030 均无法严格解码", ex);
        }
    }

    private static void strictDecode(byte[] bytes, Charset cs) {
        java.nio.charset.CharsetDecoder decoder = cs.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
        try {
            decoder.decode(java.nio.ByteBuffer.wrap(bytes));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** 去掉 UTF-8 BOM 字符（若有）。 */
    public static String stripBom(String s) {
        if (s != null && !s.isEmpty() && s.charAt(0) == '\uFEFF') return s.substring(1);
        return s;
    }

    /** 日期形态枚举（不做猜测；无法识别返回 UNKNOWN）。 */
    public enum DateShape { YYYYMMDD, YYYY_DASH_MM_DD, YYYY_MM_DD_HHMMSS, EXCEL_SERIAL, UNIX_SECONDS, UNIX_MILLIS, UNKNOWN }

    public static DateShape detectDateShape(String value) {
        if (value == null || value.isBlank()) return DateShape.UNKNOWN;
        String s = value.trim();
        if (s.matches("\\d{8}")) return DateShape.YYYYMMDD;
        if (s.matches("\\d{4}-\\d{1,2}-\\d{1,2}")) return DateShape.YYYY_DASH_MM_DD;
        if (s.matches("\\d{4}-\\d{1,2}-\\d{1,2}[ T]\\d{1,2}:\\d{2}:\\d{2}")) return DateShape.YYYY_MM_DD_HHMMSS;
        if (s.matches("\\d{13}")) return DateShape.UNIX_MILLIS;
        if (s.matches("\\d{10}")) return DateShape.UNIX_SECONDS;
        if (s.matches("\\d{4,6}(\\.\\d+)?")) return DateShape.EXCEL_SERIAL;
        return DateShape.UNKNOWN;
    }

    /** 编码结构校验（ICD-10 6 位：1 大写字母 + 2 数字 + 3 数字；手术 6 位纯数字；西药码 23 位）。 */
    public enum CodeKind { ICD10, ICD9CM3, DRUG23, DEPT6, DEPT8, UNKNOWN }

    public static CodeKind detectCodeKind(String value) {
        if (value == null) return CodeKind.UNKNOWN;
        String s = value.trim();
        if (s.matches("[A-Z]\\d{5}")) return CodeKind.ICD10;
        if (s.matches("\\d{6}")) return CodeKind.ICD9CM3;
        if (s.matches("X[A-Z0-9]{22}")) return CodeKind.DRUG23;
        if (s.matches("\\d{6}")) return CodeKind.DEPT6;
        if (s.matches("\\d{8}")) return CodeKind.DEPT8;
        return CodeKind.UNKNOWN;
    }

    /** 脱敏：只保留形态描述，不保留原值（模型请求/审计用）。 */
    public static String shapeOf(String value) {
        if (value == null) return "空";
        int len = value.length();
        boolean digit = value.chars().allMatch(Character::isDigit);
        boolean letter = value.chars().allMatch(Character::isLetter);
        return "长度=" + len + (digit ? ",全数字" : letter ? ",全字母" : ",混合");
    }

    /** SHA-256 摘要（小写 hex），用于请求摘要哈希与幂等键。 */
    public static String sha256(String input) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b & 0xFF));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** 截断长文本（原值仍在错误信息里保留完整，仅显示时截断）。 */
    public static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "…(共" + s.length() + "字符)";
    }

    /** 判断文本是否包含凭据特征（脱敏自检用）。 */
    public static boolean containsCredentialLike(String text, List<String> secrets) {
        if (text == null || secrets == null) return false;
        for (String s : secrets) {
            if (s != null && !s.isBlank() && text.contains(s)) return true;
        }
        return false;
    }
}
