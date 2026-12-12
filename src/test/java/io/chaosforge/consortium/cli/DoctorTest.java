package io.chaosforge.consortium.cli;

import static org.junit.jupiter.api.Assertions.*;

import io.chaosforge.consortium.config.EnvSettings;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** --doctor 自检测试（task4 / task3 doctor 部分）。 */
class DoctorTest {

    private PrintStream capture(ByteArrayOutputStream bos) {
        return new PrintStream(bos, true, StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("无凭据环境列出缺失项并返回非零")
    void missingCredentialsReturnNonZero() {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        EnvSettings env = new EnvSettings(Map.of());
        int code = new Doctor(env, false).report(capture(bos));
        assertEquals(1, code);
        String out = bos.toString(StandardCharsets.UTF_8);
        assertTrue(out.contains("CN-009"));
        assertTrue(out.contains("MBH_MEDICAL_CONSORTIUM_BASE_URL"));
        assertTrue(out.contains("MBH_INGEST_TOKEN"));
        assertTrue(out.contains("写入闸门保持关闭"));
    }

    @Test
    @DisplayName("凭据齐全时离线体检通过")
    void configuredEnvironmentPassesOffline() {
        Map<String, String> m = new HashMap<>();
        m.put("MBH_MEDICAL_CONSORTIUM_BASE_URL", "https://gateway.example.test");
        m.put("MBH_INGEST_TOKEN", "test-token");
        m.put("MBH_MODEL_BASE_URL", "https://model.example.test/v1");
        m.put("MBH_MODEL_API_KEY", "test-key");
        m.put("MBH_MODEL_NAME", "test-model");
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int code = new Doctor(new EnvSettings(m), false).report(capture(bos));
        assertEquals(0, code);
        // 2 个全局凭据位 + 底座网关 + 模型端点 = 4 项；离线模式下全部通过
        assertTrue(bos.toString(StandardCharsets.UTF_8).contains("4/4 通过"));
    }

    @Test
    @DisplayName("缺模型配置时给出降级提示而非崩溃")
    void missingModelGivesDegradationHint() {
        Map<String, String> m = new HashMap<>();
        m.put("MBH_MEDICAL_CONSORTIUM_BASE_URL", "https://gateway.example.test");
        m.put("MBH_INGEST_TOKEN", "test-token");
        List<Doctor.Check> checks = new Doctor(new EnvSettings(m), false).checkAll();
        assertTrue(checks.stream().anyMatch(c -> c.item().contains("模型") && !c.ok() && c.code().equals("MD-006")));
    }
}
