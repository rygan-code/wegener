# Streams Reflowing 逆向分析（外部模组参考）

日期：2026-10-04。状态：**外部模组逆向分析，仅作参考材料，不构成 早期原型 设计前提。**
本文件不改动任何生产身份串、预算或验收门槛，也不代表 早期原型 已有任何行为变更。

分析对象：`Streams Reflowing 2.14.1`，Minecraft 1.21.1 / NeoForge 21.1.173+。
模组主页：<https://www.curseforge.com/minecraft/mc-mods/streams-reflowing>，
Modrinth 项目 ID `oLS8HdJ1`。

相关文档：`TERRAIN_HYDROLOGY_PLAN.md`、`HYDROLOGY_REBASE_DESIGN.md`、
`CLIMATIC_HYDROLOGY_DESIGN.md`、`LAKE_NETWORK_DESIGN.md`、`R4_WATERSHED_PLAN.md`、
`ENGINEERING_DISCIPLINE.md`（D1 证据纪律）。

---

## 0. 证据来源与可信度声明

本文件的全部结论来自字节码，**不是**源码。证据链如下：

| 环节 | 做法 |
|---|---|
| 取件 | CurseForge 页面与 API 均返回 403；改从 Modrinth CDN 取同版本 jar |
| 解包 | `tools/streams-reflowing/StreamsReflowing-1.21.1-neoforge-2.14.1.jar`，563 条目 / 268 class |
| 反编译 | Vineflower 1.10.1（复用 Gradle 缓存），`-Xmx24g` 才恢复 `build()`（3g 会 OOM） |
| 产物 | `tools/streams-reflowing/src2/`（149 个 .java，59454 行）、`tools/streams-reflowing/x/`（资源） |
| 复现 | `tools/sr_decompile.sh`、`tools/sr_decompile2.sh` |

### 成员名的可信度分级

- **可信**：record 组件名、enum 常量、`public` API。`StreamsConfig`、`ColumnPlan`、
  `PlateKey`、`WatershedSize`、`QualityPreset` 的字段名完整保留；`RiverSegment` 虽字段名为
  `x1/z1/y1/w1/sp1`，但其访问器 `widthAt()` / `gradeAt()` / `speedAt()` 反证了语义。
- **不可信**：私有字段与方法名。`NetworkTracer` 内 7600 行 `build()` 的局部变量被重命名为
  `var1..var600`，私有方法全部退化为 `a()` / `b()` / `c()` 重载。
  **下文对这些步骤的命名是本文件的推断，不是原作者的命名。**

推断之所以仍然可靠，靠的是三样东西：真实的数值常量、模块间数据流（`Pt.acc()` 累积量的
传播路径），以及作者自己留下的诊断开关。`streamsreflowing.caldiag` 等系统属性会打印
`[SR-CHAINSTEP]`、`[SR-LAKE]`、`[SR-LAKETRACE]`、`[SR-WIDTH]`、`[SR-MERGE]` 等带语义的日志，
`NetworkTracer` 里还有两组硬编码的阶段名数组（`NetworkTracer.java:122`、`:133`）。

### 引用出处未核实（不作为设计前提）

`META-INF/neoforge.mods.toml` 的 `credits` 字段写着
`Algorithm from the Plate-Local River Generation paper (M. K. Davis III, 2026)`。
**本项目未能核实该文献存在。** Modrinth 上作者本人勾选了
`disclosure_types: ["ai_content", "ai_content_code"]`。
算法本身可读性很高、可独立验证，但**出处引用请勿直接采信**。

---

## 1. 架构：Plate-Local 独立流域

它**不是**原版 `RiverFeature` 那种逐区块独立撒河，而是把世界切成互不相干的"板块"，
每块单独算一整套河网，再裁剪到自己的 Voronoi 胞元内。

### 1.1 板块划分

`core/plate/PlateLattice.java`：

```java
// 格边长 = scale（默认 768），格心按 hash 抖动
seedX(cx, cz) = ((cx + 0.5) + (Hashing.unit(seed, cx, cz, 1) - 0.5) * 2 * jitter) * scale
jitter        = min(0.49, max(0.0, plateJitter))   // 默认 0.45
```

`plateAt(x, z)` 在 3x3 邻域内取**最近格心**，得到抖动的 Voronoi 划分。
`PlateDomain` 再由格心和 `scale` 推出 `[minX, maxX] x [minZ, maxZ]` 的正方形采样框。

默认 `watershedSize = WatershedSize.DEFAULT = BLOCKS_768`（`core/config/WatershedSize.java`）。
模组把该值写入世界目录 `streamsreflowing/<dimension>/`（`WatershedPin`），
**旧世界保持建时尺寸**。

### 1.2 触发方式：不走原版 feature placement

`neoforge/mixin/ChunkStepMixin.java` 在 `ChunkStep.apply` 的 HEAD 注入 `ChunkStepDefer.defer()`：

```java
@Inject(method = {"apply"}, at = {@At("HEAD")}, cancellable = true)
private void streamsreflowing$deferUntilStreamRegionsReady(...)
```

与之呼应，`data/streamsreflowing/worldgen/placed_feature/river.json` 的 `placement` 是**空数组**，
而 `neoforge/biome_modifier/add_rivers.json` 把它挂在 `"step": "lakes"`。
即：注册了 feature 身份，但生成数量与位置**完全由模组自己按区块驱动**。

等待策略（`worldgen/ChunkStepDefer.java`）：同一区块最多让出 3 次；板块构建失败 2 次即放弃等待；
15 秒看门狗；关注半径 48 格。超时后放行并打 `generating it without waiting for them.` 警告。

### 1.3 缓存

`core/RiverEngine.java` 用 `PlateRiverCache` 做内存缓存，
`worldgen/FileNetworkStore.java` 以 `DataInputStream` 落盘（magic `1397902897`），
键为 `PlateKey(cx, cz)`。

---

## 2. 河流生成主流程

全部逻辑集中在 `core/river/NetworkTracer.build()`（`NetworkTracer.java:216`，反编译后 7616 行）。

默认有效参数（精度档 `terrainAccuracyLevel = QualityPreset.MEDIUM`，`StreamsConfigNeo.java:62`）：

| 参数 | 值 | 出处 |
|---|---|---|
| `gridSpacing` | 16 | `QualityPreset.MEDIUM` |
| `terrainSampleSpacing` | 32 | 同上 |
| `valleySnapRadius` | 8 | 同上 |
| `terrainFit` | 4 | 同上（config 项默认 -1 = 跟随档位） |
| `lakeSampleSpacing` | 3 | 同上 |
| `plateScale` | 768 | `WatershedSize.DEFAULT` |
| `minRiverAccumulation` | **6.0（硬编码）** | `StreamsWorldgen.java:1622` |
| `growDensity` | 0.75 | `StreamsConfigNeo.java:94` |
| `baseWidth` / `maxWidth` | 0.4 / 16.0 | `StreamsConfigNeo.java:138,142` |
| `streamDepth` | 0.24 | `StreamsConfigNeo.java:154` |
| `meanderStrength` | 1.2 | `StreamsConfigNeo.java:146` |
| `lakeMinArea` | 1024.0 | `StreamsConfigNeo.java:126` |
| `minStreamLength` | 50 | `StreamsConfigNeo.java:102` |

### 步骤 1 — 降采样

`new LowResGrid(PlateDomain, TerrainSampler, StreamsConfig)`，在 `gridSpacing = 16` 的
规则格上取地形高度。只读，不写世界。

### 步骤 2 — 标记出海口（`NetworkTracer.java:240`-`:330`）

用哨兵高度区分水体（`RiverEngine.OCEAN_SKIP_HEIGHT = -1000.0`、
`RIVER_SKIP_HEIGHT = -1001.0`），由 `TerrainSampler.waterBiomeClass()` 分三类：

- 海洋群系：高度置 `-1000.0`
- **河流群系**：高度置 `-1001.0` 且 `markRiverOutlet()`，并入队

另有"高山河"探测（`streamsreflowing.nohighrivers` 可关）：高于 `seaLevel + 8` 且
8 邻域中 >= 5 个更高的格子判为峰顶；再从河流群系格 BFS 外扩，补齐位于海平面探测之上的河道口。
日志标签 `[SR-MERGE] high-river outlets`。

### 步骤 3 — Priority-Flood 填洼（`:401`-`:480`）★核心

```java
PriorityQueue q = new PriorityQueue<>((a, b) -> Double.compare(filled[a], filled[b]));
```

种子三选一即入队：河流出海口、`height <= seaLevel`、**板块边界格**
（判定见 `NetworkTracer.java:5468`：任一 8 邻居不在本板块域内）。泛洪规则：

```java
filled[n] = Math.max(height[n], filled[c] + 0.001);
```

这个 0.001 增量的作用是**保证全域严格下降、不留水平台地**，从而后续 D8 不会有歧义方向。
把板块边界也设为种子，是每块河网都能排出边界、跨板块缝合的前提。

### 步骤 4 — D8 最陡下降（`:540`-`:571`）

在 **`filled`（填洼面）而非原始地形**上取最大落差邻居，对角线代价按 `1/sqrt(2)` 折算：

```java
double drop = filled[c] - filled[n];
accept = drop > 0
      && ( filled[c] > seaLevel - 2 || drop >= 2.0 || coastal(n) );
```

其中 `coastal` 来自一次受限 BFS：从 `filled <= seaLevel - 4` 的格出发、步数 <= 4。
语义是：**近海平原则要求 >= 2 格真实落差才认可，内陆任何落差都认**，避免沿海平地上
长出大量虚假细流。在填洼面上做 D8，则保证了河能正确穿过洼地（先填后溢）。

### 步骤 5 — 汇流累积（`:575`-`:591`）

格子按 `filled` **降序**排（`:575`），逐格把自身累积量推给 D8 下游：

```java
accum[downstream] += accum[cell];
```

初值为该格的**湿度**，来自 `NoiseBiome` 气候采样（`StreamsWorldgen.java:1577` 的
`WetnessSampler` -> `IPlatformHelper.biomeWetness`），即群系的下落量/湿润度。

### 步骤 6 — 成河判定（`:593`-`:606`）

```java
threshold = 6.0 * growDensity(0.75) = 4.5
          * (16 / gridSpacing)^2      // 仅当 gridSpacing < 16，见 :599
isRiver  = filled > seaLevel && accum >= threshold && !riverOutlet   // :606
```

默认 `gridSpacing = 16`，修正项为 1。阈值 4.5 意味着约 **5 格 x 16² ≈ 1152 blocks²**
（约 36x36）的汇水区即可成河。

### 步骤 7 — 湿度剪枝（`:608`-`:670`）

```java
dryFraction = clamp01((wetness - wetnessDryCutoff(0.2))
                    / max(1e-6, wetnessWetReference(0.7) - wetnessDryCutoff(0.2)))
```

随后做**下游传播**：某格被判为不成立，则其下游也一并作废。
所以干旱群系里被剪掉的支流，会连同它下游的整段河道一起消失，这不是逐格独立过滤。

### 步骤 8 — 湖泊检测与配平（`:672`-`:2050`）

对填洼后的水面做连通域 flood-fill，取区域内最低点与其溢流点，随后：

- **面积门槛**：`lakeMinArea / gridSpacing²` = 1024 / 256 = 4 格
- **竖井型拒绝**：湖底低于海平面且深度远大于宽度（`depth > 0.5 * width`）判为不合理坑洞
- **最大水深**：`3 + 4 * sqrt(area / 2500)`
- **干湿随机排空**：`level -= round(8 * dryFraction * hash)`，干旱区留干湖床，湿润区满湖
- **最小间距拒绝采样** + 薄带剔除（`lakethinband` / `lakethinsoft` 系统属性）

这一段是本文件**推断成分最高**的部分：分支极多（`growFromWater` 的两套水位求解完全不同），
且部分门限由 `hasEstimate()`（地形是否有精确值估计器）切换。仅记结论，不逐条还原。

---

### 步骤 9 — 河段分解（`:1832`-`:2110`）

统计每格入度（`:1836`：`var357[downstream]++`），以**源头（入度 0）与汇流点（入度 >= 2）**
（`:1854`）为种子，沿 D8 向下游走，直到命中下列之一：

| 终止条件 | 语义 |
|---|---|
| `downstream < 0` | 死端 / 源头 |
| 命中湖泊 | 终点取 `lake.level()` |
| `riverOutlet` | 并入原版河 |
| 非河格（accum 不足） | 终点取 `seaLevel` |

长度门槛 `minSeaChainNodes = minStreamLength(50) / gridSpacing(16) = 3`，
不足则丢弃（作者日志标签 `DROP short-stub (under minSeaChainNodes)`）。

### 步骤 10 — 每段塑形（`:3531`-`:3800`）

作者硬编码的阶段名数组（`NetworkTracer.java:122`）：

```java
{"snap", "followGround", "meander", "confine", "smooth", "emit", "band"}
```

对应流程：重采样至 `gridSpacing / terrainFit = 4` 块间距，`band` 阶段在
`valleySnapRadius = 8` 内拟合地形；`followGround` 把 y 重新贴回**真实**地形高度，
纠正粗网格在陡坡的高估（作者称 `dug source`）；随后 `meander`、`confine`（可选）、
`smooth`（3 遍）、`cutoff`、`emit`。

### 步骤 11 — 宽度与流速（`:7504`、`FlowSpeed.java:18`）

宽度是标准的 sqrt 汇水面积律：

```java
width = clamp(baseWidth(0.4) + widthScale(1.0) * sqrt(A / 2500), 0.4, 16.0)   // :7504
```

`A = accum * gridSpacing²`（blocks²）。代入默认：

| 累积格数 | 汇水面积 | 河宽 |
|---|---|---|
| 4.5（阈值） | ≈ 1152 blocks² | ≈ 1.08 |
| 100 | ≈ 25 600 | ≈ 3.6 |
| 1 000 | ≈ 256 000 | ≈ 10.5 |
| ≈ 2 377 | ≈ 608 500 | 16.0（封顶） |

流速是 Manning 形式（`FlowSpeed.java`）：

```java
depthFactor = clamp((max(depth, 0.5) / 2.0)^(1/3), 0.65, 1.35)
speed       = clamp( (slope / 0.1428)^(1/3) * clamp(accum/depth, 0.6, 1.8), 0.25, 2.0 )
```

`SLOPE_REF = 0.142857`、`DEPTH_REF = 2.0`、上下限 `[MIN, MAX] = [0.25, 2.0]`。

### 步骤 12 — 开挖（`worldgen/ChannelBed.java`）

抛物线断面：

```java
centreDepth = 2 * width * streamDepth(0.24)                        // ChannelBed.centreDepth
bowl(d)     = round(2 * width * streamDepth) * (1 - (d/width)^2)  // ChannelBed.bowl
```

另有 `HydraulicGeometry` 扩展，**默认 `OFF`**（`StreamsConfig.defaults()` 末位）：
弯道深槽偏移（`thalwegShift`）、点坝（`onPointBar`，`|curvature| >= 0.14` 且 `|lateral| > 0.3`）、
辫状河分流（`braidIndex`）、三角洲汊口（`deltaMouths`）。这些是可选高级项，不在默认路径上。

---

## 3. 对 早期原型 的可用性评估

**只作为对照与思路来源，不建议照搬。** 四点具体判断：

| 方面 | Streams Reflowing | 对我们的意义 |
|---|---|---|
| 分析网格 | 固定 16 块（4 档位可选） | 我们是固定 64 格完整自然集水区。它用更细网格换形态，我们用更粗网格换可证明性。这是 `HYDROLOGY_REBASE_DESIGN.md` §0 那个"预算不足以枚举一个物理单元"结论的另一种解法：**用分辨率换证明义务**。 |
| 洼地处理 | Priority-Flood + 增量，纯 O(N log N) | 标准做法，可直接对照我们 D8 输水的洼地处理是否等价。注意它用 0.001 增量消除平台，我们若允许水平台地，方向判定必须另有约定。 |
| 连通性证明 | **不证明**，靠"边界也设为种子"强行排水 | 这正是我们要避免的。它能保证视觉上每条河都到海，代价是不承诺该性质；`OCEAN_CONNECTIVITY` 规范要求的是真证明。二者不可直接互换。 |
| 板块边界 | jitter Voronoi + 边界种子 + 跨板块缝合 | 值得单独评估：这是把无上界区域切成有界单元的工程手段。但代价是板块内河网看不到上游邻居的地形高程，跨板块处可能有可见的不连续。 |

一个可直接借用的细节：**增量消除填洼平台**。如果我们的 D8 在填洼面上遇到水平台地，
必须显式定义方向仲裁规则；它用 `filled[n] = max(height[n], filled[c] + 0.001)` 一步规避。

---

## 4. 未验证假设清单

按 `ENGINEERING_DISCIPLINE.md` D1，以下均为推断，**不得作为设计前提**：

1. 各步骤的**命名**（填洼、D8、汇流累积、河段分解等）是本文件的推断，非原作者命名。
2. 步骤 8（湖泊检测）的水位求解分支未完整还原。`growFromWater = true`（默认）走的是
   另一套公式，与 `false` 分支不可混谈。
3. §0 所述的引用文献出处。
4. 未验证它在 **ReWegenerd / Voxy / DistantHorizons / Particular** 等兼容层下的
   实际行为差异。模组有 `RTFBridge`、`DistantHorizonsCompat` 等类，但未做运行时验证。
5. 未做任何**运行时实测**。本文件不含任何截图、方块快照或生成结果验证，
   所有数字都是从常量与公式推算的。

---

## 5. 若要继续深入

优先级从高到低：

1. **实测对照**：用相同 seed 分别开 早期原型 与本模组，在同一比例尺下比对河网密度、
   分汊位置与湖泊配平。这是把本文件从"读码"升级为"可用证据"的唯一途径。
2. **湖泊水位分支**：完整还原 `growFromWater` 默认路径，对照我们的
   `TerrainLakeGeometry` 干湿替换逻辑。
3. **板块边界的缝合质量**：专门看两板块交界处是否出现河道断裂或高度跳变。

---

## 6. 产物清单

```
tools/streams-reflowing/
|-- StreamsReflowing-1.21.1-neoforge-2.14.1.jar   # 原件
|-- src/                                           # 3g 堆反编译（有 OOM 失败）
|-- src2/                                          # 24g 堆反编译（完整，用这个）
`-- x/                                             # 解包资源（datapack / mixins / 配置）
tools/sr_decompile.sh                              # 3g 堆版本
tools/sr_decompile2.sh                             # 24g 堆版本（推荐）
```

诊断用系统属性（`-D` 传入）：

| 属性 | 作用 |
|---|---|
| `streamsreflowing.caldiag` | 打印 `[SR-*]` 全套诊断，含阶段耗时 `[SR-CHAINSTEP]` |
| `streamsreflowing.deepdiag` | 采样器 vs 精确地形高程审计 |
| `streamsreflowing.nohighrivers` | 关闭高山河出海口补齐 |
| `streamsreflowing.legacyshaping` | 切回旧的 snapToValley 塑形路径 |
| `streamsreflowing.lakeminarea=N` | 覆盖最小湖泊面积（默认 1024） |

参考实现在 `NetworkTracer.java:2380`（阶段耗时表）与 `:4641`（`[SR-LAKETRACE]` 图例，
含 `OUTLET / RAISED / BASIN / SUBSEA / RIVER / LAKE` 六类格的定义）。
