package io.chaosforge.consortium.source;

import io.chaosforge.consortium.common.Dtos.CheckResult;
import io.chaosforge.consortium.common.Dtos.ColumnMeta;
import io.chaosforge.consortium.common.Dtos.SourceCapabilities;
import io.chaosforge.consortium.common.Dtos.SourceEnvelope;
import io.chaosforge.consortium.config.ConnectionConfig;
import io.chaosforge.consortium.config.Credentials;
import io.chaosforge.consortium.util.Csv;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeSet;

/**
 * JDBC 源接入：java.sql 直连，全部动作只读，按游标列分页取样。
 *
 * <p>机制来源（task6 溯源）：{@code airbyte-cdk/java/airbyte-cdk/core/src/main/kotlin/io/airbyte/cdk/
 * integrations/JdbcConnector.kt:40-67} 的 {@code getConnectionTimeout} 按驱动分支取超时：
 * POSTGRESQL 读 {@code connect_timeout}（秒），MYSQL/SINGLESTORE 读 {@code connectTimeout}（毫秒），
 * MSSQLSERVER 读 {@code loginTimeout}（秒），其余数据源读通用键（秒）且强制不低于默认下限。
 * 本类把该分支原样落到 {@link #connectionTimeout(String, Map)}，便于脱离真实驱动单测。
 *
 * <p>取样 SQL 形态固定为：
 * {@code SELECT <列> FROM <表> WHERE <游标列> > ? ORDER BY <游标列> LIMIT ? OFFSET ?}；
 * 由 {@link #buildSelectSql(List, String, String)} 生成，标识符一律双引号包裹并双写内部引号，
 * 杜绝拼接注入。表/列枚举走 {@link DatabaseMetaData}，不在代码路径内构造任何写语句。
 *
 * <p>凭据（JDBC 串、账号、口令）只在内存 {@link Credentials} 中，异常与返回值只经
 * {@link SourceErrors} 映射成院内可读错误码，绝不回显主机地址或口令。
 */
public final class JdbcSource implements SourceConnector {

    /** 未显式配置时连接超时下限（与源产品默认下限语义一致）。 */
    public static final java.time.Duration DEFAULT_TIMEOUT = java.time.Duration.ofSeconds(10);

    private static final String KEY_POSTGRES = "connect_timeout";
    private static final String KEY_MYSQL = "connectTimeout";
    private static final String KEY_MSSQL = "loginTimeout";

    private final ConnectionConfig config;
    private final Credentials credentials;
    private int offset;

    public JdbcSource(ConnectionConfig config, Credentials credentials) {
        if (config == null || credentials == null) throw new SourceErrors.SourceFailure("CN-009");
        this.config = config;
        this.credentials = credentials;
    }

    /** 把连接配置中的键按别名解析（优先无前缀，其次 jdbc. 前缀）。 */
    private String cred(String key) {
        String direct = credentials.get(key);
        return direct != null ? direct : credentials.get("jdbc." + key);
    }

    /** 驱动类名：显式配置优先，其次按 JDBC 串前缀推断；推断不出时返回空串交给驱动注册机制。 */
    private String driverClass() {
        String d = cred("driver");
        if (d != null && !d.isBlank()) return d;
        String url = cred("url");
        if (url == null) return "";
        String u = url.toLowerCase(Locale.ROOT);
        if (u.contains(":h2:")) return "org.h2.Driver";
        if (u.contains(":postgresql:")) return "org.postgresql.Driver";
        if (u.contains(":mysql:") || u.contains(":mariadb:")) return "com.mysql.cj.jdbc.Driver";
        if (u.contains(":sqlserver:")) return "com.microsoft.sqlserver.jdbc.SQLServerDriver";
        return "";
    }

    /** 凭据里的超时键值（不含账号/口令/连接串），供分支计算使用。 */
    private Map<String, String> timeoutProps() {
        Map<String, String> m = new LinkedHashMap<>();
        for (String key : List.of(KEY_POSTGRES, KEY_MYSQL, KEY_MSSQL)) {
            String v = cred(key);
            if (v != null && !v.isBlank()) m.put(key, v);
        }
        return m;
    }

    /**
     * 按驱动分支解析连接超时（task6 机制位置：JdbcConnector.kt:40-67）。
     *
     * @param driverClass 驱动类名（大小写不敏感）
     * @param props       连接属性；POSTGRES 取 connect_timeout 秒，MYSQL 取 connectTimeout 毫秒，
     *                    MSSQL 取 loginTimeout 秒，其余取 connectTimeout 秒并强制不低于默认下限
     */
    public static java.time.Duration connectionTimeout(String driverClass, Map<String, String> props) {
        String driver = driverClass == null ? "" : driverClass.toLowerCase(Locale.ROOT);
        Map<String, String> p = props == null ? Map.of() : props;
        if (driver.contains("postgres")) {
            return parse(p.get(KEY_POSTGRES), ChronoUnit.SECONDS).orElse(DEFAULT_TIMEOUT);
        }
        if (driver.contains("mysql") || driver.contains("mariadb") || driver.contains("singlestore")) {
            return parse(p.get(KEY_MYSQL), ChronoUnit.MILLIS).orElse(DEFAULT_TIMEOUT);
        }
        if (driver.contains("mssql") || driver.contains("sqlserver")) {
            return parse(p.get(KEY_MSSQL), ChronoUnit.SECONDS).orElse(DEFAULT_TIMEOUT);
        }
        java.time.Duration d = parse(p.get(KEY_MYSQL), ChronoUnit.SECONDS).orElse(DEFAULT_TIMEOUT);
        return d.compareTo(DEFAULT_TIMEOUT) >= 0 ? d : DEFAULT_TIMEOUT;
    }

    /** 解析非负整数超时；缺失、非法或非正数一律视为未配置。 */
    private static java.util.Optional<java.time.Duration> parse(String value, ChronoUnit unit) {
        if (value == null || value.isBlank()) return java.util.Optional.empty();
        try {
            long n = Long.parseLong(value.trim());
            if (n <= 0) return java.util.Optional.empty();
            return java.util.Optional.of(java.time.Duration.of(n, unit));
        } catch (NumberFormatException | ArithmeticException ex) {
            return java.util.Optional.empty();
        }
    }

    /** 生成只读分页查询：列与表均按标识符转义，参数占位符只有三个。 */
    public static String buildSelectSql(List<String> columns, String table, String cursorColumn) {
        StringJoiner joiner = new StringJoiner(", ", "SELECT ", " ");
        for (String c : columns) joiner.add(quote(c));
        return joiner.toString()
                + "FROM " + quote(table)
                + " WHERE " + quote(cursorColumn) + " > ?"
                + " ORDER BY " + quote(cursorColumn)
                + " LIMIT ? OFFSET ?";
    }

    /** 双引号包裹标识符，内部引号双写；表头含空格/全角字符时仍原样可引用。 */
    private static String quote(String id) {
        String s = id == null ? "" : id;
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    /** 只读探测：验证驱动可用、建立连接、执行一次只读查询并回显驱动版本。 */
    @Override
    public CheckResult check() {
        try {
            ensureDriver();
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement("SELECT 1")) {
                try (ResultSet ignored = ps.executeQuery()) {
                    // 只读探测成功即可，不读取任何业务数据。
                }
                DatabaseMetaData md = c.getMetaData();
                String version = md.getDriverVersion();
                return new CheckResult(true, null, "连接探测成功", version == null ? "" : version);
            }
        } catch (Exception ex) {
            SourceEnvelope env = SourceErrors.from(ex);
            return new CheckResult(false, env.code(), env.message(), "");
        }
    }

    /** 通过元数据枚举表列：不构造查询字符串，因此不会触碰任何写路径。 */
    @Override
    public List<ColumnMeta> listColumns(String table) {
        if (table == null || table.isBlank()) throw new SourceErrors.SourceFailure("CN-004");
        try (Connection c = openConnection()) {
            List<ColumnMeta> out = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();
            // 不同数据库对标识符大小写敏感度不同，依次尝试三种形态，命中即止。
            List<String> candidates = List.of(table, table.toUpperCase(Locale.ROOT), table.toLowerCase(Locale.ROOT));
            for (String candidate : candidates) {
                try (ResultSet rs = c.getMetaData().getColumns(null, null, candidate, null)) {
                    while (rs.next()) {
                        String column = rs.getString("COLUMN_NAME");
                        if (column == null || !seen.add(column)) continue;
                        String type = rs.getString("TYPE_NAME");
                        boolean nullable = rs.getInt("NULLABLE") == DatabaseMetaData.columnNullable;
                        out.add(new ColumnMeta(table, column, type == null ? "" : type, nullable));
                    }
                }
                if (!out.isEmpty()) break;
            }
            if (out.isEmpty()) throw new SourceErrors.SourceFailure("CN-004");
            return out;
        } catch (SourceErrors.SourceFailure sf) {
            throw sf;
        } catch (Exception ex) {
            throw new SourceErrors.SourceFailure(SourceErrors.from(ex).code());
        }
    }

    /** 枚举可见的表与视图，结果排序保证重跑逐字节一致。 */
    @Override
    public List<String> listTables() {
        try (Connection c = openConnection()) {
            TreeSet<String> names = new TreeSet<>();
            try (ResultSet rs = c.getMetaData().getTables(null, null, "%", new String[]{"TABLE", "VIEW"})) {
                while (rs.next()) {
                    String name = rs.getString("TABLE_NAME");
                    if (name != null && !name.isBlank()) names.add(name);
                }
            }
            return new ArrayList<>(names);
        } catch (Exception ex) {
            throw new SourceErrors.SourceFailure(SourceErrors.from(ex).code());
        }
    }

    /** 按游标列分页取样：每行序列化为一条 CSV 文本；游标下界由列类型推断，偏移逐次累加。 */
    @Override
    public List<String> sample(String table, int limit) {
        if (limit <= 0) return List.of();
        try {
            List<ColumnMeta> columns = listColumns(table);
            String cursor = config.cursorColumn();
            if (cursor == null || cursor.isBlank()) throw new SourceErrors.SourceFailure("CN-006");
            ColumnMeta cursorMeta = null;
            for (ColumnMeta cm : columns) {
                if (cm.column().equalsIgnoreCase(cursor)) { cursorMeta = cm; break; }
            }
            if (cursorMeta == null) throw new SourceErrors.SourceFailure("CN-006");

            List<String> names = new ArrayList<>();
            for (ColumnMeta cm : columns) names.add(cm.column());
            String sql = buildSelectSql(names, table, cursor);
            List<String> out = new ArrayList<>();
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setObject(1, lowerBound(cursorMeta.jdbcType()));
                ps.setInt(2, limit);
                ps.setInt(3, offset);
                try (ResultSet rs = ps.executeQuery()) {
                    int n = rs.getMetaData().getColumnCount();
                    while (rs.next() && out.size() < limit) {
                        List<String> fields = new ArrayList<>();
                        for (int i = 1; i <= n; i++) fields.add(rs.getString(i));
                        out.add(Csv.line(fields, ','));
                    }
                }
            }
            offset += out.size();
            return out;
        } catch (SourceErrors.SourceFailure sf) {
            throw sf;
        } catch (Exception ex) {
            throw new SourceErrors.SourceFailure(SourceErrors.from(ex).code());
        }
    }

    /** JDBC 源具备四项完整能力。 */
    @Override
    public SourceCapabilities capabilities() { return SourceCapabilities.jdbc(); }

    /** 按游标列类型给出比较下界：数值取最小长整型，时间取纪元起点，其余取空串。 */
    private static Object lowerBound(String jdbcType) {
        String t = jdbcType == null ? "" : jdbcType.toUpperCase(Locale.ROOT);
        if (t.contains("BIGINT")) return Long.MIN_VALUE;
        if (t.contains("INT") || t.contains("DEC") || t.contains("NUM") || t.contains("DOUBLE")
                || t.contains("FLOAT") || t.contains("REAL")) return Integer.MIN_VALUE;
        if (t.contains("TIME") || t.contains("DATE")) return new Timestamp(0L);
        return "";
    }

    /** 确保驱动类已加载；加载失败映射为「驱动不可用」，不回显类名以外的信息。 */
    private void ensureDriver() {
        String d = driverClass();
        if (d == null || d.isBlank()) return;
        try {
            Class.forName(d);
        } catch (ClassNotFoundException ex) {
            throw new SourceErrors.SourceFailure("CN-007");
        }
    }

    /** 建立只读连接；缺少 JDBC 串映射为「凭据缺失」。 */
    private Connection openConnection() throws java.sql.SQLException {
        String url = cred("url");
        if (url == null || url.isBlank()) throw new SourceErrors.SourceFailure("CN-009");
        Properties info = new Properties();
        String user = cred("user");
        String password = cred("password");
        if (user != null && !user.isBlank()) info.setProperty("user", user);
        if (password != null) info.setProperty("password", password);
        // 只向对应家族的驱动注入超时属性，避免 H2 等驱动因未知设置拒绝连接。
        String driver = driverClass().toLowerCase(Locale.ROOT);
        java.time.Duration d = connectionTimeout(driver, timeoutProps());
        if (driver.contains("mysql") || driver.contains("mariadb") || driver.contains("singlestore")) {
            info.setProperty(KEY_MYSQL, String.valueOf(d.toMillis()));
        } else if (driver.contains("postgres")) {
            info.setProperty(KEY_POSTGRES, String.valueOf(d.getSeconds()));
        } else if (driver.contains("mssql") || driver.contains("sqlserver")) {
            info.setProperty(KEY_MSSQL, String.valueOf(d.getSeconds()));
        }
        return DriverManager.getConnection(url, info);
    }

    /** 供诊断界面展示：连接配置不包含口令，仅显示数据集与表名。 */
    @Override
    public String toString() {
        return "JdbcSource{dataset=" + config.dataset() + ", table=" + config.sourceTable() + "}";
    }
}
