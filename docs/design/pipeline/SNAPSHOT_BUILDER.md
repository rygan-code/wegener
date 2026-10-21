# 区域快照组装设计

**模块**：pipeline/RegionalSnapshotBuilder  
**状态**：R4 部分完成（v11 组装）  
**最后更新**：2026-10-09  

---

## 一、核心职责

**RegionalSnapshotBuilder** 是 L3 层的核心，负责将 P2 地形 + 气候驱动 → P3 输水 → P4 侵蚀后地形，组装成一个 **区域快照**（RegionalSnapshot）。

---

## 二、数据流

```
输入：
  - 种子（seed）
  - 粗网格坐标（coarseX, coarseZ）
  - 地形源（WegenerHeights）
  - 流域范围（BasinSolveScope）

处理：
  1. P2：提取未侵蚀地形
  2. 气候产流（ClimaticHydrology）
  3. 气候耦合（CoupledClimaticHydrology 或 SinglePassCoupling）
  4. 输水传输（ChannelTransport）
  5. 河道侵蚀（ChannelErosion）
  6. P4 床面生成

输出：
  - RegionalSnapshot
    - p2Terrain（未侵蚀）
    - p3Hydrology（带输水）
    - p4Terrain（侵蚀后）
    - coverage（覆盖范围）
```

---

## 三、组装流程（v11 身份）

### 3.1 当前身份串

```
regional-p2-p4-assembly-v11-basin-aligned-solve
```

### 3.2 流程步骤

#### 步骤 1：准备阶段（Preparation）

```java
Preparation prep = Preparation.forSeed(seed);
```

**职责**：
- 种子级缓存容器
- 存储所有该种子的区域快照
- 单例模式（每个种子一个）

---

#### 步骤 2：P2 地形提取

```java
TerrainAdapter p2Terrain = extractP2Terrain(coarseX, coarseZ);
```

**数据**：
- 未侵蚀高程（`macroHeightAt`）
- 气候字段（温度、降水）
- 地质属性

---

#### 步骤 3：流域范围确定

```java
BasinSolveScope scope = BasinSolveScope.forBasin(basinId);
```

**关键决策**：
- 使用板域（W3 方案）
- 切口估计（`CUT_INFLOW_ESTIMATOR`）
- 出口类型判定

**参见**：`design/hydrology/BASIN_SOLVE.md`

---

#### 步骤 4：气候产流

```java
ClimaticHydrology climate = ClimaticHydrology.compute(p2Terrain, scope);
```

**计算**：
- 每格降水 → 径流（runoff）
- 迎风坡增强、背风坡减弱
- 蒸发损失

**身份串**：
```
climate-wet-replacement-d8-spill-injection-v1
```

---

#### 步骤 5：气候耦合求解 ⚠️

**当前生产**：12 轮固定点迭代
```java
CoupledClimaticHydrology coupled = 
    solveCoupled(plan, ..., maxIterations=12, tolerance=1e-6);
```

**目标态**：单遍拓扑序
```java
SinglePassCoupling singlePass = 
    solveSinglePass(plan, ...);
```

**差异**：
- 固定点：湖泊水位迭代收敛，慢但可靠
- 单遍：假设溢流平衡，快但存在堵点（P0 #1）

**当前堵点**：
- 上游湖泊声明溢流（如 34352 m³/s）
- 下游河段未接收（`toNode == null`）
- 原因：单遍跳过湖位迭代

**修复方案**（decision A）：
- 允许池化（`pondingAllowed=true`）
- 接受"无下游段的溢流声明"

**参见**：`ROADMAP.md` 任务 1.1

---

#### 步骤 6：输水传输

```java
TransportedHydrology p3 = ChannelTransport.apply(coupled, scope);
```

**职责**：
- 沿河道传输流量
- 计算每河段的流量 / 流速 / 水深
- 标记河道身份（RIVER / CANDIDATE / DRY_RIVER）

**身份串**：
```
conservative-transported-hydrology-v1
```

---

#### 步骤 7：河道侵蚀

```java
ErodedTerrain p4 = ChannelErosion.erode(p3, p2Terrain);
```

**职责**：
- 根据流量 × 坡度计算侵蚀量
- 生成 P4 床面（eroded bed）
- 保留 P2 原始地形（宏观高程）

**公式**：
```
erosion = f(discharge, slope, lithology)
p4Height = p2Height - erosion
```

**状态**：已实现但待整合（R5）

---

#### 步骤 8：快照组装

```java
RegionalSnapshot snapshot = RegionalSnapshot.builder()
    .p2Terrain(p2Terrain)
    .p3Hydrology(p3)
    .p4Terrain(p4)
    .coverage(coverage)
    .build();
```

**覆盖类型**：
- `COMPLETE_REGION`：完整求解
- `MARINE_BOUNDARY`：边界扩展包含海洋
- `UNRESOLVED`：超预算/未解析（验收失败）

---

## 四、缓存策略

### 4.1 三级缓存

```
L1: Preparation（种子级）
    永久缓存：一个种子的所有区域快照
    成本：缓存命中 ~100 μs，未命中 ~1 s
    
L2: BasinSolveScope.Cache（流域级）
    LRU 缓存：最近 M 个流域求解范围
    成本：缓存命中 ~10 μs，未命中 ~1 ms
    
L3: SingleFlightCache（请求级）
    瞬态缓存：正在计算的请求去重
    成本：避免重复计算（多线程保护）
```

### 4.2 缓存失效

**触发条件**：
- 身份串改变（v11 → v12）
- 任何影响生成的代码修改

**影响**：
- Preparation 缓存全部失效
- 首次访问每个区域需重新组装（1-3 秒/区域）
- seed 7 完整 3×3 矩阵首次生成 ~5 分钟

---

## 五、性能基线

### 5.1 实测（2026-09-19）

**兼容路径**：
- seed=7：1,720 chunk / 185.40s → **≈108 ms/chunk**
- seed=0：1,970 chunk / 197.97s → **≈100 ms/chunk**

**含结构**：
- 2,114 chunk / 346.33s → ≈164 ms/chunk

### 5.2 瓶颈

**逐列侧**：O(列 × 廊道)
- 典型 chunk：256 列 × 3000 廊道 = 768,000 次距离计算
- 占总时间 60-70%

**求解侧**：
- 气候耦合：12 轮固定点（慢）
- 湖网平衡：联立求解（中）
- 流域提取：D8 最陡下降（快）

---

## 六、门禁测试

| 检查类 | 断言数 | 覆盖范围 | 状态 |
|--------|--------|---------|------|
| RegionalSnapshotBuilderCheck | - | 快照组装完整性 | ✅ |
| RegionalCoverageMatrixCheck | 63 | 7 种子 × 3×3 矩阵 | ✅ |
| RegionalPartitionContractCheck | - | 分区几何 | ✅ |
| CrossRegionHandoffCheck | - | 跨区传输（双轨） | 🟡 |

**实测覆盖**（seed 7，3×3 矩阵）：
- 29 COMPLETE_REGION
- 34 MARINE_BOUNDARY
- 0 UNRESOLVED

---

## 七、已知问题

### 7.1 P0 #1：跨区干汇传输失败

**症状**：单遍耦合试验中，上游湖泊声明溢流但下游河段 null

**影响**：阻塞单遍耦合切换到生产（P1 #3）

**状态**：decision A 待实施

**参见**：`ROADMAP.md` 任务 1.1

---

### 7.2 P1 #3：单遍耦合未切换到生产

**当前**：4 处 `solveCoupled(..., 12, 1e-6)`

**目标**：4 处 `solveSinglePass(...)`

**前置条件**：P0 #1 必须先修复

**影响**：
- Section 8.8 门禁通过（无迭代字段）
- 身份串改变（v11 → v12）

---

### 7.3 P1 #4：板域模式未启用

**当前**：`MARINE_POLICY = DECLARED_SUBHEAD_MARINE`

**目标**：`MARINE_POLICY = PLATE_BOUNDED`

**影响**：
- 海平面以下盆地恢复可判定
- 需重推导所有区域夹具

**状态**：待用户决策启用时机

---

## 八、演进历史

| 版本 | 日期 | 主要变更 | 身份串 |
|------|------|---------|--------|
| **v8** | 2026-09-19 | 阶段契约修复（统一初始高程） | - |
| **v9** | 2026-09-19 | 非格点契约补充（P4 局部床面） | - |
| **v11** | 2026-10-02 | R4-B 流域对齐求解 | `basin-aligned-solve` |
| **v12** | 待定 | 单遍耦合切换 | `single-pass-coupling` |

---

## 九、参数登记

所有参数已在 `PARAMETERS.md` 登记：

```
# 气候耦合
MAX_ITERATIONS = 12        # 当前生产
TOLERANCE = 1e-6

# 流域求解
BASIN_CELL_CAP = 65536
FALLBACK_RATE_GATE = 0.05

# 海洋策略
MARINE_POLICY = DECLARED_SUBHEAD_MARINE  # 当前
PLATE_DOMAIN_LEVEL = 13                   # 板域模式参数
```

---

## 十、扩展阅读

- **ARCHITECTURE.md** §二：数据流（L3 层详解）
- **BASIN_SOLVE.md**：流域求解范围设计
- **CHANNEL_TRANSPORT.md**：输水传输设计
- **IMPLEMENTATION.md** §3.4：R4 实现状态
- **R4_WATERSHED_PLAN.md**：R4 完整计划

---

**维护规则**：
- 每次组装流程修改时更新 §三
- 身份串变更时更新 §三.1 和 §八
- 性能实测后更新 §五
- 问题修复后更新 §七
