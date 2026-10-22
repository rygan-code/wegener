# 早期原型 架构文档

> 2026-10-21 退役：本文是 早期原型 的架构快照（约 2026-10-10 时点，含 C1/C2 等已退役水文方案的描述）。魏格纳现行架构见 [../ARCHITECTURE.md](../ARCHITECTURE.md)。

> **2026-10-21 魏格纳适用边界（决策[0026](decisions/0026-from-scratch-rebuild.md)）。** 本文档的架构与设计决策（五层架构、W3 板域求解、缓存层次、身份串设计等）作为魏格纳从零重构的设计输入与教训库继续有效；顶部状态横幅与模块/代码细节描述的是 早期原型 实现，对本项目不代表已实现状态。

> **2026-10-17 SC1已批准并隔离实施：原斜河已连通，完整端口正例严格FAIL，当前候选停止。** attempt-03原/扩展32例命中预期（914484项独立检查，非最新源码完整回归）；原斜河66块/7组件→106块/1组件，唯一体积115→155。最新attempt-04选4仅跑1，40424检查中2项源头上界失败、0 UNKNOWN：完整重叠端帽正湿肩H63.25>固定port63。完整端口实际面接收无失败；该例finalJ=baseJ=92、SC1增量0，不能归因新增挖深或据此断言自然物理无解。已停后续端口/最终全回归/frame0/seed7/7与42/MC；未改原期望或门禁，未接生产。独立材料917+43、隔离会话17、P4lease61、旧根连续参考90002及规范mesh/order23控制按各自scope通过，不授完整R4。真实来源适配仍缺，全cold=null，本轮非预算超限。300src/R1–R3/累计5格/原P4/预算/3旧封存包不变；旧308票据LF→CRLF错误原样保留并补实际字节绑定。先审完整cap/H与源头空间合同，变化仍先确认。见[结果](../preview/slope-column-generation-validation-20261017/RESULT.md)、[差异](../preview/slope-column-generation-validation-20261017/implementation.diff)、[失败证据](../preview/slope-column-generation-validation-20261017/reviews/ENDPOINT_FAILURE.md)。下方为历史。


> **2026-10-17 SC1坡段连接候选与独立证据已形成，待一次整包模型决定，未实施新水文。** 保持原水面/宽与最小深度，由完整湿核四邻柱共同水层增加同角色连续切除请求；原累计5格截断后仍按实际结果验，不强制达到保守目标。独立132975项算术支持局部区间关系，不授完整几何/费用PASS。补查旧实际全部正phi湿块，三个历史局部PASS均无裙边孤岛，斜河仍66块/7组件；旧checker的一般裙边覆盖缺项及完整双侧接口待补，旧失败不改。部分坡段更深/材料增加，需用户按既定新物理先确认后才隔离实施。300src/R1–R3/P4公式/旧期望/预算及两个前序封存包保持；未跑新P4/真实冷/跨区/MC，未接生产。见[本轮结果](../preview/slope-column-generation-proposal-20261017/RESULT.md)、[整包决定](../preview/slope-column-generation-proposal-20261017/DECISION.md)、[完整候选](../preview/slope-column-generation-proposal-20261017/MODEL.md)。下方为历史。


> **2026-10-17 Streams直接生成整包已批准并隔离实施，必测斜河面连通FAIL，候选停止。** 两遍稀疏grade→共享unit网H/PL新增J→唯一实际体积/M1-LC1→实际方块/独立验收已接通。双湖出口、平河入海、Y支流在制造完整对象通过；斜河连续水深1、V115、66水块却分7个六面组件，独立560重推及18644必要检查确认，唯一失败FULL_ROLE_BLOCK_FACE_CONNECTIVITY。初版半格列错位已按原整数中心修正，原日志/期望保留。未继续frame0/seed7/跨区/Minecraft；全cold账null，本次未触发新预算，未接生产。一般曲线适配仅WIP语法未验证。下一项先形成坡段连续床/水深与方块连通的完整适配候选，新物理仍先确认；300src/R1–R3/累计5格/旧期望/预算及21文件批准包不变。见[结果](../preview/streams-direct-generation-validation-20261017/RESULT.md)、[代码差异](../preview/streams-direct-generation-validation-20261017/implementation.diff)、[独立反例](../preview/streams-direct-generation-validation-20261017/reviews/material-column-review-attempt03-20261017/REVIEW.md)。下方为历史。


> **2026-10-17 Streams直接生成完整规则候选已形成，待一次整包决定后隔离验证，R4仍未验收。** 复用source-only frame0/原曲线/宽深与两遍稀疏DAG grade；不继续共同水头QP/LP/KKT。候选以有限局部1方块三角网直接赋H、分片线性新增J，真实G=Gb−J、Cb+J≤5；按有限直线赢家积分真实体积。已批LC1完整湖内帽/出口仍可直接切Gb、不乘旧a0，不恢复湖mask禁挖；自然硬保护/材料/M1保持。首接收按完整生成河路与真实湿接口/方块验，通用自然流线/鞍点分区不再作候选前置。本轮36项独立解析仅授公式，不代表一般几何、真实湖河/费用或Minecraft通过；300src/旧期望失败不变，无新P4/采样/生产，全cold账未知。见[一次决定](../preview/streams-rule-package-20261017/DECISION.md)、[完整候选](../preview/streams-rule-package-20261017/MODEL.md)、[预登记验证](../preview/streams-rule-package-20261017/VALIDATION.md)。下方为历史。

> **2026-10-17 用户指定优先遵循 Streams 完整生成架构。** 当前主线改为有限输入→完整路径与独立grade→有界湖河后处理→冻结保护／材料输入并执行P4→局部水面与连续河槽→实际接收／材料／方块验收。停止扩展全域P1联合水头、QP/LP及联合等式重建；旧失败保持。现有source-only frame0曲线已具备，直接复用；不把10/15旧post曲线依赖当当前障碍。连续床／侵蚀、累计5格、R1–R3、M1/LC1及预算范围保持。完整接合／湖筛选／失效范围须在具体规则包中明确，新物理决定再集中确认；本轮只落实架构与实施顺序，未运行新水文或接生产，R4仍未验收。见[架构与实施计划](../preview/streams-first-generation-plan-20261017/PLAN.md)，下方为历史。

> **2026-10-17 当前架构审查：通用精确代数／共同水面QP属于SRA1-DIR隔离候选，不是Streams生成组织方式的必需步骤。** 其唯一选解与精确证书已获批实验，本轮未取消；现暂停后端优化，推荐先定义更小的可行性认证方案，再审选解规则。连续床、完整对象／接收、5格和材料语义保持。不同8M／50M计数分scope，完整冷费未知，新R4未接生产。见[完整审查](../preview/budget-proof-policy-audit-20261017/REPORT.md)；下方为历史。

> **2026-10-13 SG1-SHAPE隔离验证已实施，当前NO_GO_REFERENCE_GROSS_OVER_5。** 原7查询/79provider共享输入重放、canonical人工依赖组及完整人工连续模板通过；原seed7真实P4事件＋旧连续投影独立证出gross6.279254>5，最终净夹5不补累计证书。真实阶段按批准停止，未接生产；完整cold8M/实际湖河/coverage/MC未通过。下一候选SG1-REF-B仅准备、未批准：reference只连续重建P4节点，走廊由同一SG1模板承担。见 [隔离结果](../preview/r4-streams-generation-architecture-20261012/isolated-validation/RESULT.md) / [具体新决定](../preview/r4-streams-generation-architecture-20261012/isolated-validation/NEXT_DECISION.md)。旧失败、R1–R3、原预算/夹具保持。

> **2026-10-12 当前方向：R4改为Streams式有限完整对象生成架构。** 用户已指定架构调整；本轮交付固定输入/依赖组、共同H/走廊/真实接收、连续D0目标与gross共账、原子发布及代码/验收边界。新增SG1-SHAPE仅待确认隔离验证，未接生产，完整连续构造/冷费用/覆盖/MC仍未证明。旧finite-v2/G3/生产失败保留，下一步不再默认只做G3缓存优化，也不恢复HM2全域证书。见 [完整候选](../preview/r4-streams-generation-architecture-20261012/README.md) / [具体新形态决定](../preview/r4-streams-generation-architecture-20261012/MODEL_DECISION.md)。


> **G3 已批准隔离验证，首真实闭湖实现仍 NO_GO。** 正干根以原 INLAND 接线；7查询/79provider的原P4 signed raw合同重放通过，最终w=1保护床由独立连续G原语验证。原seed7/(0,0)真实材料＋固定RIVER闭湖认证在第三drawing owner触发已计8,000,001/8,000,000；全P4内部成本尚未全计，不能说完整管线只差1。只有局部1个闭超集，完整湖/河路/费用/顺序及Minecraft未验收，未接生产。误加rawAfter=B与control/curve参数错误已独立纠正，旧失败和SHA保留；不需据此新增物理定律。下一项同模型共享输入资格/水位组件索引，原预算/R1–R3/旧夹具保持。见 [阶段交付](../preview/rule-based-hydrology-migration-20261013/g3-eligibility-validation/RESULT.md)。

> **2026-10-13 有限生成 v2 隔离验证：输入闭包通过，整套迁移仍 NO_GO。** 用户已批准人工有限域与局部生成强度 Q；七个原固定查询的基础图全冷支持闭包及原预算通过（最多134794/262144输入、4518550/8000000基础操作），节点首湿接收通过；原P4与每查询25列的隔离接线通过。不同头双谷在同一连续真床上仍有200格水面跳变，严格空间门禁失败。完整冷pipeline费用、最终顺序/缓存及新版Minecraft未证明，有限v2未接生产。当前默认旧过渡后端仍用旧P2，原seed7 SOURCE_BUDGET失败及旧FML298540记录保留。见 [本阶段结果](../preview/rule-based-hydrology-migration-20261013/finite-generation-v2/RESULT.md) / [当前迁移状态](../preview/rule-based-hydrology-migration-20261013/RESULT.md)。

> **历史生产测量（有限v2隔离验证之前；保留失败事实）。** 最新核心184与全backend FML298540通过；原seed7仍在严格262144采样上限失败，目标(-766,-544)、支持请求(-763,-538)。集合等价修复使同失败从875.97秒降至221.37秒，不改变35条费用进度或输出。基础建网仍为旧P2完整来源认证，这是未完成的迁移，正在准备有限生成域/边界/接缝具体候选；该人工边界候选尚未采用。seed42/最终顺序与淘汰/新存档未验收。见 [当前交付](../preview/rule-based-hydrology-migration-20261013/RESULT.md)。

> **2026-10-13 当前水文裁定：改用 Streams 风格生成模型。** 用户明确授权固定湖掩膜/平滑岸线、基础排水图累积及规则湖河水面，生产默认接线已切至 GeneratedHydrologyService（尚待新版完整验收）。活动模型定义与预算口径见 [MODEL.md](../preview/rule-based-hydrology-migration-20261013/MODEL.md)。本页后文关于精确湿面积、最低稳定水位、联合水头/容量证书及禁止规则水面的旧要求仅描述退役水文模型；不再作为新生成模型的验收门禁。P5显式失败、P6身份、D5不放宽断言、不改旧夹具、原预算及R1–R3冻结继续有效。旧模型通过/失败记录不改写，新模型不冒充旧物理证书通过。


**版本**：v1.0  
**日期**：2026-10-09  
**面向读者**：架构师、重构者、新贡献者  

---

## 一、系统概览

早期原型 是一个 **地质学级 Minecraft 世界生成器**，从板块构造生成地形，从气候驱动产生水文。

### 核心设计目标

1. **游戏性优先**：40% 陆地、连续山脉、合理河网
2. **地理合理性**：板块碰撞造山、气候产流、河流入海
3. **可复现性**：相同种子相同坐标永远生成相同方块
4. **无限世界**：支持 Minecraft ±3000 万格范围

### 五层架构（L0-L5）

```
L5 Minecraft 适配层
   WegenerChunkGenerator → 16×16 方块 chunk
   ↓ 调用 WegenerDensityFunction
   
L4 方块列生成（WorldgenPipeline）
   RegionalHydrology.sample() → HydroSample（水样）
   FinalColumnContract → 四阶段水柱修复
   ↓ 查询 RegionalSnapshotBuilder
   
L3 区域快照组装（RegionalSnapshotBuilder）
   ClimaticHydrology（气候产流）
   + ChannelTransport（输水传输）
   + ChannelErosion（河道侵蚀）
   → 生成 P2/P3/P4 适配器
   ↓ 查询 BasinSolveScope
   
L2 流域求解范围（BasinSolveScope）
   DrainageShaping（前驱排水）
   + NaturalWatersheds（流域提取）
   + PlateBoundedDomain（板域判定）
   → 确定求解单位
   ↓ 查询 WegenerHeights
   
L1 宏观地形（WegenerHeights）
   PlateMosaic（板块镶嵌）
   + TectonicBoundary（构造边界）
   → 返回高程 / 气候 / 地质属性
   ↓ 查询 FractalPlateField
   
L0 板块拓扑（FractalPlateField）
   HalfEdgeGraph（半边图）
   → 返回板块 ID / 边界类型
```

---

## 二、数据流

### 2.1 从坐标到方块的完整路径

```
用户请求 chunk (chunkX, chunkZ)
  ↓
L5: WegenerChunkGenerator.fillFromNoise()
  ↓ 对每列 (x, z)
L4: WorldgenPipeline.sample(x, z)
  ↓
L4: RegionalHydrology.sample(x, z)
  ↓ 找到最近 lattice 格点 (ix, iz)
L3: RegionalSnapshotBuilder.forRegion(coarseX, coarseZ)
  ↓ 缓存未命中，开始组装
L3: BasinSolveScope.forBasin(basinId)
  ↓
L2: DrainageShaping.shapeFromP2(...)
  ↓
L2: NaturalWatersheds.extract(...)
  ↓
L1: WegenerHeights.heightAt(x, z)
  ↓
L1: PlateMosaic.plateAt(x, z)
  ↓
L0: FractalPlateField.voronoiCell(x, z)
  ↓ 返回 PlateId
  ↑ 返回高程
  ↑ 返回流域 ID
  ↑ 返回求解范围
  ↑ 返回 P2/P3/P4 适配器
  ↑ 返回 HydroSample（水位/流量/身份）
  ↑ 返回 FinalColumnContract（四阶段指令）
  ↑ 写入 chunk 的 BlockState[16][384][16]
```

### 2.2 关键数据结构

#### HydroSample（水样契约）

```java
public record HydroSample(
    HydroIdentity identity,      // OCEAN / RIVER / LAKE / DRY / ...
    double surfaceY,              // 水面高程（方块）
    double dischargeM3PerS,       // 流量（m³/s）
    double widthBlocks,           // 河道宽度（方块）⚠️ 新增
    double depthBlocks,           // 水深（方块）
    String reachId                // 河段 ID（调试）
) {}
```

**职责**：
- 由 L3（RegionalHydrology）生产
- 传递给 L4（WorldgenPipeline）消费
- 不可变（immutable），可缓存

---

#### FinalColumnContract（列契约）

```java
public class FinalColumnContract {
    // 四阶段职责
    public boolean needsWaterAtNoise();        // NOISE 阶段落水
    public boolean needsWaterAfterCarvers();   // CARVERS 后修复
    public boolean needsWaterAfterFeatures();  // FEATURES 后修复
    
    // 水体参数
    public int waterSurfaceY();
    public HydroIdentity identity();
    public double widthBlocks();  // ⚠️ 待集成
}
```

**职责**：
- 由 L4（WorldgenPipeline）根据 HydroSample 构造
- 传递给 L5（WegenerChunkGenerator）
- 指导 Minecraft 四阶段水柱修复

---

#### RegionalSnapshot（区域快照）

```java
public class RegionalSnapshot {
    // P2 未侵蚀地形
    public TerrainAdapter p2Terrain();
    
    // P3 带输水的水文
    public TransportedHydrology p3Hydrology();
    
    // P4 侵蚀后地形
    public ErodedTerrain p4Terrain();
    
    // 覆盖范围
    public RegionalCoverage coverage();  // COMPLETE / MARINE_BOUNDARY / ...
}
```

**职责**：
- 由 L3（RegionalSnapshotBuilder）组装
- 缓存在 Preparation 对象中（种子级）
- 供 L4 逐列查询

---

## 三、求解单位设计决策

### 3.1 问题：在哪个范围内求解水文？

**候选方案**：

| 方案 | 描述 | 优点 | 缺点 | 决策 |
|------|------|------|------|------|
| **W1：网格框** | 固定 N×N 格点矩形 | 简单、可预测 | 大陆越大越不可解 | ❌ 放弃 |
| **W2：完整流域** | 从分水岭到出海口 | 物理自洽 | 大河流域跨数万格 | ❌ 放弃 |
| **W3：板域** | 一个板块内的所有流域 | 地理合理、可缓存 | 复杂 | ✅ **采纳** |

### 3.2 W3 板域方案详解

**定义**：一个 **板域（plate-bounded domain）** = 一个板块内、高于海平面的所有格点。

**出口类型**：
1. **OCEAN**：直接接触海洋（海平面以下）
2. **LAKE**：内陆湖泊（洼地）
3. **OVERFLOWING_LAKE**：溢流湖（有出口河道）
4. **CLOSED**：内流盆地（明确无出口）
5. **CROSS_PLATE**：跨板界河流（声明溢流到邻板）

**关键洞察**：
- 板块边界是 **自然地理分割线**（造山带、裂谷）
- 板块内部求解，边界处传递（跨区传输）
- 避免"大陆越大越不可解"问题（实测 4 格波长时 0/9 可解，1 格 9/9）

**实现**：
- `PlateBoundedDomain.java`（497 行）
- `BasinSolveScope.java` 使用板域确定求解范围
- `CrossRegionTransport.java` 处理跨板传输

---

### 3.3 替代方案记录（历史）

#### W1：网格框（已放弃）

**做法**：固定 512×512 格点矩形，边界处声明"未知"。

**失败原因**：
- 大陆越大，中心点到边界越远
- 实测场波长 4 格（32768 方块）时，中心 9 点 **0/9 可解**
- 缩到 1 格才 9/9（`TERRAIN_HYDROLOGY_PROGRESS.md`）
- 这曾是大陆被迫做小的直接原因

#### W2：完整流域（已放弃）

**做法**：从分水岭开始 BFS，追踪到出海口，整个流域一起求解。

**失败原因**：
- 亚马逊/尼罗河/长江流域跨数万格
- 边界不可预测（玩家移动触发任意形状求解）
- 缓存命中率低（每次请求的流域形状不同）

---

## 四、气候耦合设计决策

### 4.1 问题：湖泊水位与河道流量如何联立？

**物理约束**：
- 湖泊水位上升 → 溢流增加 → 下游河道流量增加 → 下游湖泊水位上升
- 河道蒸发损失 → 下游流量减少 → 下游湖泊水位下降
- 多个湖泊串联 → 联立方程组

**候选方案**：

| 方案 | 描述 | 优点 | 缺点 | 决策 |
|------|------|------|------|------|
| **C1：固定点迭代** | 12 轮循环，容差 1e-6 | 简单、收敛可靠 | 慢、身份串含迭代参数 | ⚠️ 当前生产 |
| **C2：单遍拓扑序** | 按 D8 树拓扑序一次遍历 | 快、无迭代参数 | 湖泊损失反馈缺失 | ✅ **目标** |

### 4.2 C2 单遍拓扑序（目标态）

**做法**：
1. 构建 D8 拓扑树（上游 → 下游）
2. 拓扑排序（保证上游先算）
3. 逐格计算：`runoff + Σ上游流量 - 局部损失 = 下游流量`
4. 湖泊：`inflow = outflow`（假设溢流平衡，不迭代收敛水位）

**当前堵点**：
- 上游湖泊声明溢流（如 34352 m³/s）
- 下游河段未接收（`toNode == null`）
- 原因：单遍跳过湖位迭代，湖位保持高，声明溢流但无下游段

**修复方案**（decision A）：
- 允许池化（`pondingAllowed=true`）
- 接受"无下游段的溢流声明"
- 跨区传输时明确标记溢流来源

**实现**：
- `SinglePassCoupling.java`（已实现）
- `CoupledClimaticHydrology.java`（生产仍用 12 轮固定点）

---

## 五、缓存策略

### 5.1 四级缓存层次

```
L1: FractalPlateField（全局单例）
    无缓存，实时计算（分形噪声）
    成本：~0.1 μs/查询
    
L2: PlateMosaic（全局单例）
    软缓存：最近 N 个板块镶嵌体
    成本：缓存命中 ~1 μs，未命中 ~100 μs
    
L3: BasinSolveScope.Cache（按流域 ID）
    LRU 缓存：最近 M 个流域求解范围
    成本：缓存命中 ~10 μs，未命中 ~1 ms
    
L4: RegionalSnapshotBuilder.Preparation（种子级）
    永久缓存：一个种子的所有区域快照
    成本：缓存命中 ~100 μs，未命中 ~1 s
    
L5: SingleFlightCache（跨线程去重）
    瞬态缓存：正在计算的请求去重
    成本：避免重复计算（多线程保护）
```

### 5.2 缓存失效策略

**触发条件**：
- 身份串改变（任何影响生成的代码修改）
- 参数改变（PARAMETERS.md 中的任何常量）

**影响范围**：
- L1/L2：不受影响（无缓存或软缓存）
- L3/L4：**全部失效**（首次生成慢 10-100×）
- L5：不受影响（瞬态缓存）

**身份串示例**：
```
regional-p2-p4-assembly-v11-basin-aligned-solve
```

**变更影响**：
```
v11 → v12（单遍耦合切换）
  → 所有 RegionalSnapshot 缓存失效
  → 首次访问每个区域需重新组装（1-3 秒/区域）
  → 种子 7 完整 3×3 矩阵首次生成 ~5 分钟（后续缓存命中）
```

---

## 六、并发模型

### 6.1 Minecraft 世界生成并发特点

**线程模型**：
- Minecraft 1.21 使用 **并行区块生成**
- 每个 chunk 在独立线程生成
- 无锁定顺序（任意 chunk 可能同时请求）

**早期原型 应对**：
1. **所有生成代码必须线程安全**
2. **缓存使用 ConcurrentHashMap**
3. **SingleFlightCache 去重并发请求**

### 6.2 SingleFlightCache 工作原理

```java
// 多个线程同时请求相同区域
Thread 1: forRegion(17, -30)  ← 开始计算
Thread 2: forRegion(17, -30)  ← 等待 Thread 1
Thread 3: forRegion(17, -30)  ← 等待 Thread 1
  ↓
Thread 1 完成
  ↓
Thread 2/3 直接获取结果（无重复计算）
```

**实现**：
- `SingleFlightCache.java`
- 使用 `CompletableFuture` 协调

---

## 七、边界处理

### 7.1 问题：区域边界处的连续性

**挑战**：
- 水文求解在固定 lattice 格点（当前 64 格间距）
- chunk 请求任意坐标（16×16 方块）
- 边界处如何保证连续？

### 7.2 解决方案：重叠求解 + 插值

```
区域 A        |  区域 B
(0, 0)        |  (8192, 0)
  ... lattice |格点 ...
              |
         ┌────┼────┐
边界 chunk ───┤ 插值 ├─── 边界 chunk
         └────┼────┘
              |
```

**做法**：
1. 每个区域求解范围 **包含边界扩展**（MARGIN = 1.0 格）
2. 边界 chunk 查询时，找最近 lattice 格点
3. 双线性插值（⚠️ 当前仍用 Math.rint 就近取格点，待修复）

**保证**：
- 相同坐标永远查询到相同 lattice 格点
- 可复现性不受 chunk 加载顺序影响

---

## 八、身份串设计

### 8.1 目的

**可复现性**：相同种子 + 相同坐标 → 相同方块

**挑战**：
- 代码修改可能改变生成结果
- 如何判断"这次修改是否改变结果"？

### 8.2 身份串机制

**规则**：
- 每个影响生成的类有 `static final String VERSION`
- 组合身份串（如 `regional-p2-p4-assembly-v11-basin-aligned-solve`）
- 缓存键 = `(种子, 坐标, 身份串)`

**示例**：
```java
// RegionalSnapshotBuilder.java
private static final String VERSION = 
    "regional-p2-p4-assembly-v11-basin-aligned-solve";

// ClimaticHydrology.java
private static final String VERSION = 
    "climate-wet-replacement-d8-spill-injection-v1";

// 组合
String cacheKey = seed + "_" + coarseX + "_" + coarseZ + "_" + VERSION;
```

**效果**：
- v11 → v12：缓存自动失效（不同键）
- v11 缓存保留（可回滚）

---

## 九、参数管理（P2 原则）

### 9.1 规则

**所有影响地形的常量必须在 PARAMETERS.md 登记**。

**来源类别**：
1. **原版对照**：如 `SEA_LEVEL = 63`（Minecraft 原版）
2. **用户指定**：如 `TERRAIN_MAX_Y = 380`（用户需求）
3. **地理常识范围**：如 `WINDWARD_GAIN = 2.0`（1.5-3.0 合理）
4. **原型标定**：如 `BASIN_CELL_CAP = 65536`（实测标定，附日志路径）

### 9.2 当前状态

- 登记：76/273 参数
- 未登记：197/273（P1 #6 待完成）

**验收**：Section 8.4 要求 100% 登记

---

## 十、性能瓶颈分析

### 10.1 当前性能

**实测**（2026-09-19，兼容路径）：
- ≈100 ms/chunk（含结构 ≈164 ms/chunk）

**目标**：
- ≈2-5 ms/chunk（20-50× 加速）

### 10.2 瓶颈分析

**热点**（逐列侧）：
```
WorldgenPipeline.prototype(x, z)
  → RegionalHydrology.sample(x, z)  ← 每列调用 1 次
    → 找最近廊道                    ← O(廊道数)
      → 计算到廊道的距离            ← 40-80 万次/chunk
```

**根因**：
- 当前 O(列 × 廊道)
- 典型 chunk：256 列 × 3000 廊道 = 768,000 次距离计算

### 10.3 优化路径（规范 §6.3.2）

| 方案 | 做法 | 加速比 | 实施难度 |
|------|------|--------|---------|
| **S5** | 每列只算一次（避免重复查询） | 1.5-2× | 低（1 天） |
| **S1** | 廊道桶索引（空间分区） | 100-200× | 中（1 周） |
| **S6** | 丢弃 delta=0 廊道（缓流段） | 取决于占比 | 低（2 天） |

**实施顺序**：S5（快速见效）→ S6（评估收益）→ S1（最大收益）

---

## 十一、测试策略

### 11.1 测试分类

| 类型 | 数量 | 特点 | 失败处理 |
|------|------|------|---------|
| **门禁测试**（*Check.java） | 88 个 | 硬断言，必须通过 | 阻塞提交 |
| **探针报告**（*Probe.java） | 45 个 | 软断言，记录偏差 | 警告但不阻塞 |
| **回归报告**（*Report.java） | 23 个 | 无断言，生成报告 | 仅记录 |

### 11.2 门禁级别

**L1：快速门禁**（<30 秒）：
- DrainageShapingCheck (15)
- BasinSolveScopeCheck (25)
- FinalColumnContractCheck (13)

**L2：标准门禁**（<5 分钟）：
- D8TopologyCheck (677,838)
- ChannelNetworkCheck (132,794)
- LakeNetworkBalanceCheck (38,255)

**L3：完整门禁**（<30 分钟）：
- MacroEnvelopeCheck (863,470)
- HydrologyClimateCheck (325,052)
- RegionalCoverageMatrixCheck（29+34 区域）

### 11.3 固定回归夹具

**种子矩阵**：
- 7 种子 × 3×3 粗节点（半径 8192）
- 29 COMPLETE_REGION + 34 MARINE_BOUNDARY + 0 UNRESOLVED

**互补分区**：
- seed 7/42/-1 各 2/2 目标列
- 验证跨区传输不依赖加载顺序

---

## 十二、设计原则（ENGINEERING_DISCIPLINE.md）

### P1：拒绝未标定的幻数

**反例**：`double threshold = 0.8; // "经验值"`

**正例**：
```java
// PARAMETERS.md 登记
private static final double FALLBACK_RATE_GATE = 0.05;
// 来源类别：原型标定
// 标定日志：preview/p47-fallback-rate-calibration-20260919/
```

### P2：所有常量必须登记

**验收**：Section 8.4 参数注册率 100%

### P9：平台行为必须验证

**反例**：根据记忆或文档推断 Minecraft 行为

**正例**：
```bash
# 抽取 Minecraft 1.21.1 源码
python tools/extract_mc_sources.py

# 查找实际行为
grep "fillFromNoise" mc_sources/net/minecraft/world/level/chunk/*.java
```

---

## 十三、已知技术债

见 `IMPLEMENTATION.md` §四（技术债务清单）。

**P0 级**：
1. 跨区干汇传输失败
2. 显式宽度未完全集成

**P1 级**：
3. 单遍耦合未切换到生产
4. 板域模式未启用
5. 水面插值仍为就近取格点
6. 参数注册未完成

**P2 级**：
7. 负海洋证明成本过高
8. 代码复杂度过高

---

## 十四、架构演进历史

| 版本 | 日期 | 主要变更 | 影响 |
|------|------|---------|------|
| **v1** | 2025-06 | 初始实现（网格框 W1） | 大陆被迫做小 |
| **v5** | 2025-09 | 改为完整流域 W2 | 亚马逊流域不可解 |
| **v9** | 2026-09 | 改为板域 W3 | 大陆恢复正常尺度 |
| **v11** | 2026-10 | R4 水文（12 轮固定点） | 当前生产 |
| **v12** | 待定 | 单遍耦合切换 | 目标态 |

---

## 十五、常见问题

### Q1：为什么不用 Perlin 噪声生成地形？

**A**：Perlin 噪声无法保证"山脉连续成系"。早期原型 用板块碰撞造山，山脉自然沿边界分布，符合真实地理。

### Q2：为什么水文求解这么复杂？

**A**：Minecraft 原版没有河流。早期原型 要求"河流入海 + 湖泊平衡 + 气候驱动"，必须联立求解。

### Q3：为什么不用预生成地图？

**A**：Minecraft 支持无限世界，预生成地图无法覆盖 ±3000 万格。早期原型 实时计算 + 缓存。

### Q4：为什么不用机器学习生成？

**A**：
1. 可复现性（相同种子相同结果）
2. 可解释性（用户可调参数）
3. 无需训练数据
4. 运行时无 GPU 依赖

---

## 十六、扩展阅读

- **IMPLEMENTATION.md**：当前实现状态与技术债
- **ROADMAP.md**：开发计划与优先级
- **SPEC.md**（待重构）：验收规范
- **PARAMETERS.md**：参数登记表
- **ENGINEERING_DISCIPLINE.md**：工程纪律 10 条

---

**文档维护规则**：
- 架构重大变更时更新（如求解单位改变）
- 每次添加新缓存层时更新 §五
- 设计决策改变时更新 §三/§四
- 保留历史方案记录（§三.3）

**阅读建议**：
- 新贡献者：先读 §一（概览）+ §二（数据流）
- 架构师：重点关注 §三（求解单位）+ §四（气候耦合）
- 性能优化：重点关注 §五（缓存）+ §十（瓶颈）
