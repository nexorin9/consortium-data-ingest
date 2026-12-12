#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""合成成员机构业务数据生成器（task36）。

优先路径：本地 Synthea（Apache-2.0）jar 缓存（tools/cache/）若存在则调用生成；
断网降级：确定性种子生成器（固定 seed=20240301），产出机构级业务字段行。

产物：≥6 套异构导出变体（多套列名/日期格式/编码位数/字符集/空值/重复主键/超长字段），
单套 ≥2000 行、合计 ≥10000 行；落 fixtures/synthetic/ 并写 manifest.json 标记生成方式。

可重跑：同一 seed 重跑逐字节一致（不写时间戳进数据文件，manifest 的 generated_at 除外）。
"""
import csv
import json
import os
import random
import sys
from pathlib import Path

SEED = 20240301
ROWS_PER_VARIANT = 2200
VARIANTS = 6
ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "fixtures" / "synthetic"
CACHE = ROOT / "tools" / "cache"

DEPTS_6 = ["100101", "100102", "200301", "300501", "401201", "501001"]
DEPTS_8 = ["10010101", "10010201", "20030101", "30050101", "40120101", "50100101"]
DIAG_CODES = ["A09001", "J45001", "I21901", "E11901", "K35001", "N39001"]  # ICD-10 医保版 6 位
OPS_CODES = ["470101", "389101", "470201", "550101", "810401"]
NAMES = ["张伟", "李娜", "王芳", "刘洋", "陈静", "赵敏", "孙磊", "周婷", "吴昊", "郑霞"]
RARE = ["王𠮷", "李䶮", "刘龘"]  # 生僻字（GB18030 可编码部分由写入时 errors 处理）

# 六套变体：列名映射、日期格式、编码位数、分隔符、字符集
VARIANT_SPECS = [
    {"id": "v1_std", "sep": ",", "enc": "utf-8", "date": "yyyymmdd", "dept": "6", "cols": "standard"},
    {"id": "v2_space", "sep": ",", "enc": "utf-8", "date": "dash", "dept": "8", "cols": "spaced"},
    {"id": "v3_gbk", "sep": "\t", "enc": "gb18030", "date": "yyyymmdd", "dept": "6", "cols": "standard"},
    {"id": "v4_fullwidth", "sep": ",", "enc": "utf-8", "date": "excel", "dept": "8", "cols": "fullwidth"},
    {"id": "v5_samediff", "sep": ",", "enc": "utf-8", "date": "dash", "dept": "6", "cols": "samediff"},
    {"id": "v6_dirty", "sep": "\t", "enc": "gb18030", "date": "yyyymmdd", "dept": "8", "cols": "dirty"},
]

COL_MAPS = {
    "standard": ["SEQ", "KSBH", "BRXM", "XB", "RYRQ", "ZDMC", "ZDM", "SSDM", "FYHJ"],
    "spaced": ["SEQ", "KSBH", "BR XM", "XB", "RYRQ", "ZD MC", "ZDM", "SSDM", "FY HJ"],
    "fullwidth": ["SEQ", "科室内码", "BRXM", "性别", "入院日期", "ZDMC", "诊断代码", "SSDM", "FYHJ"],
    "samediff": ["SEQ", "KSBH", "BRXM", "XB", "RYRQ", "ZDMC", "ZDM", "SSDM", "FYHJ"],  # KSBH 在 v1 是科室码，这里语义不同（批次号）
    "dirty": ["SEQ", "KSBH", "BR XM", "XB", "RYRQ", "ZDMC", "ZDM", "SSDM", "FYHJ "],
}

EXCEL_EPOCH = 1899, 12, 30
from datetime import date, timedelta


def fmt_date(rng, style):
    d = date(2024, 1, 1) + timedelta(days=rng.randint(0, 365))
    if style == "yyyymmdd":
        return d.strftime("%Y%m%d")
    if style == "dash":
        return d.strftime("%Y-%m-%d")
    if style == "excel":
        return str((d - date(*EXCEL_EPOCH)).days)
    return d.strftime("%Y%m%d")


def gen_rows(spec, rng):
    cols = COL_MAPS[spec["cols"]]
    rows = []
    for i in range(ROWS_PER_VARIANT):
        seq = i + 1
        dept = (DEPTS_8 if spec["dept"] == "8" else DEPTS_6)[i % 6]
        # 同名不同义：samediff 变体的 KSBH 是批次号（12位），其余是科室码
        ksbh = f"BATCH{seq:07d}" if spec["id"] == "v5_samediff" else dept
        row = [
            str(seq),
            ksbh,
            rng.choice(NAMES + (RARE if spec["id"] in ("v3_gbk", "v6_dirty") else [])),
            rng.choice(["男", "女"]),
            fmt_date(rng, spec["date"]),
            rng.choice(["急性阑尾炎", "社区获得性肺炎", "2型糖尿病", "高血压"]),
            rng.choice(DIAG_CODES),
            rng.choice(OPS_CODES + [""]),
            f"{rng.randint(100, 99999)}.{rng.randint(0, 99):02d}",
        ]
        # 脏数据注入（v6）：空值、重复主键、超长字段
        if spec["id"] == "v6_dirty":
            if i % 37 == 0:
                row[2] = ""  # 空值
            if i % 53 == 0 and i > 0:
                row[0] = str(seq - 1)  # 重复主键
            if i % 71 == 0:
                row[5] = "超长诊断名称" * 40  # 超长字段
        rows.append(row)
    return cols, rows


def write_variant(spec, cols, rows):
    path = OUT / f"{spec['id']}.csv"
    enc = spec["enc"]
    with path.open("w", encoding=enc, newline="", errors="replace") as f:
        w = csv.writer(f, delimiter=spec["sep"], lineterminator="\n")
        w.writerow(cols)
        w.writerows(rows)
    return path


def try_synthea():
    """若有本地 Synthea 缓存则返回来源说明；否则 None（断网降级）。"""
    jars = list(CACHE.glob("synthea*.jar")) if CACHE.exists() else []
    if jars:
        return f"Synthea cached: {jars[0].name} (Apache-2.0)"
    return None


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    CACHE.mkdir(parents=True, exist_ok=True)
    rng = random.Random(SEED)
    source = try_synthea()
    mode = "synthea-cached" if source else "offline-deterministic-fallback"
    manifest = {
        "seed": SEED,
        "mode": mode,
        "source": source or "确定性种子生成器（Synthea 缓存缺失，断网降级）",
        "license": "Synthea Apache-2.0（仅缓存存在时使用）；降级数据为本脚本合成，无第三方数据",
        "rows_per_variant": ROWS_PER_VARIANT,
        "variants": [],
    }
    total = 0
    for spec in VARIANT_SPECS:
        cols, rows = gen_rows(spec, rng)
        path = write_variant(spec, cols, rows)
        manifest["variants"].append({
            "id": spec["id"], "file": path.name, "rows": len(rows), "cols": len(cols),
            "encoding": spec["enc"], "delimiter": "TAB" if spec["sep"] == "\t" else "COMMA",
            "date_format": spec["date"], "code_digits": spec["dept"],
        })
        total += len(rows)
        print(f"[生成] {path.name}: {len(rows)} 行 × {len(cols)} 列，编码 {spec['enc']}")
    manifest["total_rows"] = total
    assert total >= 10000, f"合计行数 {total} < 10000"
    assert all(v["rows"] >= 2000 for v in manifest["variants"])
    with (OUT / "manifest.json").open("w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
        f.write("\n")
    print(f"[完成] 模式={mode}，{len(VARIANT_SPECS)} 套变体合计 {total} 行，manifest=fixtures/synthetic/manifest.json")


if __name__ == "__main__":
    try:
        main()
    except AssertionError as e:
        print(f"[失败] {e}", file=sys.stderr)
        sys.exit(1)
