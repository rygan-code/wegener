# 早期原型 重构盘点：可复用 / 需替换 / 应彻底清除

日期：2026-09-23
配套规范：[TERRAIN_GEOGRAPHY_SPEC.md](TERRAIN_GEOGRAPHY_SPEC.md)
盘点口径：每个判定都给出**文件、规模、理由、证据**。行数为 `find … | xargs wc -l` 实测。

规模总览：`src/main/java` 17,086 行 / 101 文件；`src/coreTest` + `src/test` 28,868 行 / 90 文件。

---

## 1. 可复用（过程模型与工程设施）

这些模块本身是**过程模型**或**与地理无关的工程设施**，与新规范不冲突。

### 1.1 水文基础（`terrain/hydrology/grid`，7 文件 1,240 行）

| 文件 | 判定 | 理由 |
|---|---|---|
| `DrainageAnalysis` / `Grid` / `GridMath` | 保留 | D8 最陡下降、对角 √2、等高平台规则——真实排水算法 |
| `Depression` / `LakeBalance` | 保留 | 洼地识别与湖泊收支，是真实过程 |
| `LakeNetworkBalance`（541 行） | 保留 | 多湖联立收支 |
| `Runoff` | 保留 | 产流接口 |

### 1.2 洼地层级（`terrain/hydrology/hierarchy`，2 文件 442 行）

`DepressionHierarchy` / `HierarchyNode`：嵌套洼地的父子结构。这是分级思想的雏形，直接服务新规范的 L2。

### 1.3 河湖与侵蚀过程（`terrain/hydrology/region`，大部分）

| 文件 | 行数 | 判定 | 理由 |
|---|---|---|---|
| `ChannelTransport` | 656 | 保留 | 沿程蒸发/入渗、干河床拓扑、水量守恒——真实过程 |
| `ChannelErosion` | 471 | 保留 | 有界下切/泥沙/沉积/排水复核——真实过程 |
| `TerrainLakeGeometry` | 396 | 保留 | 湖盆几何与岸线 |
| `CatchmentRunoff` | 338 | 保留 | 汇水区产流 |
| `ClimaticHydrology` | 421 | 保留 | 气候驱动的湿区替换与山口回注 |
| `CoupledClimaticHydrology` | 304 | **替换** | 它是全项目唯一「迭代到收敛」的求解器（`sourceScales` 流域级比例反馈 + 容差 1e-6 + 最多 12 轮 + `NOT_CONVERGED`）。规范 P8 禁止迭代：改为**沿程本地扣损 + 下游拓扑序单遍**，环就消失了（§5.10.4）。湖网本身（`LakeNetworkBalance`）已经是排序+并查集+knots 二分的单遍实现，可保留 |
| `TransportedHydrology` | — | 保留 | 盆地聚合收支 |
| `HydrologyClimate` | 241 | 保留 | 降水/温度/损失近似 |
| `HydrologyCalibration` | — | 保留（需改标定源） | 单位与数据集契约；标定数值要换成 §2 的真实值 |
| `ChannelMaterialProfile` | — | 保留 | 地壳/土壤/植被→可蚀性的映射；输入源要换成新地壳模型 |
| `ChannelNetwork` | 326 | 保留 | 以实际 Q、坡度、K 分类成河，不是绘图阈值 |
| `RegionalDrainage` | — | 保留 | 区域排水装配 |
| `BoundedRelief` / `CatchmentOutline` | — | 保留 | 有界起伏与集水区轮廓 |
| `PotentialSupplySummary` / `UpperWatershedSummary` / `UpperLakeNetwork` | — | 保留 | 上级摘要思想，正是新规范 L2 的基础 |
| `CrossRegionTransport` | 265 | 保留 | 跨区交接显式传递 |

### 1.4 管线与列契约（`terrain/pipeline`，18 文件 2,341 行）

| 文件 | 判定 | 理由 |
|---|---|---|
| `WorldgenContext` / `RegionalSnapshotRequest` / `SingleFlightCache` / `RegionalCacheBudget` | 保留 | 身份与缓存设施，符合 P6 |
| `HydroSample` / `Hydrology` / `MacroTerrain` / `ErodedTerrain` / `FinalWorldgenSample` | 保留 | 分层接口，正是新规范 L1/L3/L5 的接缝 |
| `FinalColumnContract` | 保留 | 静态水柱契约（含本轮修的「局部床面必须低于水面」） |
| `RegionalHydrology` / `RegionalErodedTerrain` / `WorldgenPipeline` | 保留 | 区域装配与列适配 |
| `RegionalSnapshotBuilder`（773 行） | **重构** | 装配流程可留，但内部依赖的规划器要换成分级摘要 |
| `RegionalFailure` / `RegionalPartitionFailure` | 保留 | 失败语义 |
| `StaticHydrology` | **删除** | 兼容路径，违反 P3（单一地形真相） |

### 1.5 Minecraft 接线（`terrain/`）

| 文件 | 判定 | 理由 |
|---|---|---|
| `WegenerChunkGenerator`（845 行） | 保留 | 海/湖/河/干河床分类、保水谓词、含水方块处理——工程成果 |
| `WegenerDensityFunction` / `ThicknessDensityFunction` / `ClimateDensityFunction` | 保留（改数据源） | 密度函数接口正确，输入要换成新地形 |
| `WegenerBiomeSource` | 保留 | 群系接线 |
| `WegenerClimate` | 保留 | 气候接口 |
| `WegenerSeed` / `WorldGenLimits` | 保留 | 种子与上限 |

### 1.6 构造层中真正有价值的部分（`terrain/geology`，759 行）

| 部分 | 判定 | 理由 |
|---|---|---|
| `PlateTectonics` 的**站点/Voronoi 几何、缓存、上界包络**（约 300 行） | 保留 | 有严格几何界与有限裁剪证明的基础设施 |
| `PlateTectonics` 的**板块属性生成**（约 100 行，`PlateTectonics.java:396`） | **替换** | 运动方向/年龄/抗性全部哈希随机，无地球含义；且**板块几何本身违反规范 §4.1**，见下 |
| `PlateTectonics` 的**板块几何**（站点 = 每 8192 格一个、抖动 [0.3,0.7]） | **替换** | 抖动方格 Voronoi：尺寸近乎等大（违反幂律）、边数集中在 4–6、**边走向系统性对齐格点方向**（违反「不得有系统性格点方向」）、边界是零宽刚性切口（违反「有宽度、可弥散」） |
| `TectonicBoundary` 的**剖面函数**（约 200 行） | 保留 | 海沟/弧/弧后/前陆/裂谷/转换崖的连续剖面 |
| `TectonicBoundary` 的**驱动参数** | **替换** | 由真实运动学与地壳类型驱动，而不是 `amp = 1.6·(52+24·(0.65·t+0.35·r))` |
| `TectonicBoundary` 的「洋壳越老越易俯冲」（`TectonicBoundary.java:96`） | 保留 | 这是全项目少数真实规则之一 |
| `SubmergedSupport` 的包络证书（106 行） | 保留 | 「整个盒子都在海面以下」的可证证书 |

---

## 2. 需替换（重写，约 3,500 行）

| 目标 | 现有实现 | 新实现 |
|---|---|---|
| 大陆与地壳形状 | `WegenerHeights` 的装饰掩膜 + 核心场（`continentalField`、`buildCellHotspots`、`CellCore`、`ContinentalProfile`） | 板块驱动的地壳厚度/密度场 + Airy 均衡（规范 §3.1–3.2） |
| 板块几何与属性 | `PlateTectonics.buildSite`（抖动方格 Voronoi + 哈希运动/年龄/抗性） | **幂律尺寸的不规则多边形镶嵌**（边数分布、无格点方向、边界带宽度与弥散边界）+ 欧拉极相对运动 + 地壳/年龄**空间场**（规范 §4.1–4.3） |
| 高程映射 | `THICKNESS_SCALE = 140`、`OCEAN_OFFSET = 25`（归一化玩具） | 真实密度的 Airy 均衡 + 全局单一线性压缩（规范 §2.6） |
| 海洋连通证明 | `watershed/` 中**只服务"逐格走到海"的那部分**：`NaturalWatersheds`、`OceanConnectivity`、`OceanCorridorSearch`、`SublevelTileIndex`、`TiledTerrainSampler`、`WorldMarinePlan`、`MarineBoundary`（约 2,540 行的大部分） | **直接删除**：规范 §5.8 取消了「区域闭包/覆盖率证明」与「全世界可解」要求，改为**按需求解 + 显式声明终点类型**（海洋 / 湖泊 / 内流盆地 / 跨区交接 / 未解析），不强制入海 |
| 山口与洼地结构（同一个包里） | `SharedSpillGraph`、`SpillMergeHierarchy`、`LevelBasinResolver`、`OceanReferences` | **保留**：这些是**山口图的构造与合并**，不依赖"证明入海"。规范 §5.10.2 的 fill–spill–merge 与参数 `LAKE_SILL_SOURCE` 明确要求山口来自这一层。**注意不要把整个 `watershed/` 包一起删掉** |
| 区域/海岸规划 | `region/` 的 `DivideDomainPlanner`(457)、`CoastalDomainPlanner`(342)、`SparseCoastalPlanner`(156)、`CoastalDrainageForest`(228)、`RootedSpillForest`(169)、`DrainageDomain`(90)，共 1,442 行 | 大部分随闭包证明一起删除；只保留不依赖「证明入海」的部分（集水区轮廓、上级摘要作为**可选**的加速结构，不再是正确性前提） |

**为什么这是「直接删除」而不是「替换」**：现有设计要求「从任意点到海洋有一条
逐格证明路径」，大陆越大越不可解——实测场波长 4 格（32768）时中心 9 点 **0/9** 可解，
缩到 1 格才 9/9（`TERRAIN_HYDROLOGY_PROGRESS.md`）。这曾是大陆被迫做小的直接原因。

规范 v2 §5.（水系）最终给出的答案不是「换一种证明方式」，而是**取消这个证明要求**：
改按需求解、区域外不解也不声明，终点类型显式列出（海洋 / 湖泊 / 内流盆地 /
跨区交接 / 未解析），**不强制入海**。于是：

- 尺度上，一个 4000 km 宽的大陆只有约 2400 格 = 37 个水文格，闭包压力本就消失；
- 因果上，取消它才是把「地理 → 计算」的顺序摆正——不再让计算预算倒推大陆尺寸。

配套的成本论证（规范 §5.8）：D8 路由在 4096² 区域、16 格距下只有 65,536 格（毫秒级），
8 格距 262,144 格（几毫秒）；P3/P4 只在成河格+湖泊+河谷廊道（10–30%）上跑。

---

## 3. 应彻底清除

### 3.1 v13/v14 装饰掩膜的全部实现与参数

`WegenerHeights.java` 中：

| 符号 | 说明 |
|---|---|
| `ContinentalProfile` 记录与 `PRODUCTION_CONTINENTAL_PROFILE` | 装饰掩膜的参数化：`coresPerCell`、`radiusMin/Max`、`twinPercent`、`secondCoreWeight`、`saddleSuppression`、`stratification`、`coastalCompensation`、`regionalBias`、`regionalThreshold` |
| `CONTINENT_WAVES` / `CONTINENT_WAVELENGTH` / `CONTINENT_WAVELENGTH_SPREAD` / `REGIONAL_GAIN` / `CONTINENT_CORE_RELIEF_DAMP` | 平面波掩膜参数（本轮刚加的，同样清除） |
| `continentalField` / `buildContinentWaves` / `mixHash` | 平面波掩膜实现 |
| `buildCellHotspots` / `CellCore` / `hotspotCache` / `LAND_THRESHOLD` | 核心场（装饰性 Voronoi 控制点） |
| `crustEnvelope` / `crustUpper` 中的掩膜项与 `maskLowerOverBox` | 为装饰掩膜打的包络补丁 |
| `MASK_LATTICE_OFFSET`、`WARP_*`、`REGIONAL_*` | 全部为掩膜服务 |

**判定理由**：这些符号没有一个能对应到地球上的量（违反 P7）。保留任何一个都会让
「地理优先」变成口号。

### 3.2 旧河谷下切（第二套侵蚀）

| 符号 | 位置 |
|---|---|
| `WegenerRivers`（整文件） | `src/main/java/com/wegener/terrain/WegenerRivers.java` |
| `terrainValley` / `erode` / `WegenerHeights.heightAt` 的侵蚀层 | `WegenerHeights.java:437/500/620+` |
| `WegenerRivers` 的调用方 | `StaticHydrology`、`TerrainPreview`、`Terrain3D` |

**判定理由**：违反 P3。实测：

- `WegenerDensityFunction.compute` 用 `t.heightAt(...)`（含旧河谷下切）生成地形密度，
  **完全不查区域快照**；
- `WegenerChunkGenerator` 随后用 `adjustColumnHeight(...)` 把列高**改写成** P4 床面；
- `WegenerBiomeSource.java:126` 在 `boundErodedTerrain` 为空时回退到 `heightAt`。

也就是说：旧下切层仍在为每个方块付费计算，其结果随后被覆盖；而在快照覆盖之外、
群系采样与出生点搜索里它又是**真实生效**的地形。这正是「同一列两个真相」。

### 3.3 兼容路径与过时文档

| 目标 | 说明 |
|---|---|
| `pipeline/StaticHydrology.java` | 兼容水文，违反 P3 |
| `compatibilityHydrology` 开关与相关分支 | 同上 |
| 掩膜标定工具：`tools/sweep_continent_mask.sh`、`tools/sweep_plain_height.sh`、`tools/sweep_plain_ratio.sh`、`tools/diag_structure_detail.sh`、`tools/probe_heights.jsh`、`tools/probe_peaks.jsh` | 服务于已删除的掩膜 |
| 钉在旧坐标上的夹具（`CrossRegionHandoffCheck`、`OceanCorridorCheck`、`MarineBoundaryCheck`、`WorldMarinePlanCheck`、`RegionalWideRecoveryCheck`、`TerrainRegressionCheck` 的峰值见证等） | **重新推导**，不是继续改数字；改数字会把「回归」变成「跟着实现走」 |
| 专题设计文档中被判为替换/清除的模块（`DIVIDE_DOMAIN_DESIGN.md`、`COASTAL_DOMAIN_DESIGN.md`、`WORLD_MARINE_DESIGN.md`、`MARINE_SUPPORT_DESIGN.md`、`OCEAN_REFERENCE_DESIGN.md`、`CRUST_MARINE_PROVENANCE.md`） | 标记为历史 |

### 3.4 明确**不删**的东西

- `TERRAIN_HYDROLOGY_PROGRESS.md`（2,101 行）：逐轮证据日志，包含所有失败记录，必须保留。
- 全部 `preview/p*` 目录：历史证据，保留。
- 被判为「保留」的模块对应的设计文档与检查：继续有效。

---

## 4. 迁移顺序（与规范 §8 对应）

| 步骤 | 动作 | 风险 |
|---|---|---|
| 1 | 建 `geology/plates`：欧拉极板块 + 年龄场 + 地壳类型；**独立于现有代码**，先用纯算法检查验收 | 低（新代码） |
| 2 | 建 `geology/crust`：Airy 均衡 + 全局压缩；输出与现有 `MacroTerrain` 接口对齐 | 中（替换高程源） |
| 3 | 把 `TectonicBoundary` 的剖面接到新运动学上 | 中 |
| 4 | 建多分辨率水系（L2），先只做摘要链与海洋连通证明 | 高（核心重构） |
| 5 | 把现有 L3/L4 过程模型接到 L2 上 | 中 |
| 6 | 切换 `heightAt` 到单一真相，删除旧河谷下切 | 中 |
| 7 | 删除装饰掩膜与兼容路径 | 低（已无人依赖） |
| 8 | 重新推导全部夹具与验收报告 | 中 |

---

## 5. 本轮（v14）已确认要回退的具体改动

按用户 2026-09-23 判定，以下本轮改动**全部作废**：

| 改动 | 状态 |
|---|---|
| 细胞式大陆核掩膜（v14a） | 作废，删除 |
| 平面波大陆场（v14b，本轮最后一步） | 作废，删除 |
| `MASK_LATTICE_OFFSET`、核抖动、海岸摆动、掩膜扭曲 | 作废，删除 |
| 掩膜标定脚本与 7 个种子筛选日志 | 作废，工具删除、日志保留为历史 |

以下本轮改动**保留**（它们是真实缺陷的修复，与掩膜无关）：

| 改动 | 保留理由 |
|---|---|
| `RegionalErodedTerrain` 横向剖面只下切（v3） | 修复「河床被抬到水面之上」，是真实契约违背 |
| `crustEnvelope` 补上掩膜项的做法 | 掩膜删除后该补丁随之删除；但**「包络必须覆盖全部厚度项」这条教训保留** |
| `TerrainRegressionCheck` 的峰值见证改为确定性网格采样 | 「峰值见证会随地形身份失效」是真问题，新规范下改用 §7 的统计验收 |
| `GeologyRegressionCheck` 的确定性网格采样 | 同上：64 个随机点不足以证明「存在高山起伏」 |
| `MarineFixtureReport` 的窗口参数化 | 工具改进，保留 |
| `tools/run_macro_structure.sh`、`MacroStructureProbe` | 结构度量本身有用（按种子独立报告，不做误导性聚合） |
