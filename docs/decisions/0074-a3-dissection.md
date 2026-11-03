# 决策 0074：A3 山体解剖层（两尺度局部）

**日期**：2026-11-01
**触发**：用户「山脉目前没有分形结构」。
**状态**：**已集成**（`A3Dissection.java` + `MacroErosion` patch）；W1/W2/W3/W5 通过；W4 仍红（HEAD 即红：峡湾 49.49% vs 55.95%、三角洲 64.88%）。
**编号说明**：0073 温度相位；0072 海陆基面。

## 一、决定

1. **位置**：`MacroErosion.finalHeight` 中 `compute(x,z)` → `A3Dissection.apply(x,z,compute(x,z))`，一处改动覆盖 `compute` 的两条 return；`compute` 保持 pre-A3 面。
2. **场**（64 格节点 = 64 格胞心）：
   - `A = max(1, q512 × 16)`，q512 取 512 格累积流量（`MacroHydro.cellInfo`，4 胞心双线性）；
   - `S = |∇ MacroTerrain.height|`（±64 中心差分）；
   - `raw = min(40, 18·√(A/64)·min(2, S/0.12))`；
   - `val = raw + 0.35·max_{8邻} raw`；`dep = 0.5·val + 0.5·mean_{3×3} val`；
   - 列值 = 4 节点双线性。
3. **湿列守卫**：`WET_MODE=3`——64 格节点"有水"掩码（5×5 采样、`dist ≤ width+6`）+ 1 节点膨胀 + 双线性；河槽列硬兜底 0。**不再用**"waterLevel 非 NaN 就不刻"（实测 12 条新墙 / +37.18）。
4. **海平面**：`SEA_MODE=1`，`HEAD=64`；`depth ×= sstep(0, 64, h−63)`。实测最大刻深 52.1 < 64，夹紧不触发；不用硬夹紧（会咬住 28.6% 的列、平均吞 15.83 格）。
5. **不做 tile+halo**：逐格局部函数，子窗口 `max|diff|=0.000000`。
6. **缓存**：q 走 `MacroHydro.cellInfo`（已解缓存命中）；`RAW/DEPTH/WETN` 三张 CHM；`MacroErosion.bindSeed → A3Dissection.bindSeed` 清空；纯函数，P6/顺序无关。
7. **参数**：K=18、CAP=40、F=0.35、A0=64、S0=0.12、HEAD=64；**有效最大刻深 ≈ CAP·(1+F) ≈ 54**，PARAMETERS 需按此登记。

## 二、实测（2026-11-01）

- **9 窗**（3 种子 × 3 窗口，集成面 `MacroErosion.compute` pre / `apply` post）：**Δβ<0 9/9**，平均 Δβ **−0.0719**，峰值平均降 **−7.7%**（worst −13.3%），Strahler≥5 **9/9**，陆地变化 0。
- **1 格墙**（代表窗 1025²，`accept_a3.py` + `Wall4`）：总墙 `|Δ|≥6` **4086→3552**；6/8/10/16 四档全部下降（2058→1927、1819→1702、1357→1302）；p99.9 **7.687→7.059**；最大 1 格台阶 **95.66 不变**；**A3 源墙 0**；新增 54 对全是 6.5 左右、非 A3 主导（588 对被移除）。
- **成本**：731 ns/列 → **0.18 ms/chunk（0.53% of 35 ms）**；节点热 0.00002 ms/chunk；16384 节点首触 **197 ms**（水文热、A3 清）。
- **冷 q 是原型假象**：`MacroErosion.compute` 第一行调 `MacroHydro.finalHeight`，已解该列 3×3 胞，A3 的 4 个 q 胞心都在其中；441 胞冷 7.4 s，在 16k 列 waterLevel 后 **0 ms**。首触 chunk 4.9 s 是**既有 hydro 冷启动**，A3 只是把同一笔工作前移，不新增。
- **P6/序**：2304 节点 × {全清重放/逆序/随机序} 逐位 **0 差异**。

## 二·补、游戏内端到端验证（2026-11-01）

- 新世界 `w1-a3`（seed 2115，`level-type=wegener:wegener`）；服务器 **16.8 s Done**、无异常、干净停止。
- 离线 pre（HEAD finalHeight）与 post（A3）对照，游戏内实际区块用 y 上下界采样（`unless air`/`if air`）：

| 点 | pre | post | 游戏内下界（实心） | 上界（空气） |
|---|---:|---:|---|---|
| (-3136, 6080) 岭 | 216.77 | 216.77 | y=214 | y=219 |
| (-3200, 6000) 岭 | 201.81 | 201.81 | y=199 | y=204 |
| (-3000, 6100) 谷 | 189.35 | **144.71** | y=142 | **y=147** |
| (-3300, 5900) 谷 | 177.32 | **135.19** | y=133 | **y=137** |

- 关键：两个谷点的上界在 **pre 面以下**（147<189、137<177）。若 A3 未进实际区块，这两处必为实心；实测为空气 → A3 确实参与落块，不是只在地图/离线函数里。
- `/wegener map 1024 8 8 -3136 6080` 完成，height 视图 257×257；`run/wegener-maps/height-s2115-r1024-st8-i8-c-3136_6080.png`，无异常。
- 结论：A3 集成通过游戏内端到端；地图与区块一致。

## 三、改动与验收

- 新增 `src/main/java/com/wegener/erosion/A3Dissection.java`；`MacroErosion.bindSeed` 加 `A3Dissection.bindSeed`；`finalHeight` 包 `apply`。
- `docs/PARAMETERS.md` 登记 K/CAP/F/A0/S0/HEAD/Q_AREA；W4/W5 重新基线。
- 验收：9 窗指标、1 格子墙、P6/序、W4/W5、35 ms/chunk。
- **W4 在 HEAD 已红**（峡湾 44% vs 温带 56%；三角洲 65%<70%）；A3 会改 talus/扇/三角洲数值，需按 D5 重推，不能把 HEAD 红算到 A3。

## 四、风险与备选

- **湖泊未被守卫**：`lakeWaterLevel` 的 512 步链 ~20 µs/列，不守；缓解是湖泊多低平（S 小）+ 软地板；验收需统计"湖列刻深 ≤2"，不达标再加节点级湖掩码。
- **首触 chunk 4.9 s**：既有 hydro 冷启动；W5 不覆盖该路径，需单独测（A3 前移不新增）。
- **raw-q 备选**（`REGIONAL_A.md`）：raw-terrain 512 D8 + box r4 + A=12q，冷 65–70 ms、9/9 β；但与 hydro 河网相关性仅 0.27–0.54，沟谷可能不落在 MacroHydro 河道上；未采用。
- 回退：`A3Dissection.ENABLED=false`（编译期常量）或 git revert。

## 五、验收现状

- **W1 PASS；W2 PASS；W3 PASS；W5 PASS**（陆地 35.9%、重放/区块序/极端序 0、**11.0 ms/chunk**，A3 前为 10.0）。
- **W4 仍红（HEAD 即红）**：谷深随 Q 97% PASS、talus 陡崖样本 1（免检）PASS、扇 10/90% PASS、干河床 51/145 PASS、材料账 0.282（探针）；**峡湾 49.49% vs 温带 55.95% FAIL**（A3 前 43.71%，改善约 5.8pp，仍差 6.5pp）；**三角洲 336 河口 64.88% FAIL**（A3 前 65.18%，−0.30pp，种子/河口重排导致，非 A3 方向性回归）。
- **1 格墙**：A3 源 0、四档阈值全降；9 窗 9/9 β、Strahler 9/9、land 0。
- 集成代码：`A3Dissection.java` + `MacroErosion` patch 已编译通过；W4 全量扫描较慢（hydro `cellInfo`/`floodTile` 为主，非 A3 栈）。
