#!/usr/bin/env python3
"""沿当前导航路线折线注入 GPS 位移（模拟器箭头锚定/跟随相机回归，2026-12 实战验证）。

前置：
- 模拟器已起导航且为 **GPS 模式**（`adb shell settings put global
  amapilot_force_gps_navi 1` 后发起导航；EMULATOR 模式引擎自驱无需本脚本）。
- 路线折线从 `NaviSession` 的 routepts 日志自动提取（选路提交后的最后一组
  dump = 选中路线，三段拼接去重）。

用法：
  python3 scripts/emu-drive-route.py [速度m/s]     # 缺省 16.7 ≈ 60km/h

判读（箭头锚定稳定性）：
  adb logcat -s CarMapDisplay | grep 'arrow screen'
  行驶中正确形态 = 日志基本静默（步进 <1px 不记）；偏差段 d= 列暴露，
  转弯/引擎重算瞬态 2-5 帧回锚属预期。详见 AGENTS.md「箭头屏幕位探针」。
"""
import math
import re
import subprocess
import sys
import time

ADB = subprocess.run(['which', 'adb'], capture_output=True, text=True).stdout.strip() \
    or __import__('os').path.expanduser('~/android-sdk/platform-tools/adb')
V = float(sys.argv[1]) if len(sys.argv) > 1 else 16.7


def dist(a, b):
    ml = (b[0] - a[0]) * 111320.0
    mg = (b[1] - a[1]) * 111320.0 * math.cos(math.radians(a[0]))
    return math.hypot(ml, mg)


# ── 1) 从 logcat 提取选中路线折线（最后一组 routepts[0..2] dump 拼接）──
dump = subprocess.run([ADB, 'logcat', '-d', '-s', 'NaviSession'],
                      capture_output=True, text=True).stdout
segs = {}
for line in dump.splitlines():
    m = re.search(r'routepts\[(\d)\]=(.*)', line)
    if m:
        segs[int(m.group(1))] = m.group(2).strip().split(';')
if not segs:
    sys.exit('logcat 无 routepts——先在模拟器上发起导航（force_gps_navi=1 的 GPS 模式）')
pts = []
for k in sorted(segs):
    for p in segs[k]:
        p = p.strip()
        if p:
            lat, lng = p.split(',')
            pt = (float(lat), float(lng))
            if not pts or pt != pts[-1]:
                pts.append(pt)
print(f'route: {len(pts)} pts (start {pts[0]} -> end {pts[-1]})', flush=True)

# ── 2) 沿折线按步长重采样（含端点）──
resampled = [pts[0]]
acc = 0.0
for i in range(1, len(pts)):
    a, b = pts[i - 1], pts[i]
    d = dist(a, b)
    if d < 1e-9:
        continue
    t = 0.0
    while acc + (d - t) >= V:
        need = V - acc
        t += need
        f = t / d
        resampled.append((a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f))
        acc = 0.0
    acc += d - t
resampled.append(pts[-1])
print(f'{len(resampled)} steps @ {V}m/s (~{len(resampled)}s)', flush=True)

# ── 3) 逐秒注入（geo fix = lng 在前；步长 << 300m/10s 跳变滤波阈值）──
for i, (lat, lng) in enumerate(resampled):
    subprocess.run([ADB, 'emu', 'geo', 'fix', f'{lng:.6f}', f'{lat:.6f}'],
                   capture_output=True, timeout=10)
    if i % 20 == 0:
        print(f'step {i}/{len(resampled)}: {lat:.6f},{lng:.6f}', flush=True)
    time.sleep(1.0)
print('drive done', flush=True)
