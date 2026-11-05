# 魏格纳（Wegener）地形参数登记表

> **2026-10-21 魏格纳适用边界（决策[0026](decisions/0026-from-scratch-rebuild.md)）。** 参数登记制（P2）与来源类别规则继续有效，新代码常量一律照此登记。本表数值为 早期原型 的登记/标定继承默认值：「原型标定」类的标定日志在 早期原型归档（断链约定见 [STATUS.md](STATUS.md)）；各参数对魏格纳新实现的适用性在对应模块开发时逐条重申，退役水文模型（0002）相关参数仅作历史。

> **2026-10-17 预算登记澄清：参数数值不变。** 本表generated backend/index 8M、旧连续水面阶段8M各有范围；用户50M为持续有效的隔离诊断授权，未替换生产默认。SRA1数学组件8M／位长／时间保护另有实验合同，计数不能直接与Java账相加或当chunk费用。当前完整新版产品性能未测定；详见[来源与适用范围](../preview/budget-proof-policy-audit-20261017/REPORT.md)。

配套规范：[SPEC.md](SPEC.md) 原则 P2。

**规则**：所有影响地形的常量必须在此登记。代码里出现未登记的常量即为不合格（验收见规范 §8.4）。
来源类别只能是：`原版对照` / `用户指定` / `地理常识范围` / `原型标定`（后者必须附标定日志路径）。

---

## 1. 尺度与坐标系

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `POLAR_SPAN_BLOCKS` | 南极到北极的格数 | 格 | 4000–24000 | 12000 | 用户指定 | §8.2 气候带 |
| `LATITUDE_PERIOD_BLOCKS` | 完整纬度周期（南→北→南） | 格 | 2×`POLAR_SPAN_BLOCKS` | 24000 | 用户指定 | §8.2 |
| `SEA_LEVEL` | 海平面 | Y | 固定 | 63 | 原版对照 | §8.1 |
| `TERRAIN_MAX_Y` | 地形生成上限 | Y | 固定 | 380 | 用户指定 | §8.1 |
| `BUILD_MAX_Y` | 建造上限（排他） | Y | 固定 | 512 | 用户指定 | §8.1 |
| `WORLD_MIN_Y` | 世界下限 | Y | 固定 | −64 | 原版对照 | §8.1 |

---

## 2. 海陆分配

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `LAND_FRACTION` | 初始宏观阶段陆地面积占比 | 比例 | 0.35–0.45 | 0.40 | 用户指定 | §8.2 |
| `LAND_FRACTION_TARGET` | 目标均值 | 比例 | — | 0.40 | 用户指定 | §8.2 |

注：该口径只看**初始宏观阶段**；河流下切与湖盆蓄水不作为该比例依据（用户 2026-09-23 确认）。

---

## 3. 海洋地形

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `SHELF_TOP_Y` | 大陆架外缘 | Y | 54–60 | 56 | 原版对照 | §8.1 |
| `SLOPE_BOTTOM_Y` | 大陆坡脚 | Y | 40–50 | 45 | 原版对照 | §8.1 |
| `ABYSSAL_TOP_Y` | 深海平原顶 | Y | 40–50 | 45 | 原版对照 | §8.2 |
| `ABYSSAL_BOTTOM_Y` | 深海平原底 | Y | 30–40 | 35 | 原版对照 | §8.2 |
| `RIDGE_CREST_Y` | 洋中脊轴 | Y | 48–58 | 52 | 地理常识范围 | §8.1 |
| `TRENCH_FLOOR_Y` | 海沟底 | Y | 15–35 | 25 | 地理常识范围 | §8.1 |

---

## 4. 陆地地形

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `BEACH_TOP_Y` | 海滩上沿 | Y | 64–68 | 66 | 原版对照 | §8.1 |
| `PLAIN_TOP_Y` | 平原/低地上沿 | Y | 76–86 | 80 | 用户指定 | §8.2 |
| `HILL_TOP_Y` | 丘陵上沿 | Y | 95–110 | 100 | 用户指定 | §8.2 |
| `MOUNTAIN_TOP_Y` | 山地上沿 | Y | 180–220 | 200 | 用户指定 | §8.2 |
| `PEAK_TOP_Y` | 高峰上沿 | Y | ≤380 | 380 | 用户指定 | §8.1 |

---

## 5. 板块与地壳（对应规范 §4）

### 5.1 板块几何（声明的先验）

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `PLATE_NEIGHBOR_ITERATION` | 原子和最终区域邻接的只读遍历顺序 | 枚举 | 节点/区域编号严格升序 | **升序** | **用户指定（2026-10-11批准确定性修复）** | `canonicalAdjacencyCheck`；证据 `preview/p0-b-conservative-20261010/canonical-adjacency-20261011/` |
| `CANONICAL_ADJACENCY_REVISION` | 排序后的地形版本身份后缀 | 字符串 | `canonical-adjacency-v1` | **`canonical-adjacency-v1`** | **用户指定（2026-10-11）** | P6；`canonicalAdjacencyCheck` |
| `PLATE_TOTAL_COUNT` | 单个 12000×12000 窗口内的板块总数 | 个 | 40–55 | **48** | 用户指定（地球约 52） | §8.7.1 |
| `PLATE_MAJOR_COUNT` | 其中的大板块数 | 个 | 6–8 | **7** | 用户指定（地球 7 大板块） | §8.7.1 |
| `PLATE_MAJOR_AREA_FRACTION` | 大板块合计面积占比 | 比例 | 0.85–0.92 | **0.88** | 用户指定 | §8.7.1 |
| `PLATE_AREA_CDF_EXPONENT` | 面积分布幂律指数 β（累积式 `N(>A) ∝ A^-β`），只作用于小板块尾部 | — | 0.40–0.75 | **0.57** | 原型标定（`tools/derive_plate_scale.py`） | §8.7.1 |
| `PLATE_AREA_RATIO_MIN` | 最大面积 / 中位面积 下限 | 倍 | ≥20 | 40 | 地理常识范围 | §8.7.1 |
| `PLATE_EDGE_COUNT_MIN` | 单个板块最少边数 | 条 | 3–5 | 3 | 地理常识范围 | §8.7.1 |
| `PLATE_EDGE_COUNT_MAX` | 单个板块最多边数 | 条 | 6–12 | 9 | 地理常识范围 | §8.7.1 |
| `PLATE_EDGE_SAGITTA_MIN` | 单条边偏离直线的最大距离下限 | 格 | ≥8 | 24 | 用户指定 | §8.7.1 |
| `PLATE_EDGE_AZIMUTH_BIAS_MAX` | 边方位角在格点方向上的允许超额 | — | ≤0.15 | 0.05 | 用户指定 | §8.7.1 |
| `BOUNDARY_WIDTH_MIN` | 边界带最小宽度 | 格 | ≥16 | 48 | 地理常识范围 | §8.7.1 |
| `BOUNDARY_WIDTH_SPREAD` | 边界带宽度沿走向的相对标准差 | 比例 | 0.15–0.6 | 0.3 | 用户指定 | §8.7.1 |
| `DIFFUSE_BOUNDARY_FRACTION` | 弥散边界占比 | 比例 | 0.05–0.4 | 0.15 | 地理常识范围 | §8.7.1 |

### 5.2 地壳与年龄场

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `CRUST_THICKNESS_CONT_MIN` | 陆壳厚度下限 | km | 25–35 | 30 | 地理常识范围 | §8.7.2 |
| `CRUST_THICKNESS_CONT_MAX` | 陆壳厚度上限 | km | 45–75 | 60 | 地理常识范围 | §8.7.2 |
| `CRUST_THICKNESS_OCEAN_MIN` | 洋壳厚度下限 | km | 4–7 | 5 | 地理常识范围 | §8.7.2 |
| `CRUST_THICKNESS_OCEAN_MAX` | 洋壳厚度上限 | km | 7–12 | 9 | 地理常识范围 | §8.7.2 |
| `CRUST_DENSITY_CONT` | 陆壳密度 | g/cm³ | 2.6–2.85 | 2.75 | 地理常识范围 | §8.7.2 |
| `CRUST_DENSITY_OCEAN` | 洋壳密度 | g/cm³ | 2.85–3.05 | 2.95 | 地理常识范围 | §8.7.2 |
| `MANTLE_DENSITY` | 地幔密度 | g/cm³ | 3.25–3.35 | 3.30 | 地理常识范围 | §8.7.2 |
| `OCEANIC_AGE_MAX` | 洋壳年龄上限 | Ma | 150–200 | 200 | 地理常识范围 | §8.7.3 |
| `AGE_DISTANCE_PROXY` | 是否用「距脊距离」近似年龄 | 布尔 | 必须为 true 且写进身份 | true | 用户指定 | §8.7.3 |
| `HALF_SPREADING_RATE` | **半扩张速率**（距离→年龄的换算系数） | mm/yr | 10–50 | 25 | 地理常识范围 | §8.7.3 |
| `RIDGE_AXIS_Y` | 洋中脊轴锚点 | Y | 48–58 | 52 | 地理常识范围 | §8.7.3 |
| `ABYSSAL_ASYMPTOTE_Y` | 深海平原渐近深度锚点 | Y | 32–45 | 38 | 原版对照 | §8.7.3 |
| `DEPTH_AGE_FLATTEN_TAU` | 深度—年龄在 80 Ma 后的趋平时间常数 τ | Ma | 15–40 | 19 | 原型标定 | §8.7.3 |

**距离 → 年龄**：`t(距脊距离) = 距脊距离 / HALF_SPREADING_RATE`。
默认 25 mm/yr = 25 km/Myr；按 1 格 ≈ 1.67 km 换算为 **≈15 格/Myr**。

**导出量（不登记为可调参数，只报告）**：

| 导出量 | 算式 | 默认结果 |
|---|---|---|
| 单侧洋盆最大宽度 | `OCEANIC_AGE_MAX × HALF_SPREADING_RATE`（换算成格） | ≈3000 格 |
| 成熟洋盆宽度 | 单侧 × 2 | ≈6000 格（= 12000 格视野的一半） |

> 想要更窄或更宽的海洋，改的是 `HALF_SPREADING_RATE`，而不是另外画海洋形状。

### 5.3 边界类型（相对运动 × 两侧地壳）

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `CONVERGENCE_THRESHOLD` | 判定为汇聚的法向速度阈值 | 相对单位 | 0.01–0.05 | 0.02 | 原型标定 | §8.7.4 |
| `TRANSFORM_SLIP_THRESHOLD` | 判定为走滑的切向速度阈值 | 相对单位 | 0.01–0.05 | 0.02 | 原型标定 | §8.7.4 |
| `SUBDUCT_OLDER_SIDE` | 洋洋汇聚时老洋壳优先俯冲 | 布尔 | true | true | 地理常识范围 | §8.7.4 |

---

## 6. 构造地貌（映射到 §4 的 Y 区间）

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `TRENCH_DEPTH_Y` | 海沟相对深海平原的深度 | 格 | 10–25 | 15 | 地理常识范围 | §8.1 |
| `ARC_CREST_Y` | 俯冲弧顶 | Y | 80–200 | 140 | 地理常识范围 | §8.1 |
| `ARC_OFFSET_BLOCKS` | 弧到海沟的水平距离 | 格 | 60–400 | 150 | 地理常识范围 | §8.1 |
| `COLLISION_PLATEAU_Y` | 碰撞高原顶 | Y | 200–380 | 300 | 地理常识范围 | §8.1 |
| `RIFT_SHOULDER_LIFT` | 裂谷肩部抬升 | 格 | 10–40 | 20 | 地理常识范围 | §8.1 |
| `TRANSFORM_SCARP_HEIGHT` | 转换断层崖高 | 格 | 5–40 | 15 | 地理常识范围 | §8.1 |
| `UPLIFT_SCALE` | 构造层整体垂直缩放；R3 用局部边界选择性产生实际高峰，不再是 R2 低地基准 | 比例 | 0.4–1.35 | 1.10 | R3 边界标定（`geologyCheck` + `r2MacroCheck`） | §8.2 |
| `BLEND_POWER` | FinalGraph 多边界权重锐化指数；保留连续混合，同时避免海沟/弧/山带被邻边平均抹平 | 整数指数 | 1–12 | 8 | R3 边界标定（`r3SubductionCheck` + `continentalScaleReportCheck` 性能） | §8.2 |
| `SUBDUCTION_SCALE` | 俯冲弧振幅缩放；海沟深度由独立常数控制，不随该比例放大 | 比例 | 0–2 | 1.6 | R3-A 俯冲标定（`r3SubductionCheck` + `geologyCheck`） | §8.1 |
| `RIFT_GRABEN_DEPTH` | 大陆裂谷中央凹陷深度 | 格 | 20–60 | 42 | R3-C 合成剖面标定（`r3BoundaryLandformCheck`） | §8.1 |
| `RIFT_SHOULDER_HEIGHT` | 大陆裂谷肩部抬升 | 格 | 10–40 | 26 | R3-C 合成剖面标定（`r3BoundaryLandformCheck`） | §8.1 |
| `TRANSFORM_SCARP_HEIGHT` | 转换断层崖高度 | 格 | 10–40 | 30 | R3-C 合成剖面标定（`r3BoundaryLandformCheck`） | §8.1 |
| `PULL_APART_DEPTH` | 转换断层拉分盆地深度 | 格 | 20–80 | 60 | R3-C 合成剖面标定（`r3BoundaryLandformCheck`） | §8.1 |

---

## 7. 气候

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `CLIMATE_BANDS` | 半球主气候带数 | 个 | 3–6 | 4 | 用户指定 | §8.2 |
| `SNOW_LINE_Y` | 雪线 | Y | 120–160 | 140 | 用户指定 | §8.2 |
| `LAPSE_PER_100Y` | 每升高 100 格的降温 | 相对单位 | 0.05–0.2 | 0.1 | 用户指定 | §8.2 |
| `WINDWARD_GAIN` | 迎风坡降水增强倍数 | 倍 | 1.5–3.0 | 2.0 | 地理常识范围 | §8.2 |
| `LEEWARD_LOSS` | 背风坡降水衰减倍数 | 倍 | 0.2–0.6 | 0.35 | 地理常识范围 | §8.2 |
| `PREVAILING_WIND_MODEL` | 随 Z 纬度连续变化的 X 向风带 | 枚举 | `latitude-banded-x-v1` | `latitude-banded-x-v1` | 原型标定（赤道/极地东风、中纬西风） | §3.4 / §8.2 |
| `UPWIND_DISTANCE` | 地形降水采样距离，按风带强度缩短 | 格 | 0–2048 | 1024 | 原型标定 | §8.2 |
| `OCEANIC_SAMPLE_DISTANCE` | 海洋性湿润来源的东西向对照距离 | 格 | 500–4000 | 1500 | 原型标定 | §8.2 |

---

## 8. 水系与水体：方案 W1（见规范 §5）

### 8.1 方案与权威划分

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `WATER_SCHEME` | 水体方案 | 枚举 | W1（=原版填水 + 声明水位覆盖） | **W1** | 用户指定 | §8.5 |
| `SEA_LEVEL_FOR_AQUIFER` | 含水层恒定水位所依赖的海平面 | Y | 固定 | 63 | 原版对照 | §8.5 |
| `HEAD_SHORT_CIRCUIT` | 海洋列（`head == 63`）跳过清理扫描 | 布尔 | true | true | 用户指定 | §8.5 |
| `STAGE_REPLAY_STAGES` | 需要重放列契约的生成阶段数 | 个 | 固定 4 | 4 | 用户指定 | §8.5 |

### 8.2 路由与河网

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `ROUTING_SPACING` | 排水格距 | 格 | 8 / 16 | **16** | 用户指定（8 为后续选项） | §8.5 |
| `ROUTING_COST_RISE_WEIGHT` | 形态层最小代价中「上升量」的权重 | — | 1–10 | 3 | 原型标定 | §8.5 |
| `STREAM_INITIATION_CELLS` | 起沟阈值（**按格数**计） | 格 | 待标定 | **待定** | 原型标定 | §8.5 |
| `SOURCE_LOCAL_MINIMUM` | 源头取格内局部凹点而非格心 | 布尔 | true | true | 用户指定 | §8.5 |
| `HACK_LAW_COEFF` | Hack 律系数 `A = (L/k)^h` | — | 1.0–2.0 | 1.4 | 地理常识范围 | §8.5 |
| `HACK_LAW_EXPONENT` | Hack 律指数 h | — | 1.4–1.8 | 1.667 | 地理常识范围 | §8.5 |
| `DRY_CLIMATE_THRESHOLD_GAIN` | 干旱区起沟阈值的放大倍数 | 倍 | 1.5–5 | 2.5 | 地理常识范围 | §8.5 |

### 8.3 河流几何

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `REACH_ROOT_INVERSE_STEPS` | 单变量多项式按导数事件分成单调段后的固定反演工作；无收敛容差 | 步 | 固定64 | 64 | 原型标定（IEEE double参数区间；解析及独立稠密界验证日志） | `regionalReachGeometryCheck`；`preview/dw1-p5-preparation-20261011/reach-geometry.log` |
| `P4_COLUMN_BASIS` | 完整已解侵蚀前后DEM的连续双线性重建，保留节点；上限相对连续侵蚀前面 | 枚举 | `resolved-dem-bilinear` | `resolved-dem-bilinear` | 用户指定（2026-10-11 批准D-W2-BASE） | SPEC §6.2.2；`regionalContinuousColumnsCheck` |
| `P4_SPATIAL_VOLUME_APPROX` | 空间列细化未定义三维泥沙体积模型，节点账本与体积不混称 | 布尔 | true | true | 用户指定（D-W2批准范围） | 河谷细化报告；R5体积模型待独立决定 |
| `P4_PROTECTION_TRANSITION` | 已解湖/岸节点单元及真实出口保护的平滑过渡，保留邻近节点原值 | 格 | `gridSpacing/2` | 生产64格路由对应32格过渡 | 原型标定（独立平面/保护/节点验证） | `regionalContinuousColumnsCheck`；`preview/dw2-continuous-columns-20261011/independent-kernel.log` |
| `RIVER_COLUMN_RASTER` | 方块柱与连续河带的水平正面积相交；边界接触不算，名义宽度与离散扩宽分开记录 | 枚举 | `positive-column-intersection` | `positive-column-intersection` | 用户指定（2026-10-11 批准D-W1） | SPEC §6.2.1；`regionalReachGeometryCheck`；`preview/r4-r5-audit-20261011/raster-options.log` |
| `MIN_WIDTH` | 最小河宽 | 格 | 1–4 | 2 | 用户指定 | §8.5 |
| `WIDTH_SCALE` | 宽度随 `∛Q` 的缩放 | 格 | 0.1–2 | 0.5 | 原型标定 | §8.5 |
| `MIN_DEPTH` | 最小水深 | 格 | 1–3 | 1 | 用户指定 | §8.5 |
| `DEPTH_SCALE` | 深度随 `√(Q·S)` 的缩放 | 格 | 0.05–1 | 0.3 | 原型标定 | §8.5 |
| `BACKWATER_CAP` | 回水抬升上限 | 格 | 0（=不限）/ 5–60 | **0（不限）** | 用户指定（2026-09-25 已定） | §8.5 |

**注意**：本方案**不登记坡度下限**，也不登记瀑布判定阈值——
落差是地形的结果，不是设计量（规范 §5.7）。

**`BACKWATER_CAP = 0` 的依据**（P206 实测，2026-09-25）：seed 7、17,950 条湿河段中，
回水抬升最大 **8.72 格**、p99 为 7.67 格、**93.27% 在 1 格以内**、**无一条超过 20 格**；
271 个链根的锚点**全部是湖泊**。因此三个候选方案均不适用——参数抑制是永不触发的死参数，
下切在结构上被 `LAKE_BASIN_PROTECTED` / `OUTLET_PROTECT_RANGE` 禁止（湖盆与出流河段不许下切，
以保住 `LAKE_SINGLE_SOLVE` 的单遍求解），漫成湖在个位数格量级下没有可见效果。
证据：`preview/p206-backwater-lift/report.txt`；记录见 `TERRAIN_HYDROLOGY_PROGRESS.md`。
**该结论绑在 v14 地形源上，R1 板块/地壳重建后必须重测**（D10）。

### 8.4 分叉（三角洲 / 冲积扇）

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `BIFURCATION_MAX_GENERATIONS` | 分叉代数上限 | 代 | 3–4 | 3 | 用户指定 | §8.5 |
| `BIFURCATION_MAX_TOTAL` | 单次分叉总数上限 | 条 | ≤20 | 20 | 用户指定 | §8.5 |
| `BIFURCATION_CHILD_LENGTH_RATIO` | 子段长度 / 父段长度 | 比例 | 0.6–0.7 | 0.65 | 地理常识范围 | §8.5 |
| `BIFURCATION_ANGLE_MIN/MAX` | 子段相对父方向的偏角 | 度 | 20–40 | 20 / 40 | 地理常识范围 | §8.5 |
| `BIFURCATION_SPLIT` | 父段 Q 与输沙量的分配 | 比例组 | 50/25/25 等 | 50/25/25 | 用户指定 | §8.5 |
| `CRITICAL_SLOPE_LAW` | 临界坡度随输沙量的关系 | 枚举/公式 | — | `slope < critical_slope(sediment_load)` | 地理常识范围 | §8.5 |

### 8.5 近似与一致性

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `ONE_PASS_APPROX` | 「气候/排水在无下切宏观地形上一次算完」这一近似 | 布尔 | true，且写进算法身份 | true | 用户指定 | §8.5 |
| `ONE_PASS_JUSTIFICATION` | 该近似的量化理由 | 比例 | 报告「下切幅度/山系起伏」 | — | 原型标定 | §8.5 |
| `LEAK_SCAN_IS_REPORT` | 泄漏扫描是报告项而非硬失败 | 布尔 | true | true | 用户指定 | §8.5 |

### 8.6 湖泊收支（见规范 §5.10）

统一温度、湿度、降水、蒸发与入渗字段的诊断证据见
[`preview/p233-r2-unified-climate/report.md`](../preview/p233-r2-unified-climate/report.md)
及其八面板图 `preview/p233-r2-unified-climate/unified-climate.png`；所有面板共用
`WegenerClimate` / `HydrologyClimate` 的同一组参数身份。

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `PRECIPITATION_DEPTH` | R2 有效降水深度 | m/year | 0.035–0.200 | 由 ⑥ 气候输出 | R2 气候标定，证据 `preview/p232-r2-climate-calibration/report.md` | §8.5 |
| `LAND_EVAPORATION_FRACTION` | 陆面蒸发占水面潜在蒸发的比例 | 比例 | 0.6 | 0.6 | R2 气候标定 | §8.5 |
| `SOIL_CAPACITY` | 有效土壤入渗容量 | m/year | 0.015 | 0.015 | R2 气候标定 | §8.5 |
| `EVAPORATION_PER_AREA` | 湖面蒸发率 | 体积/面积/时间 | 0.045–0.155 | 由 ⑥ 气候输出 | R2 气候标定 | §8.5 |
| `INFILTRATION_PER_AREA` | 湖底入渗率 | 体积/面积/时间 | 0.015 | 由河床材料给出 | R2 气候标定 | §8.5 |
| `CHANNEL_EVAPORATION_PER_BLOCK` | 河道沿程蒸发率 | 比例/格 | 0.0005 | 0.0005 | R2 气候标定 | §8.5 |
| `CHANNEL_INFILTRATION_PER_BLOCK` | 河道沿程入渗率 | 比例/格 | 0.00025 | 0.00025 | R2 气候标定 | §8.5 |
| `SHORE_BAND` | hypsometry 的均匀岸带宽度 | 格 | 1–8 | 2 | 用户指定 | §8.5 |
| `NO_ITERATION` | 禁止迭代到收敛（P8）；生产结果不得出现收敛轮数/收敛残差/未收敛字段；保留独立守恒审计 | 布尔 | true，且写进算法身份 | true | 用户指定 | §8.5 |
| `LAKE_EQUILIBRIUM_SELECTION` | 同一输入的多稳态选择；有限几何事件直接求根 | 枚举 | `lowest-stable-from-dry` | **`lowest-stable-from-dry`** | **用户指定（2026-10-10 明确批准）** | SPEC §5.5；`conservativeClimaticHydrologyCheck`；独立证据 `preview/p0-b-conservative-20261010/fixture-derivation.md` |
| `REAL_CONTACT_BOUNDARY_SUPPLY` | 外来水在完整 P2 几何的真实接触节点进入，零本地径流也可接收 | 布尔 | true | **true** | **用户指定（批准 B）** | `realContactReplayCheck`、`crossRegionHandoffCheck` |
| `LAKE_LOSS_ALONG_PATH` | 河道损失沿程本地扣损（取代流域级比例反馈） | 布尔 | true | true | 用户指定 | §8.5 |
| `LAKE_KNOTS` | 损失曲线 knots 数（决定二分步数 ⌈log₂n⌉） | 个 | 8–64 | 16 | 原型标定 | §8.5 |
| `LAKE_WORK_BUDGET` | 湖网求解的工作预算 | 计数 | — | 待标定 | 原型标定 | §8.5 |
| `LAKE_MODEL_BUDGET` | 湖网规模上限（成员池数） | 个 | — | 待标定 | 原型标定 | §8.5 |
| `LAKE_SINGLE_SOLVE` | 湖泊只在 ⑤ 上求解**一次**（靠保护约束保证有效） | 布尔 | true，且写进算法身份 | true | 用户指定 | §8.5 |
| `LAKE_BASIN_PROTECTED` | 湖盆与湖岸廊道不参与 ⑨ 下切 | 布尔 | true | true | 用户指定 | §8.5 |
| `OUTLET_PROTECT_RANGE` | 出流河段的保护范围（距湖格数）；范围内不得下切到溢出口以下 | 格 | 4–64 | 16 | 原型标定 | §8.5 |
| `LAKE_DOWNSTREAM_RECHECK` | ⑩ 的下游传递复核（单遍拓扑传递，不改拓扑） | 布尔 | true | true | 用户指定 | §8.5 |
| `LAKE_SILL_SOURCE` | 山口来源 | 枚举 | 必须来自 ⑦ 的洼地层级/共享山口图 | ⑦ 输出 | 用户指定 | §8.5 |

### 8.7 排水定型与下切约束（见规范 §5.4 / §5.9）

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `DRAINAGE_SHAPING_VERSION` | ⑦a/⑦b 排水继承与一次复核的算法身份 | 字符串 | 必须写入区域快照 ID | `antecedent-drainage-two-pass-v1` | 用户指定 | `drainageShapingCheck` |
| `DRAINAGE_TWO_PASS` | ⑦a 在 ③ 上定初始水系、⑦b 在 ⑤ 上复核一次 | 布尔 | true，且写进算法身份 | true | 用户指定 | §8.5 |
| `ANTECEDENT_DRAINAGE` | 允许继承水系（穿山河流 / 横断山式并行河谷） | 布尔 | true | true | 用户指定 | §8.5 |
| `P4_BASIN_ASSIGNMENT_LOCKED` | P4 侵蚀不得改变任何格点的汇水归属 | 布尔 | true | true | 用户指定 | §8.5 |

---

## 9. 计算预算

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `HYDRO_LATTICE` | ~~水文格距~~ **已被 `ROUTING_SPACING` 取代** | 格 | — | **删除** | — | — |
| `ROUTING_SPACING` | **唯一的求解格距**（路由 / 洼地 / 湖网同用一格） | 格 | 8 / 16 | **16**（见 §8.2） | 用户指定 | §5.8 / §6.3 |
| `HYDRO_SAMPLE_BUDGET` | 单次水系求解采样上限 | 节点 | — | **262144**（冻结原型预算，未因 R4 放宽） | 原型标定（`DivideDomainPlanner.Limits.prototype()`） | §8.6 |
| `CORRIDOR_BUCKET` | 廊道空间索引的桶尺寸（**与格距无绑定**，只是索引参数） | 格 | 16–128 | **64** | 原型标定 | §6.3.2 |
| `MIN_LAKE_AREA` | 低于此面积的洼地判 DRY（近似项 S4） | 格² | 待标定 | **待定** | 原型标定 | §6.3.3 |
| `PERF_EXACT_OPTIMIZATIONS` | 启用 S1/S5/S6 三条逐位等价优化 | 布尔 | true | true | 用户指定 | §6.3.2 |
| `PERF_FLOOD_BUCKET_QUEUE` | S2：Priority-Flood 用桶队列（**版本化变更，非等价**） | 布尔 | false（未定） | false | 原型标定 | §6.3.4 |
| `RIVER_EDGE_CAP` | RIVER 边数上限 | 个 | 1-131072 | 65536 | 用户指定 | 5.5.4 |
| `HEAD_COUNT_CAP` | 源头数上限 | 个 | 1-65536 | 16384 | 用户指定 | 5.5.4 |
| `CANDIDATE_EDGE_CAP` | CANDIDATE 边数上限 | 个 | 1-131072 | 65536 | 用户指定 | 5.5.4 |
| `BIFURCATION_CAP` | 分叉总数上限 | 个 | 0-20 | 20 | 用户指定 | 5.6 |

> **⚠ 待确认的一致性项**：原设计里水文格距是 64，而水系方案（§5.5.1）把路由格距定为 16。
> 本节按「**统一到 16**」改写（路由、洼地识别、湖网同用一格），
> 因为一次大陆级流域在 16 格距下也只有约 2.2 万格，求解侧仍是毫秒级；
> §6.3.3 的 S3「粗判细修」则降级为**可选**的粗格变体。
> 若这个统一与你的意图不符，请指出。

### 9.1 流域求解与切口（见规范 §5.8 / §6.1.8）

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `BASIN_ALIGNED_SOLVE` | 求解单位 = 节点所属板块的**有界求解域**（不是完整流域，不是网格框） | 布尔 | true，且写进算法身份 | true | 用户指定 | §5.8.1 |
| `BASIN_CACHE_KEY` | 缓存键 | 枚举 | 必须为板块 id（不得为网格区域，不得为完整流域） | plate-id | 用户指定 | §5.8.1 |
| `BASIN_CELL_CAP` | 单个流域求解的格数上限 | 格 | 1–262144 | **65536**（R3 地形 64 格距实测最大 6314，约为观测上限 10×） | 原型标定（`preview/p240-r4-basin-solve-scope/calibration.md`） | §5.8.4 |
| `CUT_INFLOW_ESTIMATOR` | 切口处声明来水的估计器 | 枚举/公式 | 必须显式登记 | **`upstream-source-cells-zero-runoff-lower-bound-v1`**（切口固定在真实下游共享接触，声明值为上游源格数×格面积×零径流下界） | 原型标定（同上） | §5.8.2 |
| `CUT_AT_CONFLUENCE` | 切口优先选在河口/汇流点 | 布尔 | true | true | 地理常识范围 | §5.8.2 |
| `FALLBACK_RATE_GATE` | 触发切口估计的流域占比上限（发布门槛） | 比例 | 0–1 | **0.05**（R3 两区域实测 fallback = 0） | 原型标定（同上） | §5.8.4 |
| `Q_MONOTONE_DOWNSTREAM` | `Q` 沿下游单调不减（切口不得破坏） | 布尔 | true | true | 用户指定 | §5.8.2 |
| `PLATE_DOMAIN_LEVEL` | 板块有界域层级 | 层级 | 11-13 | 13 | 原型标定(preview/p252-plate-domain-calibration/) | §5.8.1 |
| `PLATE_DOMAIN_MARGIN` | 板块窗口半宽倍数 | 倍数 | 0.5-4.0 | 1.0 | 原型标定(preview/p252-plate-domain-calibration/) | §5.8.1 |
| `PLATE_RECEIVER_HOPS` | 板块接收端 hop 上限 | 步数 | 0-4096 | 16 | 原型标定(preview/p253-plate-receiver-hops/hop-calibration-7seed.log) | §5.8.1 |

### 9.1.1 海洋边界策略（2026-10-04 用户裁定）

依据：`HYDROLOGY_REBASE_DESIGN.md` §10 与 `R3_MARINE_CONNECTIVITY_PLAN.md`
（含撤回的地形掩膜方案）。

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `MARINE_POLICY` | 海洋判定策略 | 枚举 | `certified-references` / `declared-subhead-marine-v1` | 生产 = **`declared-subhead-marine-v1`**（严格档仍为 `certified-references`） | **用户裁定**（放弃海平面以下干盆地，海平面以下全填） | §5.8.2，`regionalSnapshotBuilderCheck` |
| `DECLARED_SUBHEAD_MARINE_SAMPLES` | 该策略下一次海洋判定的地形采样上限 | 次 | 1（常数） | **1** | 实测（`WestCoastRegionProbe`） | 同上 |
| `DECLARED_MARINE_TIER_SAMPLES` | 声明海洋层级链的独立采样额度（仅阶梯档可花；精确档 262144 不变） | 次 | 2×49152 = 98304 | **98304** | 原型标定（`MarineDeclaredTierCheck`） | §6.1.6 |
| `DECLARED_GROWTH_SAMPLES` / `DECLARED_ESCAPE_BASINS` | 声明式区域生长机制（**生产未启用**，夹具已通过） | 次 / 个 | 131072 / 64 | 同上 | 实测（417.8 s，故不启用） | `RegionCapCheck` |
| `MARINE_BOUNDARY_SOURCE` | 水头/身份载体的来源 | 枚举 | `certified-candidate-plan` / `declared-subhead` | 生产 = **`declared-subhead`**（认证分支保留，翻转策略即恢复） | 用户裁定（全球海洋连通只需尽量满足） | `regionalPreparationCheck`、`BoundaryCostProbe` |

实测对照（seed 7，查询 -2050,-390）：改前 `P2_UNRESOLVED/SOURCE_BUDGET` 34.7 s；
区域 cap 方案 RESOLVED 但 417.8 s（湖泊 115 万次决策）；本策略
**RESOLVED 13.8 s，`basins=0 connections=0`，`lakeWork=empty`**；
去掉认证准备后 **10.9 s**（`BoundaryCostProbe`：认证 6.24/9.32 s → 声明 ~0.00005 s）。

### 9.2 调度与预热（见规范 §6.1.6.1 / §6.3.5）

依据：`tools/scale/BasinSolveBenchmark`（`preview/p201`）与
`tools/scale/SingleFlightBenchmark`（`preview/p202`）。

| 名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 覆盖它的验收项 |
|---|---|---|---|---|---|---|
| `TERRAIN_EVAL_MICROS` | 一次地形求值的实测代价（求解侧支配项） | µs/次 | 实测 | **127.5**（R3 地形，64 格距，32768 格窗口，seed 7；64格距粗点采样；Minecraft chunk水平为16×16方块，64×64方块仅为4×4个chunk的名义面积，不代表单次求值已生成这些chunk） | 原型标定（`preview/p240-r4-basin-solve-scope/calibration.md`） | §5.8.3.1 |
| `PREWARM_REQUIRED` | 生成前预热视野内流域（**承重项，非可选**） | 布尔 | true | true | 用户指定 | §6.3.5 |
| `PREWARM_RADIUS_CHUNKS` | 预热半径（必须绑定视野距离且有界） | chunk | 4–32 | **待标定** | 原型标定 | §6.3.5 |
| `PREWARM_HIT_RATE_GATE` | 预热命中率下限（否则等待开销重新显著） | 比例 | 待标定 | **待标定** | 原型标定 | §6.3.5 |
| `COLD_BASIN_LATENCY_GATE` | 冷启动卡顿上限（实测 0.81 s 为当前上界） | ms | 待标定 | **待标定** | 原型标定 | §6.3.5 |

---

## 10. 登记流程

1. 新增或修改任何地形常量：先在**本文件**加行，再改代码。
2. `原型标定` 来源必须写日志路径，例如 `preview/pNN-xxx.log`。
3. 验收脚本扫描代码常量与本表比对，未登记即失败（规范 §8.4）。


### 8.9 连续水面内核候选（2026-10-11）

- 状态：完整区间内核和湖岸身份已实现；固定供水头冲突阻止生产接线，候选隔离于preview/water-surface-production-20261011/candidate-production/。
- CONTINUOUS_WATER_BOUND_PIECES=64：完整区间的几何包络精度，配合已有DEM格线事件；不是地形采样预算，也不是收敛轮数。若整段解析证书成立，直接省去细区间。
- 每段已解双线性DEM沿二次河曲形成四次多项式，以精确二进制有理数Bernstein系数包络；保护权重距离平方根采用固定64二进制小数位向下界，最终非固定水头向上舍入。湖头保持原值，不借舍入增加供水能量。
- CONTINUOUS_WATER_MAX_WORK复用LakeNetworkBalance.prototype.maxWork原数值8000000，单独记录水面阶段的逻辑决策；不把它与原湖网求解合并冒充整个区域总工作仍8000000。地形采样、湖网、河网、索引、缓存和运行存储预算均未提高。
- 水面采用每条物理河段两端的仿射连续面，直接从完整区间上界反推上游所需水头，逆拓扑单遍处理。包络可能比最小真实水头保守，必须在报告标明，不冒称唯一物理最小解。
- 原河床、5格上限、河宽/谷宽/端点深度及流量公式不变。真床低于已解池头才作为湖本体；不同固定水头需要真实干岸证书，否则显式失败。
- 正溢流必须携带真实供水湖头约束，不得以同节点的局地径流河段水面替代。固定湖头等于受保护出口床时，正水深无可行解；D-H1新容量模型只在独立审阅文档中，尚未批准/实施。


## 11. 活动生成水文（2026-10-13 用户裁定）

完整定义：[MODEL.md](../preview/rule-based-hydrology-migration-20261013/MODEL.md)，实测日志位于同目录；新模型完整验收状态待 RESULT.md。原R1–R3、64格距、采样262144、来源131072和整域LRU4不变。

| 名称 | 含义 | 单位 | 默认值 | 来源 | 验收 |
|---|---|---|---|---|---|
| GENERATED_LAKE_THRESHOLD | 产流代理开湖阈值 | 原代理流量 | 原referenceDischarge4096 | 既有原型常量复用，用户选择生成规则 | GeneratedHydrologyCheck |
| GENERATED_LAKE_CLEARANCE | 开湖高于真实山口的生成深度 | 方块 | 原minDepth .5 | 原P4常量复用 | 同上 |
| FIXED_LAKE_COVERAGE | 固定同湖四角插值判湿阈值 | 比例 | smoothstep(coverage)>.5 | 用户指定固定掩膜和平滑岸线；Streams对照 | generated production/MC |
| GENERATED_RIVER_WIDTH | 水带水平宽度 | 方块 | max(1,cbrtQ) | 既有宽公式复用 | 柱带相交与真实中点 |
| GENERATED_CONTACT_DEPTH | 显式湖接口的生成水深 | 方块 | 原minDepth .5 + 原depthScale .12 × Q^(1/4) | 用户选定规则生成流程，接口显示规则；非液压/容量定律 | 真实接口及MC列合同 |
| GENERATED_NODAL_FADE | 谷带影响在原节点归零 | 比例 | smoothstep(distance/(spacing/2)) | 连续节点真相的生成实现规则，无新采样 | independent-review |
| GENERATED_RIVER_HEAD | 本段床/深度直接生成水面 | 方块 | max(端点床加本段深度插值,G+depth)，湖覆盖优先 | 用户指定按生成规则选结果；移除scope-sensitive反传 | owned/顺序回归 |
| GENERATED_SUPPORT_RADIUS | 目标最近格的所有河带来源上界 | 格 | 6（公式推导，非拟合） | .216降水/来源数量/原宽度与曲率上界推导 | SUPPORT_CANDIDATE_REVIEW |
| GENERATED_FRAGMENT_CACHE | 局部显示片驻留上限 | 片 | 64，每片9顶点＋局部河段；无整源引用 | 有界查询缓存实现，非采样额度 | service metrics/顺序检查 |
| GENERATED_SUPPORT_WORK | 同显示片backend/index逻辑上限 | 操作 | 8000000，含索引尾部 | 复用原上限，费用范围明确；不是全管线8M | 资源失败负例/真实日志 |
| GENERATED_DRY_COLUMN | 新模型无表水列处理 | 枚举 | DRY_BASIN | 与P5整数合同共同清除aquifer多余表水 | MC Binding/SavedWorld |

旧最低稳态、精确面积、容量和连续水头内核仅对应旧模型；参数登记不意味着该旧模型被新模型证明。


---

## 魏格纳 W1（现行）：连续板块模型（决策0075，2026-11-02；取代下方 0030–0071 各节）

> 代码：`MacroTerrain.java` 常量区（数值以代码为准）。探针：`./gradlew tectonicCheck`（`TectonicProbe`）。
> 类别：**[声明]** 游戏性/尺度取舍；**[标定]** 按探针读数调定；**[结构]** 保证连续/性能的技术量。

| 组 | 参数 | 值 | 类别 | 作用 |
| --- | --- | --- | --- | --- |
| 板块（0076） | FINE_GRID / FINE_JITTER / FINE_SEARCH | 4000 / 0.90 / 5 | 结构 | 细胞并板：板界 = 细胞边折线（锯齿、脊-转换错位） |
| 板块 | PLATE_GRID / PLATE_JITTER | 12000 / 0.85 | 标定 | 板块中心格距与抖动（W1：25 块可见板） |
| 板块 | PLATE_WEIGHT_MAX | 1.15（×格距，u³） | 标定 | 加性权重重尾 → 前 7 板份额 68% |
| 板块（0076） | MICRO_GRID / PROB / WEIGHT | 6000 / 0.10 / −1500 | 声明 | 微板块 |
| 运动（0076） | POLE_DIST_MIN/MAX、CONT_PLATE_SLOW | 1.2–4.0 板格距、0.55 | 声明 | 欧拉极刚体旋转；陆块板慢 |
| 边界（0076） | NORMAL_EPS / NORMAL_REACH | 700 / 3000 | 结构 | 局部法向：中心处软化、(1−d/R)³ 核 |
| 耦合（0076） | CONT_SPLIT_PROB / CONT_ASSIGN_MARGIN | 0.25 / 0.08 | 声明 | 大陆整块归板（25% 允许撕开） |
| 热点（0076） | HS_GRID/PROB、TRAIL、VOLCANOES、H/R、SUBSIDE | 11000/0.40、5200、6、118/380、0.80 | 声明 | 地幔固定热点链 |
| 热点（0076） | HS_LAND_AMP / HS_LAND_WIDEN | 0.35 / 2.2 | 声明 | 陆上为宽缓火山高原 |
| 板块 | WARP_A/B/C | 2200@9000 / 420@2400 / 90@640 | 声明 | 板界弯曲（最短波 ≪ 山带宽） |
| 边界 | E_CUT | 4000 | 结构 | 边界作用最远距离（>3000 起连续淡出） |
| 边界 | PAIR_TAU0 / PAIR_TAU_K | 260 / 0.45 | 结构 | 板块对软最小温度（随距离放宽） |
| 边界 | CRUST_TAU / CRUST_JITTER | 300 / 420@1700 | 标定 | 板界处地壳混合宽度与沿界游移 |
| 运动 | SPEED_MIN/MAX、CONV_STRIKE_VAR | 0.35–1.0、0.30@7000 | 声明 | 板块速度与沿走向汇聚率变化 |
| 大陆 | PANGAEA_GRID / JITTER / EXIST | 14000 / 0.70 / 0.95 | 标定 | 古陆核格点（陆地占比稳定性） |
| 大陆 | PANGAEA_R_MIN/MAX | 0.22–0.62（u²） | 标定 | 大陆尺寸重尾 |
| 大陆 | PANGAEA_SHAPE / OCT | 0.46@7000 / 6 | 声明 | 大陆轮廓+海岸分形 |
| 大陆 | PANGAEA_THRESHOLD / RAMP | 0.08 / 0.16 | 标定 | 陆地占比杠杆 / 陆坡+陆架宽 |
| 大陆 | PANGAEA_LOBES、LOBE_DIST、LOBE_R | 2、0.6–1.1R、0.35–0.70R | 声明 | 主瓣+副瓣拼成大陆（半岛/海湾/细长走向） |
| 大陆 | DRIFT | 1500（格/单位速度） | 声明 | 漂移位移（大陆完整、板界撕开处两岸互补） |
| 基面 | ABYSS / SHELF / LOWLAND / INLAND | −40 / 44 / 70 / 92 | 声明 | 地壳→高程单调曲线 |
| 碰撞 | COLL_H、CENTER、W_OUT/W_IN | 175–240、450、1100/2000 | 声明 | 不对称造山带（仰冲侧宽） |
| 碰撞 | PLATEAU_H / FORELAND_D / COLL_THICKEN | 72 / 14 / 0.55@2600 | 声明 | 高原、前陆、缝合带成陆 |
| 俯冲 | ANDES_H、CENTER、W_OUT/W_IN | 130–195、850、750/1500 | 声明 | 安第斯型海岸山脉 |
| 俯冲 | TRENCH_D、CENTER、W | 46、240、300 | 声明 | 海沟（俯冲侧） |
| 岛弧 | ARC_H、CENTER、W | 88–122、600、480 | 声明 | 洋内岛弧（峰顶露头成岛） |
| 离散 | RIDGE_H / FLANK / CREST_W | 52 / 3600 / 700 | 声明 | 洋中脊（抬到脊顶深度，洋底随离脊加深） |
| 离散 | RIFT_D/W、SHOULDER | 38/460、16@880 | 声明 | 陆内裂谷与陆上裂谷肩 |
| 离散 | OPEN_THIN / OPEN_JITTER | 1.0 / 900@2600 | 声明 | 快速离散撕开陆核、裂开岸线不规则 |
| 走滑 | TRANSFORM_D/W | 7 / 190 | 声明 | 浅线状谷 |
| 山体（0077） | MTN_TEX_WL / OCT、ERO_PEAK_SHARE | 760 / 3、0.10 | 标定 | 峰群起伏（各向同性小幅） |
| 山体（0077） | ERO_WL / ERO_OCT / ERO_SHARE / ERO_DECAY / ERO_CAP | 420 / 3 / 0.24 / 0.42 / 40 | 标定 | 枝状侵蚀沟谷：级距、级数、切深比、级间衰减、单级封顶 |
| 山体（0077） | ERO_FEED / ERO_KERNEL / ERO_JITTER / ERO_PLATEAU_SHARE | 0.30 / 1.3 / 0.6 / 0.5 | 结构 | 逐级坡向反馈（分叉）、核半径、格点抖动、高原参与比 |
| 褶皱（0077） | FOLD_H / FOLD_WL | 38 / 270 | 声明 | 背斜山脊高度/波长 |
| 褶皱（0077） | FOLD_PROB_LO/HI | 0.30 / 0.75 | 声明 | 板块对褶皱发育度（哈希） |
| 褶皱（0077） | FOLD_COLL_IN/OUT、FOLD_ANDES_IN/OUT | 650–2700、1750–3300 | 声明 | 前陆 / 次安第斯褶皱带位置（离板界） |
| 褶皱（0077） | FOLD_PHASE_VAR@WL、FOLD_PLUNGE_WL | 0.9@3200、1900 | 声明 | 雁列相位漂移、沿走向倾伏 |
| 连续（0077） | SOFT_D / SOFT_E / SOFT_PANGAEA | 500 / 400 / 0.06 | 结构 | 对称软最小/软最大宽度（C1，消坡度折痕） |
| 横断（0078→0079） | HD_H_MIN/MAX、HD_BASE、HD_WL、HD_IN/OUT | 160–210、0.26、380、150–2600 | 声明 | 压扭带平行山列（剪切缩放；权重 tp(2−tp)） |
| 横断（0078） | HD_PHASE_VAR@WL、HD_PROB_LO/HI、HD_ERO_DAMP | 0.6@4500、0.30–0.70、0.5 | 声明 | 相位漂移、发育度、带内支沟减弱 |
| 盆岭（0078） | BR_H / BR_WL / BR_SKEW / BR_HALF、BR_PROB | 85 / 560 / 0.16 / 2600、0.25–0.65 | 声明 | 掀斜断块山与平底盆地 |
| 丘陵（0078） | HILLPROV_WL / LO / HI、HILLS2_AMP / WL | 9000 / −0.05 / 0.30、92 / 1100 | 标定 | 丘陵省划片与起伏 |
| 侵蚀（0078） | ERO_AXIS_EPS2 / ERO_AXIS_K / ERO_COH_K | 0.06² / 30 / 0.0018 | 结构 | 沟谷走向备用轴与奇点压幅 |
| 尺度（0079） | PANGAEA_GRID、PANGAEA_R_MIN/MAX、PANGAEA_EXIST、PANGAEA_THRESHOLD；PLATE_GRID | 9500、0.22–0.46、0.88、0.03；8500 | 标定 | 大陆/板块尺寸接近地球（原约 1.7 倍） |
| 大陆形状（0079） | PANGAEA_TAPER_MAX、PEN_PROB/R/EL、SEA_PROB/R/DEPTH、LOBE_KINK | 0.75、0.55/0.35–0.55/0.45–0.60、0.45/0.24–0.42/0.32、−0.45 | 声明 | 收尖、半岛、陆表海；瓣值按短轴距离归一 |
| 运动（0079） | OCEAN_SPEED_FAR / DIST、CONT_PLATE_SLOW、ARC_CONV_LO/HI、STRENGTH_MIN | 0.35 / 16000、0.42、0.30–0.70、0.35 | 结构 | 洋板指向最近大陆、速率随距离递减；洋内俯冲门槛；造山高度随汇聚 |
| 高程（0079） | INLAND / LOWLAND、SED_WL/LO/HI/FLOOR、PLATEAU_PROB_LO/HI、HILLS2_AMP/MEAN、HILLPROV_LO/HI | 76 / 66、7500/−0.22/0.30/65.5、0.45–0.80、70/0.32、0.0/0.35 | 标定 | 陆地高程分布接近地球 |
| 陆架（0079） | SHELF_BREAK、COAST0、SHELF_CB_ACTIVE/PASSIVE、SLOPE_C0、PASSIVE_LO/HI | 56.3、62.5、0.52/0.34、0.04、1500/3800 | 结构 | 被动陆缘宽陆架、活动陆缘窄陆架 |
| 海岸（0079） | COAST_FINE_AMP/WL/PERSIST/OCT、COAST_FINE_ACTIVE | 0.45/2000/0.72/5、0.3 | 标定 | 海岸分形细节（只进陆架/海岸平原项） |
| 造山（0079） | COLL_W_IN/OUT、ANDES_W_IN/OUT、FOLD_H、FOLD_PROB_LO/HI | 1350/900、1200/620、58、0.40–0.70 | 标定 | 山带收窄；褶皱在中等汇聚下发育 |
| 大陆（0080b） | PANGAEA_GRID、R_MIN/MAX、EXIST、THRESHOLD；AGG_CELL/PROB/PULL/MAX | 11500、0.24–0.55、0.92、0.0；3/0.65/0.30/0.30 | 标定 | 陆地 ~45%、陆核聚合成大陆块 |
| 水文（0080g） | FJORD_FLOOR、FJORD_MIN_HALF/FLOOR；有效河面 | 0.4、64/44；min(粗格水位, max(原地形−1, 63)) | 结构 | 峡湾 U 谷；防悬河 |
| 侵蚀/灌水（0080h） | TALUS_GRID；raiseBanks 四邻半径、SCAN | 16；1、64 | 结构/性能 | talus 参考高度插值网格；装饰阶段防悬空水读真实方块范围 |
| 水文（0080i） | LAKE_MIN_DEPTH；DRY_LAKE_P 判据；STREAM_Q；SHORT_COAST_Q；TROUGH_K/WL/W；JOIN_MIN/MAX/LEAD/SEP；LM_AMP/LM_WL；CH_WIN；TILE/HALO；meander 中弯；DELTA_SLOPE | 6；3×3 均值 <0.10；1.8→2.4；7；0.8/3/0.35；0.2/0.85/0.15/0.15；2.5/120；2；32/16→4/16；240→210；0.015→0.005 | 结构/性能 | 湖按洼地深度、干盐湖；治梳状短河；两两汇合；小尺度蜿蜒；选段窗；泛洪区块；三角洲顶积层 |
| 水文/小溪（0080j） | LAKE_AREA_K；ENDORHEIC_P；WIDTH_BASE/PER_Q；DEPTH_BASE/PER_Q；Creeks: STEP/MAX_STEPS/SEEDS_PER_P/P_MIN/W0+W1/D0+D1/LOCAL_CUT/MERGE_D/MAX_CUT | 3；0.30；1.2/1.9→0.6/0.35；1.5/0.35→1.0/0.2；24/20/8/0.2/0.6+1.2/1.0+0.4/3/8/12 | 结构 | 大浅外流盆放干；河宽按地球比例收；小溪层 |
| 水文（0080k） | BANK0/BANK_Q；FLOOR_REACH/FLOOR_SAMPLES；SEG_SAMPLES；MAX_DROP；MEANDER_SLOPE；FP_RISE；灌水取样点 | 2/0.25；0.35/4；12；30→200；0.08；1；块心→块角 | 结构 | 河岸下切、沿程单调；放开跌水封顶；山区少摆；泛滥平原高出水面 |
| 水文（0080l） | SHOAL_R / SHOAL_WL / BEACH_W；浅滩斑块阈值；低平近海 | 150 / 140 / 4；噪声 0.55–0.75；水面 <66 → 0.8 | 结构 | 河边陡岸与浅滩交替 |
| 水文（0080m） | V_SLOPE / V_SLOPE_CANYON / TERRACE_H / VALLEY_MAX；BANK0/BANK_Q；ARID_P0/P1；EST_SEA/EST_LAKE；DELTA_Q/ANG/QF；DELTA_LAND_*；STREAM_Q；SHORT_COAST_Q；Creeks FLAT_SLOPE/惯性 | 0.18 / 0.75 / 5 / 400；1/0.12；0.22/0.40；2/1；30/0.5/0.4；顶 0.7、半径 60+12√q、带 24、水深 3；2.4→1.8；7→4；0.02/0.5 | 结构 | 宽缓河谷与干旱峡谷；河口展宽、三角洲；河网密度 |
| 水文（0080n） | MEANDER_PER_W / MW_K / MEANDER_REL / MEANDER_FULL_W / MEANDER_FLAT；POLY_STEP；seaSnap | 12 / 24·48·96·192·384 / 2.0 / 4（细河下限 0.4 倍）/ 0.03；4（随河宽到 12）；(63,64]→63、(64,65]→63..65 | 结构 | 河道蜿蜒度；谷底容纳蜿蜒带；河口与海齐平 |
| 水文（0080o） | TOP_K；JOIN_RAMP；PLAIN_RUN；MEANDER_REL；梯度噪声格距；峡湾度 | 4；0.08；36；2.0→3.5；2×MW_K；气温 −1→−3 °C、水位 +40→+30 渐变 | 结构 | 谷面无断层；汇流变宽；平原谷口平缓；小河不锯齿 |
| 水文（0080p） | LAKE_EXO_MAX / LAKE_ENDO_MAX；Ponds CELL / R_MIN / R_MAX / TRIES / RIM_N / LOBE；选址起伏 / 湖心；岛 c0；湖深 | 2 / 4；256 / 3 / 140 / 11 / 24 / 1.45；2+0.15r / 1.5+0.06r；1.5+0.04r；min(14, 1.5+0.12r) | 结构 | 去巨湖；湖泊个数-面积幂律贴近地球 |
| 水文（0080q） | Ponds pOut(r)；出流溪源 ρ；Creeks OUT_STEPS；谐波 HARM / 幅度；长短轴比；冰流场尺度；湖底最小深 | r 8→15 由 0 到 1；溢出口 1.15、溪头 0.9；20（480 格）；k=2..7、0.15/k^0.8；1–2.5（外廓 ≤248）；8192 格；1 格 | 结构 | 湖出流比例；湖形 |
| 水文（0080r） | Ponds CHAIN_R_MIN；湖串命中 ρ；被汇入湖 | 6；< 0.9；选址不过也成湖，湖面 = 湖岸最低处 − 0.5 | 结构 | 湖串；湖与水系相连比例 |
| 水文（0080f） | LAKE_SHORE_K；河道几何 | 3.0；分段二次贝塞尔（上游中点→格心→下游中点），出海格延伸 1.5 格 | 结构 | 湖床刻深随水深渐增；河道 C1 |
| 海岸（0080e） | COAST_REL_AMP/WL/PERSIST/OCT、COAST_REL_HB、COAST_REL_C/CW | 22/1024/0.78/6、30、0.55/0.42 | 标定 | 海岸带细起伏（海岸分形） |
| 水文（0080e） | VALLEY_SLOPE | 0.6 | 结构 | 谷壁半宽 ≥ 切深/0.6；河道截断用同一谷宽 |
| A3（0080e） | 插值 | 三次 B 样条（原双线性） | 结构 | 去 64 格方块纹 |
| 高原（0080d） | CRAT_WL/LO/HI/H；PLATEAU_H、ALTIPLANO_H、发育度 | 11000/0.14/0.21/28；72、60、1−(1−哈希)(1−ss(0.5,0.9,汇聚)) | 标定 | 克拉通高原；快速碰撞必出高原 |
| 运动（0080d） | DRAGGED_PROB / DRAGGED_SPEED_MIN | 0.30 / 0.75 | 结构 | 被拖拽陆块板（印度型） |
| 陆缘（0080d） | FOREARC_D/C/W、COAST_FINE_ACTIVE | 22/250/650、0.12 | 结构 | 弧前陡坡，俯冲型海岸陆架窄 |
| 高程（0080d） | INLAND、SED_FLOOR、SED_LO、HILLPROV_LO/HI、HILLS2_AMP/MEAN、COLL_H、ANDES_H | 67、64.8、−0.35、−0.12/0.25、100/0.20、180–235、140–210 | 标定 | 低平原、高山比例 |
| 横断（0080c） | HD_PROB_LO/HI、HD_SEG_MIN/WL；tp 门槛 | 0.62–0.90、0.15/1700；汇聚 0.20–0.55 × 剪切 0.35–0.80 | 声明 | 减量 + 单列分段 |
| 盆岭（0080b） | BR_H、BR_PROB_LO/HI、BR_PHASE_VAR/WL、BR_SEG_WL | 65、0.40–0.75、0.55/1600、1100 | 声明 | 雁列断块 |
| 起伏（0080b/c） | INLAND、SED_LO、HILLPROV_LO/HI、HILLS2_AMP/MEAN、PALEO_AMP、ARC_CONV_LO/HI | 73、−0.10、−0.35/0.10、105/0.22、75、0.40–0.85 | 标定 | 大陆变大后的地貌比例 |
| 碰撞 | COLL_H 范围、软钳起点 | 165–215、345 | 标定 | 0077 下调（最高处不被软钳压成平顶） |
| 板内 | REGIONAL / HILL / PALEO / ABYSSAL_HILL | 26@6000 / 14@1100 / 48@9000 / 6@700 | 声明 | 台地盆地、丘陵、古造山带、深海丘陵 |
| 高程 | MIN/MAX_HEIGHT | −56 / 380（tanh 软钳） | 声明 | 世界可承载带 |

## 魏格纳 W1：宏观地形（**已退役，0075 取代**；决策0030 分形重写，2026-10-22 起）

> 探针：`tools/plate_stats.jsh`（jshell 直接驱动生产代码，标定日志见 STATUS W1 记录与提交历史）。
> 0029 的周期板块参数（PLATE_FIELD_PERIOD、两档权重等）已随 0030 废弃。

### W1-域扭曲（地壳场与板块场共用，边界形状同谱弯曲）

| 名称 | 含义 | 单位 | 取值 | 来源类别 |
|---|---|---|---|---|
| `WARP_AMPLITUDE` | 域扭曲振幅 | 格 | 1200 | 原型标定（地质批评修正：圆环边界消除） |
| `WARP_WAVELENGTH` / `WARP_OCTAVES` | 扭曲场波长/倍频 | 格/个 | 1024 / 3 | 原型标定（待标定） |
| `PERSISTENCE` | 倍频衰减（全场共用） | — | 0.58 | 地理常识范围（海岸线分形维数提升） |

### W1-地壳场（海陆之形；海岸线=阈值交线，天然分形）

| 名称 | 含义 | 单位 | 取值 | 来源类别 |
|---|---|---|---|---|
| `CRUST_WAVELENGTH` / `CRUST_OCTAVES` | 波长(粗→细)/倍频 | 格/个 | 4096 / 8（细至 32） | 地理常识范围（多尺度无主导尺度） |
| `CRUST_THRESHOLD` | 大陆阈值 | — | 0.07 | 原型标定（实测陆地 37.8%∈35-45） |
| `SHELF_WIDTH` | 阈值附近均衡过渡宽（大陆架） | — | 0.06 | 原型标定（待标定） |
| `CONT_BASE` / `OCEAN_BASE` | 大陆/大洋均衡基面 | Y | 73 / −42 | 地理常识范围（SPEC §3） |

### W1-板块镶嵌（单层格点 + Pareto 重尾权重；幂律尺寸涌现，无周期）

| 名称 | 含义 | 单位 | 取值 | 来源类别 |
|---|---|---|---|---|
| `PLATE_LATTICE` | 格点边长（每 24000² 窗口 ≈56 站点） | 格 | 3200 | 原型标定（实测 51 块/窗口∈40-55） |
| `PLATE_LOOKUP` | 查询邻域半径 | 格点 | ±3 | 原型标定（覆盖 WEIGHT_MAX 势力半径） |
| `WEIGHT_MIN` / `WEIGHT_MAX` | 权重界 | — | 0.35 / 4.0 | 原型标定（实测前7份额 61.6%∈60-90） |
| `WEIGHT_ALPHA` | Pareto 指数（尺寸分布斜率） | — | 1.1 | 原型标定（同上） |
| `BOUNDARY_FRAC` / `JITTER_FRAC` | 边界归一化宽 / 站点抖动 | — | 0.18 / 0.4 | 原型标定（待标定） |

### W1-构造与起伏（沿用 0029 数值，幅度∝√板块尺度）

COLLISION +150..280；TRENCH −30..−60（洋侧）；ARC +80..150（陆侧）；RIDGE_TOP 50..55（轴部完全拉向脊顶——原 ×0.5 折半为 bug 已修）；SCARP ±8..20；TRANSFORM_CHANCE 0.15；RELIEF_SCALE_EXP 0.5（参考 2048）；UNDULATION λ700×3频 ±8(陆)/±4(洋)；MIN_HEIGHT −60；SURFACE_TRANSITION 8。类别同 0029。

### W1-地质批评修正（2026-10-22，用户提供板块构造学批评后）

| 名称 | 含义 | 单位 | 取值 | 来源类别 |
|---|---|---|---|---|
| `ANISO_MIN` | 板块势力椭圆度下限（0.5=2:1 长条，消除 Apollonius 圆环） | — | 0.5 | 地理常识范围（板块长条形） |
| `FAULT_WAVELENGTH` | 边界构造破碎（断层质感）扰动波长 | 格 | 150 | 地理常识范围（断层带宽度量级） |

校准后探针读数（seed 2115）：陆地 35.8%、51 块/窗口、前7份额 63.0%、20万格相关 0.004。地图水色带深度梯度 48→100（海沟可见）。

### W1-0031 修订：边界动力学按板块对定型（取代上节部分数值）

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| `WARP_PLATE_AMP/WL/OCT` | 板块场域扭曲（边界局部近直） | 500 / 2048 / 2 | 原型标定（拼图感） |
| `WARP_CRUST_AMP/WL/OCT` | 地壳场域扭曲（海岸分形） | 1200 / 1024 / 3 | 原型标定 |
| `PLATE_CONT_CHANCE` | 板块大陆极性概率 | 0.40 | 原型标定 |
| `SUBDUCT_LIGHTER_BIAS` | 轻板块俯冲先验 | 0.80 | 地理常识范围 |
| `T_NARROW` / `T_MID` / `T_WIDE` | 边界窄/中/宽空间带宽 | 250 / 450 / 1300 格 | 地理常识范围（海沟宽/山带宽/边缘带） |
| `COLLISION` / `FOREDEEP` | 仰冲山系 / 俯冲侧前渊 | +200..330 / −15..−30 | 地理常识范围（不对称剖面） |
| `TRENCH` / `ARC` | 海沟 / 火山弧 | −50..−90 / +120..220 | 地理常识范围（安第斯型） |
| `RIDGE_AXIAL` | 洋中脊轴部裂谷 | −10..−15 | 地理常识范围 |
| `SHELF_COLLAPSE_NEAR/FAR` | 陆架塌缩带（主动/被动边缘） | 0.25 / 0.85 | 地理常识范围 |
| `UNDULATION_OCEAN` | 深海平原起伏 | ±1.5（原 ±4） | 地理常识范围（深海平原近平） |
| `MIN_HEIGHT` | 高程下限 | −80（海沟可达） | 原型标定 |

探针读数（0031 后，seed 2115）：陆地 35.3%、50 块/窗口、前7份额 62.4%、20万格相关 −0.012；水色带 130。

### W1-0032 修订：区域分异与边界活动性

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| `REGIME_WAVELENGTH` / `REGIME_LAND_BIAS` / 倍频 | 海陆组织场（大陆群/宽洋盆分异） | 12000 / ±0.10 / 2 | 原型标定（对应 SPEC 极距尺度） |
| `ROUGH_WAVELENGTH` / 倍频 | 海岸粗糙分区场 | 10000 / 2 | 原型标定 |
| `ROUGH_DETAIL_MIN/MAX` | 高频细节振幅分区范围 | 0.35 / 1.65 | 原型标定 |
| `CRUST_LOW/HIGH` 拆分 | 低频主部 λ4096×5频×0.7；高频细节 λ128×3频×0.3×分区 | — | 原型标定 |
| `CRUST_THRESHOLD` | 大陆阈值（场重构+陆架偏移重标） | 0.022 | 原型标定（实测陆地 36.9%） |
| `PASSIVE_PAIR_CHANCE` | 被动板块对概率（无构造带/宽陆架） | 0.45 | 地理常识范围（板块边缘有安静段） |

探针读数（0032 后，seed 2115）：陆地 36.9%、50 块/窗口、前7份额 62.4%、20万格相关 −0.040。新增探针视图：landsea（纯海陆）、plates（板块着色）。

### W1-0037 修订：递归断层分裂（用户「二维分形+扰动」方案；取代 0034/0035 的格点方案）

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| `ROOT_LATTICE` | 根层 Voronoi 胞元尺度 | 12800 格 | 原型标定 |
| `SPLIT_BASE_P` | 各深度基础分裂概率（p0=整根概率补） | {0.50, 0.62, 0.42, 0.24, 0.13, 0.07, 0.03, 0.01} | 原型标定（叶期望+8种子实测） |
| `SPLIT_MAX_DEPTH` | 最大分裂深度（最小板块 ~100 格） | 7 | 原型标定 |
| `SPLIT_BELT_GAIN` | 活动带内分裂概率放大 | 2.6 | 原型标定（份额/计数解耦杠杆） |
| `CHILD_OFFSET_FRAC` / `ROOT_JITTER_FRAC` | 子代代表点偏移 / 根站点抖动 | 0.22 / 0.45 | 原型标定 |
| `CRUST_THRESHOLD` | 大陆阈值 | −0.04 | 原型标定 |

废除：`LEVEL_LATTICE`、`LEVEL_TERMINAL_Q`、`FRAGMENT_KEEP_*`。
探针标定种子集扩至 8 个；读数：41.1% / 50 / 60.6% / 0.055（全带内）。

### W1-0038 修订：自然边界（弧度+犬牙+碎屑+股束）

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| `ARC_AMP` / `ARC_WL` / 倍频 | 长波弧度（俯冲带弧形基因） | 2200 / 9000 / 2 | 地理常识范围（海沟弧率） |
| `TEAR1/2/3` | 三尺度线性撕裂（真折点，犬牙交错） | λ900×260 / λ280×130 / λ90×60 | 原型标定 |
| `SPLIT_NEARFAULT_BOOST` / 触发宽 | 断层邻近分裂加成（变形带碎屑化；仅深度≥2） | ×1.10 / 0.12×胞宽 | 地理常识范围（变形带宽度量级）/原型标定（防级联） |
| `STRAND_WL` | 山链/海沟沿走向股束间断波长 | 600 | 地理常识范围（山系分段长度量级） |

SPLIT_BASE_P 终值 {0.50, 0.55, 0.33, 0.13, 0.06, 0.03, 0.02, 0.01}；BELT_GAIN 2.3。
读数：40.4% / 55（带缘，已登记）/ 61.1% / 0.057。

### W1-0033 修订：极性-地壳耦合（修三层数据因果断裂）

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| `POLARITY_LAND_BIAS` | 极性-地壳耦合强度（大陆地壳向大陆极性板块聚集） | 0.15 | 原型标定 |
| `PLATE_LOOKUP` | 查访邻域半径（容纳更大势力半径） | ±4 格点 | 原型标定 |
| `WEIGHT_MAX` / `WEIGHT_ALPHA` | 权重上限 / Pareto 指数（尺寸对比更悬殊） | 5.0 / 1.0 | 原型标定（前7份额 65.9%∈60-90） |
| `ORIENT_WAVELENGTH` / `ORIENT_BLEND` | 区域走向场波长 / 朝向对齐比例 | 16000 / 0.5 | 地理常识范围（边界方向性） |
| `CRUST_THRESHOLD` | 大陆阈值（耦合后重标） | −0.005 | 原型标定（实测陆地 36.7%） |

海沟剖面中心/半宽 0.06/0.08（锋利化）。探针读数（0033 后）：36.7% / 50 块 / 65.9% / −0.031。

### W1-0034 修订：板块镶嵌推翻重做（直线锐角多边形；废除权重/逐板各向异性）

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| `LEVEL_LATTICE` | 三级格距（巨/中/残块） | 12800 / 4267 / 2133 格 | 原型标定（尺寸谱） |
| `LEVEL_TERMINAL_Q` | 各层终止概率 | 0.55 / 0.30 / 1.0 | 原型标定（多种子均值：48 块/窗口∈40-55） |
| `JITTER_FRAC` | 站点抖动 | 0.35 | 原型标定 |
| `ANISO_REG_MIN` | 区域度量椭圆度（统一施加） | 0.72 | 原型标定（条带走向，边界仍直线） |
| `TEAR_AMPLITUDE/WAVELENGTH` | 边界撕裂（线性插值=折角） | 120 / 256 | 地理常识范围（断层带宽度量级） |
| `REGIME_LAND_BIAS` | 组织场陆地预算（升至主责） | 0.14 | 原型标定（多种子均值 40.5%） |
| `POLARITY_LAND_BIAS` | 极性耦合（降为定性） | 0.08 | 原型标定（方差收敛） |
| `CRUST_THRESHOLD` | 大陆阈值 | −0.09 | 原型标定（多种子均值口径） |

废除：`PLATE_LATTICE`、`PLATE_LOOKUP`、`WEIGHT_MIN/MAX/ALPHA`、`ANISO_MIN`、`ORIENT_BLEND`。

### W1-0035 修订：活动带场与撕裂双尺度

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| `ACTIVITY_WAVELENGTH` / 倍频 | 活动带场（微板块沿带碎裂，安静区巨板） | 9000 / 2 | 地理常识范围（环太平洋带宽度量级） |
| 活动增益 L0 / L1 | 终止概率×增益（安静→活跃） | lerp(1.55, 0.20) / lerp(1.35, 0.35) | 原型标定 |
| `TEAR_SMOOTH` / `TEAR_FINE` | 撕裂双尺度（平滑中频/线性细频） | λ600×90 / λ160×50 | 原型标定（消除 256 格量化） |

读数不变（40.4%/48/65.4%/0.048）——空间重组不改平均率。
探针（plate_stats.jsh）升级为多种子 {2115,7,42,−1} 平均；读数：40.5% / 48 / 64.7% / 0.050。

### W1-0050 修订：线状山系与干净海洋（2026-10-23，用户第二轮行星地质批评；详见 [决策0050](decisions/0050-linear-orogeny-clean-oceans.md)）

山系化（沿断层走向的各向异性脊线）：

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| `RANGE_ALONG_WL` / `RANGE_ACROSS_WL` | 碰撞山系内部脊线波长（沿/垂直断层，≈12:1 拉伸→脊线平行断层=山成带） | 2800 / 230 | 地理常识范围（安第斯型主脊间距量级）+ 原型标定 |
| `ARC_ALONG_WL` / `ARC_ACROSS_WL` | 火山弧内部脊线波长 | 2200 / 200 | 同上 |
| `MTN_PLATE_MIN` / `MTN_PLATE_MAX` | 小板块山门控（<700 不成山带，>1400 全幅；治整胞同心圆残留） | 700 / 1400 | 原型标定（碎块等值线圈消失的临界） |
| `BELT_LAND_GATE_RISE` | 山带门控海平面上渐升宽度（海下严格 0 → 无穿海尖点） | 9 | 原型标定（碎屑岛清零临界） |
| 远场 carry 系数（碰撞/弧） | 应力穿透远端高原化残余幅度 | 0.16 / 0.14（原 0.35/0.30） | 原型标定（穹窿感过强） |

海洋与海岸：

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| 深海压平 | 阈值以下 `land01` 三次幂（洋壳正异常不再造浅台地） | — | 地理常识（深海平原平坦） |
| `UNDULATION_SEA_CAP` | 起伏 V 形包络斜率：amp ≤ CAP×\|h−63\|（海平面死区，两侧对称） | 0.8 | 原型标定（贴海平原纸屑清零） |
| `UNDULATION_COAST_BAND` | 陆侧 tanh 渐升带宽（海岸平原宽度） | 64 | 地理常识（海岸平原 <100m 起伏） |
| `CRUST_COARSE_OCTAVES` | 地壳场倍频数（λ4096→1024；短波长成分全部移除=碎屑岛源） | 3 | 原型标定（六源实证，D7/D9） |
| `WARP_CRUST_OCT` | 地壳域扭曲倍频（λ≥512；λ256 分量已退役） | 2 | 同上 |
| `CRUST_THRESHOLD` | 海陆阈值（0050c 两度重标定） | −0.13 | 原型标定（8 种子 44.0%，D5 /tmp/sweep.jsh） |
| 海沟带 `bump(tn)` | 中心/半宽（35→90 格宽，采样混叠临界） | 0.08 / 0.12 | 原型标定 |
| 断层粗糙度 | 单倍频 + λ400 下限（多倍频 λ25 分量曾切海岸成屑） | λmax(cell×0.25, 400) | 同上 |
| 贴面吸附 | \|h−63\|<1.5 按 land01>0.625 吸附 ±1.5（滩阶去抖） | — | 原型标定 |

退役（六源修复的附带简化，D6）：地壳高频场（CRUST_HIGH_*）、粗糙分区（ROUGH_*）、COAST_DETAIL_*、撕裂域（warpPlate/TEAR*/noiseLinear）、UNDULATION_OCEAN。
推迟项（D9）：海岸粗糙度（峡湾/群岛）→ W4 侵蚀；火山岛弧 → W4/W5。

### W1-0051 修订：山系内部结构（2026-10-23，用户第三轮批评；详见 [决策0051](decisions/0051-orogeny-internal-structure.md)）

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| `RIDGE_PERSISTENCE` | 脊线噪声持续率（0.55→0.45：主脊支配，主次分明） | 0.45 | 原型标定 |
| `IMBRICATE_ROT_1` / `IMBRICATE_ROT_2` | 次脊/三级脊斜交角（叠瓦状逆冲席/背冲席——打破完美平行指纹感） | +22° / −16° | 地理常识（逆冲席入射角量级）+ 原型标定 |
| `TRENCH_LAND_FADE` | 海沟在陆基上的衰减带宽（陆上→前陆洼陷，治圈闭圆湖） | 25 | 原型标定 |
| orogenyProfile | 不对称山带横向剖面：core=bump(tm,0.30,0.26) 弧前陡 + foot=0.5×bump(tm,0.66,0.44) 弧后山麓长尾 | — | 地理常识（安第斯型前陡后缓+山麓带） |
| `COLLISION_MIN/MAX` | 碰撞幅度（剖面收窄后回补） | 300 / 480 | 原型标定 |
| `ARC_MIN/MAX` | 弧幅度（同上） | 210 / 370 | 原型标定 |
| `UNDULATION_SEA_CAP` | V 形包络斜率 0.8→1.0（触线由贴面吸附裁决，仍无穿海尖点） | 1.0 | 原型标定 |

丘陵带裁定（不修，D9）：陆地谱 低地 93.6%/丘陵 4.6%/山地 1.2%/高峰 0.7%——丘陵谱带受防碎屑 V 形包络结构性压制（`UNDULATION_CONT` 45→58 实测零效果，已回滚），由 W4 侵蚀下切填充。

### W1-0052 修订：造山带大陆化与洋中脊重塑（2026-10-23，用户第四轮批评；详见 [决策0052](decisions/0052-orogenic-continentalization.md)）

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| `ORO_SUTURE_BIAS` | 缝合带大陆化（闭合洋盆→陆壳；fd 1800→3200 宽窗衰减，海岸落山麓带） | 0.55 | 地理常识（缝合带=造山带核心）+ 原型标定 |
| `ORO_ARC_BIAS` | 俯冲弧带大陆化（安第斯型；tm 0.20-0.50 升 / 0.70-1.00 降） | 0.36 | 地理常识（陆缘弧=科迪勒拉）+ 原型标定 |
| `ORO_FOREARC_BIAS` | 前弧压制（沿海平原/前弧盆地） | 0.15 | 地理常识（前弧无高地形） |
| `ORO_TRENCH_BIAS` | 海沟加深（俯冲侧地壳负偏置） | 0.15 | 地理常识（海沟=俯冲负地形） |
| pairKind / subducts | 板块对类型/俯冲极性（哈希沿界稳定；构造→地壳单向反馈，D1/D6） | — | 构造因果 |
| arcProfile | 弧剖面：core=bump(tm,0.52,0.16) 弧核外推（fd 峰 1150，出海岸带）+ foot 山麓尾 | — | 原型标定（v2 教训：弧核不外推则海岸撞山核） |
| `RIDGE_TOP_MIN/MAX` | 洋脊顶（50/55→14/26：脊顶水下 37-49） | 14 / 26 | 地理常识（真实洋中脊 −2000..−2500m） |
| `RIDGE_FLANK_WL` | 洋脊翼宽（~470 格缓翼，替代 190 格堤坝） | 650 | 原型标定 |
| 洋脊沿轴结构 | 脊高调制 hMod λ2800 + 分段 λ650 + 轴部裂谷 ~40 | — | 地理常识（脊顶沿走向起伏/轴谷） |
| `BELT_LAND_GATE_RISE` | 山带陆上门控渐升带宽（18→24） | 24 | 原型标定 |
| shelf 地板 | SHELF_WIDTH×(0.42+0.58×smoothstep)（边界处留浅海过渡） | — | 原型标定 |
| `CRUST_THRESHOLD` | 海陆阈值（−0.13→−0.10：大陆化吃掉陆地份额后重标定） | −0.10 | 原型标定（8 种子 40.8%，D5） |

大陆化因果链（D1 无环 / D6 单真值）：plateAt（不依赖 crust）→ pairKind/subducts → orogenicCrustBias → 海陆判定 → relief 幅度。偏置-翻陆非线性（CRUST_THRESHOLD 深居噪声负尾）：0.30≈75-80% 陆、0.55≈97% 陆——岛弧偏置 0.45 曾造 660 格山墙（v1 回滚），**火山岛弧 → W4（D9）**。残余：kind1 俯冲刀切 ~114 对（安第斯真实几何）；kind2 边界 30.8% 在大陆壳=大陆裂谷带（东非型涌现，观察项）。

### W1-0053 修订：板块携带大陆（2026-10-23，用户裁定方向 A；详见 [决策0053](decisions/0053-plate-carried-continents.md)）

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| `CONT_PROB_MIN/MAX` | 根站点陆壳概率场范围（λ9000 组织场经板块兑现：大陆群=概率相关区） | 0.78 / 0.98 | 原型标定（8 种子 36.1%，D5；λ12000→9000 治种子方差 19.8-51.6%） |
| `CONT_MIN_SCALE/MAX_SCALE` | 碎板陆壳概率尺度门（碎板=洋壳残片为主；治碎屑海岛群） | 800 / 3200 | 原型标定（视觉复检三轮） |
| payload | 板块陆壳货物：id 哈希 × 根站点概率（板内恒同；缝合=双陆/洋脊=双洋由它驱动） | — | 构造因果（D1 无环；洋脊穿陆 30.8%→0） |
| `CONT_CORE` / `OCEAN_CORE` | 陆核/洋板地壳值（洋板+纹理后仍在阈值下——结构上无陆） | 0.42 / −0.35 | 原型标定 |
| `CRUST_TEX_AMP/WL` | 海岸纹理噪声（λ≥1024 慢场纪律保持，0050b） | 0.18 / 1536 | 原型标定 |
| `BLOB_R_MIN/MAX`+`BLOB_R_FLOOR` | 陆核半径 = max(scale×2.2-3.2, 11000+0.5×scale)——位点绝对漂移 ~4-5k 由地板兜底 | 见左 | 原型标定（中板 0.09→0.36 陆率） |
| `BLOB_EDGE_IN/OUT` | 陆核边缘 falloff 带 | 0.84 / 1.25 | 原型标定 |
| 断层减薄 | core × smoothstep(0, min(0.25×scale,1600), faultDist)——大陆向活动边界减薄，海岸退到板内（被动陆缘） | — | 地理常识（大陆向海沟减薄）+ 原型标定 |
| `CRUST_THRESHOLD` | 海陆阈值（−0.10→−0.16：覆盖封顶后陆地份额主旋钮回归阈值） | −0.16 | 原型标定（8 种子 36.1%，D5） |

架构置换（D6）：地壳=板块携带的陆核场（洋板纯洋/陆板块内陆核+断层减薄）取代旧 0.7×λ4096 慢场+组织偏置+弱极性耦合；组织场 λ9000 改道为根站点概率场；pairKind 由 payload 驱动。退役：CRUST_WAVELENGTH/COARSE_OCTAVES/LOW_WEIGHT、REGIME_LAND_BIAS、POLARITY_LAND_BIAS、PLATE_CONT_CHANCE、polarity()。过程失败档（D7）：路径半空间投影定心两试皆败（锚点板内率 80%→6%/21%）；概率采样点须按板块根站点（查询点根格窗会因域扭曲板内翻转）。残余（D9）：6400 板陆率 0.17（挤在断层密集区）；大板陆率 ~0.50 封顶=减薄环+陆架带设计损失。

**0053b 修订（反号 bug，用户第五轮批评确诊）**：orogenicCrustBias 误作减号（0052 语义为加）——缝合带核部陆壳 2.7%（应 ~100%），山体成"莫名抬升的孤立碎块"。修复后：缝合带陆壳 100%；`CONT_PROB_MIN/MAX` 0.78/0.98→**0.50/0.85**、`CRUST_THRESHOLD` −0.16→**−0.10**（回卷反号时代补偿；陆地 41.0%）；刀切 37（历史最好）。教训（D7）：结构置换须复跑子系统级回归探针（陆地总份额可被阈值补偿掩盖反号）。

**0053d 修订（用户"碎岛感"批评）**：WARP_CRUST_WL 1024→**2048**（λ512 倍频把海岸在 1km 尺度撕成海岬-港湾链；km 级岸线粗糙属 W4 浪蚀，D9）、CRUST_TEX_AMP 0.18→**0.08**（幅度超过陆架过渡宽 0.10-0.24 → 海岸游移 ±780 失控）。非碎岛（单连通主陆）；门禁 40.8% 全绿、海岸转换 1.54→1.21。

### W1-0054 修订：大板块谱与高原化重构（2026-10-23，用户第七轮批评；详见 [决策0054](decisions/0054-big-plates-epeirogenic.md)）

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| SPLIT_BASE_P 深层谱 | 深层分裂概率 ↓0.4×（板中位直径 4400→8300；山带不再≈板宽） | 见源码 | 原型标定（山-边界脱节=比例病，D5） |
| `SPLIT_BELT_GAIN` | 活动带分裂加成上限（2.3→1.5：碎屑化保留，不再撕到生物群系尺度） | 1.5 | 同上 |
| `EPEIROGENIC_MAX` | 高原化残余上限（+60；剥离 scaleF——大板板内曾 +240 白山级隐患） | 60 | 地理常识（青藏级 epeirogenic 抬升）+ 原型标定（板内 maxH 173） |
| `CONT_PROB_MIN/MAX` | 陆壳概率（0.50/0.85→0.38/0.72：大板块大陆化面积放大后回调） | 0.38 / 0.72 | 原型标定（8 种子 37.7%，D5） |
| 门禁板块带 | 40-55→15-32（大板块谱重标，0043 口径作废） | 15-32 | 用户批评 #4 裁定 |

实测：板 49→23、top7 份额 79.5%；山 100% 在边界带（俯冲弧 83%+缝合 17%，fd 1-2k 弧核/缝合核）；板内 maxH 173（高地非山）。种子陆地方差扩大 14.9-61.8%（大板块固有；群岛/泛大陆种子均合法）。

## W2 气候群系层（0055，2026-10-23；详见 [决策0055](decisions/0055-climate-biome-source.md)）

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| `LAT_PERIOD` | 纬度周期（三角波：z≡12000·k 为赤道、z≡0·k 为极点；3000 格/主带 ×8） | 24000 | SPEC §3.4 |
| `T_EQUATOR`/`T_POLE` | 纬度温度两端（带温度实测 24.6→−23.4 单调） | 28 / −25°C | SPEC §3.4 + 原型标定 |
| `LAPSE_PER_BLOCK` | 高度递减率（温带雪线 h≈250；SPEC 140 为旧标尺重标） | 0.06°C/格 | 原型标定（W1 高程谱） |
| `TEMP_NOISE` | 温度小噪声（不破带间单调） | ±2.0°C, λ1024 | 原型标定 |
| 纬度降水带 | cos 四峰（赤道/温带湿、副热带/极地干）——荒漠带实测落位 lat≈0.19 | — | 地理常识（ITCZ/副热带高压带） |
| `WIND_CELLS` | 上风水分行进距离（256 格粗格） | 24（6144 格） | 原型标定 |
| `MOIST_RECHARGE` | 海上每粗格补水 | 0.15 | 原型标定 |
| `ORO_DEPLETE` | 陆上抬升耗水（每格高差） | 0.0022 | 原型标定（雨影 ΔP=0.50） |
| `ORO_LOCAL_LIFT` | 本格迎风坡降水增量 | 0.004/格高差 | 原型标定 |
| 风带 | 纯纬向：信风/西风/极风按 lat01 分段（0.375/0.625） | ±x | 地理常识（W2 近似，无斜向，D9） |
| ClimateZone | (T,P,h,steep) → 28 区分类树 → 香草群系 | 见源码 | 地理常识（柯本式）+ 原型标定 |

架构：MacroClimate 纯函数 + 256 粗格缓存（400k 上限确定性重算）；WegenerBiomeSource 显式 28 群系 HolderSet（预设 JSON）；种子与 MacroTerrain 同绑定。游戏内首验：263169 样本逐群系零偏差（极点窗口雪世界）。

**0055b 修订（用户"大陆性/信风未体现"批评）**：水分初值 1.0→**0**、`LAND_RAINOUT=0.022/格`（大陆性载体）、`WIND_CELLS` 24→**64**；极地降水锥化（cos 四峰极点取峰值曾使极地最湿→锥化 15%）；`bindSeed` 清空粗格缓存（跨种子陈旧水分）。新增门禁指标：大陆性梯度 ΔP=0.11、信风岸不对称 ΔP=0.11（背风岸取样须宽陆上下文）。赤道宽陆剖面：东岸丛林 1.00→西岸荒漠 0.21。

**0055c 修订（用户"锯齿段"批评）**：降水粗格分段常数→**双线性插值**（P 每 256 格一跳曾把群系边界变格边台阶）；lift 同步插值。门禁大陆性/信风口径升级为整块宽陆迎风端 vs 背风端（信风 ΔP=0.10 / 温带 0.05+0.06 实测）。流程：读图例须在导出完成日志后。

**0055d 修订（用户"散点"批评）**：冷温带白桦/森林合并（T=5 子分带×P=0.30 交线曾产孤立森林单像素）；`PRECIP_NOISE_AMP` 0.08→**0.05**；信风门禁阈值 0.10→0.05。教训：分类树多阈值交线必产细碎三角——相邻带用同色系。

### W2-0056 修订：群系调色板扩展（2026-10-24，用户"群系单调"批评；详见 [决策0056](decisions/0056-biome-variety.md)）

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| `regionVariant` | 生物地理区域噪声（植物区系界代理；同气候带内选区系变体——只在同色系族内切换，D7） | λ7000, [0,1) | 地理常识（区系界） |
| 调色板 | 28→47 群系（竹林/稀疏丛/高原稀树/风扫稀树/恶地×3/红树/向日葵/繁花/原始白桦/原始松杉/冰刺/草甸/樱花/雪林/风扫林/风扫砾丘） | 47 | 用户裁定 |
| 变体阈值 | 稀有级 0.85-0.92 / 常见级 0.12-0.75（分类树见源码） | — | 原型标定（36/47 出场） |

未纳入（D9）：蘑菇屿（宿主岛逻辑→W4）、河/冻河（W3）、洞穴群系（地下层）。

**0056b 修订（用户"碎片化"批评）**：水分行进 3 线平均（z±128，单线格间抖动 ±0.1-0.2 曾致双阈值区指状交错）；`PRECIP_NOISE_WL` 1536→**2560**；大陆性/信风门禁改多种子聚合正向率（56 条宽陆剖面 ≥60%）。

**0056c 修订（用户"散点+奇怪的线"批评）**：风带硬切换→**连续旋转矢量**（θ 过渡带 lat±0.05，行进/增益沿矢量；硬切换曾产全图 |ΔP|≈0.33 跳线）；群系分类高程/陡度改**平滑场**（深洋变体孤点 745→0 族）；石岸阈值 0.55。孤立像素 3215→1069（余者为海岸滩涂天然窄边）。

**0057 修订（用户"寒带减少"裁定）**：`TEMP_LAT_POWER=1.5`（温度-纬度线性→幂——寒带 47%→35.8%≈真实地球；两端点不变）。温带海平面 10.6°C、雪线仍 h250、调色板 40/47。

**0058 修订（用户"寒带单一"批评）**：副极地降水肩 +0.30@lat0.75（cos 干谷曾压到 0.19 使雪泰加 0.6% 不可达→9.0%）；寒带分类重构（T≥−10 P≥0.30=雪泰加；寒带山地泰加；冰刺 T<−12 v>0.88）；极地苔原核心→泰加环带→温带。

**0059 修订（用户"山地嘈杂"批评）**：分类高程 256→**512 格帐篷滤波**（山地阈值带 130/220 在 256 起伏下被频繁穿越，切割山地垂向群系带曾碎成椒盐——群系带跟随区域海拔而非每条山肋）。

**0060 修订（用户"泰加还是太少"裁定）**：雪泰加门槛 P≥0.30→**0.12**（干旱大陆内部泰加仍生——低温低蒸发+永冻保水）、林线 T−10→**−13**（真实林线年均 −8..−12°C）。寒带陆地：泰加 55% 主导，苔原退守极地核心+干核心。

### W3 水系骨架（0061，2026-10-25，方案 A；详见 [决策0061](decisions/0061-hydrology-skeleton.md)）

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| 水网格 | 粗格 D8/泛洪（256→**512**：λ3500 高原噪声在 256 曾致每 7 格一坑） | 512 | 原型标定（D7 三轮） |
| `RIVER_Q` | 成河最小累积流量（256 格降水单位） | 10 | 原型标定（河密度 12.1% 陆格） |
| 溢流鞍点终止 | 泛洪遇低于水位的未淹没邻格即停（经典注水算法） | — | 算法（早期原型 账本替代） |
| `DRY_LAKE_P` | 干盐湖阈值（盆地均值降水） | 0.10 | 地理常识（干旱盆地盐壳→W4 材料） |
| `EVAP_MAX` | 干旱格沿程蒸发衰减（乘性；Q 语义=Σ上游降水） | 0.04/格 | 原型标定（廉价版河道扣损） |
| 河形 | W=3+1.1√Q、D=1.5+0.35√Q、瀑布封顶 30/格、蜿蜒 λ600±60 | — | 地理常识（Strahler 幂律） |
| 河槽 | 抛物线最小剖面 t=d/W（V 谷/扇/三角洲→W4 边界纪律） | — | 决策0061 |
| 绿洲带 | 河廊归一距离<1.4 干旱加成 +0.22（尼罗河型绿廊） | — | 地理常识 |
| 灌水 | buildSurface 后处理 ≥63 填水；含水层关闭（水系自管） | — | 决策0061 |

验证：w3Check 七项（重力 0 上涌/无悬空河头/干旱违例 0/湖面平/河密度 12.1%/里海型成湖/P6）+ w2Check 八项全绿；游戏内零偏差（frozen_river 179 像素逐数一致）。

**0061c 修订（用户"直/毛躁/方形"批评）**：蜿蜒 60/600→**180/1400**（按投影点连续位移）；河宽/水位沿段插值（原每 512 格跳变）；湖岸连续（原整格掩码方块边）。

**0061d 修订（用户"方块边还在"实证）**：湖面查询 8 邻→**9×9 环搜索**（平缓湖岸原始等高线可漂出 ±1 格外 ~4000 格——8 邻仍裁方块边）。

**0061e 修订（用户"直线断层"实证）**：湖面判定弃掩码/搜索半径 → **流向链终点法**（本格 D8 链终于湖且 h1<湖面=水下；流域内真地形湖，无格对齐结构）。直线检测 >1200 格直边 0。

**0061f 修订（用户"河太少"批评）**：蜿蜒改**域扭曲**（连续向量场，原按段独立位移→段间裂缝→河断珠串；D5 横截面实证格心距槽15>宽7.5）；`WIDTH_PER_Q` 1.1→**2.2**。游戏内 frozen_river 133→478 像素（×3.6 零偏差）。

**0061g 修订（用户"直/短/少"批评）**：双频蜿蜒（λ1600±150+λ560±50）；`RIVER_Q` 10→**5.5**（密度 21→42%）；最长干流 3072 格；frozen_river 816 像素。

**0061h 修订（用户"亚马逊级"批评）**：槽内必水（原 h1 判定——起伏低于床成干坑断续）；双频蜿蜒加码 λ2000±220+λ620±80（主干摆幅 2280 格）；`RIVER_Q` 4 + 降水感知附加（`ARID_RIVER_EXTRA=9`：p=0 需 q≥13）；密度带 3-40。frozen_river 2927 像素（零偏差）。

### W4 侵蚀骨架（0062，2026-10-26；详见 [决策0062](decisions/0062-erosion-skeleton.md)）

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| `TALUS_SLOPE` | 岩屑休止角（碎屑坡最大坡度） | tan33°≈0.649 | 地理常识（岩屑休止角） |
| `TALUS_MAX_LIFT` | 碎屑裙单列垫高上限（无上限曾堆 340 格墙） | 35 | 原型标定 |
| talus 基线 | 坡度采样距离 | 96 | 原型标定（崖脚裙 95%） |
| 河谷剖面 | 河槽抛物线→泛滥平原（宽 2.2W 平坦带）→谷壁 33°（峡湾 U 形 vt^0.45） | — | 地理常识（stream power 谷形） |
| 峡湾 | 寒带（T<−2）近海（水位<SEA+40）河段谷壁 U 形化 | — | 地理常识（冰川谷） |
| 列缓存 | 侵蚀结果 4 格量化缓存（200k 上限） | — | 性能（D7 实证 242s→7s） |

递延（D9）：冲积扇/三角洲/曲流动力学/干河床渲染/火山岛弧/海岸粗糙度/丘陵谱带填充（需起伏幅度提升非 talus）。

### W1-0063 修订：中尺度支脊/谷地/垄岗 + 板内倾斜盆地（2026-10-26；详见 [决策0063](decisions/0063-w1-basin-tilt.md)）

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| 支脊层 | 造山带支脊（嵌 relief，0063a-f 系列标定） | λalong 1600 / λacross 400 | 原型标定（治平行流） |
| 谷地层 | 造山带谷地网络（独立层往下挖，海平面地板） | `VALLEY_AMP` 70 | 原型标定 |
| 丘陵垄岗 | 板内 512 格脊谷交替（树状汇流种子） | ±65 @λ1100×2oct | 原型标定 |
| 盆地板 | 沿轴单向倾斜×垂轴 V 形轴槽（方向/落差/槽深按板块键哈希；端部延伸不削平） | `FLOOR_MIN` 66 / 倾斜 55-100 / 槽深 20-42 / 半宽 0.36·scale / 槽宽 0.32·scale | 决策0063（前陆盆地轴部河=亚马逊解构） |
| 平原门 | 低陆面（relief 平滑包络 88-125 阶跃）∪ 轴廊（\|v\| 0.10-0.22·scale，切穿盾地拱）× 陆架门（land01 0.55-0.82——平原=板内相） | — | 决策0063（D5：门控看含噪 h 会斑驳翻转） |
| 沉积平化 | 盆地内丘陵/起伏×0.02、谷地×0.10（盖层换盖 0.94；残丘>坡度信号=泛洪湖群） | `BASIN_RESIDUAL` 0.02 / `BASIN_FLAT` 0.94 | 决策0063（沉积盖层） |
| 沿轴起伏 | 0063h 治矩形湖岸：水平面∩倾斜平面=直线岸——起伏让岸线随等高线摆动 | ±3.5 @λ0.18·scale（槽壁减半） | 决策0063h（几何） |
| 穿流湖 | 0063h 湖=河的一段：flow() 并入邻接湿湖泄流（lakeDischarge=同水位 BFS 纯函数） | — | 决策0063h（Ladoga 型） |
| 溪流档 | 0063i 成溪门槛（湿地头水单格成溪；干旱附加同沿） | `STREAM_Q` 1.8 | 用户裁定（加小细溪流） |
| 河宽公式 | 0063i W=1.2+1.9√q（溪 3.7 / 河 5.0 / 大河 14.6——连续无跳变） | 原 3+2.2√q | 决策0063i |
| 逃逸检查 | solvePit 受水格 D8 链须离盆（伪鞍点治） | ≤160 步保守 | 决策0063h（防环） |
| 小板门 | 碎板不出盆地 | scale 1600-3600 阶跃 | 原型标定 |
| `CONT_PROB` | 0063g 回陆：盆地填平内陆海后陆地 49.7% 出带（阈值与陆地解耦，D5 扫描） | 0.38/0.72 → **0.31/0.65** | 原型标定 |

**验证**：w1~w4Check 全绿（W2 雨影改多种子聚合 84%、W3 湖面平改单种子峰值 ≤12、W2 雪线断言 2→2.6 重标——理由见决策0063）；河网指标 `tools/basin_stats.jsh`（干流 2048→6656 / 汇流 4.7→7.5% / 平行持平）；游戏内对拍 100%（37249 采样）。0063h：穿流湖+沿轴起伏+导出器 step8 水文通道——湖断因≈0、汇流 8.8%、湖岸轴对齐 8-9%。
**递延（D9）**：平行河带 vs `RIVER_Q` 密度权衡（待用户裁定）；断层线海臂截断（W3 孤立海分类+穿流湖）；屏障-倾斜方向耦合。

**0063l 修订（等高线连通域，详见 [决策0063 §九](decisions/0063-w1-basin-tilt.md)）**：

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| 湖格=真水下格 | solvePit 只存 nf≤水位的泛洪格（弃「已入队未出队」高地格——湖格矩形曾远大于水体） | — | 算法（priority-flood 不变量） |
| 亚格连通分量 | LakeShore：64 格细粒平滑场最陡下降链（含湖坑分量判定）；环带门=包含格 8 邻湿湖高于本像素（解算版，序无关） | FINE=64 / 步长 32 / 封顶 128 步 | 算法（下降链不过分水岭；原始 h1 噪声坑弃案 D5） |
| 湖面深度测试 | waterLevel 湖分支用 finalHeight（床高）——回水淹没出流/入流河口段 | — | 地理常识（回水）+ D6（灌水可用 finalHeight） |

验证：远湖（出流口间隙>32 格）15→6、贴+近率 56→79%（tools/shore_stats.jsh）；游戏内湖窗 biome 水掩码对拍 100.00%（四分相位 floor(v/4)*4 + classify 平滑海判口径）。

**0063m 修订（级联合并+湖床雕刻，详见 [决策0063 §十](decisions/0063-w1-basin-tilt.md)）**：

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| 级联湖合并 | spillState 三态：受水链终于水面≥当前水位的湿湖=封堵（漫鞍并入，同链一水位）；flow 湖合并只并最高水位主导池；lakeDischarge 按水位重入门 | — | 算法（层次 priority-flood 的增量近似；全域版递延 D9） |
| `LAKE_DEPTH` | 湖床雕刻深度（湖面分量内床=min(床, 水位−depth)——平原幻湖落地成真盆） | 6.0 | 地理常识（浅湖盆；河槽 DEPTH_BASE 的湖版） |

验证：远湖 15→5/贴+近率 86%（tools/shore_stats.jsh）；w1~w4Check 全绿；游戏内湖窗对拍 100.00%（w1-0063m）；跨序三序对照 20/182=基线持平（tools/p6order.jsh）。

**0064 修订（W4 关闭：材料账本+沉积地貌，详见 [决策0064](decisions/0064-w4-closure.md)）**：

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| 材料账本（简化） | 挖方=∫max(0,h₁−h₃)（河槽+湖盆）；沉积填方（扇+三角洲）≤挖方（门禁实测 0.168）；talus 单列坡面近似项（幅度封顶不转移） | — | 决策0064（精确沉积路由 D9 递延） |
| 冲积扇 | 出山口（上游降≥12/格、下游降≤1/5）锥面 S=水位+8−坡×d；扇坡≤0.5×供流坡；穿扇河槽不填 | `FAN_STEEP`=12 / R=120+30√q / `FAN_LIP`=8 / 坡 0.02-0.05 | 地理常识（perched fan；+2 曾被泛滥平原占满容积 D5） |
| 三角洲 | 河口（下游=湿湖/海）水下楔 S=W−1−0.015d，恒低于水面 1.5 | R=592+25√q（含格尺度偏移）/ `DELTA_SUB`=1.5 | 地理常识（不出干岛的水下楔） |
| 干河床 | 干旱（P<0.20）亚门槛（q≥1.2）窄浅刻床不灌水；绿洲沿床 | `WASH_Q`=1.2 / `WASH_ARID`=0.20 / 宽 0.9+0.9√q / 深 0.9+0.4√q | 地理常识（间歇性冲沟/干河） |

验证：w4Check 八项（材料收支 0.168/扇 100%/三角洲 89%/干河床违例 0）；w1~w4Check 28 项全绿；游戏内 w1-0064 对拍 100.00%；标定 `tools/matledger.jsh`（5 种子 ±8192）。

**0065 W5 验收修订（性能缓存与预算，详见 [决策0065](decisions/0065-w5-acceptance.md)）**：

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| ~~链终点缓存 TERM~~ | **0066：从未落地，已删除**（0065 计划项；字段只有声明与 clear，从未读写） | — | 决策0066 |
| 列缓存 HCOLS/CHCOLS | finalHeight / channelAt 按 **0.25 格**量化列缓存（0066 修正：原误写 4 格） | 上限 400k | 性能（talus 邻域网 ×20 重算） |
| 格高/格降水缓存 CELLHP | height(cx,cz)/precip 是格常数，d8/渠段延伸/solvePit 复用 | 上限=CELLS 同批 | 性能（channelAt 22µs 大头） |
| 群系列记忆 | BiomeSource classify 与 y 无关，1536 四分格/区块→64 列 | 上限 400k | 性能 |
| talus 迭代轮数 | 2→1（第二轮递归轮=邻域网大头；裙门禁带 30% 余量内） | 1 | 标定（D5 重标定） |
| 性能预算（证据） | 游戏内宏观层 ≈4 ms/chunk（香草 A/B）；离线最差窗 ≤35 | ≤35 离线 / 实测 ~4 游戏内 | 实测（SPEC §6.3 原目标 2-5 落地） |

**W1-0066 修订（垂直预算与地形钳制，详见 [决策0066](decisions/0066-review-fix-round.md)）**：

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| 世界高度 | 主世界改用自定义维度类型 `wegener:overworld_tall`，按 SPEC 落实"地形 380 / 建造 512 排他" | `min_y`=−64 / `height`=576（y∈[−64,511]） | 决策0066（用户裁定：抬世界，不削地形） |
| 垂直预算 | 地形函数必须落在世界可承载带内；越界列不是"更深/更高"而是不存在 | `MIN_HEIGHT`=−56 / `MAX_HEIGHT`=380 | 决策0066（P4 尺度；SPEC §2.2 原值） |
| 基岩带余量 | −64 底之上留给随机基岩层 | 8 格 | 平台证据（`SurfaceSystem` 基岩规则只对实体方块生效） |
| 建造余量 | 世界顶 511 之下留余量 | 131 格 | 决策0066 |
| 表层预表面 | `initial_density_without_jaggedness` 必须与 `final_density` 同源 | `wegener:macro_height` | 决策0066（原香草密度 → 深海/深谷无表土=裸石） |
| 有状态缓存清表 | `CELLS`/`Q` 不再按容量自动清表（湖泛洪改写已解格→清表破坏 P6） | 只随种子切换失效 | 决策0066 |

**W1-0067 修订（板块边界重构，详见 [决策0067](decisions/0067-boundary-rework.md)）**：

| 名称 | 含义 | 取值 | 来源类别 |
|---|---|---|---|
| PROBE_DIST | 边界两侧地壳取样距离（判定陆/过渡/洋） | 600 格 | 决策0067 |
| CONT_STATE_HI / CONT_STATE_LO | 地壳状态分档阈值（陆壳/洋壳） | −0.05 / −0.28 | 决策0067（标定 D5） |
| STAGE_WL | Wilson 阶段场沿走向波长（全局断层点坐标） | 6000 格 / 2 oct | 决策0067 |
| STAGE_COLLISION/REMNANT/PASSIVE | 阶段分档阈值：造山/残余海/裂谷/已裂开 | 0.00 / −0.25 / −0.50 | 决策0067（标定 D5） |
| PAYLOAD_COHERENCE | 陆壳属性跟随空间概率场的比例 | 0.60 | 决策0067（混合率/陆地占比折中） |
| REMNANT_HALF / REMNANT_DEPTH | 残余海半宽 / 床深于海平面 | 900 格 / 30 格 | 决策0067（地中海型） |
| RIFT_HALF / RIFT_DEPTH / RIFT_FLOOR_UND | 地堑半宽 / 深度 / 底沿走向起伏（串珠湖） | 700 / 55 / 22 格（λ2600） | 决策0067（红海型） |
| POLARITY_MIN_DIFF | 两侧地壳差超此值→洋壳侧确定俯冲 | 0.12 | 决策0067 |

**A3 山体解剖层（决策0074，2026-11-01 集成）**：

| 名称 | 含义 | 取值 | 来源/读者 |
|---|---|---|---|
| A3 K / CAP | 解剖强度 / raw 封顶 | 18 / 40 | 决策0074；`A3Dissection.raw` |
| A3 F | 谷宽扩散系数 | 0.35 | 0074；`valley` |
| A3 A0 / S0 / S_MAX | 面积归一 / 坡度归一 / 坡度增益上限 | 64 / 0.12 / 2.0 | 0074；`raw` |
| A3 Q_AREA | q512 → 64 格当量面积 | 16 | 0074；`qBilinear` |
| A3 WET_MODE / SEA_MODE | 湿列口径（3=节点掩码+膨胀）/ 海平面口径（1=余量渐隐） | 3 / 1 | 0074；`apply` |
| A3 HEAD | 软地板余量 | 64 格 | 0074；`apply`（> 有效最大刻深 54） |
| A3 有效最大刻深 | `CAP·(1+F)`（实测 52.1），不是 CAP 本身 | ≈54 格 | 0074；本表登记口径 |
| A3 状态缓存 | `RAW/DEPTH/WETN` 随种子清空；无有状态求解 | — | 0074；`A3Dissection.bindSeed` |