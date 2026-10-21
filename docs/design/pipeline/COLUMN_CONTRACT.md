# 列契约设计

**模块**：pipeline/FinalColumnContract + WorldgenPipeline  
**状态**：R4-E 已完成  
**最后更新**：2026-10-09  

---

## 一、核心问题

Minecraft 世界生成分 **四个阶段**，每个阶段可能破坏水体：
1. **NOISE**：首次落地形和水
2. **SURFACE**：应用地表规则（草方块、沙子等）
3. **CARVERS**：雕刻洞穴、峡谷
4. **FEATURES**：放置树木、建筑、装饰

**问题**：CARVERS 和 FEATURES 可能破坏水柱（挖穿河底、树木占进河道），如何修复？

---

## 二、四阶段水柱修复

### 2.1 FinalColumnContract（列契约）

```java
public class FinalColumnContract {
    // 四阶段职责标记
    public boolean needsWaterAtNoise();        // NOISE 阶段落水
    public boolean needsWaterAfterCarvers();   // CARVERS 后修复
    public boolean needsWaterAfterFeatures();  // FEATURES 后修复
    
    // 水体参数
    public int waterSurfaceY();                // 水面高程
    public HydroIdentity identity();           // OCEAN / RIVER / LAKE / DRY
}
```

**职责**：
- 由 `WorldgenPipeline` 根据 `HydroSample` 构造
- 传递给 `WegenerChunkGenerator`
- 指导 Minecraft 四阶段水柱修复

---

### 2.2 职责分配

| 阶段 | 职责 | 原因 |
|------|------|------|
| **NOISE** | 首次落水 | 地形和水体同时生成 |
| **SURFACE** | 无需处理 | surface 规则自动读取水柱 |
| **CARVERS** | 修复雕刻破坏的水柱 | 洞穴可能挖穿河底 |
| **FEATURES** | 修复装饰破坏的水柱 | 树木可能占进河道 |

**关键洞察**（规范审查 2026-09-24）：
- `fillFromNoise` 是 **异步的**（返回 CompletableFuture）
- 必须挂在 future 之后：
  ```java
  fillFromNoise(chunk).thenRun(() -> applyWater(chunk, NOISE));
  ```

---

### 2.3 实测数据（2026-09-24）

**探针**：seed 7 原点 64×64 chunk（57,600 格）

| 重放时机 | 水柱破坏次数 | 非水方块占据次数 |
|----------|------------|----------------|
| CARVERS 后 | 78 (0.14%) | 34 格 |
| FEATURES 后 | 2,238 (3.89%) | **8,976 格** |
| SURFACE 后 | 0 (0%) | 0 格 |

**结论**：
1. CARVERS 后重放必要（78 次破坏）
2. FEATURES 后重放必要（8,976 格被占据）
3. SURFACE 后重放对水柱无作用（0 次破坏）

**注意**：SURFACE 重放仍可能修复 **地形列高**（`adjustColumnHeight` 把列改写到 P4 床面），探针只测水柱。

**证据**：`SPEC_REVIEW_20260924.md` T1 测试

---

## 三、水体身份与判定

### 3.1 HydroIdentity 类型

```java
public enum HydroIdentity {
    OCEAN,          // 海洋（海平面以下）
    RIVER,          // 河流（流动水体）
    LAKE,           // 湖泊（静止水体）
    DRY_RIVER,      // 干河道（季节性 / 窄流）
    CANDIDATE,      // 候选河段（上游细流）
    RUNOFF,         // 表面径流（薄水层）
    DRY             // 干燥（无水）
}
```

### 3.2 身份判定规则

```java
// WorldgenPipeline.prototype()
HydroSample sample = regionalHydrology.sample(x, z);

if (sample.identity() == OCEAN) {
    return oceanContract(sample);
}

if (sample.identity() == RIVER && sample.widthBlocks() >= 1.0) {
    return riverContract(sample);
}

if (sample.identity() == LAKE) {
    return lakeContract(sample);
}

// DRY_RIVER：宽度不足或流量过小
if (sample.identity() == RIVER && sample.widthBlocks() < 1.0) {
    return dryRiverContract();  // 不落水
}

return dryContract();  // 其他情况：无水
```

**关键参数**：
- `RIVER_MIN_WIDTH = 1.0` 块：最小河道宽度
- 拼装点收窄：超半宽 RIVER → DRY_RIVER

---

## 四、显式宽度（P0 #2）

### 4.1 当前状态

**已完成**：
- ✅ `HydroSample.widthBlocks` 字段存在
- ✅ 拼装点收窄已落地（最小 1 块）

**未完成**：
- ❌ `FinalColumnContract` 未使用宽度
- ❌ `WorldgenPipeline.prototype()` 未根据宽度展开列

### 4.2 设计方案（待实施）

**目标**：河道宽度从 1 块到 64 块连续可调

**方法**：横向轮廓循环
```java
// 对每列 (x, z)，找最近河段中线
double distToCenterline = nearestChannelDistance(x, z);
double halfWidth = sample.widthBlocks() / 2.0;

if (distToCenterline < halfWidth) {
    // 在河道内
    return riverContract(sample, distToCenterline);
} else {
    // 河道外
    return dryContract();
}
```

**影响范围**：
- `FinalColumnContract` 添加 `widthBlocks` 字段
- `WorldgenPipeline.prototype()` 添加中线距离计算
- 22 处 `HydroSample` 构造传递宽度

**工作量**：3-5 天

**状态**：设计中（P0 优先级）

**参见**：`ROADMAP.md` 任务 1.2 / 2.1

---

## 五、水面插值（P1 #5）

### 5.1 当前问题

```java
// RegionalHydrology.sample() L127
int latticeX = (int) Math.rint(x / SPACING);  // 就近取格点
return latticeNodes[latticeX][latticeZ];
```

**影响**：河段边界可能出现水面台阶

### 5.2 修复方案

```java
double fx = (x / SPACING) - Math.floor(x / SPACING);
double fz = (z / SPACING) - Math.floor(z / SPACING);

return bilinearInterpolate(
    latticeNodes[ix][iz],
    latticeNodes[ix+1][iz],
    latticeNodes[ix][iz+1],
    latticeNodes[ix+1][iz+1],
    fx, fz
);
```

**效果**：
- 河段边界水面更平滑
- 不改变身份串（插值方法不影响 lattice 格点值）

**工作量**：1-2 天

**状态**：P1 优先级

---

## 六、门禁测试

| 检查类 | 断言数 | 覆盖范围 | 状态 |
|--------|--------|---------|------|
| FinalColumnContractCheck | 13 | 列契约有效性 | ✅ |
| PipelineCheck | 186 | 管线集成 | ✅ |

**实测**（seed 7 原点）：
- 13 断言全部通过
- 四阶段水柱修复正确
- 无水体破坏残留

---

## 七、性能考虑

### 7.1 当前瓶颈

**逐列查询**：
```java
for (int x = 0; x < 16; x++) {
    for (int z = 0; z < 16; z++) {
        HydroSample sample = regionalHydrology.sample(x, z);  // 每列 1 次
        // → 找最近廊道 O(廊道数)
        // → 典型 3000 廊道
        // → 256 列 × 3000 = 768,000 次距离计算
    }
}
```

**成本**：占总时间 60-70%

### 7.2 优化路径（P2）

| 方案 | 做法 | 加速比 | 工作量 |
|------|------|--------|--------|
| **S5** | 每列只算一次（缓存） | 1.5-2× | 1 天 |
| **S1** | 廊道桶索引（空间分区） | 100-200× | 1 周 |
| **S6** | 丢弃 delta=0 廊道 | 取决于占比 | 2 天 |

**目标**：从 ≈100 ms/chunk → ≈2-5 ms/chunk

**参见**：`ROADMAP.md` 任务 6.1

---

## 八、实现结构

### 8.1 关键类

```
WorldgenPipeline.java
  ├─ prototype(x, z) → FinalColumnContract
  └─ sample(x, z) → HydroSample
      ↓
  RegionalHydrology.sample(x, z)
      ↓
  RegionalSnapshotBuilder.forRegion(...)

FinalColumnContract.java
  ├─ needsWaterAtNoise()
  ├─ needsWaterAfterCarvers()
  ├─ needsWaterAfterFeatures()
  └─ waterSurfaceY() / identity()

WegenerChunkGenerator.java (919 行)
  ├─ fillFromNoise() → NOISE 阶段
  ├─ applyCarvers() → CARVERS 后修复
  └─ applyBiomeDecoration() → FEATURES 后修复
```

### 8.2 消费方

```
Minecraft ChunkStatus 机制
  ↓
WegenerChunkGenerator（适配器）
  ↓
WorldgenPipeline（业务逻辑）
  ↓
RegionalHydrology（数据源）
```

---

## 九、参数登记

所有参数已在 `PARAMETERS.md` 登记：

```
# 河道判定
RIVER_MIN_WIDTH = 1.0         # 最小河道宽度（方块）
RIVER_MIN_DISCHARGE = 0.1     # 最小流量（m³/s）

# 格点间距
LATTICE_SPACING = 64          # 当前生产（方块）
TARGET_SPACING = 16           # 目标态（方块）
```

---

## 十、扩展阅读

- **ARCHITECTURE.md** §二：数据流（L4-L5 层）
- **SNAPSHOT_BUILDER.md**：区域快照组装（L3 层）
- **SPEC_REVIEW_20260924.md**：规范审查（四阶段验证）
- **IMPLEMENTATION.md** §3.4：R4-E 实现状态

---

**维护规则**：
- 显式宽度集成后更新 §四.1
- 水面插值修复后更新 §五.1
- 性能优化后更新 §七
- 参数修改必须同步 PARAMETERS.md
