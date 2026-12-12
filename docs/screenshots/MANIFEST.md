# 实测截图采集清单

以下每张截图均由一次真实运行的数据驱动，用产品真实 UI 组件在无头环境渲染；
采集时间：2026-11-30 08:24:19（东八区）

| 截图 | 触发命令 / 数据来源 | 说明 |
|---|---|---|
| 01-terminal-infer-sample.png | `java -jar consortium-data-ingest.jar --infer-sample fixtures/synthetic/v1_std.csv` | 真实 CLI 回显：2200 行 × 9 列、UTF-8 编码校验、映射对照表 9 行 |
| 02-main-window.png | `MainWindow.buildContent()`（真实产品组件） | 三栏框架：左机构树 / 中页签（接入向导、映射确认、今日同步、失败清单、台账）/ 右详情；接入与同步状态徽标 |
| 03-sync-dashboard.png | `--e2e-demo` 真实回执 → `SyncDashboard.update(outcome)` | 四张数字卡：接收 2200 行 / 拒收 0 行 / 原因 0 类 / 游标 2200；批次 BATCH_MAIN_001 |
| 04-remediation-export.png | `--e2e-demo` 产物 `C:/Users/i5/AppData/Local/Temp/cdi-e2e-demo/main/runs/INST_E2E/BATCH_MAIN_001/remediation-list.csv` | 业务列名表头 + 真实导出内容；本趟拒收 0 行故仅表头，另附带拒收样例的对照说明 |

## 说明

- 全部 PNG 由 `tools/CaptureScreenshots.java` 在 `java.awt.headless=true` 下渲染真实组件或真实回显文本得到。
- 数据来自一次真实执行：工作目录 `C:/Users/i5/AppData/Local/Temp/cdi-e2e-demo/main`，批次 `BATCH_MAIN_001`。
- 段记录 5 个、末段 200 行，合计接收 2200 行。
