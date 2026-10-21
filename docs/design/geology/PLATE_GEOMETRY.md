# 板块几何设计

**模块**：geology/plates  
**状态**：R1 已冻结  
**最后更新**：2026-10-09  

---

## 一、设计目标

生成 **地球式板块镶嵌**：
- 40-55 个板块（7 个大板块占 85-92% 面积）
- 边界不规则、无方向偏好
- 支持无限世界（±3000 万格）

---

## 二、核心方案：边界骨架优先

### 2.1 构造顺序

```
1. 生成周期光滑曲线骨架（7 条主边界）
   ↓
2. 选出 7 个主板块种子，合并到 ~88% 面积
   ↓
3. 剩余构造走廊分配 41 个小板块
   ↓
4. 施加周期 warp（弯曲边界）
   ↓
5. 输出 HalfEdgeGraph（48 块板块）
```

### 2.2 关键参数

| 参数 | 值 | 来源 | 说明 |
|------|----|----- |------|
| `PLATE_COUNT` | 48 | 用户指定 | 7 大 + 41 小 |
| `MAJOR_PLATE_SHARE` | 0.88 | 地理常识 | 地球约 90% |
| `PERIOD_BLOCKS` | 20000 | 用户指定 | 周期窗口 |
| `MAX_DEGREE` | 9 | 地理常识 | 地球板块三叉点为主 |

### 2.3 实测结果（seed 7）

```
板块数：48（7 主 + 41 小）
主板块面积份额：0.875（目标 0.88）
小板块 max/median：175.7
边数范围：2-13（目标 ≤9，未达标）
```

**未解决问题**：最大边数 13 > 9（详见 §四）

---

## 三、历史方案对比

### 3.1 方案 A：加权 Voronoi（已放弃）

**做法**：
- 48 个 Voronoi 站点 + 权重标定
- 600 轮迭代调整权重

**失败原因**：
- 边数范围 1-17（远超目标 ≤9）
- Lloyd 移动会把小板块压成条带
- 无法同时满足"主板块 88% + 最大边数 ≤9"

**证据**：`HANDOFF_R1_PLATES.md` §2.1

### 3.2 方案 B：层级分形场（提案中）

**做法**：
- 23 层无周期 Voronoi（尺度从 25M 格到 3 格）
- 域扭曲实现分形边界

**优势**：
- 无周期（支持无限世界）
- O(1) 查询复杂度

**劣势**：
- 统计性验收（非构造性）
- 尚未实现

**文档**：`FRACTAL_PLATE_FIELD_DESIGN.md`

---

## 四、已知限制

### 4.1 最大边数超标（P2 技术债）

**现状**：实测 13，目标 ≤9

**根因**：
- 加权 Voronoi 必然产生高度节点（power weight 造成薄片）
- 局部站点规则已到极限

**解决方向**：
- 全局容量约束分区（联合优化站点位置 + 权重 + 邻接度）
- 或切换到方案 B（层级分形场）

**优先级**：P2（不阻塞 R1 冻结，视觉可接受）

### 4.2 周期性

**现状**：20000×20000 周期窗口

**影响**：
- 相同板块模式每 20000 格重复
- 玩家在 ±3000 万格范围可能注意到

**解决方向**：
- 方案 B（层级分形场）彻底消除周期

---

## 五、实现结构

### 5.1 关键类

```
FractalPlateField.java
  ├─ voronoiCell(x, z) → PlateId
  └─ 无缓存，实时计算（~0.1 μs）

HalfEdgeGraph.java
  ├─ 板块拓扑（节点、边、面）
  └─ 边界类型（碰撞、俯冲、裂谷、走滑）

PlateMosaic.java (945 行)
  ├─ plateAt(x, z) → Plate
  └─ 软缓存（最近 N 个板块）

TectonicSource (接口)
  ├─ sampleAt(x, z) → heightDelta / boundaryDistance
  ├─ diagnosticsAt(x, z) → List<BoundaryDiagnostic>
  └─ upliftEnvelope(box) → UpliftEnvelope
```

### 5.2 消费方

```
WegenerHeights.java
  └─ TectonicSource（唯一依赖接口）
      ↓
  只依赖三个方法，板块内部复杂度隔离
```

**关键洞察**：WegenerHeights 不关心板块如何生成，只关心"在 (x,z) 处的构造效应"。这使得板块方案可整体替换。

---

## 六、门禁测试

| 检查类 | 断言数 | 验收指标 | 状态 |
|--------|--------|---------|------|
| FinalPlateGraphCheck | - | 48 块板块 | ✅ |
| PlateMosaicCheck | - | 主板块份额 0.85-0.92 | ✅ |
| MacroEnvelopeCheck | 863,470 | 宏观高程包络 | ✅ |

**R1 身份串**：
```
minecraft-scale-ridge-macro-20261001-r3-bc-collision-rift-transform-v1-final-half-edge-graph
```

（注：身份串包含 R3，因为 R3 边界地貌改变了 R1 板块的最终效果）

---

## 七、参数登记

所有参数已在 `PARAMETERS.md` §2 登记：

```
PLATE_COUNT = 48
MAJOR_PLATE_COUNT = 7
MAJOR_PLATE_SHARE = 0.88
PERIOD_BLOCKS = 20000
PLATE_CONVERGENCE_RATE = 5-15 cm/年（模拟）
```

---

## 八、扩展阅读

- **HANDOFF_R1_PLATES.md**：R1 交接文档（历史方案对比）
- **FRACTAL_PLATE_FIELD_DESIGN.md**：层级分形场提案
- **ARCHITECTURE.md** §三：求解单位设计（W3 板域方案）
- **IMPLEMENTATION.md** §2.1：geology/ 模块结构

---

**维护规则**：
- R1 已冻结，本文档只做文档性更新
- 如启动方案 B（分形场），创建新文档记录
- 参数修改必须同步 PARAMETERS.md
