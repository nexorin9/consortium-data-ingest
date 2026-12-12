# RUNBOOK：唯一入口与实测证据

本文件记录本项目的**唯一运行入口**、输入样例、产物路径、字段核对方法，以及 doctor 自检的修复提示。
所有回显均为真实运行输出（见 `docs/runbook-e2e-output.txt`，GBK 控制台输出已转 UTF-8 保存），非手写。

## 1. 唯一入口命令

```bash
# 入口：可执行 jar（唯一入口）
java -jar target/consortium-data-ingest.jar <子命令> [参数]

# 端到端主路径（一条命令跑通：样例 → 映射 → 确认 → 同步 → 回执归因 → 整改清单）
bash scripts/e2e_demo.sh
```

一次性回归入口 `scripts/e2e_demo.sh` 会：生成确定性样例 → 构建 jar → 跑机械反推对照表 → 跑主路径 → 跑闸门断言 → 跑降级断言，任一断言不成立即以非零码退出。

### 子命令与默认参数

| 子命令 | 作用 | 关键参数（默认值） |
|---|---|---|
| `--doctor` | 运行环境体检，缺配置逐项给出错误码与修复提示 | 无 |
| `--infer-sample <文件>` | 样例编码校验 + 机械反推对照表 | `--institution DEMO_INST` / `--batch DEMO_BATCH` |
| `--e2e-demo <文件>` | 端到端主路径（含真实出站写与闸门/降级断言） | 上两项 + `--unconfirmed` / `--model-down` |
| `--version` / `--help` | 版本 / 用法 | 无 |

工作目录由 `MBH_WORKDIR` 指定，默认落系统临时目录；产物在该目录下按 `机构/批次` 分目录，互不串写。

## 2. 输入样例

`fixtures/synthetic/v1_std.csv`：2200 行 × 9 列，UTF-8，确定性种子生成（重跑逐字节一致）。
9 列为 `SEQ, KSBH, BRXM, XB, RYRQ, ZDMC, ZDM, SSDM, FYHJ`，覆盖身份证/科室码/日期/诊断码/金额等真实形态。
生成命令：`python3 scripts/generate_synthetic_data.py`（断网时自动降级为确定性合成，仍可复现）。

## 3. 真实回显（本次运行）

命令：

```bash
MBH_WORKDIR=/tmp/cdi-runbook java -jar target/consortium-data-ingest.jar \
  --e2e-demo fixtures/synthetic/v1_std.csv \
  --institution INST_E2E --batch BATCH_RUNBOOK_001
```

回显（UTF-8，脱敏后的 Idempotency-Key 保留前 12 位示意）：

```
[1] 样例导出：2200 行 × 9 列，编码 UTF-8
[2] 机械反推：9 个源列候选，字典版本 2024.1
[3] 映射建议：0 条采纳（确定性路径）
[4] 人工逐条确认：9/9 条已确认（演示人工改判路径）
[4] 三份 JSON 落盘：<workDir>/connections
[stub] 收到写出站 #1 Idempotency-Key=12bf0b900441… records=500
[stub] 收到写出站 #2 Idempotency-Key=12bf0b900441… records=500
[stub] 收到写出站 #3 Idempotency-Key=12bf0b900441… records=500
[stub] 收到写出站 #4 Idempotency-Key=12bf0b900441… records=500
[stub] 收到写出站 #5 Idempotency-Key=12bf0b900441… records=200
[5] 同步完成：完成
[6] 整改清单：<workDir>/runs/INST_E2E/BATCH_RUNBOOK_001/remediation-list.csv
=== 四组数字 ===
接收行数：2200
拒收行数：0
拒收原因类别：0
游标位置：2200
写出站调用次数：5
产物路径：<workDir>/runs/INST_E2E/BATCH_RUNBOOK_001
```

完整未脱敏回显见 `docs/runbook-e2e-output.txt`（其中 Idempotency-Key 为本次运行真实值）。

## 4. 产物路径与字段核对

产物落在 `<MBH_WORKDIR>/` 下：

| 路径 | 内容 | 核对方法 |
|---|---|---|
| `connections/<机构>.config.json` | 连接配置（驱动/凭据引用/游标列/页大小） | 凭据只留环境变量名，不含明文 |
| `connections/<机构>.catalog.json` | 已确认映射 + 游标 + 字典版本 | 映射条数=确认条数；`allConfirmed=true` 才允许写 |
| `connections/<机构>.state.json` | 接入态/同步态 + 最后游标 | 游标只保留最后一条 |
| `runs/<机构>/<批次>/<批次>-sN.json` | 每段：源行、转换、回执、拒收 | 段数=分页数；段内行数≤页大小 |
| `runs/<机构>/<批次>/remediation-list.csv` | 《接入整改清单》 | 表头为业务列名：`源行号,问题列,原值,问题类别,整改建议,处置状态` |
| `audit/audit.jsonl` | 只增审计（确认/处置/写闸门） | 逐行追加，前序条目不被改写 |
| `batch-registry.json` | 批次/段级幂等登记 | 同批次重放零写出站 |

**四组数字**含义：接收行数=成功写出行数；拒收行数=回执拒收总数；拒收原因类别=不同 `reason_code` 去重数；游标位置=最后一个连续成功位的游标值。
三数一致：读取数 = 接收数 + 拒收数（本趟 2200 = 2200 + 0）。

## 5. doctor 自检与修复提示

```bash
java -jar target/consortium-data-ingest.jar --doctor
```

逐项检查并给出可执行修复提示：

| 检查项 | 失败码 | 含义与修复 |
|---|---|---|
| 凭据位 `MBH_MEDICAL_CONSORTIUM_BASE_URL` | CN-009 | 未设置 → `export MBH_MEDICAL_CONSORTIUM_BASE_URL=https://<网关地址>` |
| 凭据位 `MBH_INGEST_TOKEN` | CN-009 | 未设置 → `export MBH_INGEST_TOKEN=<令牌>`；写入闸门保持关闭 |
| 底座网关可达性 | CN-010 / MD-001 / MD-002 | HTTP 非 2xx / 连接失败 / 超时 → 核对地址、令牌、网络 |
| 模型端点可达性 | MD-006 | 模型配置不齐 → 回落机械反推，映射标未确认、写入闸门关闭；配 `MBH_MODEL_BASE_URL` / `MBH_MODEL_API_KEY` / `MBH_MODEL_NAME` 可启用语义建议 |

自检退出码：全部通过 0，否则 1。CI 可用 `Doctor(env, false)` 关闭网络探测做离线体检。

## 6. 闸门与降级断言

```bash
# 未确认映射闸门：写出站 0，正常退出
java -jar target/consortium-data-ingest.jar --e2e-demo <样例> --institution INST_GATE --batch BATCH_GATE --unconfirmed

# 模型不可达降级：写出站 0，显式失败码 4（不静默成功）
java -jar target/consortium-data-ingest.jar --e2e-demo <样例> --institution INST_DOWN --batch BATCH_DOWN --model-down
```

两条断言均成立，且主路径与闸门/降级三条链互不污染（各自独立工作目录）。
