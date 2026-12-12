package io.chaosforge.consortium.util;

import java.nio.file.Path;

/**
 * 工作目录布局（state / runs / audit / connections）。凭据不落盘。
 *
 * <p>默认 {@code ~/.consortium-ingest/}，可由 {@code MBH_WORKDIR} 覆盖。
 * 所有模块通过本类取路径，避免散落硬编码相对路径。
 */
public final class WorkDir {

    private final Path root;

    public WorkDir(Path root) { this.root = root.toAbsolutePath().normalize(); }

    /** 从环境变量构造（MBH_WORKDIR 缺失时用家目录默认值）。 */
    public static WorkDir fromEnv() {
        String env = System.getenv("MBH_WORKDIR");
        Path root = (env == null || env.isBlank())
                ? Path.of(System.getProperty("user.home"), ".consortium-ingest")
                : Path.of(env);
        return new WorkDir(root);
    }

    public Path root() { return root; }
    public Path connections() { return root.resolve("connections"); }
    public Path runs() { return root.resolve("runs"); }
    public Path audit() { return root.resolve("audit"); }
    public Path logs() { return root.resolve("logs"); }

    /** 某机构某批次的运行目录。 */
    public Path run(String institutionId, String batchRef) {
        return runs().resolve(safe(institutionId)).resolve(safe(batchRef));
    }

    /** 连接三份 JSON 路径。 */
    public Path config(String institutionId) { return connections().resolve(safe(institutionId) + ".config.json"); }
    public Path catalog(String institutionId) { return connections().resolve(safe(institutionId) + ".catalog.json"); }
    public Path state(String institutionId) { return connections().resolve(safe(institutionId) + ".state.json"); }
    public Path lock(String institutionId) { return connections().resolve(safe(institutionId) + ".lock.json"); }

    public Path auditFile() { return audit().resolve("audit.jsonl"); }
    public Path ledgerFile() { return audit().resolve("ledger.jsonl"); }
    public Path dailyFile() { return audit().resolve("daily-inspection.jsonl"); }
    public Path batchRegistry() { return root.resolve("batch-registry.json"); }
    public Path lockRoot() { return root.resolve("locks"); }

    /** 防止路径穿越：只保留安全字符。 */
    public static String safe(String s) {
        if (s == null || s.isBlank()) return "_";
        return s.replaceAll("[^A-Za-z0-9_\\-.\\u4e00-\\u9fff]", "_");
    }
}
