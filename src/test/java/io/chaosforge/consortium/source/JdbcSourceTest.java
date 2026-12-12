package io.chaosforge.consortium.source;

import io.chaosforge.consortium.common.Dtos.CheckResult;
import io.chaosforge.consortium.common.Dtos.ColumnMeta;
import io.chaosforge.consortium.config.ConnectionConfig;
import io.chaosforge.consortium.config.Credentials;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** JdbcSource 单测：真实 H2 试连 + 四个驱动超时分支 + 只读 SQL 形状。 */
class JdbcSourceTest {

    private static final String URL = "jdbc:h2:mem:source_test;DB_CLOSE_DELAY=-1";

    @BeforeEach
    void prepareDatabase() throws SQLException {
        try (Connection c = DriverManager.getConnection(URL, "sa", "");
             Statement st = c.createStatement()) {
            st.execute("DROP TABLE IF EXISTS PATIENTS");
            st.execute("CREATE TABLE PATIENTS (ID INT PRIMARY KEY, NAME VARCHAR(50), UPDATED_AT TIMESTAMP)");
            st.execute("INSERT INTO PATIENTS VALUES (1, '甲', TIMESTAMP '2024-01-01 00:00:00')");
            st.execute("INSERT INTO PATIENTS VALUES (2, '乙', TIMESTAMP '2024-01-02 00:00:00')");
            st.execute("INSERT INTO PATIENTS VALUES (3, '丙', TIMESTAMP '2024-01-03 00:00:00')");
            st.execute("INSERT INTO PATIENTS VALUES (4, '丁', TIMESTAMP '2024-01-04 00:00:00')");
        }
    }

    private static Credentials credentials() {
        Credentials c = new Credentials();
        c.put("url", URL);
        c.put("user", "sa");
        c.put("driver", "org.h2.Driver");
        return c;
    }

    private static JdbcSource source() {
        ConnectionConfig cfg = new ConnectionConfig("INST-1", "ds", "JDBC", "PATIENTS", "ID", "JDBC_URL", 2);
        return new JdbcSource(cfg, credentials());
    }

    @Test
    void realJdbcCheckReturnsDriverVersion() {
        CheckResult result = source().check();
        assertTrue(result.ok(), "真实 H2 连接应探测成功");
        assertNull(result.errorCode());
        assertTrue(result.driverVersion().contains("2.2.224"), result.driverVersion());
    }

    @Test
    void realJdbcListsTablesAndColumns() {
        JdbcSource src = source();
        List<String> tables = src.listTables();
        assertTrue(tables.contains("PATIENTS"), tables.toString());

        List<ColumnMeta> columns = src.listColumns("PATIENTS");
        assertEquals(3, columns.size());
        assertEquals(List.of("ID", "NAME", "UPDATED_AT"),
                columns.stream().map(ColumnMeta::column).toList());
        assertTrue(columns.stream().allMatch(c -> !c.jdbcType().isBlank()));
        assertFalse(columns.get(0).nullable());
    }

    @Test
    void realJdbcCursorPagingReturnsDistinctBatches() {
        JdbcSource src = source();
        List<String> first = src.sample("PATIENTS", 2);
        List<String> second = src.sample("PATIENTS", 2);
        assertEquals(2, first.size());
        assertEquals(2, second.size());
        assertTrue(first.get(0).startsWith("1,"), first.toString());
        assertTrue(first.get(1).startsWith("2,"), first.toString());
        assertTrue(second.get(0).startsWith("3,"), second.toString());
        assertTrue(second.get(1).startsWith("4,"), second.toString());
        assertNotEquals(first, second);
    }

    @Test
    void postgresTimeoutUsesSecondsKey() {
        Duration d = JdbcSource.connectionTimeout("org.postgresql.Driver", Map.of("connect_timeout", "3"));
        assertEquals(Duration.ofSeconds(3), d);
    }

    @Test
    void mysqlTimeoutUsesMillisecondsKey() {
        Duration d = JdbcSource.connectionTimeout("com.mysql.cj.jdbc.Driver", Map.of("connectTimeout", "2500"));
        assertEquals(Duration.ofMillis(2500), d);
    }

    @Test
    void mssqlTimeoutUsesLoginTimeoutSecondsKey() {
        Duration d = JdbcSource.connectionTimeout("com.microsoft.sqlserver.jdbc.SQLServerDriver",
                Map.of("loginTimeout", "7"));
        assertEquals(Duration.ofSeconds(7), d);
    }

    @Test
    void otherDriverTimeoutIsClampedToDefaultFloor() {
        Duration low = JdbcSource.connectionTimeout("org.h2.Driver", Map.of("connectTimeout", "2"));
        assertEquals(JdbcSource.DEFAULT_TIMEOUT, low);
        Duration high = JdbcSource.connectionTimeout("org.h2.Driver", Map.of("connectTimeout", "25"));
        assertEquals(Duration.ofSeconds(25), high);
    }

    @Test
    void selectSqlContainsNoWriteKeywords() {
        String sql = JdbcSource.buildSelectSql(List.of("ID", "NAME"), "PATIENTS", "ID").toUpperCase(Locale.ROOT);
        for (String keyword : List.of("INSERT", "UPDATE", "DELETE", "CREATE", "DROP", "ALTER")) {
            assertFalse(sql.contains(keyword), "只读 SQL 不应含写关键字： " + keyword + " -> " + sql);
        }
        assertTrue(sql.contains(" WHERE "));
        assertTrue(sql.contains(" ORDER BY "));
        assertTrue(sql.contains(" LIMIT ? OFFSET ?"));
    }

    @Test
    void missingTableMapsToSourceNotFoundCode() {
        SourceErrors.SourceFailure ex = assertThrows(SourceErrors.SourceFailure.class,
                () -> source().listColumns("NO_SUCH_TABLE"));
        assertEquals("CN-004", ex.code());
    }

    @Test
    void missingJdbcUrlMapsToCredentialCode() {
        ConnectionConfig cfg = new ConnectionConfig("INST-1", "ds", "JDBC", "PATIENTS", "ID", "JDBC_URL", 2);
        CheckResult result = new JdbcSource(cfg, new Credentials()).check();
        assertFalse(result.ok());
        assertEquals("CN-009", result.errorCode());
    }

    @Test
    void capabilitiesAreAllFour() {
        assertTrue(source().capabilities().check());
        assertTrue(source().capabilities().listTables());
        assertTrue(source().capabilities().listColumns());
        assertTrue(source().capabilities().sample());
    }
}
