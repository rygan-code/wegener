# 决策 0066：复核修复轮（垂直预算 / 表层规则预表面 / 缓存淘汰与 P6 / 清理项）

**日期**：2026-10-28
**触发**：用户「检查一下我们的 wegener 模组，看看现在的实现」→ 全量读码 + 自跑 w1~w5Check（全绿 2m）后发现三个**门禁测不到**的结构缺陷；用户裁定「逐步完成这些工作」。
**状态**：已实施；w1~w5Check 33 项复跑全绿（2m6s）。

---

## 一、垂直预算：抬世界高度，地形带 −56..380（P0，含用户修订）

**问题**：`MacroTerrain` 的 clamp 是 `MIN_HEIGHT=−80` / `MAX_HEIGHT=680`，而当时世界沿用香草维度（`min_y=−64 / height=384` → 方块 y∈[−64,319]）。超出部分不是"更高更深"，是**不存在**：

- **低于 −64**：`final_density` 全列 ≤0；`aquifers_enabled=false` 时香草 `Aquifer.createDisabled` 把 y<63 的负密度格写成 `default_fluid`（源码 `Aquifer.java:43-55` + `FluidStatus.at`），而基岩规则只对实体方块生效（`SurfaceSystem.java:124-156`）→ **整列水、无基岩、无海床**，可潜到 y=−64 见虚空。
- **高于 319**：列被世界顶截断 → 平顶台地。
- SPEC §2.2 原写的「地形上限 380 / 建造上限 512」在 384 高的世界里根本不可能成立。

**实测**（4 种子 × 16 万采样，测真正落块的**侵蚀面** `MacroErosion.finalHeight`，不是同名的地形函数）：旧常量下 **4.37%** 的列低于 −64、**0.07%** 高于 319。

**过程留痕（重要教训）**：首版决策是**把 clamp 收到 −56/300 去迁就 384 高的世界**。用户否决——「世界高度上限不是可以改吗？建造高度 512、地形上限 380、下限与原版一致」。该判断成立：SPEC 的 380/512 本来就是设计值，**约束冲突时要先问"这是平台限制还是我们自己设的限制"**，能抬世界就不该削地形。

**决策（用户裁定）**：

1. 新增维度类型 **`wegener:overworld_tall`**：`min_y=−64`、`height=576` → 方块 y∈[−64,511]（**建造上限 512 排他**），其余字段照抄原版 overworld（`logical_height` 维持 384，传送门逻辑不变）。
2. `world_preset/wegener` 主世界 `type` 改指 `wegener:overworld_tall`；`noise_settings` 的 `noise` 段同步 `height: 576 / min_y: −64`。
3. 地形带 **−56..380**：上限恢复 SPEC 的 380（世界顶 511，留 131 格建造余量）；下限 −56 = −64 底 + 8 格基岩带余量。

**复验**：探针侵蚀面 ∈[−56,380]、越界 0.0000%；`w1Check` 高程带 −56..380 且 w1~w5 全绿；开发服 w1-0067 实测 y>319 有地形（见 §五）。

**残留（D9）**：>380 的碰撞极值仍被硬钳（占比小于 0.07%）；世界从 384 抬到 576，每区块多填 8 个 section，填充成本约 +50%（待游戏内 A/B 量化）。

## 二、表层规则的"预表面"必须与本项目同源（P0）

**问题**：`noise_settings` 只替换了 `final_density`，`initial_density_without_jaggedness` 仍是香草表达式。而 `SurfaceRules.above_preliminary_surface` 判的是 `NoiseChunk.preliminarySurfaceLevel()`，它只读 `initialDensityWithoutJaggedness`（源码 `NoiseChunk.java:200-212`、`SurfaceRules.java:374-379`），且**整条表层规则序列（除基岩与深板岩）都包在这个条件里**。香草预表面 ≈ 香草地形高度，与本项目 H 无关 → 凡我方地表低于香草预表面的列（深海海床、深谷/盆底）一条规则都不跑，顶面保持 `default_block`（裸石）。

**决策**：该路由条目也换成 `wegener:macro_height`（与 `final_density` 同源）。`preliminarySurfaceLevel` 每 4 格列只算一次（NoiseChunk 内记忆化），代价可忽略。

**证据（2026-10-28 游戏内 A/B，同一 world seed 2115、同一列 (-608,5248)、地形完全相同，侵蚀面 52.10）**：

| `initial_density_without_jaggedness` | 海底顶面 y=52 的方块 |
| --- | --- |
| `wegener:macro_height`（新） | **gravel（砂砾）** |
| 香草密度（旧，A/B 对照） | **stone（裸石）** |

同列 y=53 两组都是水——地形一个方块没变，变的只是"表土铺不铺"。海里平时看不到，陆地上我们的面大多高于香草估值，所以肉眼容易以为没问题。

## 三、缓存淘汰破坏 P6（P0）

**问题**：`MacroHydro.cell()/flow()` 在 `CELLS.size()>300k` 时整表清空。但 `solvePit` 的湖泛洪**会改写已解格**（逐出重淹、湖岸受水格升级），水位/流量对求解历史敏感（0063m 已登记极端序残余 16/182）。清表时刻取决于探索距离与缓存压力 → 同一列可能算出不同结果，README 承诺的"同种子同坐标永远相同方块"不成立。`w5Check` 的"重放一致"是两次**全清**重放，测不到中途清表。

**决策**：删除 `CELLS`/`Q` 的容量自动清表，只随种子切换失效。纯函数表（`HCOLS`/`CELLHP`/`CHCOLS`）保留各自上限——清空只影响性能、不影响结果。量级：300k 格 ≈ 512×512×300k ≈ 280 km 见方的探索面，实际存档远达不到。

**残留（D9）**：同进程多世界仍会串种子（静态绑定、单主世界假设）——未修，登记。

## 四、P1/P2 清理

| 项 | 处理 |
| --- | --- |
| 互递归闩的 `+∞` 哨兵 | `solve()` 的 downLevel 改用 `!isFinite` 兜底（原只挡 NaN）；`buildSurface` 灌水前加有限性守卫（否则 `(int)floor(∞)` 会从世界顶灌成水柱） |
| `TERM` 死字段 | 删。0065 §一 的"刀 1 链终点缓存"从未落地，字段只有声明与 `clear()` |
| "4 格量化"注释 | 实为 `(long)(v*4)` = 0.25 格，注释按实际改（`MacroHydro` 两处、`MacroErosion` 一处） |
| 死代码 | 删 `STRAND_WL`、`FAULT_WAVELENGTH`、`distToSegment`、`foliage`（含资源加载）、`oceanDist`、`neighborEroded` 与 `round<1` 恒真三元 |
| `offlineCheck` | 原只挂 `build`+`w1Check` → 补 `w2`~`w5`（发布 jar 此前无门禁保障） |
| 陈旧日志/注释 | `Wegener` 入口日志、`WegenerChunkGenerator.createState` javadoc 错挂位 |

**不动项**：`markPosForPostprocessing` 无需补——`Aquifer.createDisabled.shouldScheduleFluidUpdate()` 恒 `false`，香草本盘海水同样不进后处理队列；复核时的初判有误，此处留痕。

## 五、验证

`./gradlew --offline build w1Check w2Check w3Check w4Check w5Check` → **BUILD SUCCESSFUL 1m53s，33 项全绿**：

- W1 陆地 44.5% / 板块 23 / 前 7 份额 79.5% / 周期 0.111 / 高程 **−56..380**
- W2 雪线 10.6℃ 与 h250 −0.7℃ / 雨影 84%（ΔP 0.42）/ 群系违例 0%
- W3 上涌 0 / 悬空 0 / 河密度 40.3% / 湖 333 格 12 水位
- W4 谷深 100% / talus 80% / 收支比 0.165 / 扇 4 个 100% / 三角洲 89% / 干床 0 违例
- W5 12 种子 40.6% / 重放 0 / 区块序 0 / 极端序 16·14 / **11.4 ms/chunk**
- 范围探针：侵蚀面 ∈[−56,380]，越界 **0.0000%**

### 5.2 游戏内方块级取证

**世界高度（w1-0067，seed 2115，开发服 + RCON）**

1. `level.dat` 含 `wegener:overworld_tall`，维度类型生效。
2. (3824,544) 山列：离线侵蚀面 363.05，实测 y=364 仍是实体、**y=365 起为空气** → **y>319 有地形**（旧 384 高世界不可能）。
3. y=400 / y=500 在该列合法且为空气 → 世界确为 `min_y=−64 / height=576`（y 到 511）。

**表土（§二 的 A/B，见上表）**

- 同一列 (-608,5248)：新配置海底顶面 **gravel**，旧配置（香草预表面）**stone**。
- 陆地对照：陆列 (2232,1192) 侵蚀面 87.42，实测 y=87 是 `grass_block`。

**运行时一致性（w1-0066，384 高世界时代）**

- `/wegener map` 导出的 height 图反解 vs 离线 `MacroErosion.finalHeight`：3461 点 **100% 落在 ±2 格内**（56% 完全相等，最大差 1）。

## 六、残留（D9）

①>380 的碰撞极值仍被硬钳（占比 <0.07%）；②世界由 384 抬到 576，每区块多填 8 个 section，填充成本约 +50%（待游戏内 A/B 量化）；③同进程多世界串种子（静态单种子绑定）；④四阶段水柱修复仍只有 NOISE 阶段（无 `applyCarvers`/features 修复）；⑤`solvePit` 仍为全局锁；⑥极端序残余 16/182；⑦群系分类用 `MacroTerrain.height`、落块用侵蚀面，跨海平面处会出现"ocean 群系却是陆地"的错配（本轮发现，未修）。
