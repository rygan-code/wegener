# 流域求解设计

**模块**：hydrology/watershed + pipeline/BasinSolveScope  
**状态**：R4-B 已完成  
**最后更新**：2026-10-09  

---

## 一、核心问题

**在哪个范围内求解水文？**

板块构造生成的大陆可能跨数万格，完整流域（如亚马逊河）也跨数万格。如果要求"从任意点证明到海洋有路径"，计算成本随大陆尺度指数增长。

---

## 二、演进历史

### 方案 W1：固定网格框（已放弃）

**做法**：固定 512×512 格点矩形，边界处声明"未知"

**失败**：
- 大陆越大，中心点到边界越远
- 实测场波长 4 格（32768 方块）时，中心 9 点 **0/9 可解**
- 缩到 1 格才 9/9
- 这曾是大陆被迫做小的直接原因

**证据**：`TERRAIN_HYDROLOGY_PROGRESS.md`

---

### 方案 W2：完整流域（已放弃）

**做法**：从分水岭开始 BFS，追踪到出海口，整个流域一起求解

**失败**：
- 亚马逊/尼罗河流域跨数万格
- 边界不可预测（玩家移动触发任意形状求解）
- 缓存命中率低

---

### 方案 W3：板域（当前方案）✅

**做法**：一个 **板块内、高于海平面** 的所有格点为一个求解单位

**优势**：
1. **地理自然分割**：板块边界是造山带/裂谷，本身就是分水岭
2. **可预测范围**：板块边界固定，求解范围固定
3. **可缓存**：板块 ID 不变，缓存可复用
4. **避免大陆问题**：板块内部求解，跨板界传递

**实现**：`PlateBoundedDomain.java` (497 行)

---

## 三、R4-B：流域对齐求解

### 3.1 BasinSolveScope（求解范围）

**职责**：确定一个坐标点需要哪些格点参与水文求解

**输入**：
- `(x, z)` 坐标
- `BasinId` 流域 ID

**输出**：
- `BasinSolveScope` 对象
  - 求解格点集合
  - 切口估计（上游来水）
  - 出口类型（OCEAN / LAKE / CLOSED / ...）

**关键类**：`BasinSolveScope.java`

---

### 3.2 流域提取（NaturalWatersheds）

**做法**：
1. 从 P2 未侵蚀地形构建 D8 最陡下降树
2. 识别洼地（局部低点）
3. 构建流域层次结构（上游 → 下游）
4. 标记出口类型

**关键类**：`NaturalWatersheds.java`

**输出**：
```java
public record Watershed(
    int basinId,
    Set<GridCell> cells,        // 流域内所有格点
    OutletType outletType,      // OCEAN / LAKE / CLOSED / ...
    GridCell outletCell         // 出口位置
) {}
```

---

### 3.3 切口估计（CutInflowEstimator）

**问题**：流域边界处的上游来水如何估计？

**方案**：`upstream-source-cells-zero-runoff-lower-bound-v1`

**做法**：
```java
// 统计切口上游的源格点数
int upstreamSourceCells = countSourceCells(cutEdges);

// 假设最小径流（零降水）
double minInflow = upstreamSourceCells * MIN_RUNOFF_PER_CELL;

// 实际求解时，如果来水 < minInflow，触发回退
if (actualInflow < minInflow) {
    fallbackRate = FALLBACK_RATE_GATE;
}
```

**关键参数**：
- `BASIN_CELL_CAP = 65536`：最大求解格点数
- `FALLBACK_RATE_GATE = 0.05`：回退时的最小径流率

**标定日志**：`preview/p47-fallback-rate-calibration-20260919/`

---

## 四、出口类型

### 4.1 六种出口

| 类型 | 含义 | 处理方式 |
|------|------|---------|
| **OCEAN** | 直接接触海洋（海平面以下） | 溢流到海洋 |
| **LAKE** | 内陆湖泊（洼地，无溢流） | 湖泊平衡求解 |
| **OVERFLOWING_LAKE** | 溢流湖（有出口河道） | 湖泊平衡 + 下游河道 |
| **CLOSED** | 内流盆地（明确无出口） | 蒸发平衡 |
| **CROSS_PLATE** | 跨板界河流 | 声明溢流到邻板 |
| **UNRESOLVED** | 超预算/未解析 | 标记为未知（验收失败） |

### 4.2 板域判定（PlateBoundedDomain）

**职责**：判断一个格点是否可到达海洋（在一个板块内）

**算法**：
1. 从格点开始洪泛（BFS）
2. 遇到海平面以下 → 找到海洋出口
3. 遇到板块边界 → 标记为 CROSS_PLATE
4. 洪泛耗尽 → 标记为 CLOSED

**参数**：
- `PLATE_DOMAIN_LEVEL = 13`：板块判定分辨率（8192 格）
- `PLATE_DOMAIN_MARGIN = 1.0`：板块边界扩展
- `PLATE_RECEIVER_HOPS = 16`：最大洪泛跳数

**缓存**：
- 单板洪泛缓存（锚定到板块站点）
- 有缓存：0.84s，无缓存：21s（25 倍差异）

---

## 五、R4-A：前驱排水

### 5.1 DrainageShaping（排水塑形）

**问题**：R2/R3 地形已冻结，但可能存在"孤立洼地"（无出口）

**做法**：
1. 记录 P2 未侵蚀地形的流域归属
2. 后续侵蚀/水文修改后，检查流域归属是否改变
3. 如改变，标记为"前驱排水改变"（保留记录，不隐藏）

**验收**：
- 流域归属保持稳定（Ownership invariant）
- D8 邻接有效（Adjacency invariant）
- 高程有限（Finite elevation）
- 流量为正（Positive discharge）
- 河道下坡（Downhill channel direction）

**检查类**：`DrainageShapingCheck` (15 断言) ✅

---

### 5.2 二次复核

**做法**：侵蚀后的地形重新检查一次 D8 树

**验收**：
- 保留的河段（Retained edges）
- 合法改变的河段（Legitimately changed edges）
- 不隐藏失败（不删除 / 不放宽阈值）

**身份串**：
```
drainage-shaping-two-pass-antecedent-v1
DRAINAGE_TWO_PASS=true
ANTECEDENT_DRAINAGE=true
```

---

## 六、门禁测试

| 检查类 | 断言数 | 覆盖范围 | 状态 |
|--------|--------|---------|------|
| DrainageShapingCheck | 15 | 前驱排水不变式 | ✅ |
| BasinSolveScopeCheck | 25 | 求解范围有效性 | ✅ |
| PlateDomainCheck | 1,103 | 板域判定 | ✅ |

---

## 七、已知限制

### 7.1 板域模式未启用（P1 #4）

**现状**：
- `PlateBoundedDomain.java` 已实现
- 生产 `MARINE_POLICY = DECLARED_SUBHEAD_MARINE`（开关关闭）

**未启用原因**：需重推导所有区域夹具

**启用影响**：
- 海平面以下盆地恢复可判定
- 身份串改变 → 缓存失效

**决策**：待用户批准启用时机（P1 级）

---

### 7.2 负海洋证明成本过高（P2 #7）

**现状**：西海岸查询需 482,980 单元 vs 262,144 预算

**根因**：
- `WorldMarinePlan` 只发布 1 个海洋参考点
- 负证明需洪泛整个湿连通分量

**优化方向**：
- 多海洋参考点（改变边界身份）
- 分层瓦片索引（更细粒度摘要）

---

## 八、参数登记

所有参数已在 `PARAMETERS.md` §5 登记：

```
BASIN_CELL_CAP = 65536
FALLBACK_RATE_GATE = 0.05
PLATE_DOMAIN_LEVEL = 13
PLATE_DOMAIN_MARGIN = 1.0
PLATE_RECEIVER_HOPS = 16
CUT_INFLOW_ESTIMATOR = upstream-source-cells-zero-runoff-lower-bound-v1
```

---

## 九、扩展阅读

- **R4_WATERSHED_PLAN.md**：R4 完整计划（包含 R4-A/B 详细记录）
- **ARCHITECTURE.md** §三：求解单位设计决策（W1/W2/W3 对比）
- **IMPLEMENTATION.md** §3.4：R4-B 实现状态
- **HYDROLOGY_PLATE_DOMAIN_DESIGN.md**：板域原始设计文档

---

**维护规则**：
- R4-B 已完成，参数不再调整
- 如启用板域模式，更新 §七.1
- 参数修改必须同步 PARAMETERS.md
