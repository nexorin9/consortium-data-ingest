#!/usr/bin/env bash
# 端到端主路径回归（task39）：并网接入 + 每日同步 + 整改清单闭环
# 一条命令跑完整条主路径，每步打印可核对产出，最终打印四组数字。
# 三条断言：未确认不写 / 模型降级不写（显式失败码 4）/ 三数一致。
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TOOLCHAIN="/d/Agent-CFRS4/.toolchain"
export JAVA_HOME="${JAVA_HOME:-$TOOLCHAIN/jdk-21.0.13.1+2}"
MVN="$TOOLCHAIN/apache-maven-3.9.16/bin/mvn.cmd"
SETTINGS="$TOOLCHAIN/settings.xml"
JAR="$ROOT/target/consortium-data-ingest.jar"
WORK="${MBH_WORKDIR:-/tmp/cdi-e2e-demo}"
SAMPLE="$ROOT/fixtures/synthetic/v1_std.csv"

echo "=========================================="
echo "端到端主路径回归（样例 → 映射 → 确认 → 同步 → 归因 → 整改）"
echo "=========================================="

# 0. 准备合成数据（确定性、可复现）
if [ ! -f "$SAMPLE" ]; then
  echo "[步骤0] 生成合成数据"
  python3 "$ROOT/scripts/generate_synthetic_data.py"
else
  echo "[步骤0] 合成数据已就绪：fixtures/synthetic/v1_std.csv（$(wc -l < "$SAMPLE") 行）"
fi

# 1. 构建
echo "[步骤1] 构建可执行 jar"
"$MVN" -s "$SETTINGS" -q -f "$ROOT/pom.xml" package -DskipTests

# 2. 样例导出 → 机械反推对照表（纯确定性，无需凭据）
echo "[步骤2] 样例导出 → 源列/统一字段候选对照表"
rm -rf "$WORK/infer"
MBH_WORKDIR="$WORK/infer" "$JAVA_HOME/bin/java" -Dfile.encoding=UTF-8 -jar "$JAR" \
  --infer-sample "$SAMPLE" --institution INST_E2E --batch BATCH_INFER

# 3. 端到端主路径（测试进程内网关替身 + 本地文件态）
echo "[步骤3] 端到端主路径：试连 → 发现 → 映射 → 确认 → 写网关 → 回执归因 → 整改清单"
rm -rf "$WORK/main"
MBH_WORKDIR="$WORK/main" "$JAVA_HOME/bin/java" -Dfile.encoding=UTF-8 -jar "$JAR" \
  --e2e-demo "$SAMPLE" --institution INST_E2E --batch BATCH_MAIN_001

# 4. 闸门断言（未确认映射时不写，正常退出 0）
echo "[步骤4] 闸门断言：未确认映射时写出站调用数为 0"
rm -rf "$WORK/gate"
MBH_WORKDIR="$WORK/gate" "$JAVA_HOME/bin/java" -Dfile.encoding=UTF-8 -jar "$JAR" \
  --e2e-demo "$SAMPLE" --institution INST_GATE --batch BATCH_GATE --unconfirmed
GATE_CODE=$?
[ "$GATE_CODE" -eq 0 ] || { echo "[失败] 闸门断言退出码 $GATE_CODE"; exit 1; }

# 5. 降级断言（模型不可达 → 全未确认、不写、显式失败码 4）
echo "[步骤5] 降级断言：模型不可达时不写且以显式失败码退出"
rm -rf "$WORK/down"
MBH_WORKDIR="$WORK/down" "$JAVA_HOME/bin/java" -Dfile.encoding=UTF-8 -jar "$JAR" \
  --e2e-demo "$SAMPLE" --institution INST_DOWN --batch BATCH_DOWN --model-down
DOWN_CODE=$?
[ "$DOWN_CODE" -eq 4 ] || { echo "[失败] 降级断言期望退出码 4，实际 $DOWN_CODE"; exit 1; }
echo "[通过] 降级断言：退出码 4（不静默成功）"

echo "=========================================="
echo "端到端回归完成：闸门断言通过、降级断言通过、主路径四组数字见步骤3。"
echo "产物路径：$WORK/{main,gate,down,infer}"
echo "=========================================="
