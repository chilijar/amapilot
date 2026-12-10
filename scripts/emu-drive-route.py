#!/usr/bin/env python3
"""沿当前导航路线折线注入 GPS 位移（模拟器箭头锚定/跟随相机回归，2026-12 实战验证）。

前置：
- 模拟器已起导航且为 **GPS 模式**（`adb shell settings put global
  amapilot_force_gps_navi 1` 后发起导航；EMULATOR 模式引擎自驱无需本脚本）。
- 路线折线从 `NaviSession` 的 routepts 日志自动提取（选路提交后的最后一组
  dump = 选中路线，分段拼接去重）。**勿在运行前清 logcat**。

用法：
  python3 scripts/emu-drive-route.py            # 恒速 16.7 m/s ≈ 60km/h
  python3 scripts/emu-drive-route.py 8.0        # 恒速指定 m/s
  python3 scripts/emu-drive-route.py random     # 随机速度：目标 5~12s 重抽
                                               # 4~21 m/s（14~76km/h），±1.5 m/s² 限幅

判读（箭头锚定稳定性）：
  adb logcat -d -s CarMapDisplay | python3 scripts/arrow-analyze.py
  行驶中正确形态 = 日志基本静默（步进 <1px 不记）；偏差段 d= 列暴露，
  转弯/引擎重算/显示位吸附瞬态 2-5 帧回锚属预期。详见 AGENTS.md「箭头屏幕位探针」。
"""
import math
import random
import re
import subprocess
import sys
import time

ADB = subprocess.run(['which', 'adb'], capture_output=True, text=True).stdout.strip() \
    or __import__('os').path.expanduser('~/android-sdk/platform-tools/adb')


def dist(a, b):
    ml = (b[0] - a[0]) * 111320.0
    mg = (b[1] - a[1]) * 111320.0 * math.cos(math.radians(a[0]))
    return math.hypot(ml, mg)


# ── 1) 从 logcat 提取选中路线折线（最后一组 routepts[0..n] dump 拼接）──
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

# ── 2) 速度曲线 ──
mode = sys.argv[1] if len(sys.argv) > 1 else ''
if mode == 'random':
    random.seed()
    v = 11.0
    target = v
    next_change = time.time() + random.uniform(5, 12)

    def speed_fn():
        global v, target, next_change
        now = time.time()
        if now >= next_change:
            target = random.uniform(4.0, 21.0)
            next_change = now + random.uniform(5, 12)
            print(f'-- new target {target * 3.6:.0f} km/h', flush=True)
        v += max(-1.5, min(1.5, target - v))
        return v
else:
    V = float(mode) if mode else 16.7
    print(f'constant {V} m/s (~{V * 3.6:.0f} km/h)', flush=True)

    def speed_fn():
        return V

# ── 3) 沿折线增量推进（步长 = 当前速度 × 1s），逐秒注入 ──
# （geo fix = lng 在前；步长 << 300m/10s 跳变滤波阈值）
seg, seg_off, i = 1, 0.0, 0
while seg < len(pts):
    step = speed_fn()
    while step > 0 and seg < len(pts):
        a, b = pts[seg - 1], pts[seg]
        d = dist(a, b)
        remain = d - seg_off
        if step < remain:
            seg_off += step
            step = 0
        else:
            step -= remain
            seg += 1
            seg_off = 0.0
    if seg >= len(pts):
        break
    f = seg_off / d
    lat = a[0] + (b[0] - a[0]) * f
    lng = a[1] + (b[1] - a[1]) * f
    subprocess.run([ADB, 'emu', 'geo', 'fix', f'{lng:.6f}', f'{lat:.6f}'],
                   capture_output=True, timeout=10)
    i += 1
    if i % 20 == 0:
        print(f'step {i}: {lat:.6f},{lng:.6f}', flush=True)
    time.sleep(1.0)
print('drive done', flush=True)
