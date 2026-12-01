#!/usr/bin/env python3
"""LocFix 真车日志判读器（配合 FixLog 探针，adb logcat -s LocFix）。

用法：
    python3 scripts/locfix-analyze.py <log文件>... [--jump 50]

输入：logcat 原文（可多文件）。识别两类行：
    I/LocFix: <tag> fix=<lat>,<lng> dt=<n>s d=<n>m [extra]
    I/LocFix: seed provider=<p> fix=<lat>,<lng> age=<n>s

输出：
    1. 各写入方(tag)时间线摘要（条数/时间跨度/位移总量）
    2. 跳变事件（d ≥ --jump，或位移往回走）——停车回起点类回归的关键证据
    3. navi 探针（spd=/b=/rb=）速度分桶的 b(行进course) vs rb(道路朝向) 偏差统计
       ——步速 roadBearing 质量判读：低速桶大偏差 = 道路匹配差实锤
    4. seed 回放清单（谁在何时回放了多老的缓存）

纯标准库，无第三方依赖。
"""

import argparse
import math
import re
import sys
from collections import defaultdict
from dataclasses import dataclass

# logcat 行头（时间、pid、tid、级别、tag）宽松匹配；也容忍纯 "tag: msg" 粘贴行
LINE_RE = re.compile(r"(?:^\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d+\s+\d+\s+\d+\s+\w\s+)?"
                     r"LocFix\s*:\s*(?P<msg>.*)$")
FIX_RE = re.compile(r"(?P<tag>\S+)\s+fix=(?P<lat>-?[\d.]+),(?P<lng>-?[\d.]+)"
                    r"(?:\s+dt=(?P<dt>\d+)s)?(?:\s+d=(?P<d>\d+)m)?(?P<extra>.*)$")
SEED_RE = re.compile(r"seed\s+provider=(?P<provider>\S+)\s+fix=(?P<lat>-?[\d.]+),"
                     r"(?P<lng>-?[\d.]+)\s+age=(?P<age>-?\d+)s")
EXTRA_KV_RE = re.compile(r"(\w+)=(-?[\d.]+)")

WALK_MS = 2.0   # m/s，以下视为步行/静止桶
CITY_MS = 8.0   # m/s，以上视为行车桶


@dataclass
class Fix:
    line_no: int
    raw: str
    tag: str
    lat: float
    lng: float
    dt_s: int = 0
    d_m: int = 0
    extra: dict = None

    def get(self, key, default=None):
        return (self.extra or {}).get(key, default)


@dataclass
class Seed:
    line_no: int
    raw: str
    provider: str
    lat: float
    lng: float
    age_s: int


def planar_meters(lat1, lng1, lat2, lng2):
    d_lat = (lat2 - lat1) * 111_320.0
    d_lng = (lng2 - lng1) * 111_320.0 * math.cos(math.radians(lat2))
    return math.hypot(d_lat, d_lng)


def parse(paths):
    fixes, seeds = [], []
    for path in paths:
        with open(path, encoding="utf-8", errors="replace") as f:
            for i, line in enumerate(f, 1):
                m = LINE_RE.search(line.strip())
                if not m:
                    continue
                msg = m.group("msg").strip()
                sm = SEED_RE.search(msg)
                if sm:
                    seeds.append(Seed(i, line.rstrip(), sm.group("provider"),
                                      float(sm.group("lat")), float(sm.group("lng")),
                                      int(sm.group("age"))))
                    continue
                fm = FIX_RE.search(msg)
                if fm:
                    extra = {k: float(v) for k, v in EXTRA_KV_RE.findall(
                        fm.group("extra"))}
                    fixes.append(Fix(i, line.rstrip(), fm.group("tag"),
                                     float(fm.group("lat")), float(fm.group("lng")),
                                     int(fm.group("dt") or 0),
                                     int(fm.group("d") or 0), extra))
    return fixes, seeds


def fmt_deg(v):
    return f"{v:6.1f}°" if v is not None else "   --  "


def report(fixes, seeds, jump_m):
    print(f"共解析 {len(fixes)} 条 fix 记录、{len(seeds)} 条 seed 回放\n")

    # 1. 各写入方时间线摘要（位移总量按自身 dt/d 与坐标差双口径）
    by_tag = defaultdict(list)
    for f in fixes:
        by_tag[f.tag].append(f)
    print("== 写入方摘要 ==")
    for tag, items in sorted(by_tag.items()):
        span = items[-1].line_no - items[0].line_no
        total_d = sum(f.d_m for f in items)
        # 用相邻条目坐标差算净位移（跨 tag 各自首尾）
        net = planar_meters(items[0].lat, items[0].lng,
                            items[-1].lat, items[-1].lng)
        print(f"  {tag:9s} {len(items):4d} 条  报告位移Σ={total_d:7d}m  "
              f"首→末坐标净位移={net:7.0f}m  首末: ({items[0].lat:.5f},{items[0].lng:.5f})"
              f"→({items[-1].lat:.5f},{items[-1].lng:.5f})")
    print()

    # 2. 跳变/回退事件（判读「停车回起点」：看事件后坐标是否等于某个 tag 的历史坐标）
    print(f"== 跳变事件（单条 d≥{jump_m}m，或相对上一条同 tag 坐标回退）==")
    last_by_tag = {}
    hits = 0
    for f in fixes:
        key = f.tag
        prev = last_by_tag.get(key)
        last_by_tag[key] = f
        back = planar_meters(f.lat, f.lng, prev.lat, prev.lng) if prev else 0.0
        if (f.d_m >= jump_m if f.d_m else False) or (prev and back >= jump_m):
            hits += 1
            print(f"  L{f.line_no:6d} [{f.tag}] fix=({f.lat:.5f},{f.lng:.5f}) "
                  f"dt={f.dt_s}s d={f.d_m}m 回退={back:.0f}m "
                  f"{' '.join(f'{k}={v:g}' for k, v in (f.extra or {}).items())}")
    if not hits:
        print("  （无）")
    print()

    # 3. navi 探针：速度分桶 b vs rb 偏差（rb 道路朝向 vs b 行进 course）
    navi = [f for f in fixes if f.tag == "navi" and f.get("spd") is not None]
    print(f"== navi 探针 spd/b/rb（{len(navi)} 条带 spd）==")
    buckets = {"静止/步行(<2m/s)": [], "慢速(2-8m/s)": [], "行车(≥8m/s)": []}
    for f in navi:
        spd, b, rb = f.get("spd"), f.get("b"), f.get("rb")
        if b is None or rb is None or b < 0.1 or rb < 0.1:
            continue  # course 无效（静止/种子清零）不算 rb 偏差
        dev = abs((b - rb + 180) % 360 - 180)
        key = ("静止/步行(<2m/s)" if spd < WALK_MS
               else "慢速(2-8m/s)" if spd < CITY_MS else "行车(≥8m/s)")
        buckets[key].append((spd, b, rb, dev, f))
    for key, rows in buckets.items():
        if not rows:
            print(f"  {key}: 无有效样本")
            continue
        devs = sorted(r[3] for r in rows)
        med = devs[len(devs) // 2]
        big = [r for r in rows if r[3] >= 30]
        print(f"  {key}: {len(rows)} 条有效样本  |b-rb| 中位={med:.0f}°  "
              f"P90={devs[int(len(devs) * 0.9)]:.0f}°  ≥30° 占比={len(big) / len(rows):.0%}")
        for spd, b, rb, dev, f in sorted(big, key=lambda r: -r[3])[:8]:
            print(f"      L{f.line_no:6d} spd={spd:g} b={b:g} rb={rb:g} 偏差={dev:.0f}°")
    print()

    # 4. seed 回放清单
    print("== seed 回放（lastKnown 缓存，嫌疑之一）==")
    for s in seeds:
        print(f"  L{s.line_no:6d} provider={s.provider} fix=({s.lat:.5f},{s.lng:.5f}) "
              f"age={s.age_s}s")
    if not seeds:
        print("  （无）")


def main():
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("logs", nargs="+", help="logcat 文件（可多个）")
    ap.add_argument("--jump", type=float, default=50,
                    help="跳变事件位移阈值（米，默认 50）")
    args = ap.parse_args()
    fixes, seeds = parse(args.logs)
    if not fixes and not seeds:
        sys.exit("未解析到任何 LocFix 行——确认日志里有 `adb logcat -s LocFix` 的输出")
    report(fixes, seeds, args.jump)


if __name__ == "__main__":
    main()
