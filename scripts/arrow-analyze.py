#!/usr/bin/env python3
"""`arrow screen:` 日志判读器：箭头屏幕位稳定性分析（仿 locfix-analyze 先例）。

用法：
  adb logcat -d -s CarMapDisplay | python3 scripts/arrow-analyze.py

统计每条样本的 (x,y) 与相对上一条的位移 d，报告：
- 样本数、位置均值/标准差、最大步进位移
- 位移分布（|d|≤2px 视为稳定采样点）
- 疑似漂移段（连续 ≥3 条 |d|>2px，启动收敛/转弯/引擎重算瞬态属预期）
"""
import re
import sys

pat = re.compile(
    r'(\d{2}-\d{2} \d{2}:\d{2}:\d{2})\.(\d{3}).*arrow screen: \((\d+),(\d+)\)(?: d=\((-?\d+),(-?\d+)\))?')
rows = []
for line in sys.stdin:
    m = pat.search(line)
    if m:
        ts = m.group(1) + '.' + m.group(2)
        rows.append((ts, int(m.group(3)), int(m.group(4))))

if not rows:
    print('no arrow screen samples')
    sys.exit(0)

print(f'samples: {len(rows)}  first: {rows[0][1:]}  last: {rows[-1][1:]}')
xs = [r[1] for r in rows]
ys = [r[2] for r in rows]
n = len(rows)
mx = sum(xs) / n
my = sum(ys) / n
sx = (sum((x - mx) ** 2 for x in xs) / n) ** 0.5
sy = (sum((y - my) ** 2 for y in ys) / n) ** 0.5
print(f'mean=({mx:.1f},{my:.1f})  std=({sx:.1f},{sy:.1f})')

mx_d = 0
for i in range(1, n):
    dx, dy = xs[i] - xs[i - 1], ys[i] - ys[i - 1]
    mx_d = max(mx_d, (dx * dx + dy * dy) ** 0.5)
print(f'max step displacement: {mx_d:.1f}px')

stable = 0
drift = []
run = []
for i in range(1, n):
    dx, dy = xs[i] - xs[i - 1], ys[i] - ys[i - 1]
    d = (dx * dx + dy * dy) ** 0.5
    if d <= 2.0:
        stable += 1
        if len(run) >= 3:
            drift.append(run)
        run = []
    else:
        run.append((rows[i][0], f'({xs[i]},{ys[i]})', f'd=({dx},{dy})'))
if len(run) >= 3:
    drift.append(run)
print(f'stable steps (|d|<=2px): {stable}/{n-1} = {stable/(n-1)*100:.0f}%')
if drift:
    print('drift runs (>=3 consecutive |d|>2px):')
    for r in drift:
        print('  ', ' -> '.join(f'{t} {p} {d}' for t, p, d in r[:6]),
              '...' if len(r) > 6 else '')
else:
    print('no drift runs')
