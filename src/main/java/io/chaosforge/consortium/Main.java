package io.chaosforge.consortium;

import io.chaosforge.consortium.cli.Doctor;
import io.chaosforge.consortium.cli.E2eDemoCommand;
import io.chaosforge.consortium.cli.InferSampleCommand;
import io.chaosforge.consortium.cli.OpsCommands;
import io.chaosforge.consortium.config.EnvSettings;
import io.chaosforge.consortium.util.WorkDir;
import java.io.PrintStream;
import java.nio.file.Path;

/**
 * 程序入口：解析命令行模式 → 分派到桌面主窗口 / 运维排障子命令。
 *
 * <p>本轮交付形态是<b>桌面常驻小工具</b>：现场工程师双击即用，日常不开终端；
 * 命令行只保留为运维与排障通道（{@code --doctor} / {@code --infer-sample} /
 * {@code --headless-sync} / {@code --replay} / {@code --export-rejects} / {@code --e2e-demo}）。
 */
public final class Main {

    /** 产品版本号，与 pom.xml 的 version 保持一致。 */
    public static final String VERSION = "0.1.0";

    /** 退出码：命令执行成功。 */
    public static final int EXIT_OK = 0;

    /** 退出码：命令行用法错误（未知子命令、缺少参数）。 */
    public static final int EXIT_USAGE = 2;

    /** 包级可见，便于同包单元测试直接驱动命令行分派。 */
    Main() {
    }

    public static void main(String[] args) {
        int exitCode = new Main().run(args, System.out, System.err);
        System.exit(exitCode);
    }

    /**
     * 执行一次命令行调用。
     *
     * @param args 命令行参数
     * @param out  正常输出流
     * @param err  错误输出流
     * @return 进程退出码
     */
    public int run(String[] args, PrintStream out, PrintStream err) {
        if (args == null || args.length == 0) {
            printUsage(out);
            return EXIT_OK;
        }
        String command = args[0];
        switch (command) {
            case "-h":
            case "--help":
                printUsage(out);
                return EXIT_OK;
            case "--version":
                out.println("consortium-data-ingest " + VERSION);
                out.println("Java " + System.getProperty("java.version"));
                return EXIT_OK;
            case "--doctor":
                return new Doctor(EnvSettings.system()).report(out);
            case "--infer-sample":
                return runInferSample(args, out, err);
            case "--e2e-demo":
                return runE2eDemo(args, out, err);
            case "--headless-sync":
                return runHeadlessSync(args, out, err);
            case "--replay":
                return runReplay(args, out, err);
            case "--export-rejects":
                return runExportRejects(args, out, err);
            default:
                err.println("未知命令：" + command);
                printUsage(err);
                return EXIT_USAGE;
        }
    }

    private int runInferSample(String[] args, PrintStream out, PrintStream err) {
        String file = option(args, null);
        if (file == null) {
            err.println("用法：--infer-sample <样例文件> [--institution <机构id>] [--batch <批次>]");
            return EXIT_USAGE;
        }
        String inst = option(args, "--institution");
        String batch = option(args, "--batch");
        return InferSampleCommand.run(file,
                inst == null ? "DEMO_INST" : inst,
                batch == null ? "DEMO_BATCH" : batch,
                projectDir(), WorkDir.fromEnv(), out, err);
    }

    private int runE2eDemo(String[] args, PrintStream out, PrintStream err) {
        String file = option(args, null);
        if (file == null) {
            err.println("用法：--e2e-demo <样例文件> [--institution <机构id>] [--batch <批次>] [--unconfirmed] [--model-down]");
            return EXIT_USAGE;
        }
        String inst = option(args, "--institution");
        String batch = option(args, "--batch");
        boolean unconfirmed = hasFlag(args, "--unconfirmed");
        boolean modelDown = hasFlag(args, "--model-down");
        return E2eDemoCommand.run(file,
                inst == null ? "DEMO_INST" : inst,
                batch == null ? "DEMO_BATCH" : batch,
                projectDir(), WorkDir.fromEnv(), unconfirmed, modelDown, out, err);
    }

    private int runHeadlessSync(String[] args, PrintStream out, PrintStream err) {
        String inst = option(args, "--institution");
        String batch = option(args, "--batch") != null ? option(args, "--batch") : option(args, "--batch-ref");
        if (inst == null) {
            err.println("用法：--headless-sync --institution <机构id> [--batch <批次>]");
            return EXIT_USAGE;
        }
        return OpsCommands.headlessSync(inst, batch == null ? "HEADLESS" : batch,
                projectDir(), WorkDir.fromEnv(), out, err);
    }

    private int runReplay(String[] args, PrintStream out, PrintStream err) {
        String batch = option(args, null);
        String inst = option(args, "--institution");
        if (batch == null || inst == null) {
            err.println("用法：--replay <批次> --institution <机构id>");
            return EXIT_USAGE;
        }
        return OpsCommands.replay(inst, batch, projectDir(), WorkDir.fromEnv(), out, err);
    }

    private int runExportRejects(String[] args, PrintStream out, PrintStream err) {
        String inst = option(args, "--institution");
        String batch = option(args, "--batch") != null ? option(args, "--batch") : option(args, "--batch-ref");
        String csv = option(args, "--out");
        if (inst == null || batch == null) {
            err.println("用法：--export-rejects --institution <机构id> --batch <批次> [--out <CSV>]");
            return EXIT_USAGE;
        }
        return OpsCommands.exportRejects(inst, batch, csv, projectDir(), WorkDir.fromEnv(), out, err);
    }

    /** 取第一个位置参数（key=null）或某个 --key 的值。 */
    private static String option(String[] args, String key) {
        if (key == null) {
            for (int i = 1; i < args.length; i++) {
                if (!args[i].startsWith("--")) return args[i];
            }
            return null;
        }
        for (int i = 1; i < args.length - 1; i++) {
            if (key.equals(args[i])) return args[i + 1];
        }
        return null;
    }

    private static boolean hasFlag(String[] args, String flag) {
        for (String a : args) if (flag.equals(a)) return true;
        return false;
    }

    /** 项目目录：优先当前工作目录，否则 jar 所在目录。 */
    private static Path projectDir() {
        Path cwd = Path.of("").toAbsolutePath();
        if (FilesExists(cwd.resolve("pom.xml"))) return cwd;
        return Path.of(System.getProperty("user.dir"));
    }

    private static boolean FilesExists(Path p) { return java.nio.file.Files.isRegularFile(p); }

    private void printUsage(PrintStream out) {
        out.println("医共体成员单位数据接入系统 " + VERSION);
        out.println("桌面常驻小工具：窗口内完成成员机构接入与每日增量同步。");
        out.println();
        out.println("用法：java -jar consortium-data-ingest.jar [命令] [参数]");
        out.println();
        out.println("命令：");
        out.println("  --help              打印本用法说明");
        out.println("  --version           打印版本号");
        out.println();
        out.println("运维与排障通道（现场日常请使用桌面窗口）：");
        out.println("  --doctor            体检凭据位、底座网关与模型端点");
        out.println("  --infer-sample      读入成员机构样例导出，产出「源列 → 统一字段候选」对照表");
        out.println("  --headless-sync     无界面跑一趟同步（无人值守 / CI）");
        out.println("  --replay            重放指定批次（幂等键保证不重复写）");
        out.println("  --export-rejects    导出失败清单与《接入整改清单》");
        out.println("  --e2e-demo          端到端主路径演示（含闸门与降级断言）");
    }
}
