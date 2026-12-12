package io.chaosforge.consortium.cli;

import io.chaosforge.consortium.common.Dtos;
import io.chaosforge.consortium.mapping.MechanicalInference;
import io.chaosforge.consortium.mapping.UnifiedDictionary;
import io.chaosforge.consortium.source.SampleReader;
import io.chaosforge.consortium.util.Errors;
import io.chaosforge.consortium.util.WorkDir;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * {@code --infer-sample <file>}：读成员机构样例导出 → 机械反推 → 产出「源列 → 统一字段候选」对照表并落盘。
 *
 * <p>纯确定性路径，不调用模型端点、不需要任何凭据。对应源产品 infer_schemas.py 的机制。
 */
public final class InferSampleCommand {

    /** 执行并返回退出码。 */
    public static int run(String file, String institutionId, String batchRef,
                          Path projectDir, WorkDir workDir, PrintStream out, PrintStream err) {
        try {
            Path input = Path.of(file);
            if (!Files.isRegularFile(input)) {
                err.println("输入文件不存在：" + file + "（" + Errors.message("CN-009") + "）");
                return 2;
            }
            byte[] bytes = Files.readAllBytes(input);
            Dtos.SampleTable table = SampleReader.read(bytes);
            out.println("=== 样例导出解析 ===");
            out.println("文件：" + input.toAbsolutePath());
            out.println("编码：" + table.charsetLabel() + "（" + table.charsetConfidence() + "）");
            out.println("行数：" + table.rowCount() + "，列数：" + table.columnCount());

            UnifiedDictionary dict = UnifiedDictionary.loadDefault(projectDir);
            out.println("字典版本：" + dict.version() + "，字段数：" + dict.fields().size());

            List<Dtos.MappingCandidate> candidates = MechanicalInference.infer(table, dict);
            out.println("=== 源列 → 统一字段候选 ===");
            for (Dtos.MappingCandidate c : candidates) {
                out.printf("  %-16s → %-14s [%s] %s%n",
                        c.sourceColumn(), c.fieldCode().isEmpty() ? "(无候选)" : c.fieldCode(),
                        c.confidence(), c.basis());
            }

            Path runDir = workDir.run(institutionId, batchRef);
            Files.createDirectories(runDir);
            Path outFile = runDir.resolve("mapping-draft.csv");
            String csv = MechanicalInference.toCsv(candidates);
            Files.writeString(outFile, csv, StandardCharsets.UTF_8);
            out.println("=== 产物 ===");
            out.println("对照表：" + outFile.toAbsolutePath());
            out.println("表行数（含表头）：" + csv.lines().count() + "，源列数：" + table.columnCount());
            out.println("=== 完成（纯确定性路径，未调用模型端点）===");
            return 0;
        } catch (IllegalArgumentException e) {
            err.println("解析失败：" + e.getMessage());
            return 2;
        } catch (Exception e) {
            err.println("执行失败：" + e.getClass().getSimpleName() + "：" + e.getMessage());
            return 1;
        }
    }
}
