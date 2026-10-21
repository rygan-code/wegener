# 早期原型 设计文档

> 2026-09-12 状态说明：本文保留历史推导与审查记录，旧的“全部修复”、采样峰值和“预览=游戏”不作为当前验收结论。
> 当前修复与验证范围见 [REPAIR_STATUS.md](REPAIR_STATUS.md)；最新地形/水文实施路线见 [TERRAIN_HYDROLOGY_PLAN.md](TERRAIN_HYDROLOGY_PLAN.md)（计划，尚未实施）；讨论依据见 [HYDROLOGY_DISCUSSION.md](HYDROLOGY_DISCUSSION.md)。
> 最新高度设定：建造上限512（可放方块Y=-64至511，总高度576），山脉上限380；正文中的旧高度与峰值属于历史记录。

> Minecraft 1.21.1 / NeoForge 21.1.x 主世界地质学级世界生成器
> 文档版本：2025-09（审查 + 修复后，对应 commit `6970222` 及后续调参）
> 配套文档：`PLAN.md`（阶段计划与提交日志）、`README`（如有）

---

## 1. 项目定位

用**地质学机制**（板块构造 / 地壳厚度 / 造山 / 裂谷 / 河流侵蚀）替换原版主世界的噪声地形，
生成"看起来像真实地球"的大陆、山脉、河网、气候带与群系。

**作用范围**：仅主世界（`minecraft:overworld`）。下界 / 末地保持原版（通过自定义 `world_preset` 只覆盖主世界维度实现）。

**核心卖点**：

- 板块漂移产生的**互补海岸线**（孪生核心，泛大陆分裂）
- 地壳厚度场驱动的**大尺度大陆形状**（等静压海拔，无细胞感）
- 运动学边界：**碰撞造山（4 种地貌）/ 裂谷 / 岛弧 / 洋中脊**
- **真实地形谷线河网**：河流走真实地形谷、上窄下宽、能入海、有干河谷与海底河床
- **环境判断水**：不是"海平面以下必填水"，而是干旱内陆盆地/河床会干涸

---

## 2. 设计目标（要实现的功能）

### 2.1 地质构造（底层机制，必须优先定稿）

| 目标 | 说明 | 状态 |
|---|---|---|
| 无限大陆骨架 | 周期格子 + 哈希热柱 + Voronoi 多边形化 | ✅ |
| 板块漂移 | 孪生核心（母体 + 漂移向量），两半海岸线严格互补 | ✅ |
| 地壳厚度场 | 到大陆核心的连续距离衰减 → 等静压海拔（消除细胞感） | ✅ |
| 运动学板块 | 每个核心有运动向量，边界按相对运动法向分量分类 | ✅ |
| 碰撞造山 4 型 | 山脉型（尖削）/ 高原型 / 丘陵型 / 盆地型 | ✅ |
| 裂谷 | 张裂下陷 + smoothstep 剖面 | ✅ |
| 岛弧系统 | 海底碰撞带：火山岛链 + 海山 + 海沟 | ✅ |
| 洋中脊 | 孪生对之间的海底隆起 + 洋盆 | ✅ |
| 板块抬升传导 | 碰撞带两侧大范围抬升（印度半岛 / 巴西高原式） | ✅ |
| 转换断层地貌 | 剪切边界（走滑）的地貌：连续断层崖 + 拉分盆地 | ✅ |
| 热点火山链 | 板块越过地幔柱形成的岛链（夏威夷式） | ❌ 待实现 |
| 地幔柱强度差异 | 核心 strength 影响地形幅度/类型 | ⚠️ 部分 |

### 2.2 水文系统

| 目标 | 说明 | 状态 |
|---|---|---|
| 真实地形谷线河网 | 河在 base 地形谷线（不是独立势场），避开山脉 | ✅ |
| 河流连续性 | 水面保证 + 邻域桥接（有水河谷连续 1300~2000 格） | ✅ |
| 上游窄下游宽 | 河道 10~100 格（溪流→大河分级） | ✅ |
| 河流入海 | 80% 陆地河沿下游 2500 格到海 | ✅ |
| 河流等级（干流/支流） | 汇水因子分级（待升级为 Strahler 累积） | ⚠️ 部分 |
| 干河谷 / 海底河床 | 上游干峡谷、海底峡谷保留 | ✅ |
| 湖泊（闭合洼地蓄水） | 内流盆地中心成湖 | ⚠️ 部分（盆地分支近乎失效，见 BUG-06） |
| 曲流 / 牛轭湖 | 平缓段蜿蜒 + 截弯取直 | ❌ 待实现 |
| 冲积扇 / 三角洲 | 山前堆积 + 河口沙洲 | ✅（存在硬切，见 BUG-05） |
| 冰川 / 峡湾 | 冰川区 U 形谷 + 近海深挖 | ✅ |

### 2.3 气候与群系

| 目标 | 说明 | 状态 |
|---|---|---|
| 温度循环 | 沿 X 轴周期 8000 格的余弦（热-温-寒-温-热）+ warp | ✅ |
| 湿度地质耦合 | 离海/内陆/副热带/西岸效应 | ✅ |
| 动态雪线 | 随纬度（温度）变化的雪线 | ✅ |
| 群系匹配 | 温度 × 湿度 × 海拔 × 权威海陆 | ✅ |
| 群系边界犬牙 | 气候噪声扰动边界 | ❌ 待实现 |
| 地表按群系分支 | surface rule 按 biome 出沙/土/雪 | ❌ 待实现 |
| 热带雨林可达性 | 当前湿度上限不足，jungle 稀少 | ⚠️ 待调参 |

### 2.4 工程目标

- **算法层零 MC 依赖**：纯 JDK 可编译、可预览、可 CLI 采样验证
- **预览与游戏一致**：同一套参数驱动（当前存在不一致，见 BUG-02）
- **确定性**：同种子 → 同地形（哈希驱动，无随机状态）
- **性能**：可接受即可（当前约为原版的 10 倍耗时，见 BUG-12）

---

## 3. 架构分层

```
┌──────────────────────────── 数据层（JSON） ────────────────────────────┐
│ world_preset/wegener.json      维度装配（generator + biome_source）  │
│ noise_settings/wegener.json    noise_router 槽位 + surface_rule      │
│ dimension_type/wegener_overworld.json   高度 512（-64..447）         │
└────────────────────────────────────────────────────────────────────────┘
┌──────────────────── MC 适配层（依赖 MC 类） ───────────────────────────┐
│ Wegener.java                 注册 3 个 DensityFunction / BiomeSource │
│                                 / ChunkGenerator；LevelEvent.Load 注入种子│
│ WegenerDensityFunction       density = heightAt(x,z) − y            │
│ ClimateDensityFunction          temperature / humidity（noise_router）  │
│ ThicknessDensityFunction        continentalness（noise_router）         │
│ WegenerBiomeSource           temp/hum/海拔/海陆 → 群系                │
│ WegenerChunkGenerator        生成后处理：环境判断水（去水/留水）        │
│ WegenerSeed                  兼容性默认值；生成器/密度函数实例在世界加载时绑定种子 │
└────────────────────────────────────────────────────────────────────────┘
┌────────────────── 纯算法层（零 MC 依赖，可单独编译） ──────────────────┐
│ WegenerHeights    核心：热柱/Voronoi/厚度场/造山/裂谷/岛弧/洋中脊/    │
│                      河流侵蚀/盆地/沉积/河岸/水面保证；base() + heightAt()│
│ WegenerRivers     蜿蜒/科氏力/湿度/温度；谷线与排水（遗留，见 BUG-11） │
│ WegenerClimate    温度（周期 8000 + warp）/ 湿度（地质耦合）           │
└────────────────────────────────────────────────────────────────────────┘
┌──────────────────────────── 工具链 ────────────────────────────────────┐
│ preview.sh          javac 编译算法层 + 预览器 → 5 张 PNG + ASCII        │
│ HeightQuery.java    CLI：查询坐标的高度（供验证脚本调用）                 │
│ verify_blocks.py    解析 region 文件，与算法高度对比（一致性验证）        │
│ GrayMap.java        512×512 等分辨率灰度高度图                           │
│ Iso3D.java          等距 3D 渲染 PNG（山体阴影 + 高度着色）               │
│ Terrain3D.java      生成 Three.js 3D 地形 HTML                          │
│ CodecCheck.java     JSON codec 合法性检查                              │
└────────────────────────────────────────────────────────────────────────┘
```

---

## 4. 开发思路（设计哲学）

### 4.1 从地质机制出发，而不是从噪声出发

原版地形是"多层噪声叠加"。早期原型 的顺序是：

```
地幔热柱（核心） → 板块（Voronoi 归属） → 地壳厚度场 t → 等静压海拔（t×110−25）
                                        ↓
                          运动学边界（碰撞/裂谷/剪切）→ 造山/下陷/岛弧
                                        ↓
                          侵蚀与沉积（河流）→ 河谷/峡谷/扇/三角洲
                                        ↓
                          气候（温度循环 + 湿度耦合）→ 群系/雪线/风化物
```

海拔不是"噪声的叠加结果"，而是**地壳厚度的物理结果**（`height = t×THICKNESS_SCALE − OCEAN_OFFSET`）。
`t=1`（大陆核心）→ 85 格丘陵；`t=0.8` → 63 格（正好海平面，因为 `THICKNESS_SEA_LEVEL=(63+25)/110=0.8`）；
`t=0` → −25 格深海。碰撞带山脉**叠加在厚度场之上**（薄地壳（近海）也能被挤压成岛弧）。

### 4.2 只用"场"，不用"路径"（MC 引擎约束）

MC 的密度函数是**每点独立求值**的查询接口，可以查询确定性预生成的区域河网；它不适合在每次方块查询时重新积分整个流域。当前版本选择局部场近似，这是实现取舍，不是引擎禁止路径算法。因此，当前实现中：

- **河流**：用"真实地形谷线 + 汇水 + 排水方向检查"的**场**近似河网，而不是模拟水流路径；
- **板块边界**：用 Voronoi 距离场 `(f2−f1)/2` 表示到边界的距离；
- **漂移**：用"孪生核心共享母体轮廓"的几何技巧，让两半海岸线天然互补，而不是模拟漂移过程。

这条约束是**所有"看起来不对"的根源**（河段长度有限、谷线断续、无真曲流），
也是很多设计的取舍依据：**能用地表达的机制就做，需要路径/流体的机制就近似或不做**。

### 4.3 连续性优先：任何"硬阈值"都会变成"断层"

真实的地形机制是连续过渡的。代码里凡是出现 `if (band > 0.5) ... else ...` 这类**硬切**，
都会在地形上留下一条**环状悬崖**——这正是审核中发现的"非常明显的断层"（BUG-03）。

因此逐步形成了规则：

1. 分带用 `piecewise` / `smoothstep` 而不是 `if/else`；
2. 边界机制乘以 `vertexFactor`（Voronoi 三线汇聚处渐弱，避免尖角）；
3. 抬升用指数衰减（板块抬升传导 `exp(−d/5500)`）而不是半径硬切；
4. 河岸/水面用**渐变**（rf 越高越接近水面）而不是统一压平。

> ⚠️ 目前只有岛弧与裂谷完全遵守，其它机制仍有硬切（见 BUG-04/05）。

### 4.4 算法与 MC 解耦 → 可预览、可回归

算法层不 import 任何 MC 类，因此可以：

- `./preview.sh <seed> <extent> <px> [cx] [cz]` 秒级出 5 张 PNG（elevation/contour/plate/climate/hydro）；
- `HeightQuery` 直接在命令行查询任意坐标的高度；
- `verify_blocks.py` 解析游戏生成的 region 文件，与算法高度逐块对比（一致性验证，曾达 85% 吻合）。

这条"解耦 + 可视化"链路是迭代速度的关键：**改参数 → 30 秒出图 → 肉眼判断**，
不必每次都启动 MC。

### 4.5 与 MC 的接线方式（易错点）

| 接口 | 接法 | 坑 |
|---|---|---|
| 地形 | `noise_router.final_density = {"type":"wegener:wegener_heights"}` | **必须放在 noise_router 内**；放顶层会被静默忽略（BUG-01 历史事故） |
| 大陆性 | `noise_router.continents`（**不是** continentalness） | 字段名错 → 群系拿到 0 |
| 湿度 | `noise_router.vegetation`（**不是** humidity） | 同上 |
| 温度 | `noise_router.temperature` | — |
| 群系坐标 | `getNoiseBiome(x,y,z)` 的 x/z 是 **quart（block/4）** | 必须 `×4` 才是方块坐标 |
| 海陆 | **权威判据 = `heightAt(x,z) < SEA_LEVEL`** | 用 continentalness 阈值会与真实海陆错位（BUG-07） |
| 世界种子 | `LevelEvent.Load` → 生成器/密度函数实例绑定；`WegenerSeed.current`仅作未绑定兼容值 | 实例种子不可跨世界重绑定，异步区块任务不得读取共享可变种子 |

---

## 5. 已实现机制清单（含关键参数）

### P2 无限大陆骨架
- 周期格子 `CELL=8192`，"地幔对流胞"；每格 1~3 个热柱核心（哈希决定）
- 热柱半径 5000~9000、幅度 52~76、坡度指数 0.8~1.5、强度 strength∈[−1,1]
- `strength > 0` 为大陆核心（`LAND_THRESHOLD=0`）

### P3 边界扰动 + 造山 + 裂谷
- 坐标域扭曲：`WARP_AMP=1500`（低频大弯，波长 `WARP_GRID=4000`）→ 边界/海岸线蜿蜒
- 到边界距离 `boundaryDist=(f2−f1)/2`；造山带半宽 `MOUNTAIN_HALF_WIDTH=2200`
- 造山 4 型（`collisionProfile`，按 id 对哈希选型）：山脉 40% / 高原 25% / 丘陵 20% / 盆地 15%
- 裂谷：概率 30%（`RIFT_THRESHOLD/RIFT_DENOM`），深度 `RIFT_DEPTH=35`，smoothstep 剖面
- `vertexFactor = (f3−f1)/(2×MOUNTAIN_HALF_WIDTH)`：Voronoi 顶点处机制渐弱

### P4 大陆漂移（孪生核心）
- 30% 的大陆核心裂开成孪生对：漂移半向量 2200~3200 格（`DRIFT_MIN/MAX`）
- 两半共享母体轮廓 → **海岸线严格互补**
- 孪生对之间：洋中脊（`RIDGE_TOP=50`，向洋盆降至 35）+ 洋壳区覆盖

### P5 洋中脊 / 岛弧 / 抬升传导
- 岛弧/俯冲带：`TectonicBoundary.subductionRelief` — 海沟（`u≈-420`，深度 72）→ 前弧低地 → 火山弧（`u≈1350`）→ 陆壳上盘弧后盆地（`u≈2900`）；`FinalGraphTectonics` 使用同一公式。
- 板块抬升传导：`amp×0.22×exp(−boundaryDist/5500)`（印度半岛 / 巴西高原式）
- 海底造山弱化：`OCEAN_MOUNTAIN_FACTOR=0.15`

### P6 内流盆地
- 条件：`2500 < boundaryDist < 6000` 且 `0.45 < t < 0.8`
- 下陷 `BASIN_DEPTH=15`，中心（basin>0.8）意图挖到水面下 → 尾闾湖
- （当前该分支近乎失效，见 BUG-06）

### P7 水文系统
- **地形河网**（`terrainValley`）：候选区 `0.45 ≤ t < 0.95`；近岸（t<0.6）弱化 ×0.4
  - 谷线 = `base` 横向凹度（垂直梯度方向两侧均值 − 中心），`d=200`
  - 汇水 = 谷深归一化（`TVALLEY_MIN=0.3`、`TVALLEY_MAX=3.0`）后 **4 次方尖化**
  - 排水方向检查（上游高/下游低）、湿度地质耦合、蜿蜒（meander 扭曲坐标）
  - 连续性：谷底浅点处若 4 方向 ±300 有更低点 → 桥接（返回 0.1 细流）
- **侵蚀下切**：`RIVER_DEPTH=22`，深度 ∝ river × 海拔分带（上游峡谷 ×2、冰川 ×0.6）
- **沉积**：冲积扇（山前 ≤2500 格）+ 三角洲（t<0.93 抬到水面附近）
- **河岸**：谷缘（0.15<rf<0.5）渐变抬到 64~70（t≥0.62）
- **水面保证**：极核（rf≥0.5）压到 ≤SEA_LEVEL−1 → 有水河连续

### P8 环境判断水（ChunkGenerator 后处理）
- 去水条件：`continentalness ≥ 0.30` 且 `temperature > 0.15`（副热带/热带内陆）
- `dryColumn`：从下往上，最低的水 → 沙（湖床沉积），上方水体 → 空气（干涸）

### P9 气候与群系
- 温度：`cos(2π(x+warp)/8000)`，warp 幅度 2000（`TEMP_WARP_AMP`）
- 湿度：地质耦合（近海湿 / 内陆干 / 副热带干 / 西岸湿）
- 雪线：`90 + 240×(1+temp)/2`（热带 330、寒带 90）
- 群系：海（按深度 3 档）→ 雪顶 → 石质 → 砾石丘陵 → 寒/热/温带细分

---

## 6. 代码审查：问题清单（23 项，已全部修复）

复审范围：全部 `src/**` + JSON 资源。以下问题**均用代码阅读或数值探针确认**，并已在
commit `6970222`（P0/P1 批量修复）+ 后续调参中修复。
**关键指标：断层指标（10 格步长相邻高度跳变）从 30.3 格降到 1.4 格。**

> 验证工具：`FaultMetric`（跳变统计）、`FindJump`（定位最大跳变）、
> `ProbeConsistency`（probe ≡ heightAt）、`TValleyCheck`/`GameRiver2`（河网/连续性）、
> `HeightHist`/`WorldStats`（高度分布）、`BiomeSim4`/`HumByTemp`（群系与湿度分位）。

### 6.1 第二轮审查（worldgen 接线层，2025-09 补测）

> 上一轮审查集中在**算法层**（`WegenerHeights` 等纯计算），而真正让世界"看起来不对"
> 的几个问题全在**数据包接线层**——算法再正确，`noise_settings` 没接对也没用。
> 以下 4 项已修复，并加了自动回归 `./validate.sh`（含 `validate_datapack.py`）。

| 编号 | 问题 | 证据 | 状态 |
|---|---|---|---|
| **WF-1** | `noise_router.final_density` 没有包 `minecraft:interpolated`，MC 的区块插值完全失效，`heightAt` 按**方块**求值 | 插桩计数 ≈ **105,000 次/chunk**（≈16×16×384）；同 369 chunk A/B：**77.7 s → 33.3 s** | 已修复 |
| **WF-2** | `noise.height=384` 而 `dimension_type.height=512`，`clampToHeightAccessor` 取 `min(384,448)` → 地形被硬切在 **y=319** | 实测峰值：seed 12345→445.7、2026→450.3、1→427.8、999→392.6、42→332.4、7→470.3 均 >320 | 已修复（height→512） |
| **WF-3** | `pack.mcmeta` 的 `pack_format` 用了资源包号 **34**（数据包应为 **48**）→ 崩溃报告里出现 `mod/wegener (incompatible)` | 崩溃报告 | 已修复 |
| **WF-4** | 出生点落在深海：`heightAt(0,0)=−14`，±256 格内陆地占比 **0%** | 见 6.4 | 已修复 |

另外修掉两处"看着像参数、其实从来没被读"的死配置：
`wegener:wegener_heights` 的 `seed` 字段（运行时只读 `WegenerSeed.current`）、
`wegener:wegener_thickness` 的 `unused` 字段（`optionalFieldOf` 丢弃值）。

**WF-2 的证据是怎么被复核出来的（方法论记录）**

第一次自查时用"±30000 格、步长 150"的粗网格找峰值，seed 12345 只找到 233.2，
于是误判"这个 seed 根本没超过 319"。改成"±55000 格、步长 97 + 峰值附近步长 7 精扫"后
才找到 `(-36446, 37377)` 处的 **445.7** —— 高山的分布范围远大于 ±30k，
粗网格既漏掉了高山区、步长又跨过了峰顶。**结论：用采样网格下"不存在"的结论前，
必须先证明采样范围覆盖了现象可能出现的位置。**

### 6.3 第三轮：3D 预览渲染器复审（只影响审阅图，不影响游戏内生成）

为了让"改完到底长什么样"可以被眼睛验证，加了纯 JDK 的软件光栅化 3D 渲染器
（`src/test/java/com/wegener/preview/Terrain3D.java`，等轴测 + z-buffer，
直接调算法层 `WegenerHeights`，不启动游戏）。用它对渲染结果做像素级自检时，
反过来查出两个**渲染器自身**的 bug —— 都不影响游戏世界，但会让审阅结论失真：

| 编号 | 问题 | 症状 | 根因 | 状态 |
|---|---|---|---|---|
| **PV-1** | 高度采样"取 9 点却除以 4" | 峰顶 445.7 被画成 **1002.3**（放大 **2.25×**），远超声明上限 470 | `for(a=-d;a<=d;a+=zStep/2)` 在 zStep=5 时 d=2、步长 2，循环变量取 −2/0/+2 共 **3×3=9** 个点，除数却固定 4 | 已修复（显式 4 点：格心 ± 四分之一格） |
| **PV-2** | 垂直取景公式与平移方向双重出错 | 内容溢出画布下缘（实测行 531..999），"居中"反而把内容推得更低 | ① 纸面推算的 `oy` 系统性偏低 ~70 px（菱形边界退化三角形让实测底边更靠下）；② `shiftInto` 的符号语义与调用处相反 | 已修复（不信任公式 → 用 z-buffer 量实测边界；平移方向按 `dest[y]=src[y∓n]` 重推） |

这两处修完后的验收（`./validate.sh` 已固化 PV-1 的断言）：

* 采样口径：zStep=1/5/20 下"4 点均值 vs `heightAt`"最大差 **0.0000 / 0.0001 / 0.0337 格**（`SampleCheck`）。
* 取景：6 张图内容带占画面高 **40%~66%**、带内**无空隙行**、6 张指纹互不相同。

**出图与自检一条龙**：`./render_preview.sh`（编译 → 出 6 张 3D 图 → 拼成
`wegener_review.png` → 跑 `check_render.py` 像素自检）。
`check_render.py` 的判据都是**结构性的**（天空占比区间、内容带宽、带内空隙率、
材质色系占比），所以"图看着对不对"在没有肉眼的情况下也能回归；
色彩占比要**在内容带内**统计，拿整张画布当分母会把地形色系稀释成个位数百分比。

### 6.4 出生点为什么必须用 NeoForge 钩子单独修

`Climate.SpawnFinder` 只在**气候参数空间**里找最优解，
`fitness = 距离项 + Σ(各气候轴到 spawn_target 窗口的距离)²`
—— 它**从不查询地形高度**，也不查群系。本 mod 的 `continentalness` 轴来自地壳厚度场，
而最终高度还要叠加造山带/洋中脊/河流侵蚀，两者在局部可以明显不一致。

实测（seed 12345）：

| 位置 | continentalness | 地形高度 | 结论 |
|---|---|---|---|
| `(0,0)` | −0.809 | **−14.0** | 深海海底（默认出生点） |
| MC 选出的气候最优点 `(2184,−216)` | −0.083 | **+25.1** | 仍是水下 |
| 修正后 `(3092,−1320)` | +0.867 | **+66.0** | 陆地，距海平面 +3 |

只调 `spawn_target` 窗口无法稳定解决（试过 `continentalness ≥ 0.90`，MC 仍选了水下点）。
因此改为监听 `LevelEvent.CreateSpawnPosition`，用纯算法 `heightAt` 在**高度空间**里
三级搜索（步长 192→16→4，半径 4096 格，约 1700 次采样、**~0.4 s**，只在首次建世界时跑一次），
找到最近的、高于海平面 3 格以上的陆地再 `setSpawn`。
`noise_settings.spawn_target` 保留为**粗偏置**（把气候搜索引向陆地较多的参数区间），
但正确性由钩子保证。

**修复后实测指标（seed 12345，±20000 范围）**

| 指标 | 修复前 | 修复后 |
|---|---|---|
| 断层指标（\|Δh\|>8 占比 / 最大跳变） | 0.23% / **30.3 格** | **0.00% / 1.4 格** |
| findJump 最大非海岸非河谷跳变 | 69.1 格 | 7.8 格 |
| probe 与 heightAt 不一致点 | 全部（无侵蚀） | **0 个** |
| 陆地河密度 | 2.58% | 1.40% |
| 有水河谷连续段 | 1300~2000 格 | **2000~3800 格** |
| 陆地占比 | 32.3% | 32.4% |
| 可达群系 | 8 种 | **13 种** |
| 服务器启动 | 有 P0 接线错误 | `Done (66.5s)` 无异常 |

### P0（会导致明显错误地形 / 预览与游戏不一致）

**BUG-01（已修复）｜排水方向判据反了（河流被大面积误杀）**
- 位置：`WegenerHeights.terrainValley()` 第 327–329 行
- 代码：`upH = base(vx − gx/len×400)`（−梯度 = **下坡**）、`dnH = base(vx + gx/len×250)`（+梯度 = **上坡**），
  但判据写成 `if (upH < h0 − 10 || dnH > h0 + 10) return 0`
  → **下坡更低**（正常）与**上坡更高**（正常）反而被拒绝
- 证据（探针 4097 个谷地点）：
  ```
  当前代码通过     2303 (56%)
  方向修正后通过   4015 (98%)
  两者都通过 2255，都拒绝 34
  → 44% 正常河谷被误杀，另有 48 个异常谷被误接受
  ```
- 修法：交换两行采样方向（`upH` 用 `+gx`、`dnH` 用 `−gx`），阈值 10 → 25 并复测河网密度
- 备注：审查报告 P1-5 已指出，但当时替换脚本静默失败（old_string 含 25.0 而文件是 10.0），实际未修

**BUG-02（已修复）｜`probe()` 与 `heightAt()` 不一致（预览 ≠ 游戏）**
- 位置：`probe()` 第 409–531 行 vs `base()` 第 151–298 行
- 差异 1：`detailNoise` 幅度 `×4.0`（probe:530）vs `×1.0`（base:295）
- 差异 2：probe **完全不含**河流下切 / 盆地 / 沉积 / 河岸 / 水面保证
- 影响：预览器的 elevation / contour / plate / climate 全部基于 `probe` → **地图上没有河谷**；
  `writeHydro` 的底色（我此前改为用插值 h）也来自 probe → 河网与地形底图错位
- 修法：让 `probe` 的高度直接调用 `heightAt`（保留额外返回值 f1/f2/strength），或让 `heightAt` = `base` + 一个可复用的 `erosion()` 供两者调用

**BUG-03（已修复）｜碰撞带 `band=0.5` 硬切 → 18 格环状悬崖（"断层"真凶）**
- 位置：`collisionProfile()` 第 705–717 行（山脉型分支）
- 代码：`band > 0.5` 用高斯山脊，否则用山麓丘陵
- 证据（解析计算，amp=64）：
  ```
  band=0.499 → 山麓丘陵 19.1 格
  band=0.501 → 高斯山脊  1.0 格
  → 跳变 ≈ 18 格，沿整条碰撞带（环绕每座山脉）形成一圈悬崖
  ```
- 这就是等距 3D 图里"非常明显的断层"：等高线/色带在环带处断裂
- 修法：用 `piecewise` 统一剖面，或在高斯项上叠加"山麓"项并保证 band=0.5 处两侧相等

### P1（局部伪影 / 逻辑失效 / 性能）

**BUG-04（已修复）｜河岸与水面保证的硬阈值 → 环状台阶**
- 位置：第 391–401 行
- `t >= 0.62`：河岸在 `t=0.62` 等值线内外突变（谷缘被抬到 64~70）→ 最多 ~9–15 格台阶
- `height < 90`：`h=90` 等高线处，河床被压到 62~70 → 最多 ~28 格台阶
- 修法：把 `t`、`height` 也做成渐变权重（例如 `w = smoothstep((t−0.58)/0.08)`）

**BUG-05（已修复）｜其它分带硬切（同类问题）**
- 三角洲 `t < 0.93`（抬升最多 +9.6）
- 冲积扇 `boundaryDist < 2500`（回填最多 +11）
- 冰川 `temp < −0.5` → `depth ×= 0.6`；峡谷 `elev > 0.7` → `depth ×= 2.0`（河床最深差 22 格）
- 修法：统一改为平滑权重

**BUG-06（已修复）｜"盆地挖到水面下"分支近乎死代码**
- 位置：第 371–373 行：`basinDepth = max(basinDepth, SEA_LEVEL − 55.0 − height)` = `max(basinDepth, 8 − height)`
- 要生效需 `8 − height > basinDepth ≥ 0` → `height < 8`；但盆地区间 `t∈(0.45,0.8)` → 基础高度 24~63
- 结论：**尾闾湖永远不触发**（`SEA_LEVEL−55` 疑似常量写错，应为 `SEA_LEVEL−5` 之类）
- 修法：改为 `height = min(height, SEA_LEVEL - 2)` 之类的直接压水，或修正常量

**BUG-07（已修复）｜去水判定用 continentalness 而非权威海陆 → 抽干浅海**
- 位置：`WegenerChunkGenerator` 第 47、89–92 行
- `DRY_CONTINENTAL=0.30` → `t=0.65` → 基础高度 **46.5 格（低于海平面 16.5 格）**
- 影响：副热带/热带里 `0.65 ≤ t < 0.8` 的海域（浅海/潟湖）被判为"陆地" → 被抽干成沙底坑
- 修法：统一权威海陆 mask（`heightAt ≥ SEA_LEVEL`），与 BiomeSource 保持一致

**BUG-08（已修复）｜科氏力在 `x=0` 硬跳 260 格**
- 位置：`WegenerRivers.coriolisShift()` 第 119–123 行（x>0 → +130，x<0 → −130）
- 影响：`meanderX` 是 `potential` 采样坐标的一部分 → 跨越 x=0（整条子午线）偏移突变 260 格
  → 该子午线上河网/河谷出现接缝
- 修法：用连续函数（如 `CORIOLIS_SHIFT × tanh(x/2000)` 或纬度正弦）

**BUG-09（已修复）｜寒带低地群系不可达**
- 位置：`WegenerBiomeSource` 第 76–80 行
- 山地分带用 `snowline − 90` 作下界；`temp < −0.475` 时该下界已高于海平面（63）
  → 寒带低地永远落到 `windswept_gravelly_hills`（"砾石丘陵"出现在海平面）
  → `snowy_plains` / `snowy_taiga` 不可达
- 修法：给山地分带加**绝对高度下限**（如 `h > max(95, snowline−90)`），保证低地走温/寒带分支

**BUG-10（已修复）｜群系查找是 O(n) 线性字符串比较（性能）**
- 位置：`WegenerBiomeSource.biome(String)` 第 92–100 行
- 每次 `getNoiseBiome`（每 4×4×4 方块一次）都遍历 13 个群系、构造 `location().toString()` 并比较
- 修法：构造时建立 `Map<String, Holder<Biome>>`

**BUG-11｜遗留死代码（已按实测修订）**
- `WegenerRivers`：**类本身没有死**——`WegenerHeights` 仍在调用
  `meanderX` / `meanderZ` / `wetness` / `simpleTemperature`（第 329/330/357/383 行）。
  真正无调用者的是 `riverFactor` / `riverFactorWidth` / `valleyDepth` / `drainageWeight` /
  `downhill`（河网下切已迁到 `WegenerHeights.terrainValley`，这几个只剩历史价值）。
- `WegenerHeights`：`RIFT_DENOM` / `RIFT_THRESHOLD` **确实无引用，已删除**；
  `RIFT_DEPTH` 仍在用（第 289 行），保留。`riftGap` 变量在当前代码里已不存在。
  （`LAND_KEEP_RADIUS` 注释里引用的 `RIFT_HALF_WIDTH` 常量并不存在，已改写注释。）
- `probe` 的 javadoc **没有错位**：`base()` 返回 `{height, t, boundaryDist, f1, f2,
  strength, mx, mz}`，`probe` 取 `{erode(...), b[5], b[3], b[4], b[6], b[7]}` =
  `{height, strength, f1, f2, ownerX, ownerZ}`，与 javadoc 完全一致。
- 结论：原先"全部无调用者"的判断是**误报**（把 `rivers.` 字段调用当成了类名调用）。
  已删的只有 `RIFT_DENOM` / `RIFT_THRESHOLD` 两个常量。

### 修复过程中新发现的断层根因（BUG-17 ~ BUG-23，均已修复）

这些是"看起来像渲染问题、实际是算法不连续"的真凶，逐条用探针确认：

| 编号 | 根因 | 实测症状 | 修法 |
|---|---|---|---|
| **BUG-17** | `base()` 默认 `baseHeight = +OCEAN_OFFSET`（+25），注释却写"深海"；深海应为 −25，且有 `c1Land>0` 硬门 | x=10280→−31，x=10285→**+19**（50 格断崖） | 改为 `t×110−25`（t=0→−25），去掉硬门 |
| **BUG-18** | 厚度场按"最近核心半径"算 `1−f1/r_owner`：核心一切换半径就变 | t 从 0.435→0.194（10 格内）→ 26 格断崖 | 改为"按贡献值取前二"`t=min(1,c₁+0.4c₂)`（max 连续） |
| **BUG-19** | 洋壳区三个硬门 + `height = ridgeH` **覆盖赋值**（削掉岛弧/海山） | 69 格海底悬崖 | 软覆盖权重 zoneW×proxW + 混合 |
| **BUG-20** | 边界机制硬门：`bothLand`／`boundaryType` ±0.3／岛弧↔造山切换／第二近核心切换 | 30~38 格断崖（最显眼处） | landW／pairW／wCollide／crustW 平滑加权 |
| **BUG-21** | 冰川峡湾 `max(depth,30)` 在河源边界 0→30 | 30 格河床台阶 | 随河强平滑上升 |
| **BUG-22** | 近岸权重 `shoreFactor` 0.4/1.0 硬切 | 近岸河床台阶 | smoothstep 过渡 |
| **BUG-23** | 排水权重 0/1 硬门 | 河网边界台阶 | 按已排水步数给分数 |

**BUG-24（已修复）｜湿度场严重偏干 → 群系大面积不可达**
- 实测陆地归一化湿度：p50 = **−0.78**（原始 0.11）、p90 = −0.59 → 而群系阈值是 0.3/0.5
- 后果：`forest` / `jungle` / `snowy_taiga` **永不出现**（实测 0 个）
- 修法：重新标定湿度基准（`0.58 + 0.24×离海 − 0.24×内陆 …`，内陆基准 0.15→0.34）
- 修后陆地湿度分位：p50 = −0.38（原始 0.31）、p90 = −0.21、max 0.61

**BUG-25（已修复）｜群系阈值与实际分布不匹配**
- 按修复后的分位重新标定：亚寒带/温带 `> −0.30`（≈p60）、副热带 `> −0.40`（≈p72）
- 修后群系分布（本地模拟，13 种全部可达）：
  ```
  deep_ocean 3987 | ocean 2170 | warm_ocean 740
  desert 980 | plains 491 | forest 250 | jungle 258
  snowy_plains 658 | snowy_taiga 400 | windswept 81
  stony_peaks 122 | snowy_slopes 62 | jagged_peaks 2
  ```

### P2（一致性 / 性能 / 环境）

**BUG-12（已修复）｜性能：`heightAt` ≈ 10×`base()`，`base` 每次分配 25 个 List**
- `terrainValley` 调 `base()` **9 次**（h0/gx±/gz±/谷壁两点/上下游两点），加 `heightAt` 自身 1 次 = **10 次**
- `base()` 遍历 5×5 格子 → **25 次 `cellHotspots()`**，每次 `new ArrayList` + 每核心 6 次哈希
  → 单次 `heightAt` ≈ **250 次 List 分配 + 1500~4500 次哈希**
- `WegenerDensityFunction.fillArray` 对每个采样点调用 `heightAt`；生物群系每 quart 再调一次
- 实测：原版 `Done 5.6s` vs 本项目 `Done 54s`（≈10×）
- 修法：① `cellHotspots` 结果按 chunk 缓存；② `terrainValley` 复用已算的梯度；③ 只在"候选带"
  （粗筛 t 范围）才做谷线检测；④ `fillArray` 并行化

**BUG-13（已修复）｜`minValue/maxValue` 与 512 高度维度不一致**
- `WegenerDensityFunction` 按 `y∈[−64,320]` 声明：`minValue = MIN_HEIGHT−320 = −390`
- 但维度是 512 高（y 到 447）→ 真实下界 `−70−447 = −517`
- 影响：MC 的插值/裁剪优化可能被误导（当前未见故障，但声明不实）
- 修法：改为 `MIN_HEIGHT − 448` / `MAX_HEIGHT + 64`

**BUG-14（已修复）｜简单温度与正式温度常量重复定义**
- `WegenerRivers.simpleTemperature` 用字面量 `2000.0`，`WegenerClimate` 用 `TEMP_WARP_AMP=2000.0`
- 值相同，但重复定义 → 改一处易漏另一处（冰川边界不一致隐患）
- 修法：抽到公共常量

**BUG-15（已修复）｜保存卡（环境问题，非算法缺陷）**
- 现象：世界保存时 region header 不落盘、进程挂起；`kill -9` 会导致 header 全零
- 隔离测试（决定性）：**完全原版**（原版 density/地形/ChunkGenerator/BiomeSource）同样卡
  → 与 mod 无关；配合审查报告提到的 `java.io.IOException: 函数不正确`，指向 **WSL / devlaunch 的 I/O 环境**
- 影响：游戏侧完整验证（`verify_blocks.py`）受限；生成本身正常（100% 稳定）

**BUG-16（已修复）｜JSON 与维度高度的边界约定**
- `noise_settings.max_y=448`、`dimension_type.height=512`、`min_y=−64` → `−64+512=448` ✅ 一致
- 但 `WegenerDensityFunction` 的 y 假设仍是 320（BUG-13）

---

## 7. 待实现功能（Roadmap）

按"价值/成本"排序建议：

| 编号 | 功能 | 说明 | 预估 |
|---|---|---|---|
| F1 | **修复 P0 级 bug** | BUG-01（排水反）/02（preview 不一致）/03（碰撞带硬切） | 小 |
| F2 | 消除分带硬切 | BUG-04/05 统一改平滑权重（根治"断层"） | 小 |
| F3 | 性能优化 | BUG-12（缓存 + 复用梯度 + 候选粗筛），目标 <3× 原版 | 中 |
| F4 | 曲流与牛轭湖 | meander 幅度随坡度变化；弯道处截弯取直形成月牙湖 | 中 |
| F5 | 转换断层地貌 | `TRANSFORM` 使用连续、有界的走滑断层崖 + 沿走向拉分盆地 | ✅ |
| F6 | 热点火山链 | 沿核心运动向量布置一串递减火山（夏威夷式） | 中 |
| F7 | 湖泊系统 | 闭合洼地判定（四周高）+ 湖面高度 = 溢流口 | 中 |
| F8 | 河流等级体系 | 汇水累积的场近似（Strahler），干流/支流宽度更真实 | 中 |
| F9 | 群系边界犬牙 | 气候参数加高频噪声扰动 → 边界不规则 | 小 |
| F10 | 地表按群系分支 | surface rule 用 biome 条件（沙漠沙 / 丛林土 / 雪带 / 红土） | 中 |
| F11 | 结构适配 | 村庄/遗迹/矿脉随地形（水下遗迹、山顶神庙） | 大 |
| F12 | 测试体系 | 算法回归：高度剖面快照 + 群系分布 + 河网密度断言 | 中 |
| F13 | 文档/发布 | 本文件 + README + 打包发布 | 小 |
| F14 | 湿度调参 | 让 jungle 可达（当前内陆湿度上限 ~0.3） | 小 |

---

## 8. 关键参数总表

| 参数 | 值 | 位置 | 含义 |
|---|---|---|---|
| `SEA_LEVEL` | 63 | Heights | 海平面 |
| `CELL` | 8192 | Heights | 热柱周期格子 |
| `RADIUS_MIN/MAX` | 5000 / 9000 | Heights | 热柱半径 |
| `AMPLITUDE_MIN/MAX` | 52 / 76 | Heights | 抬升幅度 |
| `THICKNESS_SCALE` | 110 | Heights | 厚度→海拔系数（t=1→85） |
| `OCEAN_OFFSET` | 25 | Heights | 海底基准偏移 |
| `SECOND_CORE_WEIGHT` | 0.4 | Heights | 次近核心对厚度贡献 |
| `WARP_AMP` / `WARP_GRID` | 1500 / 4000 | Heights | 边界扭曲幅度 / 波长 |
| `MOUNTAIN_HALF_WIDTH` | 2200 | Heights | 造山带半宽 |
| `RIFT_DEPTH` | 35 | Heights | 裂谷下陷 |
| `DRIFT_MIN/MAX` | 2200 / 3200 | Heights | 漂移半向量 |
| `RIDGE_TOP` / `RIDGE_DROP` | 50 / 15 | Heights | 洋中脊顶 / 落差 |
| `PLATE_RISE_AMP` / `_SCALE` | 0.22 / 5500 | Heights | 抬升传导幅度 / 衰减尺度 |
| `RIVER_DEPTH` | 22 | Heights | 河流下切基准 |
| `TVALLEY_MIN/MAX` | 0.3 / 3.0 | Heights | 谷深归一化范围（⚠️ 注释与实际不符，见 BUG-11） |
| `BASIN_DEPTH` | 15 | Heights | 内流盆地下陷 |
| `DRY_CONTINENTAL` / `DRY_TEMP` | 0.30 / 0.15 | ChunkGenerator | 去水条件 |
| `MIN_HEIGHT` / `MAX_HEIGHT` | −70 / 400 | Heights | 高度声明范围（实测最大 ~351） |
| `CLIMATE_PERIOD` | 8000 | Climate | 温度循环周期 |
| `TEMP_WARP_AMP` | 2000 | Climate | 温度扭曲幅度 |
| `MEANDER_AMP` | 350 | Rivers | 蜿蜒幅度 |
| `CORIOLIS_SHIFT` | 130 | Rivers | 科氏力偏移（⚠️ x=0 硬跳，见 BUG-08） |
| `VALLEY_MIN/MAX` | 7e−5 / 8.5e−4 | Rivers | 遗留势场阈值（死代码） |

---

## 9. 工具链与验证流程

```bash
# 0) 3D 地形审阅图（推荐入口）：出 6 张 PNG + 拼图 + 像素自检
./render_preview.sh
#    → preview/01..06_*.png（出生点宽景/近景、高山、最高峰×2、深海盆地）
#    → wegener_review.png（6 张拼成一张，带标题）
#    → 末尾自动跑 check_render.py（天空占比/内容带宽/带内空隙/材质色系）

# 1) 算法预览（5 张 PNG + ASCII）：秒级，改参即看
./preview.sh 12345 20000 1000            # seed 范围 分辨率 [中心X 中心Z]
./preview.sh 12345 512 512 -16628 5807   # 512 格 1:1 等分辨率

# 2) 等距 3D 渲染（PNG，直接用看图软件打开）
java -cp build/preview Iso3D 12345 4000 -16628 5807 1.6

# 2b) 单张 3D 软件光栅化（带 z-buffer，能看出侧壁与遮挡）
#     参数: seed extent px zStep cx cz exag outfile
java -cp build/preview3d com.wegener.preview.Terrain3D 12345 5000 1000 20 3092 -1320 3.0 out.png

# 3) 灰度高度图（512×512 等分辨率，高度差 → 0-255）
java -cp build/preview GrayMap 12345 512 512 -16628 5807

# 4) 3D HTML（Three.js，注意用 http 服务打开）
python3 -m http.server 8000   # → http://localhost:8000/terrain3d_*.html

# 5) 单点高度查询
java -cp build/preview com.wegener.validate.HeightQuery <x> <z>

# 6) 游戏侧一致性验证（受保存卡影响）
./gradlew build -q && ./gradlew runServer    # 生成 → 停服 → 解析 region
python3 verify_blocks.py

# 7) 快速回归（数据包 JSON + 渲染器采样口径 + 编译）
./validate.sh
```

**编译环境**：`JAVA_HOME=~/.jdks/jdk-21.0.12.1+1`；算法层可单独 `javac`（无 MC 依赖）：

```bash
javac -d build/preview src/main/java/com/wegener/terrain/WegenerRivers.java \
      src/main/java/com/wegener/terrain/WegenerClimate.java \
      src/main/java/com/wegener/terrain/WegenerHeights.java
```

---

## 10. 已知限制（诚实清单）

1. **无法模拟路径/流体**：MC 密度函数每点独立 → 河流是"场近似"，河段长度有限（1000~2000 格），
   不是真正的"源头到海连续河道"；也没有真曲流/牛轭湖。
2. **硬阈值伪影**：多处分带用 `if/else`（BUG-03/04/05），会产生环状悬崖（"断层"感）。
3. **预览与游戏不一致**：`probe` 不含侵蚀（BUG-02）→ 地图与游戏地形有差异。
4. **性能**：约为原版 10 倍生成耗时（BUG-12），大地形范围下明显。
5. **群系覆盖不全**：寒带低地雪原不可达（BUG-09）、丛林稀少（湿度上限）。
6. **游戏侧验证受限**：保存卡为 WSL/devlaunch 环境问题（BUG-15），非算法缺陷；
   `verify_blocks.py` 只能做部分验证。
7. **地表规则未按群系分支**：沙漠可能不长沙（依赖原版群系表面规则兜底）。
8. **文档与注释滞后**：部分注释描述的是旧设计（如 `TVALLEY_MIN` 注释、Rivers 的"谷线骨架"说明）。
