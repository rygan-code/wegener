# 早期原型 实现状态报告
> 2026-10-21 决策0026：魏格纳从零重构，本文件是 早期原型 的状态/计划记录，移入 history/ 归档；魏格纳现行状态见 [../STATUS.md](../STATUS.md)。

> **2026-10-17 当前实现状态更正。** 原真实P4组件49,440,220/50M通过；当前4河／0湖的制造输入水面QP在11.944703秒触数学局部8M，仍UNRESOLVED，无完整新H；不能称50M产品预算失败或真实seed7整水文通过。真实完整湿域／晚材料、严格7/42、新版Minecraft和完整冷性能尚未验收；当前先做预算／证明必要性审查，不改生产。见[审查](../preview/budget-proof-policy-audit-20261017/REPORT.md)。下方旧百分比与“当前”仅表示历史记录。

> **2026-10-11 D-H1独立验证**：有限容量/整路径可构造守恒与连续水面候选，但抬高湖位开启33条已知水体联系，31条不在选定河带，当前单出口拓扑未通过。271生产/测试/构建/规范参数源保持不变，未接生产。多接触共享容量与分配规则需具体模型决定，见 [独立结果](../preview/dh1-capacity-validation-20261011/RESULT.md) 和 [D-H2审阅](../preview/dh1-capacity-validation-20261011/D-H2_MODEL_REVIEW.md)。

> **2026-10-11 水面生产新阻塞**：完整区间/单遍内核及湖岸代码已准备，原真实溢流供水头与受保护山口床精确相等，无法同时满足固定湖头与正水深。新硬约束下原门禁红，生产候选已隔离；稳定接线及新解析/FML检查绿不代表新接线通过。需有限水头溢流物理决定，见 [阶段报告](../preview/water-surface-production-20261011/RESULT.md) 和 [模型审阅](../preview/water-surface-production-20261011/MODEL_REVIEW.md)。

> **2026-10-11 水面独立验证更新**：用户已批准连续水面/真实湖岸独立验证；197条真实RIVER的整格湿带连通及12608个理想连续中线区间通过，原型仍隔离。当前稳定生产完整offlineCheck通过（明确6413774断言、65Python、37m36s），R1–R3未改。缺插值边界及新水面生产接线仍未结案，见 [独立验证报告](../preview/water-head-shore-20261011/RESULT.md)。

> **2026-10-11 连续床面验证**：D-W2与D-W2-BASE均已获批准，连续基底/河带独立实现和有限MC目标验证已完成；真实湖岸专项仍出现14个RIVER中线干点，候选生产切换已隔离，不宣称河宽整体结案。已验证的接收节点5格预算及严格P5修复保留。原始证据和待确认水面规则见 [本阶段报告](../preview/dw2-continuous-columns-20261011/RESULT.md)。

> **2026-10-11 D-W1准备阶段**：用户已批准柱带正面积相交。规则已登记，独立共享几何/索引准备通过28168断言；尚未切换生产床面或河带。MC自动猜测回退已移除，真实FML失败分支/缓存回归通过。D-W2仍待确认，阶段差异与日志见 [阶段报告](../preview/dw1-p5-preparation-20261011/RESULT.md)。

> **2026-10-11 R4/R5审计更新**：原P0 #1和邻接确定性修复已通过既定范围验收；R4/R5仍未结案。独立反例复现水带未按宽度限制、K未进入下切量、汇流泥沙重复生成；MC默认未解析降级与P5冲突。当前缺项以 [R4/R5清单](../preview/r4-r5-audit-20261011/R4_R5_GAPS.md) 和 [河宽方案](../preview/r4-r5-audit-20261011/RIVER_WIDTH_PLAN.md) 为准。下文旧百分比、旧排期和历史目标不能作为当前验收结论。

> **2026-10-11 最终验收**：已应用用户批准的邻接升序/地形身份例外；6独立JVM确定性及完整offlineCheck（81任务、明确6369988断言、65Python测试）通过。两项原区域预算失败和原复杂7/(0,187)已在原8M内解决。实际正/反序新世界各512列原水柱审计通过，独立床面至水面状态完全一致；地下矿石/洞穴状态差异保留，不能宣称整个MC块状态顺序无关。最终差异与原始日志见 [RESULT.md](../preview/p0-b-conservative-20261010/canonical-adjacency-20261011/RESULT.md)。


> **2026-10-11 更新**：用户已批准邻接编号升序和地形版本身份更新；此前待批准的三文件例外现已应用。新 `canonicalAdjacencyCheck` 覆盖24种输入排列、集合不可变性和6个独立JVM；旧实现负对照被拒绝，当前地形观测指纹一致。完整Gradle及运行验收状态见 [本轮记录](../preview/p0-b-conservative-20261010/canonical-adjacency-20261011/RESULT.md)。旧诊断中的“调用顺序差异”已修正为跨JVM邻接随机遍历。


**生成日期**：2026-10-10  
**分支**：`hydrology/reflow-redesign`  
**基线**：R3 地形冻结，R4 水文部分完成  

---

## 一、快速概览

### 当前阶段：R4/R5收尾审计（未作百分比承诺）

| 阶段 | 状态 | 门禁断言数 | 阻塞问题 |
|------|------|-----------|---------|
| **R1 板块与地壳** | ✅ 冻结 | 863,470 | 无 |
| **R2 宏观地形** | ✅ 冻结 | 325,052 | 无 |
| **R3 边界地貌** | ✅ 冻结 | 19,974 | 无 |
| **R4 水系与水体** | 🟡 未结案 | 见最终日志 | 连续河宽、水床与一次湖网等 |
| **R5 侵蚀沉积** | 🟡 已接生产，未结案 | 原25/15绿，新反例失败 | 汇流泥沙重复、K未进入下切量、保护/沉积 |
| **R6 Minecraft 接线** | 🟡 接线实现、有限验收 | codec/实际512列/真实失败缓存 | 正常出生区、广域和性能待验 |
| **R7 验收** | 🟡 部分 | - | R4 依赖 |

**关键指标**：
- 主代码：99 文件 / 26,442 行
- 测试代码：156 文件 / 36,445 行
- 上轮完整门禁：81任务、明确6369988断言、65Python测试；不覆盖本轮所有新反例
- 最后更新：2026-10-08（R4 显式宽度/单遍/板域实施）

---

## 二、模块结构清单

### 2.1 主代码模块（src/main/java）

```
com.wegener.terrain/
├─ geology/                    [19 文件, 4,523 行]
│  ├─ plates/                  板块构造、半边图、分形场
│  ├─ WegenerHeights.java   地形高程计算（1,801 行）
│  ├─ PlateMosaic.java         板块镶嵌体（945 行）
│  └─ TectonicBoundary.java    构造边界剖面
│
├─ hydrology/                  [44 文件, 12,856 行]
│  ├─ grid/                    [7 文件] D8 拓扑、湖网、径流
│  ├─ hierarchy/               [2 文件] 洼地层次结构
│  ├─ region/                  [24 文件] 气候产流、输水、侵蚀、跨区传输
│  │  ├─ ClimaticHydrology.java        气候驱动水文（421 行）
│  │  ├─ CoupledClimaticHydrology.java 耦合求解（304 行）⚠️
│  │  ├─ ChannelTransport.java         输水传输（656 行）
│  │  ├─ ChannelErosion.java           河道侵蚀（471 行）
│  │  ├─ CrossRegionTransport.java     跨区消费（265 行）
│  │  └─ DivideDomainPlanner.java      分域规划（793 行）
│  └─ watershed/               [11 文件] 流域路由、海洋连接、板域
│     ├─ NaturalWatersheds.java        流域提取
│     ├─ OceanConnectivity.java        海洋连通判定
│     └─ PlateBoundedDomain.java       板域求解（497 行）⚠️
│
├─ pipeline/                   [17 文件, 2,341 行]
│  ├─ RegionalSnapshotBuilder.java  区域快照组装（843 行）⚠️
│  ├─ HydroSample.java              水样契约（含 widthBlocks）
│  ├─ FinalColumnContract.java      列契约（四阶段职责）
│  ├─ WorldgenPipeline.java         世界生成管线
│  └─ SingleFlightCache.java        并发去重缓存
│
└─ [根目录]                    [13 文件, 2,722 行]
   ├─ WegenerChunkGenerator.java  Minecraft 适配（919 行）
   ├─ WegenerDensityFunction.java 密度函数接口
   └─ WegenerBiomeSource.java     群系映射
```

### 2.2 测试模块（src/coreTest/java）

- **门禁测试**（*Check.java）：88 个，验收级别，硬失败
- **探针报告**（*Probe.java / *Report.java）：68 个，诊断级别
- **可独立运行**：155 个 `main` 方法入口

**复杂度热点**（前 10 名）：
1. WegenerHeights.java (1,801 行)
2. PlateMosaic.java (945 行)
3. WegenerChunkGenerator.java (919 行)
4. GraphPlatePartitioner.java (844 行)
5. RegionalSnapshotBuilder.java (843 行)
6. DivideDomainPlanner.java (793 行)
7. ChannelTransport.java (656 行)
8. LakeNetworkBalanceCheck.java (934 行，测试)
9. PlateBoundedDomain.java (497 行)
10. ChannelErosion.java (471 行)

---

## 三、R1-R7 实现状态详表

### 3.1 R1：板块与地壳 ✅ 冻结

**身份**：`minecraft-scale-ridge-macro-20261001-r3-bc-collision-rift-transform-v1-final-half-edge-graph`

| 功能 | 实现文件 | 状态 | 门禁 |
|------|---------|------|------|
| 分形板块场 | FractalPlateField.java | ✅ 完成 | FractalPlateFieldProbe |
| 半边图拓扑 | HalfEdgeGraph.java | ✅ 完成 | FinalPlateGraphCheck |
| 板块镶嵌 | PlateMosaic.java | ✅ 完成 | PlateMosaicCheck |
| 板块运动 | PlateMotion.java | ✅ 完成 | PlateMotionCheck |
| 地壳厚度场 | CrustProvenance.java | ✅ 完成 | CrustProvenanceCheck |

**门禁**：MacroEnvelopeCheck (863,470 断言) ✅ 绿

### 3.2 R2：宏观地形与气候 ✅ 冻结

| 功能 | 实现文件 | 状态 | 门禁 |
|------|---------|------|------|
| 宏观高程 | WegenerHeights.java | ✅ 完成 | ContinentalProfileCheck |
| 气候产流 | HydrologyClimate.java | ✅ 完成 | HydrologyClimateCheck (325,052) |
| 温度/降水 | ClimateDensityFunction.java | ✅ 完成 | - |

**验收**：陆地占比 39.6%（目标 35-45%），完整大陆均值 12.65M 格²

### 3.3 R3：边界地貌 ✅ 冻结

| 功能 | 实现文件 | 状态 | 门禁 |
|------|---------|------|------|
| 构造边界分类 | TectonicBoundary.java | ✅ 完成 | R3BoundaryLandformCheck |
| 俯冲系统 | （同上） | ✅ 完成 | R3SubductionCheck |
| 裂谷/走滑 | （同上） | ✅ 完成 | GeologyRegressionCheck |

**门禁**：ContinentalProfileCheck (19,974 断言) ✅ 绿

### 3.4 R4：水系与水体 🟡 90% 完成

#### R4-A：前驱排水 ✅ 完成

| 功能 | 实现文件 | 状态 | 门禁 |
|------|---------|------|------|
| 排水塑形 | DrainageShaping.java | ✅ 完成 | DrainageShapingCheck (15) |
| 二次复核 | （同上） | ✅ 完成 | - |

#### R4-B：流域对齐求解 ✅ 完成

| 功能 | 实现文件 | 状态 | 门禁 |
|------|---------|------|------|
| 流域范围 | BasinSolveScope.java | ✅ 完成 | BasinSolveScopeCheck (25) |
| 切口估计 | （同上） | ✅ 完成 | - |

**标定值**：
- `BASIN_CELL_CAP = 65536`
- `CUT_INFLOW_ESTIMATOR = upstream-source-cells-zero-runoff-lower-bound-v1`
- `FALLBACK_RATE_GATE = 0.05`

#### R4-C：D8 树与形态 🟡 90% 完成

| 功能 | 实现文件 | 状态 | 门禁 |
|------|---------|------|------|
| D8 拓扑树 | DrainageAnalysis.java | ✅ 完成 | D8TopologyCheck (677,838) |
| 河网分级 | ChannelNetwork.java | ✅ 完成 | ChannelNetworkCheck (132,794) |
| **显式宽度** | HydroSample.widthBlocks | ⚠️ **字段存在但未完全集成** | - |
| 宽度插值 | RegionalHydrology.sample() | ❌ **仍用 Math.rint 就近取格点** | - |

**问题**：见 §4.2

#### R4-D：单次求解湖网 ✅ 完成

| 功能 | 实现文件 | 状态 | 门禁 |
|------|---------|------|------|
| 湖网平衡 | LakeNetworkBalance.java | ✅ 完成 | LakeNetworkBalanceCheck (38,255) |
| 湖泊几何 | TerrainLakeGeometry.java | ✅ 完成 | TerrainLakeGeometryCheck |
| 上游湖网 | UpperLakeNetwork.java | ✅ 完成 | UpperLakeNetworkCheck (271) |

#### R4-E：四阶段水柱契约 ✅ 完成

| 功能 | 实现文件 | 状态 | 门禁 |
|------|---------|------|------|
| 列契约 | FinalColumnContract.java | ✅ 完成 | FinalColumnContractCheck (13) |
| 管线集成 | WorldgenPipeline.java | ✅ 完成 | PipelineCheck (186) |
| 四阶段职责 | WegenerChunkGenerator.java | ✅ 完成 | - |

**职责分配**：
- `NOISE`：首次落水
- `SURFACE`：无需处理（surface 规则自动读取水柱）
- `CARVERS`：修复雕刻破坏的水柱
- `FEATURES`：修复装饰破坏的水柱（本 chunk + 半径 1）

#### R4-F：板域海洋出口 ⚠️ 已实现但未启用

| 功能 | 实现文件 | 状态 | 门禁 |
|------|---------|------|------|
| 板域判定 | PlateBoundedDomain.java | ✅ 完成 | PlateDomainCheck (1,103) |
| 板域缓存 | （同上） | ✅ 完成 | - |
| 海洋策略 | RegionalSnapshotBuilder | ⚠️ **仍用 DECLARED_SUBHEAD_MARINE** | - |

**标定值**：
- `PLATE_DOMAIN_LEVEL = 13`
- `PLATE_DOMAIN_MARGIN = 1.0`
- `PLATE_RECEIVER_HOPS = 16`

**未启用原因**：用户 2026-10-07 决定保留开关关闭（需重推导夹具）

### 3.5 R5-R7：已有实现，尚未全部结案

- **R5 侵蚀沉积**：ChannelErosion已在RegionalSnapshotBuilder生产调用；独立反例证明实际岩性/泥沙问题，待按清单修复验收
- **R6 Minecraft 接线**：已实现，有限MC水柱通过；默认未解析降级仍与P5冲突
- **R7 验收**：部分完成（门禁绿，但覆盖率/性能待验）

---

## 四、技术债务清单（优先级排序）

### 4.1 P0 级：阻塞 R4 完成（1 周内必须修复）

**确定性修复状态（2026-10-11）**：邻接升序与地形身份例外已获用户批准并通过6独立JVM及原7种子验收。本轮不再触碰R1–R3；当前额外缺项见本文件开头链接。

#### 问题 #1：跨区干汇传输（已按 B 实现，本轮严格回归通过）

独立诊断推翻了原“单遍跳过湿分数/生产仍用 12 轮”的结论：旧固定点能创建接收段依赖缩放气候产生的浮点微小径流；单遍把外来水计入湖池总供水却漏掉真实 D8 点注入。`pondingAllowed=true` 是放宽验收，不是修复。

阶段一恢复板域显式开关和原严格门禁。阶段二使用 `D8LakeLossModel` / `ConservativeClimaticHydrology` / `LakeNetworkBalance.solveSpatial`：固定几何事件直接求最低稳定水位、真实点输入、沿程本地扣损、独立湖河账本。用户于 2026-10-10 批准 B 及从干态选择最低稳定水位；没有新收敛参数。

原 seed0/(512,-512) 源按实际扣损后闭湖，h=81.16864474046088 < sill=83.05283168802765。原零径流接收点(527,-495)重放历史供水 34352.12670893463，实际输水后 32016.182972937087，湖河账本闭合。正溢流回归输入由独立严格搜索重新推导为 seed7 和 -1；旧坐标在 `RealContactReplayCheck` 中保留闭湖与接收点重放审计。期望谓词、气候、R1–R3 和原预算保持不变。

证据：[独立夹具推导与日志](../preview/p0-b-conservative-20261010/fixture-derivation.md)。新增保守求解检查110条；最终状态以canonical-adjacency-20261011/RESULT.md为准。原复杂seed7/(0,187)在7251196<8M内RESOLVED，仍未宣称全球可解。

---

#### 问题 #2：显式宽度未完全集成 🟡

**当前状态**：
- ✅ `HydroSample.widthBlocks` 字段存在
- ❌ 旧“拼装点超半宽收窄已落地”描述被当前源码与独立z31反例推翻，不能作为现状
- ❌ 上游连续水带查询未接入；`FinalColumnContract`应消费已分类列，不能另建横向真相
- ❌ `WorldgenPipeline.sample()` 未根据宽度展开列

**缺失代码示例**：
```java
// 当前实现（RegionalHydrology.java）
int latticeX = (int) Math.rint(x / SPACING);
return latticeNodes[latticeX][latticeZ];  // 就近取格点

// 需要实现
double distToCenterline = corridorWidthAt(x, z, reach);
if (distToCenterline < reach.widthBlocks / 2.0) {
    return interpolatedSample(x, z, reach);
}
```

**代码位置**：
- `RegionalHydrology.sample()` L127
- `FinalColumnContract.withWaterRange()` L45
- `WorldgenPipeline.prototype()` L89
- 22 处 `HydroSample` 构造（跨 8 文件）

**工作量**：3-5 天

**影响**：规范 §6.2.2 违背（"不得逐 lattice 格取常数"）

---

### 4.2 P1 级：质量债务（1 个月内解决）

#### 问题 #3：单次耦合生产入口（已切换）

`RegionalSnapshotBuilder` 使用 `solveSinglePass`。生产返回 `SinglePassCoupling.Result`，不带轮数、容差或 sourceScales，不再调用 12 轮反馈。旧 `CoupledClimaticHydrology` 保留为诊断对照，禁止当作实际未缩放源的守恒证明。

原 P4 侵蚀前后两个明确 DEM 阶段仍各求解一次；这是既有生产拼装，尚未实现“只在⑤求一次并通过保护约束保持”的长期架构目标。本轮没有扩大至该架构重构。新区域身份 `regional-p2-p4-assembly-v12-real-contact-stable-lake` 使缓存版本区分。

---

#### 问题 #4：板域模式未启用 🟡

**当前状态**：
- ✅ `PlateBoundedDomain.java` 实现完整
- ✅ `PlateDomainCheck` (1,103 断言) 绿
- ❌ 生产 `MARINE_POLICY` 仍为 `DECLARED_SUBHEAD_MARINE`

**未启用原因**：
- 需重推导所有夹具（RegionalSnapshotBuilderCheck 等）
- 用户 2026-10-07 决定保留开关关闭

**启用影响**：
- 海平面以下盆地恢复可判定（DRY / CLOSED / OVERFLOWING）
- 身份串包含 `MARINE_POLICY` + `PLATE_RECEIVER_VERSION`
- 所有区域夹具需重新派生

**工作量**：2-3 天

**决策点**：需用户批准启用时机

---

#### 问题 #5：水面插值仍为就近取格点 🟡

**代码位置**：`RegionalHydrology.sample()` L127

```java
// 当前
int latticeX = (int) Math.rint(x / SPACING);

// 应为（规范 §6.2.2）
double fx = (x / SPACING) - Math.floor(x / SPACING);
return bilinearInterpolate(latticeNodes, fx, fz);
```

**影响**：河段边界可能出现水面台阶

**工作量**：1-2 天

---

#### 问题 #6：参数注册未完成 🟡

**当前状态**：197/273 参数未在 PARAMETERS.md 登记

**代码位置**：散布在所有模块

**验收**：规范 §8.4 要求 100% 登记

**工作量**：持续进行（每次新增参数时登记）

---

### 4.3 P2 级：技术改进（机会主义修复）

#### 问题 #7：负海洋证明成本过高

**现状**：西海岸查询需 482,980 单元 vs 262,144 预算

**根因**：
- `WorldMarinePlan` 只发布 1 个海洋参考点
- 负证明需洪泛整个湿连通分量
- 瓦片索引摘要分辨率粗（4096 单元/瓦片）

**优化方案**：
1. 多海洋参考点（改变边界身份）
2. 分层瓦片索引（更细粒度摘要）
3. 声明分层链（64/256/512 块）

**工作量**：1-2 周

**影响**：边界身份改变 → 缓存失效

---

#### 问题 #8：代码复杂度过高

**热点文件**（>500 行单文件）：
- WegenerHeights.java (1,801 行)
- PlateMosaic.java (945 行)
- WegenerChunkGenerator.java (919 行)
- RegionalSnapshotBuilder.java (843 行)
- DivideDomainPlanner.java (793 行)

**工作量**：持续重构

---

## 五、门禁测试矩阵

### 5.1 绿灯门禁（~85 万断言）

| 检查类 | 断言数 | 覆盖范围 | 状态 |
|--------|--------|---------|------|
| **R1-R3 地形** |
| MacroEnvelopeCheck | 863,470 | 宏观高程包络 | ✅ |
| HydrologyClimateCheck | 325,052 | 气候产流 | ✅ |
| ContinentalProfileCheck | 19,974 | 大陆剖面 | ✅ |
| **R4 水文** |
| D8TopologyCheck | 677,838 | D8 树/森林不变式 | ✅ |
| ChannelNetworkCheck | 132,794 | 河网拓扑 | ✅ |
| LakeNetworkBalanceCheck | 38,255 | 湖网平衡 | ✅ |
| PlateDomainCheck | 1,103 | 板域判定 | ✅ |
| ChannelTransportCheck | 76 | 输水传输 | ✅ |
| DrainageShapingCheck | 15 | 排水塑形 | ✅ |
| BasinSolveScopeCheck | 25 | 流域范围 | ✅ |
| FinalColumnContractCheck | 13 | 四阶段水柱 | ✅ |
| SinglePassCouplingCheck | 9 | 实际气候来源、无收敛字段和确定性 | ✅ |
| ConservativeClimaticHydrologyCheck | 104 | 稳态选择、实际扣损与零径流点输入 | ✅ |
| RealContactReplayCheck | - | 原闭湖与原真实干接触点重放 | ✅ |
| **跨区** |
| RegionalSnapshotBuilderCheck | - | 快照组装 | ✅ |
| RegionalPartitionContractCheck | - | 分区几何 | ✅ |
| CrossRegionHandoffCheck | - | 严格湿来源、湿接收、一次消费 | ✅ |

**绿灯总计**：约 85 万断言

### 5.2 黄灯/红灯门禁

| 检查类 | 状态 | 原因 | 优先级 |
|--------|------|------|--------|
| Section 8.8（无迭代） | 已移除反馈 | 有限几何事件直接求根，生产无收敛字段 | P1 #3 |
| Section 8.4（参数注册） | 🟡 | 197/273 未注册 | P1 #6 |
| CrossRegionHandoffCheck（严格） | ✅ | 已删除放宽分支；独立重推导正溢流输入 | P0 #1 |

---

## 六、版本身份与缓存

### 6.1 关键身份串

所有关键类携带 `VERSION` 常量（共 34 处）：

```
区域组装：regional-p2-p4-assembly-v12-real-contact-stable-lake
气候水文：single-pass-local-loss-v2-lowest-stable
跨区传输：explicit-cross-region-transport-consumer-v2-edge-identity
板域判定：plate-bounded-marine-domain-v1
湖网平衡：binary-knots-lake-network-balance-v3
输水传输：conservative-transported-hydrology-v1
排水塑形：drainage-shaping-two-pass-antecedent-v1
流域范围：basin-aligned-solve-scope-v1
```

### 6.2 缓存层级

```
BasinSolveScope.Cache（按流域 ID）
  ↓
PlateBoundedDomain 单板洪泛缓存（锚定到板块站点）
  ↓
RegionalSnapshotBuilder.Preparation（种子级准备）
  ↓
SingleFlightCache（并发去重）
```

**性能影响**：
- 有缓存：0.84s（L13/m1.0 单板洪泛）
- 无缓存：21s（25 倍差异）

---

## 七、已知限制与边界

### 7.1 覆盖范围

**已验证**：
- 7 种子 × 3×3 矩阵（粗节点半径 8192）
  - 29 COMPLETE_REGION
  - 34 MARINE_BOUNDARY
  - 0 UNRESOLVED
- 固定互补分区（seed 7/42/-1 各 2/2 目标列）

**未验证**（明确记录）：
- 全世界任意坐标覆盖率
- 多种子广域失败恢复成功率
- 完整吞吐/内存上界
- 大陆面积长尾最终校准
- 材料/植被实测单位标定
- 全世界洞穴/装饰组合验收

### 7.2 性能基线

**实测**（2026-09-19，兼容路径）：
- seed=7：1,720 完整区块 / 185.40s → **≈108 ms/chunk**
- seed=0：1,970 完整区块 / 197.97s → **≈100 ms/chunk**
- 含结构：2,114 完整区块 / 346.33s → ≈164 ms/chunk

**瓶颈**：逐列侧 O(列 × 廊道)，实测 40-80 万次廊道求值/chunk

**优化路径**（规范 §6.3.2）：
- S5（每列只算一次）：省 60-70% 调用
- S1（廊道桶索引）：~100-200× 加速
- S6（丢弃 delta=0 廊道）：取决于缓流段占比
- **目标**：≈2-5 ms/chunk

### 7.3 路由格距

**当前生产**：64 格（4×4 = 16 个 chunk/格）

**目标态**（规范 §5.8.1）：16 格（1 个 chunk = 1 个路由格）

**切换影响**：
- 身份串改变
- 所有区域夹具需重新派生
- 河网分辨率提高（64 格只能给出干流）

**决策**：待 R4 完成后评估

---

## 八、下一步行动

### 立即开始（本周）

1. **P0 #1：跨区干汇传输修复**
   - B 和最低稳定水位已获批并实现；验收真实交付与守恒
   - 保持 `CrossRegionHandoffCheck` 严格谓词；禁止通过放宽条件获绿
   - 验证单遍耦合通过

2. **P0 #2：显式宽度集成规划**
   - 设计横向轮廓循环算法
   - 确定中线距离计算方法
   - 评估 22 处 HydroSample 构造影响

### 短期（2 周内）

3. **P0 #2 实施**：显式宽度集成到列契约
4. **P1 #3**：单遍耦合切换到生产（前置 P0 #1）
5. **文档维护**：同步 IMPLEMENTATION.md

### 中期（1 个月内）

6. **P1 #5**：水面双线性插值
7. **P1 #6**：参数注册扫描工具
8. **P1 #4 决策**：板域模式启用时机

### 长期（3 个月内）

9. **P2 #7**：负海洋证明成本优化
10. **P2 #8**：代码复杂度重构
11. **R5-R7**：需求分析与排期

---

## 九、联系人与责任

| 角色 | 职责 | 关注问题 |
|------|------|---------|
| **用户** | 需求定义、优先级决策 | P0 #1 方案选择、P1 #4 启用决策 |
| **主开发** | 实现与集成 | P0 #1/#2 实施 |
| **质量门禁** | 验收与回归 | Section 8.4/8.8 合规 |

---

## 十、变更历史

| 日期 | 版本 | 主要变更 |
|------|------|---------|
| 2026-10-09 | v1.0 | 初始版本（基于代码彻查） |
| 2026-10-08 | - | 显式宽度/单遍/板域实施（基线） |
| 2026-09-19 | - | 广域覆盖矩阵进入门禁 |

---

**文档维护规则**：
- 每次提交代码时更新对应模块状态
- 每周更新"下一步行动"
- 问题修复后立即更新技术债务清单
- 门禁状态每日自动同步（CI）

**阅读建议**：
- 新手：先读 §一、§二（快速概览 + 模块结构）
- 维护者：重点关注 §四（技术债务）
- 验收者：重点关注 §五（门禁矩阵）
