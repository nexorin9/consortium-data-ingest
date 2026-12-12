package io.chaosforge.consortium;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 入口类命令行行为测试：确保可执行 jar 的最外层行为稳定可预期。
 */
class MainTest {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(String... args) {
        PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
        PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8);
        return new Main().run(args, outStream, errStream);
    }

    private String stdout() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String stderr() {
        return err.toString(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("无参数时打印用法并返回 0")
    void noArgsPrintsUsage() {
        assertEquals(Main.EXIT_OK, run());
        assertTrue(stdout().contains("医共体成员单位数据接入系统"));
        assertTrue(stdout().contains("--doctor"));
    }

    @Test
    @DisplayName("--version 打印版本号与 Java 版本")
    void versionPrintsVersion() {
        assertEquals(Main.EXIT_OK, run("--version"));
        assertTrue(stdout().contains(Main.VERSION));
    }

    @Test
    @DisplayName("未知命令返回用法错误码 2 且写错误流")
    void unknownCommandReturnsUsageError() {
        assertEquals(Main.EXIT_USAGE, run("--nope"));
        assertTrue(stderr().contains("未知命令"));
        assertTrue(stdout().isEmpty());
    }
}
