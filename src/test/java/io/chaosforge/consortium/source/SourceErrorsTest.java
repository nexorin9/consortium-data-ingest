package io.chaosforge.consortium.source;

import io.chaosforge.consortium.common.Dtos.SourceEnvelope;
import io.chaosforge.consortium.util.Errors;
import java.net.SocketTimeoutException;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** SourceErrors 单测：CN-001..CN-008 映射与敏感信息不外泄。 */
class SourceErrorsTest {

    @Test
    void eightCodesMapToCatalogMessageAndRetryFlag() {
        for (int i = 1; i <= 8; i++) {
            String code = String.format("CN-%03d", i);
            SourceEnvelope env = SourceErrors.of(code, "片段 " + i);
            assertEquals(code, env.code());
            assertEquals(Errors.message(code), env.message());
            assertEquals(Errors.retryable(code), env.retryable());
            assertNotNull(env.rawFragment());
        }
    }

    @Test
    void fromMapsTimeoutToCode001() {
        assertEquals("CN-001", SourceErrors.from(new SocketTimeoutException("read timed out")).code());
    }

    @Test
    void fromMapsUnauthorizedToCode002() {
        assertEquals("CN-002", SourceErrors.from(new SecurityException("unauthorized")).code());
    }

    @Test
    void fromMapsPermissionDeniedToCode003() {
        assertEquals("CN-003", SourceErrors.from(new SQLException("permission denied")).code());
    }

    @Test
    void fromMapsMissingTableToCode004() {
        assertEquals("CN-004", SourceErrors.from(new SQLException("Table PATIENTS not found")).code());
    }

    @Test
    void fromMapsMissingColumnToCode005() {
        assertEquals("CN-005", SourceErrors.from(new SQLException("Column X not found")).code());
    }

    @Test
    void fromMapsMissingCursorToCode006() {
        assertEquals("CN-006", SourceErrors.from(new IllegalArgumentException("游标列缺失")).code());
    }

    @Test
    void fromMapsDriverFailureToCode007() {
        assertEquals("CN-007", SourceErrors.from(new ClassNotFoundException("some.Driver")).code());
    }

    @Test
    void fromMapsCharsetFailureToCode008() {
        assertEquals("CN-008", SourceErrors.from(new IllegalArgumentException("字符集无法判定")).code());
    }

    @Test
    void sourceFailureCarriesItsDeclaredCode() {
        assertEquals("CN-009", SourceErrors.from(new SourceErrors.SourceFailure("CN-009")).code());
        assertEquals("CN-010", SourceErrors.from(new SourceErrors.SourceFailure("CN-010")).code());
    }

    @Test
    void rawFragmentNeverContainsPasswordOrHost() {
        String secret = "SuperSecret123";
        SourceEnvelope env = SourceErrors.of("CN-002",
                "jdbc:h2:tcp://10.1.2.3/db password=" + secret + " bearer token=abc");
        String visible = env.code() + env.message() + env.rawFragment();
        assertFalse(visible.contains(secret), visible);
        assertFalse(visible.contains("10.1.2.3"), visible);
        assertFalse(visible.contains("jdbc:"), visible);
        assertFalse(visible.contains("abc"), visible);
    }

    @Test
    void exceptionMessageIsNeverEchoed() {
        SQLException ex = new SQLException("连接 jdbc:h2:tcp://192.168.1.9/db password=hunter2 失败");
        SourceEnvelope env = SourceErrors.from(ex);
        String visible = env.code() + env.message() + env.rawFragment();
        assertFalse(visible.contains("hunter2"), visible);
        assertFalse(visible.contains("192.168.1.9"), visible);
        assertFalse(visible.contains("jdbc:"), visible);
        assertEquals("SQLException", env.rawFragment());
    }

    @Test
    void nullExceptionDoesNotThrow() {
        SourceEnvelope env = SourceErrors.from(null);
        assertEquals("CN-001", env.code());
    }
}
