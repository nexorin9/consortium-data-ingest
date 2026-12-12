# 医共体数据底座接入网关 · 对接规范（正式）

> 本文件是**正式对接规范**，不是预留接口。产品代码按本规范真实出站；测试进程内的 HTTP stub 只用于验证，不构成最终对接方式。

## 1. 写入端点

```
POST {medical_consortium_base_url}/api/v1/member-institution/records
```

- `medical_consortium_base_url` 由环境变量 `MBH_MEDICAL_CONSORTIUM_BASE_URL` 注入。
- 协议：HTTPS（生产）；测试进程内 stub 用 HTTP。
- 超时：由客户端配置控制（默认 10s），可重试错误见 §6。

## 2. 请求头

| 头 | 值 | 说明 |
|---|---|---|
| `Content-Type` | `application/json; charset=utf-8` | 固定 |
| `authorization` | `bearer $MBH_INGEST_TOKEN` | 凭据从环境变量读，不落盘、不进日志 |
| `Idempotency-Key` | `sha256(institution_id\|batch_ref)` | 小写 hex；与时间戳、重试次数无关 |

`$MBH_INGEST_TOKEN` 只在进程内存；产品不提供任何把它写入文件的接口。

## 3. 请求体（body）

```json
{
  "institution_id": "<INST_ID>",
  "batch_ref": "<BATCH_REF>",
  "catalog_version": "2024.1",
  "records": [
    {"<统一字段code>": "<值>", "...": "..."}
  ]
}
```

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `institution_id` | string | 是 | 医共体分配的机构标识（权威在底座） |
| `batch_ref` | string | 是 | 本趟批次标识，同机构同批次的重放幂等 |
| `catalog_version` | string | 是 | 统一字段字典版本，随请求上行 |
| `records` | array | 是 | 已校验转换的记录数组，每项为「统一字段 code → 值」 |

- 业务主键 = 源表主键 ⊕ `institution_id`；增量游标 = 源表单调列 ⊕ 机构 ⊕ 表名。
- 只有「已投产」且映射/游标/编码逐条确认的连接才会构造本请求（写入闸门在代码路径内）。
- 校验失败、映射歧义、未确认的行不进入 `records`，进本地失败清单。

## 4. 回执（response）

```json
{
  "records_accepted": 1842,
  "records_rejected": [
    {"index": 3, "field": "ZDM", "reason_code": "CODE_DIGITS", "message": "诊断代码位数不符"}
  ],
  "next_cursor": "20240301"
}
```

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `records_accepted` | int | 是 | 本批接收行数 |
| `records_rejected` | array | 是 | 拒收明细；每项含 `index`/`field`/`reason_code`/`message` |
| `next_cursor` | string | 否 | 底座返回的建议下一游标；产品仍按「只推进到最后一个成功位」自行判定 |

## 5. reason_code 受控枚举与映射

| reason_code | 中文归因 | 可重试 | 修复建议方向 |
|---|---|---|---|
| `LENGTH_EXCEEDED` | 长度超限 | 否 | 查看原值长度与字典上限，联系成员单位改字段 |
| `TYPE_MISMATCH` | 类型不符 | 否 | 查看原值与期望类型，补转换步骤 |
| `CODE_DIGITS` | 编码位数不符 | 否 | 核对医保编码规则，补零或规整 |
| `CHARSET_ERROR` | 字符集异常 | 否 | 确认源文件编码与生僻字 |
| `REQUIRED_MISSING` | 必填缺失 | 否 | 补源列或申请豁免 |
| `DICTIONARY_MISMATCH` | 字典不匹配 | 否 | 核对字典版本与字段 code |
| 未知码 | 其他 | 否 | 归「其他」并**保留原始 message**，不丢信息、不静默吞 |

## 6. 错误语义与重试

| 情形 | 错误码 | 是否重试 |
|---|---|---|
| 连接失败 | `CN-001` | 是（指数退避） |
| 超时 | `MD-002` | 是 |
| 网关 5xx | `SY-012` | 是 |
| 网关 4xx | `SY-013` | 否 |
| 凭据缺失 | `CN-009` | 否（构造即失败，闸门关闭） |
| 记录级拒收 | 见 §5 | 否（逐行归因，不中断同批其他行） |

连接层失败 → 整趟不启动、不产生任何写出站调用；记录层拒收 → 逐行归因、不中断同批其他行；语义层（模型不可达）→ 机械反推兜底 + 全标未确认 + 闸门挡住。

## 7. 幂等与断点续跑

- 幂等键 `sha256(institution_id|batch_ref)`：同一机构同一批次重放得到同一把键；跨机构同号批次互不命中。
- 已成功批次登记 + 段级登记落 `runs/<institution_id>/<batch_ref>/`；重放已成功批次**不产生新的写出站请求**。
- 一趟分段（segment_ref = batch_ref + 段序号）；失败只重试该段，不重拉已成功段。
- 游标只推进到**最后一个连续成功位**；中间有失败段时停在该段起点之前（宁可重拉也不漏拉）。

## 8. 字段规范一致性

本规范里的字段名与代码里的序列化字段逐项一致：

| 规范字段 | 代码位置 |
|---|---|
| `institution_id` / `batch_ref` / `catalog_version` / `records` | `sync/IngestClient` 请求构造；`common/Dtos.IngestRequest` |
| `Idempotency-Key` | `sync/IdempotencyKey`（`Text.sha256`） |
| `records_accepted` / `records_rejected` / `next_cursor` | `common/Dtos.IngestReceipt` 回执解析 |
| `reason_code` | `review/RejectReason` 受控枚举 |

## 9. 对接方需准备

1. 申请只读源账号（成员机构库）与写入令牌（底座网关）。
2. 底座侧按 §5 返回 `reason_code`；未知码可用自定义值，产品侧归「其他」并保留 message。
3. 双方对齐字典版本（`catalog_version`）；字典升级按 `docs/dictionary/` 的版本文件走影响分析。
