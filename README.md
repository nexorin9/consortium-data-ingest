# 医共体成员单位数据接入系统

> 成员机构一份样例导出丢进窗口，当场拿到「哪一列对应哪个统一字段、增量游标取哪一列、哪几列要转格式」的对照表；逐条确认后，每天早上按游标增量读、校验转换、写进医共体数据底座，跑完给出「接收 N 行 / 拒收 M 行 / 拒收原因 K 类 / 游标位置」四组数字，和一份可直接发给成员单位的《接入整改清单》。

面向医共体信息科数据工程师的**桌面常驻小工具**（Java 21 + Swing + 系统托盘）：并网当天做一次接入，此后每天定点同步；模型给建议、人逐条拍板，写入闸门只认「已确认」。

---

## 适用场景 / 目标岗位

| 岗位 | 什么时候用 | 得到什么 |
|------|------------|----------|
| 医共体信息科数据工程师 | 成员机构新系统并网当天，接第一家机构 | 一张「源列 → 统一字段」对照表，含增量游标建议与格式转换项，逐条确认后连接即固化 |
| 医共体信息科数据工程师 | 每天早上那趟同步跑完后 | 四组数字：接收行数、拒收行数、拒收原因类别数、游标位置；点开拒收能看到具体哪一列哪一行出的问题 |
| 医共体信息科主管 / 运维 | 映射确认时 / 现场排障时 | 逐条确认/驳回留痕（谁、何时、哪列、是否采纳模型建议）；命令行体检与批次重放查重复写入 |
| 成员单位信息科 | 收到《接入整改清单》时 | 每行一个可执行整改项：哪一列、什么问题、改成什么样，能直接照着改源侧配置 |

---

## 能力要点

- **接入当天一次说清映射**：样例文件拖进窗口，直接得到「这列对应哪个统一字段、游标取哪列、哪几列转格式」的对照表。
- **模型给建议，人拍板**：模型只判别「同一列名在 A 院是科室码、在 B 院是批次号」这类值形态语义；映射/游标/转换三项都要人逐条确认，确认前一个字节都不写进底座。一对多、多对一、同名跨机构语义不同、置信并列四种歧义一律拒绝自动取一。
- **每天那趟跑完，四组数字当场可见**：接收/拒收/原因类别/游标位置；拒收原因分布用自绘横条一屏看完。拒收归因成「这列超长，按字典上限截到多少位」这类带修复动作的整改项，导出 CSV 直接发成员单位。
- **重跑不重写**：同批次重放不产生第二次写入，失败页只补那段、不回头重拉成功段；游标只前进不回退，宁可重拉也不漏拉。

---

## 快速开始

### 依赖

| 项 | 版本要求 | 说明 |
|----|----------|------|
| JDK | ≥ 21 | 编译与运行统一用 `--release 21` |
| Maven | ≥ 3.8 | 仅构建期需要，打包给科室时不需要 |
| 操作系统 | Windows / macOS / Linux 桌面 | 桌面常驻形态需要图形环境；纯命令行排障通道可在无图形环境使用 |

运行时**零第三方依赖**：JSON/CSV 解析、HTTP 出站、界面均用 JDK 内置能力。

### 安装

```bash
git clone <REPO_URL> consortium-data-ingest && cd consortium-data-ingest
mvn -q package                          # 产物在 target/
java -jar target/consortium-data-ingest.jar
```

启动后是三栏工作台：左栏机构树、中栏页签、右栏详情；关窗不退进程，留托盘按天自动跑。

### 配置

凭据一律走**进程环境变量**，不读 `.env` 文件、不把口令写进磁盘；复制 `.env.example` 填写后由 shell 导出：

```bash
cp .env.example .env   # 仓库仅占位清单，无真实值；填写后由 shell 导出到进程环境
export MBH_INST_A_DB_URL='jdbc:postgresql://<HOST>:<PORT>/<DATABASE>'
export MBH_INST_A_DB_DRIVER='org.postgresql.Driver' MBH_INST_A_DB_USER='<READONLY_USER>' MBH_INST_A_DB_PASSWORD='<PLACEHOLDER>'
export MBH_MEDICAL_CONSORTIUM_BASE_URL='https://<CONSORTIUM_HOST>/api' MBH_INGEST_TOKEN='<PLACEHOLDER>'
export MBH_MODEL_BASE_URL='https://<MODEL_HOST>/v1' MBH_MODEL_API_KEY='<PLACEHOLDER>' MBH_MODEL_NAME='<MODEL_NAME>'
java -jar target/consortium-data-ingest.jar --doctor
```

### 构建与验证

```bash
mvn -q test && mvn -q package
ls -l target/consortium-data-ingest.jar
unzip -p target/consortium-data-ingest.jar META-INF/MANIFEST.MF | grep Main-Class
```

### 主命令速查

```bash
java -jar target/consortium-data-ingest.jar                       # 桌面常驻小工具（现场日常入口）
java -jar target/consortium-data-ingest.jar --doctor              # 体检：凭据位/网关/模型端点
java -jar target/consortium-data-ingest.jar --infer-sample <CSV>  # 样例导出 → 对照表（确定性）
java -jar target/consortium-data-ingest.jar --headless-sync --institution <INST_ID>
java -jar target/consortium-data-ingest.jar --replay <BATCH_REF>
java -jar target/consortium-data-ingest.jar --export-rejects --institution <INST_ID>
```

---

## 命令 / API / 配置说明

### 关键配置项

| 配置项 | 默认值 | 说明 |
|--------|--------|------|
| `MBH_<INST>_DB_URL` | 无（必填） | 成员机构业务库 JDBC 地址；机构短码如 `INST_A` |
| `MBH_<INST>_DB_DRIVER` | 无（必填） | JDBC 驱动类名，决定连接超时分支与连接参数 |
| `MBH_<INST>_DB_USER` | 无（必填） | **只读账号**，仅 SELECT 权限 |
| `MBH_<INST>_DB_PASSWORD` | 无（必填） | 只留进程内存，不落盘、不进日志、不进异常消息 |
| `MBH_MEMBER_API_BASE_URL` / `_TOKEN` | 无（可选） | 成员机构 REST 备源地址与令牌（`authorization: bearer`），用于导出 schema |
| `MBH_MEDICAL_CONSORTIUM_BASE_URL` | 无（必填） | 医共体数据底座接入网关地址 |
| `MBH_INGEST_TOKEN` | 无（必填） | 网关写令牌；缺失时写入闸门保持关闭，窗口显红 |
| `MBH_MODEL_BASE_URL` / `_API_KEY` / `_NAME` | 无（可选） | OpenAI-compatible 端点/令牌/模型名；缺这组降级为机械反推；换服务只改 URL 与 NAME |
| `MBH_MODEL_TIMEOUT_MS` / `_MAX_RETRIES` / `_TEMPERATURE` | `30000` / `2` / `0` | 超时、重试（仅连接失败与 5xx，4xx 不重试）、温度（默认 0 保证可复现） |
| `MBH_WORK_DIR` | `~/.consortium-ingest/` | 连接配置、趟次记录与审计的存放目录；凭据不在此目录 |

### CLI 子命令 / 接口端点

| 命令或路径 | 用途 | 关键参数 |
|------------|------|----------|
| `java -jar …jar` | 启动桌面常驻小工具（主窗口 + 系统托盘 + 每日调度） | 无 |
| `--doctor` | 体检凭据位齐否、底座网关可达否、模型端点可达否 | 无；有缺失项时返回非零并列出缺失变量名 |
| `--infer-sample <file>` | 读入脱敏样例导出，产出「源列 → 统一字段候选」对照表并落盘 | 文件路径；纯确定性路径，不调模型 |
| `--headless-sync` | 无界面跑一趟同步 | `--institution <INST_ID>`、`--batch-ref <BATCH_REF>` |
| `--replay <BATCH_REF>` | 重放指定批次 | `--institution <INST_ID>`；已成功批次不产生第二次写入 |
| `--export-rejects` | 导出失败清单与《接入整改清单》 | `--institution <INST_ID>`、`--batch-ref <BATCH_REF>`、`--out <CSV 路径>` |
| `GET {member_api_base_url}/api/v1/export-schema?dataset=…` | 成员机构 REST 备源，取数据集列名与样例值（**读**） | 头 `authorization: bearer $MBH_MEMBER_API_TOKEN` |
| `POST {medical_consortium_base_url}/api/v1/member-institution/records` | 写医共体数据底座接入网关（**写**） | 头 `authorization: bearer $MBH_INGEST_TOKEN`；头 `Idempotency-Key: sha256(institution_id\|batch_ref)` |
| JDBC `SELECT` | 按游标分页读成员机构源表（**读**，只读账号） | `SELECT <已确认源列> FROM <已确认源表> WHERE <游标列> > ? ORDER BY <游标列>`，分页 `LIMIT/OFFSET` |

### 错误与降级

| 场景 | 表现 | 处理方式 |
|------|------|----------|
| 凭据位缺失 | 窗口「写入不可用」显红，`--doctor` 列出缺失变量名并返回非零 | 写入闸门保持关闭；同步不产生任何出站写调用 |
| 模型端点不可达 / 超时 | 映射全部标「未确认」，窗口显红「模型不可用，映射未确认」 | 回落到机械反推（只认列名 + 基础类型），全部标未确认；**写入闸门保持关闭，游标不前移** |
| 源库连接超时 / 只读权限不足 / 源表不存在 | 显式错误码 + 具体对象名 + 建议排查顺序 | 整趟不启动，不产生任何写出站调用；只读账号可用时给出「只读账号可用」而非笼统报错 |
| 网关回执出现未知 `reason_code` | 归入「其他」类别 | 保留原始 message，不丢信息、不静默吞 |
| 同一批次被跑第二次 | 运行摘要标注「该批次已成功，跳过」 | 不产生任何新的出站写调用 |
| 同一机构同时点两次同步 | 第二个提示「该机构正在同步（批次 <BATCH_REF>）」 | 进程内锁 + 锁文件跨窗口可见；不排队、不并行 |
| 字符集无法判定 | 映射对照表标注「字符集无法判定」 | 提示人工核对列名是否乱码；不做猜测性解码 |

### 对接现有系统

| 对端 | 方向 | 协议 | 凭据来源 | 字段规范 |
|------|------|------|----------|----------|
| 成员机构业务库 | 读 | JDBC（`java.sql`），按驱动类名分支设连接超时，只读账号 | `MBH_<INST>_DB_URL` / `_DRIVER` / `_USER` / `_PASSWORD` | `SELECT <源列> FROM <源表> WHERE <游标列> > ? ORDER BY <游标列>`，分页 `LIMIT/OFFSET`；代码路径内不拼任何写语句 |
| 成员机构 REST 备源 | 读 | HTTPS GET | `MBH_MEMBER_API_TOKEN` | `GET {member_api_base_url}/api/v1/export-schema?dataset=…` → `{dataset, streams:[{name, columns:[{name, sample_values}]}]}` |
| 医共体数据底座接入网关 | 写 | HTTPS POST | `MBH_INGEST_TOKEN` | 请求体 `institution_id` / `batch_ref` / `catalog_version` / `records`；回执 `{records_accepted, records_rejected:[{index, field, reason_code, message}], next_cursor}` |

正式对接规范见 `docs/gateway-contract.md`（字段名/类型/必填性/幂等语义/错误码/示例报文），与代码序列化逐项一致。**脱敏替身只在测试数据层**（样例文件、H2 内存库、进程内 HTTP stub）；默认启动不指向替身，凭据缺失时窗口显红「写入不可用」，不静默改本地文件假装成功。

---

## 典型场景

### 场景 1：成员机构新系统并网当天做一次接入

1. 成员单位信息科给一份样例导出（CSV/TSV，列名原文不改名）。
2. 工程师把文件丢进窗口，第 1 页试连、第 2 页拉表与列。
3. 第 3 页出对照表：模型建议字段对应、游标候选（带单调性/非空率/唯一率排序依据）、格式转换项；逐条确认，歧义行单独裁决。
4. 第 4 页「投产」固化三份连接 JSON（配置/映射/游标状态），状态置为「已投产」。

```bash
java -jar target/consortium-data-ingest.jar --doctor
java -jar target/consortium-data-ingest.jar --infer-sample <SAMPLE_CSV>
# 产物：runs/<INST_ID>/<BATCH_REF>/mapping-draft.csv
```

### 场景 2：每天早上看同步结果与失败清单

1. 07:00 定时触发一趟同步，工具在托盘常驻。
2. 跑完弹出气泡：「接收 N 行 / 拒收 M 行 / 原因 K 类 / 游标位置」，并给「打开失败清单」入口。
3. 工程师打开今日同步页，四张数字卡在顶部、拒收原因横条在下方；点行展开右侧抽屉：规则还是模型归因、受控校验结论、网关原始 message。

```bash
java -jar target/consortium-data-ingest.jar --export-rejects --institution <INST_ID> --out ./rejects.csv
java -jar target/consortium-data-ingest.jar --replay <BATCH_REF> --institution <INST_ID>
```

### 场景 3：成员单位收整改清单后整改

1. 工程师点「导出《接入整改清单》」，得到业务列名（非内部字段名）的 CSV。
2. 清单每行一个可执行整改项：哪一列、什么问题、改成什么样。
3. 成员单位改完源侧配置，第二天自然重取；失败行可选「修正后重试」，只重跑失败段。

```bash
java -jar target/consortium-data-ingest.jar --export-rejects --institution <INST_ID> --out ./接入整改清单.csv
```

---

## 输出样例

### 映射对照表（`runs/<INST_ID>/<BATCH_REF>/mapping-draft.csv`）

源列名原样显示（不 trim、不改名），一行一个源列，标出候选、置信、游标与依据：

| 源列 | 样例值 | 统一字段候选 | 置信 | 游标候选 | 依据 |
|------|--------|--------------|------|----------|------|
| `<SOURCE_COLUMN_1>` | `<SAMPLE_VALUE_1>` | `<FIELD_CODE_1>` | 高 | 是 | 样例值形态 + 字典定义 |
| `<SOURCE_COLUMN_2>` | `<SAMPLE_VALUE_2>` | `<FIELD_CODE_2>` | 中 | 否 | 字典分词模糊匹配 |
| `<SOURCE_COLUMN_3>` | `<SAMPLE_VALUE_3>` | （待人工裁决） | — | 否 | 一对多歧义，需人工选 |

### 每日同步四组数字

跑完一趟后窗口与托盘气泡给出同一组数字：

```
接收行数：2000
拒收行数：37
拒收原因类别数：3
游标位置：<SOURCE_COLUMN> = <CURSOR_VALUE>
```

### 失败清单与《接入整改清单》

失败清单每行五要素（源行号/列名/源值/归因类别/修复建议），《接入整改清单》换成业务列名：

| 序号 | 数据来源 | 问题列 | 问题描述 | 需要怎么改 |
|------|----------|--------|----------|------------|
| 1 | `<INST_ID>` | `<SOURCE_COLUMN>` | 长度超出统一字段上限 | 按字典上限调整为 `<MAX_LENGTH>` 位 |
| 2 | `<INST_ID>` | `<SOURCE_COLUMN>` | 编码位数与字典不符 | 按编码位数规则改为 `<EXPECTED_DIGITS>` 位 |

---

## 概念 / 实测对照

### 视觉目标

结构化视觉目标卡落在 [`docs/concepts/visual-target.md`](docs/concepts/visual-target.md)，含三个状态：**起始态**（空机构树 + 「尚未接入机构，点此开始接入」空态）、**首个可用瞬间**（对照表出现、逐条确认可点）、**成形态**（今日同步页四张数字卡 + 拒收原因横条 + 失败清单抽屉）。视觉语言：白底卡片、8px 栅格、表格行高 32px、中文系统字体栈、数字等宽右对齐；主色与 success/warning/danger/info 语义色集中在设计 token 里管理，界面不出现裸色值。本环境无图像生成能力，故只提供结构化卡、不伪造概念图。

### 实测证据

真实运行截图落在 `docs/screenshots/`（真实终端会话、主窗口渲染、今日同步页四张数字卡、导出产物片段），由真实运行采集，不使用设计稿或概念图冒充。

> **诚实标注**：上方是视觉目标，下方是真实实测截图。目标与实现在视觉上**必然有差距**，以实测截图为准；不生成「事后效果图」来抹平差距。

| 截图 | 触发命令 / 数据来源 | 实测内容 |
|------|---------------------|----------|
| ![真实终端会话](docs/screenshots/01-terminal-infer-sample.png) | `--infer-sample fixtures/synthetic/v1_std.csv` | 2200 行 × 9 列、UTF-8 校验、映射对照表 9 行 |
| ![主窗口三栏与向导](docs/screenshots/02-main-window.png) | `MainWindow.buildContent()` | 三栏框架 + 五页签 + 接入/同步状态徽标 + 空态 |
| ![今日同步四张数字卡](docs/screenshots/03-sync-dashboard.png) | `--e2e-demo` 真实回执 → `SyncDashboard.update` | 接收 2200 / 拒收 0 / 原因 0 类 / 游标 2200，批次 BATCH_MAIN_001 |
| ![整改清单导出片段](docs/screenshots/04-remediation-export.png) | `--e2e-demo` 产物 `remediation-list.csv` | 业务列名表头 + 真实导出内容 |

采集清单与触发命令见 [`docs/screenshots/MANIFEST.md`](docs/screenshots/MANIFEST.md)；完整回显见 [`docs/RUNBOOK.md`](docs/RUNBOOK.md)。

---

## 架构与数据流

```
 成员机构样例导出 CSV/TSV              成员机构业务库 / REST 备源
     (UTF-8 / GB18030)                   (只读账号 · JDBC / HTTPS)
                └────────────┬──────────────────────────┘
                             ▼
             ┌───────────────────────────────────┐
             │ source 源接入                     │ 字符集判定→列枚举→游标分页读
             │ SampleReader/JdbcSource/RestSource│ (列名原文不改名，值原样读入)
             └──────────────┬────────────────────┘
                            ▼
             ┌───────────────────────────────────┐
             │ mapping 映射                      │ 机械反推兜底 ┐ 模型语义映射 ┴ 受控枚举校验
             │ 统一字段字典 + 候选 + 歧义拒绝     │
             └──────────────┬────────────────────┘
                            ▼
             ┌───────────────────────────────────┐
             │ 人工逐条确认闸门（写在代码路径内） │ 映射/游标/转换逐条确认，未确认→不写入
             └──────────────┬────────────────────┘
                            ▼
             ┌───────────────────────────────────┐
             │ sync 同步                         │ 游标单调→校验→转换链折叠
             │ 幂等键 + 出站写                   │ sha256(institution_id|batch_ref)
             └──────────────┬────────────────────┘
                            ▼
    医共体数据底座接入网关 · POST member-institution/records
                            │
             ┌──────────────┴────────────────────┐
             ▼                                   ▼
   ┌────────────────────────┐     ┌──────────────────────────┐
   │ review 归因            │     │ audit 只增不改留痕        │
   │ 受控原因枚举/失败清单  │     │ audit.jsonl + 接入台账     │
   │ 《接入整改清单》导出   │     └──────────────────────────┘
   └───────────┬────────────┘
               ▼
     成员单位可执行整改项（CSV）
```

### 关键不变量

- **幂等键**：`sha256(institution_id|batch_ref)`，与时间戳、重试次数无关；同批次重放不产生第二次写入。**游标单调**：只允许前进，回退报错；只推进到最后连续成功位，失败段之前的行宁可重拉也不漏拉。
- **状态校验**：接入 6 态（待接入→试连通过→映射待确认→映射已确认→已投产→已停用）与同步 4 态的合法迁移表显式声明，非法迁移拒绝并给出当前态/目标态。**闸门在代码里**：未投产或映射未逐条确认时写入路径本身拒绝，不依赖界面按钮。
- **失败不静默改数据**：校验失败行带错误码、原值、列名、行号进失败清单；不折叠重复行、不截断超长字段、不把空值写成 0 或空串。
- **模型不可推进状态**：模型输出一律是建议；端点不可达回落机械反推并全部标「未确认」，闸门保持关闭、游标不前移。

---

## 安全与合规边界

- 只处理**机构级业务字段与编码**，不落患者可识别明细；不产生诊断或治疗建议，不自动签名或代签。
- 成员机构源库只用**只读账号**；产品代码路径内不拼任何写语句（`INSERT`/`UPDATE`/`DELETE`/DDL 一律不进入 SQL）。
- 凭据只留进程内存：不落盘、不进日志、不进异常消息、不进审计文件；磁盘上搜不到口令明文。
- 模型只见受限句柄（源列名、样例值样本、统一字段定义、字典版本、枚举白名单），拿不到口令、主机地址与患者明细；输出是建议不是结论，未经人工确认不落配置、不写入、不推进业务状态。

---

## 验收与自检

| 验收项 | 命令 | 期望结果 |
|--------|------|----------|
| 打包产出可执行 jar | `mvn -q package` | `target/consortium-data-ingest.jar` 存在，清单含 `Main-Class` |
| 单元测试通过 / 入口可用 | `mvn -q test` / `--version` | 全部测试通过、无失败；打印版本号与 Java 版本 |
| 凭据缺失被显式报出 | `java -jar target/consortium-data-ingest.jar --doctor` | 列出缺失环境变量名，返回非零退出码 |
| 样例导出可出对照表 | `java -jar target/consortium-data-ingest.jar --infer-sample <SAMPLE_CSV>` | 生成 `mapping-draft.csv`，行数 = 源列数 |
| 磁盘无口令明文 | `grep -riE 'password\|token' consortium-data-ingest --include='*.json'` | 除 `.env.example` 占位符外无真实值 |
| 关注区块与二维码在位 | `test -f consortium-data-ingest/qrcode.jpg && grep -q '## 关注我们' consortium-data-ingest/README.md` | 两条命令均返回 0 |

---

## 项目结构

```
consortium-data-ingest/
├── pom.xml                       # Java 21 + 可执行 jar 打包（Main-Class=io.chaosforge.consortium.Main）+ JUnit 5
├── README.md                     # 本文件：产品说明书（面向医院岗位人员）
├── qrcode.jpg                    # 关注区块用公众号二维码（从 round 根复制，.gitignore 不排除）
├── .env.example                  # 全部凭据位与模型配置占位清单（无任何真实值）
├── .gitignore                    # 排除 .env / target / logs / data / 缓存等运行时文件
├── scripts/                      # 运维与验收脚本目录（数据生成、导入基准、端到端回归）
├── docs/
│   ├── concepts/                 # 视觉目标卡（结构化，不伪造图片）
│   ├── screenshots/              # 真实运行截图（真实终端会话 / 界面渲染 / 导出产物片段）
│   ├── gateway-contract.md       # 底座接入网关请求与回执的正式对接规范
│   ├── mapping-accuracy-report.md# 模型 vs 机械基线的映射准确率对照结果
│   ├── import-benchmark.md       # 真实规模导入基准（游标 / 幂等 / 失败段隔离）
│   └── dictionary/               # 版本化统一字段字典（settlement-list-<version>.json）
└── src/
    ├── main/java/io/chaosforge/consortium/
    │   ├── Main.java             # 入口：解析命令行模式 → 桌面主窗口 / 运维排障子命令
    │   ├── config/               # 环境变量凭据解析（只留进程内存）
    │   ├── connect/              # 一条连接的三份 JSON（配置 / 字段映射 / 游标状态）
    │   ├── source/               # 源接入：样例解析、字符集判定、JDBC 直连、REST 备源
    │   ├── mapping/              # 映射：机械反推兜底、模型语义映射、游标候选、歧义拒绝、统一字段字典
    │   ├── model/                # 单一 OpenAI-compatible 模型网关：受控输出校验、调用审计、不可达降级
    │   ├── sync/                 # 同步：游标、校验、转换链、幂等键、趟次编排、出站写
    │   ├── review/               # 归因：受控原因枚举、失败清单、《接入整改清单》导出
    │   ├── audit/                # 台账与只增不改审计
    │   └── ui/                   # 桌面形态：三栏主窗口、接入向导、今日同步页、托盘与调度
    └── test/java/io/chaosforge/consortium/
        └── ...                   # 单测 + 测试数据层（样例导出、H2 源库、进程内 HTTP stub）
```

---

## License

MIT

---

## 关注我们

欢迎扫码关注公众号，获取项目更新与交流加群：

![关注我们](qrcode.jpg)