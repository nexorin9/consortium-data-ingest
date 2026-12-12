# 数据与回归脚本

本目录的脚本只处理**测试数据层**，不指向真实生产库，也不构成最终对接方式。产品默认启动路径不指向任何本地替身。

## 数据来源与许可证

- **首选**：Synthea（Apache-2.0）本地生成合成数据。若 `tools/cache/synthea-*.jar` 存在则优先调用；本项目不打包 Synthea jar。
- **断网降级**：`generate_synthetic_data.py` 用固定种子 `20240301` 的确定性生成器，产出机构级业务字段行（就诊、科室、诊断、收费等结构化列）。数据为本脚本合成，无第三方数据、无隐私限制。
- **H2 内存库**：仅在单元测试中充当成员机构源库的可控替身，凭证为测试值，不落盘。

生成脚本会在 `fixtures/synthetic/manifest.json` 写明本次走的是 `synthea-cached` 还是 `offline-deterministic-fallback`。

## 怎么跑

```bash
# 1. 生成全部异构变体（可重跑，固定种子，逐字节一致）
python3 scripts/generate_synthetic_data.py

# 2. 查看产物与规模
cat fixtures/synthetic/manifest.json
```

## 产物在哪

`fixtures/synthetic/` 下 ≥6 套变体 CSV，单套 ≥2,000 行、合计 ≥10,000 行，覆盖：

| 变体 | 差异点 |
|---|---|
| v1_std | UTF-8、逗号分隔、yyyyMMdd、6 位科室码 |
| v2_space | 列名含空格、yyyy-MM-dd、8 位科室码 |
| v3_gbk | GB18030、TAB 分隔、生僻字 |
| v4_fullwidth | 列名中文/全角、Excel 序列号日期、8 位码 |
| v5_samediff | `KSBH` 同名不同义（科室码 → 批次号） |
| v6_dirty | 空值、重复主键、超长字段、列名尾随空格 |

## 断网时怎么办

脚本不依赖网络：无 Synthea 缓存时自动走确定性降级，并在 manifest 标记 `offline-deterministic-fallback`。不需要人工干预，也不会因下载失败空转。

## 验收口径

- 单套变体 ≥2,000 行、合计 ≥10,000 行（脚本内断言）。
- 重跑逐字节一致（固定种子，数据文件不含时间戳）。
- 真实规模导入基准见 `docs/import-benchmark.md`（task38）。
- 映射准确率对照见 `docs/mapping-accuracy-report.md`（task37）。
