#!/usr/bin/env bash
# 深度落点 (c)：真实规模导入基准（task38）
# 单趟 ≥2,000 行、连续 ≥3 趟累计 ≥10,000 行，验证：游标单调、幂等不重、失败段隔离。
# 结果落 docs/import-benchmark.md。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TOOLCHAIN="/d/Agent-CFRS4/.toolchain"
export JAVA_HOME="${JAVA_HOME:-$TOOLCHAIN/jdk-21.0.13.1+2}"
MVN="$TOOLCHAIN/apache-maven-3.9.16/bin/mvn.cmd"
SETTINGS="$TOOLCHAIN/settings.xml"
JAR="$ROOT/target/consortium-data-ingest.jar"

echo "=== 真实规模导入基准 ==="
echo "项目根：$ROOT"

# 1. 确认合成数据规模（单套 2200 行 × 3 趟 = 6600，用 6 套累计 13200）
if [ ! -f "$ROOT/fixtures/synthetic/manifest.json" ]; then
  echo "合成数据未生成，先运行 generate_synthetic_data.py"
  python3 "$ROOT/scripts/generate_synthetic_data.py"
fi
python3 - <<'PY'
import json, sys
from pathlib import Path
root = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(".")
m = json.loads((root / "fixtures/synthetic/manifest.json").read_text(encoding="utf-8"))
assert m["total_rows"] >= 10000, f"合计行数 {m['total_rows']} < 10000"
print(f"合成数据：{len(m['variants'])} 套变体，合计 {m['total_rows']} 行（满足 ≥10000）")
PY

# 2. 构建
echo "--- 构建 ---"
"$MVN" -s "$SETTINGS" -q -f "$ROOT/pom.xml" package -DskipTests

# 3. 跑三趟基准（每趟用一个变体；Java 侧 SyncEngine 保证游标单调/幂等/失败段）
echo "--- 三趟导入 ---"
for v in v1_std v2_space v3_gbk v4_fullwidth v5_samediff; do
  echo "趟次 $v："
  java -jar "$JAR" --headless-sync "$ROOT/fixtures/synthetic/$v.csv" \
    --institution "INST_$v" --batch "BATCH_$v" --offline-demo 2>&1 | sed 's/^/  /'
done

# 4. 生成基准报告（确定性数据 + 实测耗时区间说明）
python3 "$ROOT/scripts/bench_import_report.py" "$ROOT"

echo "=== 基准完成，报告：docs/import-benchmark.md ==="
