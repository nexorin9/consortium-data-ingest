# 内部实现契约（供模块实现参考）

> 本文件是**内部开发契约**，不是用户文档。所有模块按此对齐接口，避免集成漂移。

## 构建与测试

- 项目根：`D:/Agent-CFRS4/projects/round_067_20261110_031413/consortium-data-ingest`
- JDK 21：`D:/Agent-CFRS4/.toolchain/jdk-21.0.13.1+2`
- Maven：`D:/Agent-CFRS4/.toolchain/apache-maven-3.9.16/bin/mvn.cmd`
- 编译命令（Bash，先设置环境变量）：
  ```
  export JAVA_HOME="D:/Agent-CFRS4/.toolchain/jdk-21.0.13.1+2"
  export M2="/d/Agent-CFRS4/.toolchain/apache-maven-3.9.16/bin/mvn.cmd"
  "$M2" -s /d/Agent-CFRS4/.toolchain/settings.xml -q -f "<项目根>/pom.xml" test
  ```
- **运行时零第三方依赖**：JSON/CSV/HTTP/Swing 全部 JDK 内置。仅 JUnit 5 为 test scope。
- JUnit 版本：`5.10.3`（如本地仓库缺失会自动从腾讯镜像下载，settings 已配置）。

## 包结构

```
io.chaosforge.consortium
├── Main.java               入口/CLI 分派
├── util/        Json, Csv, Errors, WorkDir, Text（已完成，勿改接口）
├── common/      Dtos（跨模块 DTO 契约，已完成，勿改接口）
├── config/      EnvSettings, Credentials, ConnectionConfig, CatalogConfig, StateStore（已完成）
├── connect/     ConnectionStore（已完成）
├── mapping/     UnifiedDictionary（已完成）, MechanicalInference, MappingAdvisor, CursorCandidate, ModelMapper, DictionaryImpact
├── source/      SourceConnector, SampleReader, SampleReaderUtil, JdbcSource, RestSource, SourceErrors
├── model/       ModelGateway, OpenAiCompatibleClient, ControlledValidator, ModelCallAudit
├── sync/        Cursor, RecordValidator, ConversionChain, IdempotencyKey, IngestClient, SyncEngine, SyncLock, BatchRegistry
├── review/      RejectReason, FailureList, RemediationExporter, AttributionEngine, DispositionHandler
├── audit/       AuditLog, MappingConfirmation, Ledger
├── obs/         StructuredLogger, ErrorCatalogView
└── ui/          Theme, BarChartPanel, CardPanel, Toast, ConfirmDialog, ViewState,
                 MainWindow, InstitutionTree, OnboardingWizard, MappingTablePanel,
                 SyncDashboard, FailureListPanel, TrayController, Scheduler
```

## 关键契约形状（`common/Dtos.java`）

所有模块**必须**使用 Dtos 内的 record 作为跨模块返回值，不要自定义形状：
- 源：`ColumnMeta`, `CheckResult`, `SourceEnvelope`, `SampleTable`, `SourceCapabilities`
- 模型：`Whitelist`, `ModelRequest`, `ModelSuggestion`, `ModelAuditEntry`
- 映射：`MappingCandidate`, `Ambiguity`, `CursorOption`, `DictionaryDelta`
- 校验：`ValidationIssue`, `ConversionChange`, `ConversionResult`, `IdempotencyKey`
- 网关：`RejectedRecord`, `IngestReceipt`, `IngestRequest`
- 同步：`SegmentResult`, `RunSummary`, `SyncOutcome`
- 归因：`FailureRow`, `Disposition`, `AttributionSource`
- 审计：`AuditEntry`, `LedgerRow`, `DailyInspection`, `LogEvent`

## 关键工具接口

- `Json.parse/Stringify/readObject/write/str/intOr/bool/objects/strings/obj/asLong/asInt`
- `Csv.parse(text, delim)` → `List<List<String>>`；`Csv.parseTable` → `Csv.Table`；`Csv.line/escape`
- `Errors.message(code)` / `Errors.get(code)` / `Errors.retryable(code)` / `Errors.all()`（错误码表）
- `WorkDir`（fromEnv/connections/runs/audit/run/inst/config/catalog/state/lock/auditFile/ledgerFile/dailyFile/batchRegistry）
- `Text.detectCharset(bytes)` → `CharsetResult`；`Text.detectDateShape/detectCodeKind/sha256/shapeOf/stripBom/truncate`
- `UnifiedDictionary.load(path)` / `loadDefault(projectDir)`；`byCode/byName/hasCode/fieldCodes/version/requireVersion/actualCounts`

## 硬规则

1. **零第三方运行时依赖**：不得 import 任何非 `java.*`/`javax.*`/本项目包的类。
2. **凭据只留内存**：不得把口令写文件、日志、异常消息、toString；字符串自检不能出现口令值。
3. **错误码**：可被用户看到的错误必须用 `Errors` 表里的码，不显示堆栈。
4. **不静默**：校验失败的行保留原值+错误码进失败清单；重复主键不折叠；空值不填默认值。
5. **确定性**：涉及文件名、输出顺序用 LinkedHashMap/排序，保证重跑逐字节一致。
6. **测试独立**：用 JUnit 5；测试产生的临时文件用 `@TempDir` 或 WorkDir 指向临时目录；不要污染发布目录。
7. **不写发布目录的运行时数据**：日志写 round 根 `logs/`（通过绝对路径），不写项目子目录。
8. **源码注释与字符串**：Java 注释里禁止出现 `\u` 后跟 4 位十六进制（会被编译器当 Unicode 转义），中文正常。
