#!/usr/bin/env python
"""W1 板块统计探针（决策0029 §四）：与 MacroTerrain.java 逐位一致的 Python 镜像。

用法: python tools/plate_stats.py [seed]     默认 seed=2115
输出: 全周期陆地占比、7大板块面积合计、出生窗占比、板块表、概览图
      (run/wegener-maps/overview-period-s{seed}.png)
标定记录: 见 docs/STATUS.md W1 校准数据；本脚本为 PARAMETERS 原型标定类的日志来源。
镜像简化(与 Java 有 ±1% 级偏差): 无板内起伏、洋脊顶/走滑取均值近似。
"""
import sys, math
import numpy as np
from PIL import Image

SEED = int(sys.argv[1]) if len(sys.argv) > 1 else 2115
PERIOD, CELL, CELLS, PLATES, MAJORS = 24000, 1500, 16, 48, 7
CMINOR, WMIN, WMAX, SEA = 12, 0.15, 0.40, 63
MASK = (1 << 64) - 1
K1, K2, K3 = 0x9E3779B97F4A7C15, 0xBF58476D1CE4E5B9, 0x94D049BB133111EB

def mix(a, b):
    h = (a * K1 + b) & MASK
    h ^= h >> 30; h = (h * K2) & MASK
    h ^= h >> 27; h = (h * K3) & MASK
    return (h ^ (h >> 31)) & MASK

def hash01(seed, a, b):
    return ((mix(mix(seed, a), b)) >> 11) * (1.0 / (1 << 53))

order = list(range(CELLS * CELLS))
for i in range(len(order) - 1, 0, -1):
    j = int(hash01(SEED, 1000, i) * (i + 1))
    order[i], order[j] = order[j], order[i]

plates = []
for k in range(PLATES):
    idx = order[k]; ci, cj = idx % CELLS, idx // CELLS
    sx = ci * CELL + CELL * 0.5 + (hash01(SEED, 2000, k) - 0.5) * 0.8 * CELL
    sz = cj * CELL + CELL * 0.5 + (hash01(SEED, 3000, k) - 0.5) * 0.8 * CELL
    w = 1.0 if k < MAJORS else WMIN + (WMAX - WMIN) * hash01(SEED, 4000, k)
    cont = (k < 3) if k < MAJORS else hash01(SEED, 5000, k) < CMINOR / (PLATES - MAJORS)
    base = (66 + 14 * hash01(SEED, 6000, k)) if cont else (-36 - 12 * hash01(SEED, 6000, k))
    plates.append((k, sx, sz, w, cont, base, k < MAJORS))

N = 600
coords = (np.arange(N) + 0.5) * (PERIOD / N)
X, Z = np.meshgrid(coords, coords)
scores = np.empty((PLATES, N, N))
for k, sx, sz, w, *_ in plates:
    dx = X - sx; dx -= PERIOD * np.round(dx / PERIOD)
    dz = Z - sz; dz -= PERIOD * np.round(dz / PERIOD)
    scores[k] = np.sqrt(dx * dx + dz * dz) / w
best = np.argmin(scores, axis=0)
srt = np.sort(scores, axis=0)
s1, s2 = srt[0], srt[1]
second = np.argsort(scores, axis=0)[1]

def bump(t, c, w):
    d = np.abs(t - c); return np.where(d >= w, 0.0, 1.0 - d / w)

t = np.minimum(1.0, (s2 - s1) / 300.0)
bases = np.array([p[5] for p in plates])
h = bases[best] * (1 - 0.5 * (1 - t)) + bases[second] * (0.5 * (1 - t))
relief = np.zeros_like(h)
pk = np.zeros((PLATES, PLATES), int); ph = np.zeros((PLATES, PLATES))
for a in plates:
    for b in plates:
        if a[0] == b[0]: continue
        pair = mix(a[0], b[0]) if a[0] < b[0] else mix(b[0], a[0])
        kind = 0 if (a[4] and b[4]) else (2 if (not a[4] and not b[4]) else 1)
        if hash01(SEED, pair, 7000) < 0.15: kind = 3
        pk[a[0], b[0]] = kind
        ph[a[0], b[0]] = {0: 150 + 130*hash01(SEED, pair, 7100),
                          1: -(30+30*hash01(SEED, pair, 7200)) if not a[4] else 80+70*hash01(SEED, pair, 7300),
                          2: 52.5, 3: 14.0}[kind]
kind = pk[best, second]; amp = ph[best, second]
m = kind == 0; relief[m] = amp[m] * bump(t, .25, .25)[m]
m = kind == 1; relief[m] = amp[m] * (np.where(amp < 0, bump(t, .05, .15), bump(t, .35, .25)))[m]
m = kind == 2; relief[m] = (52.5 - h[m]) * bump(t, 0.0, .5)[m]
m = kind == 3; relief[m] = amp[m] * bump(t, .15, .2)[m]
h = np.maximum(-60, h + relief)
land = h >= SEA
print(f"seed={SEED} 全周期陆地: {land.mean()*100:.1f}% (目标35-45)")
major = sum((best == p[0]).mean() for p in plates if p[6])
print(f"7大板块合计: {major*100:.1f}% (目标85-92)")
c = int((2048 / PERIOD) * N)
w0 = land[c//1 if False else N//2 - c//2: N//2 + c//2, N//2 - c//2: N//2 + c//2]
print(f"出生窗±2048 陆地: {w0.mean()*100:.1f}%")
img = np.zeros((N, N, 3), np.uint8)
d = np.clip(SEA - h, 0, 48) / 48.0
for ch, (lo, hi) in enumerate([(110, 20), (170, 40), (215, 90)]):
    img[..., ch] = np.where(land, 0, lo + (hi - lo) * d)
a_ = np.clip(h - SEA, 0, None)
img[..., 0] = np.where(land, np.clip(96 + a_*.6, 0, 140), img[..., 0])
img[..., 1] = np.where(land, np.clip(150 + a_*.3, 0, 165), img[..., 1])
img[..., 2] = np.where(land, np.clip(70 + a_*.5, 0, 90), img[..., 2])
img[a_ > 200] = [235, 235, 235]
out = f"run/wegener-maps/overview-period-s{SEED}.png"
Image.fromarray(img).save(out)
print("概览图:", out)
