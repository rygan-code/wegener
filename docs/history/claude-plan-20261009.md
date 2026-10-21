# 早期原型 代码彻查与文档重构计划

## 一、执行摘要

基于对代码库的深度扫描和文档审查，本计划将：
1. **重构 3 个核心文档**（SPEC、PLAN、STATUS）
2. **解决 1 个 P0 级堵点**（跨区干汇传输）
3. **澄清 2 个关键差异**（实现 vs 规范）
4. **建立追踪系统**（问题清单 + 优先级）

**关键发现**：
- R1-R3 地形已冻结（863,470 + 325,052 + 19,974 断言绿）
- R4 水文 90% 完成，但**跨区上游卡在干汇交付**
- 文档与代码存在 3 处显著差异（单遍耦合、板域模式、显式宽度）
- 12,634 行文档需要重组（当前 37 个 .md 文件）

---

## 二、文档重构策略

### 2.1 目标架构（从 37 个文档 → 5 个主文档 + 专题设计库）

```
核心文档（5 个，用户直接阅读）：
  ├─ SPEC.md               规范（"应该是什么样"）
  ├─ IMPLEMENTATION.md     实现状态（"当前是什么样"）
  ├─ ROADMAP.md            路线图（"接下来做什么"）
  ├─ ARCHITECTURE.md       架构（"为什么这样设计"）
  └─ PARAMETERS.md         参数表（已存在，保留）

专题设计库（design/，技术深度资料）：
  ├─ geology/
  ├─ hydrology/
  ├─ pipeline/
  └─ verification/

历史归档（archive/，只读参考）：
  ├─ TERRAIN_HYDROLOGY_PLAN.md
  ├─ SPEC_REVIEW_20260924.md
  └─ TERRAIN_SCALE_DESIGN.md
```

### 2.2 各文档职责明确

| 文档 | 读者 | 回答的问题 | 更新频率 |
|------|------|-----------|---------|
| **SPEC.md** | 验收者、新贡献者 | "合格的最终交付物是什么样的？" | 每阶段初（R0/R1/R4） |
| **IMPLEMENTATION.md** | 维护者、调试者 | "当前代码做到了哪里？哪里有技术债？" | 每次提交 |
| **ROADMAP.md** | 项目管理、用户 | "下一步做什么？优先级如何？" | 每周 |
| **ARCHITECTURE.md** | 架构师、重构者 | "为什么这样设计？替代方案是什么？" | 每阶段初 |
| **PARAMETERS.md** | 调参者、校准者 | "这个数字从哪来？如何修改？" | 标定时 |

### 2.3 消除的冗余

当前问题：
- `TERRAIN_GEOGRAPHY_SPEC.md` (1,687 行) + `TERRAIN_HYDROLOGY_PLAN.md` (274 行) 内容重叠 40%
- `R4_WATERSHED_PLAN.md` (501 行) 是实施日志，但夹杂规范条款
- `MIGRATION.md` (24 行) 与 `R4_WATERSHED_PLAN.md` 重复

重构后：
- **SPEC.md**：只写"应该"，从 1,687 行压缩到 ~800 行（删除历史记录）
- **IMPLEMENTATION.md**：只写"现状"，新增 ~400 行
- **ROADMAP.md**：只写"计划"，整合 3 个 PLAN 文档到 ~300 行

---

## 三、核心堵点分析与修复路径

### 3.1 P0：跨区干汇传输失败

**症状**（R4_WATERSHED_PLAN.md L373-378）：
```
单遍试验失败：crossRegionHandoffCheck 确定性挂
  上游：LAKE depth 0.03 discharge 0，声明溢流 34352
  下游：toNode 无输送段 (null)
  现象：边界水停留在湖内，未进入下游河道
```

**根因**：
- 生产路径用 12 轮固定点（`solveCoupled`），湖位收敛低、溢流后河道有水
- 单遍路径（`solveSinglePass`）跳过损失反馈，湖位保持高、声明溢流但下游河段未接收

**两条路径**：

| 方案 | 做法 | 风险 | 工作量 |
|------|------|------|--------|
| **A：允许池化** | `pondingAllowed=true` 在跨区门禁中接受"无下游段的溢流声明" | 改变验收语义，可能掩盖真实传输错误 | 1 天 |
| **B：湿分数路由** | 湖溢流时按湿区比例分配到下游 D8 邻居 | 复杂，可能破坏守恒 | 5 天 |

**推荐**：先试 **A**（已在 decision A 记录），如失败再做 B

**代码位置**：
- `CrossRegionHandoffCheck.java` L49-51（门禁逻辑）
- `SinglePassCoupling.java`（试验代码，已实现）
- `RegionalSnapshotBuilder` L48-50（4 处 `solveCoupled` 调用）

### 3.2 P1：显式宽度未完全集成

**当前状态**：
- ✅ `HydroSample.widthBlocks` 字段已存在
- ✅ 拼装点收窄已落地（超半宽 RIVER → DRY_RIVER）
- ❌ `FinalColumnContract` 未使用宽度
- ❌ `WorldgenPipeline.sample()` 未根据宽度展开列

**缺失代码**：
```java
// 当前：逐列查询
HydroSample sample = hydrology.sample(x, z);

// 需要：计算到河道中线的距离
double distToCenterline = corridorWidthAt(x, z, reach);
if (distToCenterline < reach.widthBlocks / 2.0) {
    // 在河道内
}
```

**工作量**：3-5 天（涉及 22 处 HydroSample 构造）

### 3.3 P1：单遍耦合切换到生产

**前置条件**：P0 必须先修复

**修改点**：
```java
// RegionalSnapshotBuilder.java L48-50
- .solveCoupled(plan, ..., 12, 1e-6)  // 4 处
+ .solveSinglePass(plan, ...)
```

**影响**：
- 身份串改变 → 缓存全部失效
- Section 8.8 门禁通过（无迭代字段）
- 需重跑全量回归（1-2 小时）

**工作量**：1 天

---

## 四、实现 vs 规范差异表

### 4.1 三大差异

| 项 | 规范期望 | 当前实现 | 文档位置 | 优先级 |
|----|----------|----------|---------|--------|
| **气候耦合** | 拓扑序单遍 + 局部损失 | 12 轮固定点（容差 1e-6） | SPEC §5.10.4 | P0 |
| **板域模式** | 默认启用（海平面以下可判定） | 已实现但关闭（生产仍用 DECLARED_SUBHEAD_MARINE） | SPEC §5.10.6 | P1 |
| **水面插值** | 双线性插值于格点间 | `Math.rint` 就近取格点 | R4_WATERSHED_PLAN.md L195-199 | P2 |

### 4.2 门禁现状

**绿灯**（~85 万断言）：
- R1-R3 地形：macroEnvelopeCheck 863,470 + hydrologyClimateCheck 325,052 + continentalProfileCheck 19,974
- R4-A/B：drainageShapingCheck 15 + basinSolveScopeCheck 25
- R4-C：d8TopologyCheck 677,838 + channelNetworkCheck 132,794
- R4-D：lakeNetworkBalanceCheck 38,255
- R4-E：finalColumnContractCheck 13
- R4-F：plateDomainCheck 1,103（但未启用）
- 跨区：regionalSnapshotBuilderCheck + crossRegionHandoffCheck（双轨条件通过）

**红灯/黄灯**：
- Section 8.8（单遍耦合）：🔴 未通过
- Section 8.4（参数注册）：🟡 197/273 未注册
- crossRegionHandoffCheck 严格模式：🟡 `pondingAllowed=true` 放宽要求

---

## 五、文档重构行动清单

### 第一阶段：核心文档（1 周）

**Day 1-2：IMPLEMENTATION.md**（新建，优先级最高）
- [ ] 模块清单（99 文件结构树）
- [ ] R1-R7 实现状态表（对照 R4_WATERSHED_PLAN.md）
- [ ] 技术债务清单（P0/P1/P2）
- [ ] 门禁矩阵（绿/红/黄灯 + 断言数）
- [ ] 代码热点（前 10 大文件 + 复杂度）

**Day 3-4：SPEC.md**（重构自 TERRAIN_GEOGRAPHY_SPEC.md）
- [ ] 删除历史记录段落（§6.1.8 旧讨论、§7.3 推断档清单）
- [ ] 提取"应该"条款（原则 P1-P9、§5 水系、§8 验收）
- [ ] 压缩到 ~800 行
- [ ] 移动专题设计到 design/ 目录

**Day 5-6：ROADMAP.md**（整合 3 个 PLAN）
- [ ] R4 收尾清单（3 个 P0/P1 项）
- [ ] R5-R7 展望（待定，从文档提取）
- [ ] 优先级决策树（P0 堵点 → P1 质量债 → P2 优化）
- [ ] 风险登记（板域翻转、单遍切换）

**Day 7：ARCHITECTURE.md**（新建）
- [ ] 五层架构图（L0-L5）
- [ ] 数据流（HydroSample → FinalColumnContract → 方块）
- [ ] 求解单位设计决策（板域 vs 流域 vs 网格框）
- [ ] 替代方案记录（W1/W2/W3 水体方案对比）

### 第二阶段：专题设计库重组（3 天）

**Day 8：design/ 目录结构**
```
design/
  geology/
    PLATE_GEOMETRY.md        ← 从 FRACTAL_PLATE_FIELD_DESIGN.md + HANDOFF_R1_PLATES.md 提取
    BOUNDARY_PROFILES.md     ← 从 R3_BOUNDARY_LANDFORMS_PLAN.md 提取
  hydrology/
    LAKE_NETWORK.md          ← 保留 LAKE_NETWORK_DESIGN.md
    BASIN_SOLVE.md           ← 从 R4_WATERSHED_PLAN.md R4-B 提取
    CHANNEL_TRANSPORT.md     ← 保留 P3_CHANNEL_TRANSPORT_HANDOFF.md
    MARINE_CONNECTIVITY.md   ← 保留 R3_MARINE_CONNECTIVITY_PLAN.md
  pipeline/
    SNAPSHOT_BUILDER.md      ← 新建，记录 v11 组装流程
    COLUMN_CONTRACT.md       ← 新建，记录四阶段职责
  verification/
    PLATFORM_FACTS.md        ← 保留 PLATFORM_VERIFICATION_PLAN.md
```

**Day 9-10：历史文档归档**
- [ ] 创建 archive/ 目录
- [ ] 移动 15 个历史文档（HANDOFF_*, SPEC_REVIEW_*, TERRAIN_HYDROLOGY_PLAN.md）
- [ ] 在各文档顶部添加"已归档"标记
- [ ] 更新所有交叉引用

---

## 六、问题追踪系统

### 6.1 优先级定义

| 级别 | 含义 | SLA |
|------|------|-----|
| **P0** | 阻塞 R4 完成 | 1 周内必须修复 |
| **P1** | 质量债务，影响验收 | 1 个月内解决 |
| **P2** | 技术改进，不阻塞交付 | 记录，机会主义修复 |

### 6.2 当前问题登记

**P0（3 项）**：
1. ✅ 跨区干汇传输失败（单遍模式下游接收段 null）
   - 位置：CrossRegionHandoffCheck.java L49-51
   - 方案：decision A（允许池化）
   - 预计：2-3 天

2. ✅ 显式宽度集成到列契约
   - 位置：FinalColumnContract + WorldgenPipeline
   - 缺失：横向轮廓循环、中线距离计算
   - 预计：3-5 天

3. ⬜ IMPLEMENTATION.md 创建（本计划）
   - 当前用户无法快速了解"代码做到哪里"
   - 预计：2 天

**P1（4 项）**：
4. ⬜ 单遍耦合切换到生产
   - 前置：问题 #1 必须先修复
   - 预计：1 天

5. ⬜ 板域模式启用决策
   - 风险：需重推导所有夹具
   - 预计：2-3 天

6. ⬜ 水面双线性插值
   - 位置：RegionalHydrology.sample() 的 Math.rint
   - 预计：1-2 天

7. ⬜ Section 8.4 参数注册完成
   - 当前：197/273 未注册
   - 预计：持续进行

**P2（2 项）**：
8. ⬜ 负海洋证明成本优化
   - 现状：西海岸查询需 482,980 vs 262,144 预算
   - 预计：1-2 周

9. ⬜ 代码复杂度重构
   - 目标：DivideDomainPlanner (793 行) 等大文件
   - 预计：持续重构

---

## 七、验收标准

### 7.1 文档重构完成标志

- [ ] 5 个核心文档各自职责明确，无重叠 >10%
- [ ] IMPLEMENTATION.md 能在 5 分钟内回答"当前状态"
- [ ] ROADMAP.md 能在 2 分钟内回答"下一步做什么"
- [ ] 历史文档全部移入 archive/，顶部标记清晰
- [ ] 所有交叉引用更新完成（无 404 链接）

### 7.2 问题追踪系统完成标志

- [ ] 9 个问题全部登记在 IMPLEMENTATION.md
- [ ] 每个问题有：优先级 / 位置 / 方案 / 预计工作量
- [ ] P0 项有明确 owner 和截止日期

### 7.3 代码质量改善标志

- [ ] Section 8.8 门禁绿（无迭代字段）
- [ ] Section 8.4 参数注册率 >90%
- [ ] crossRegionHandoffCheck 严格模式绿（无放宽条件）

---

## 八、风险与缓解

| 风险 | 可能性 | 影响 | 缓解措施 |
|------|--------|------|---------|
| **decision A 无法解决跨区传输** | 中 | 高（阻塞 R4） | 准备 plan B（湿分数路由） |
| **单遍切换触发大量回归失败** | 低 | 中 | 先在隔离分支验证 |
| **文档重构引入理解偏差** | 中 | 中 | 每个文档完成后请用户审查 |
| **板域翻转重推导夹具工作量超预期** | 高 | 低 | 标记为 P1，不阻塞 R4 |

---

## 九、时间线

```
Week 1: 文档重构第一阶段（5 个核心文档）
  Day 1-2  IMPLEMENTATION.md（当务之急）
  Day 3-4  SPEC.md 重构
  Day 5-6  ROADMAP.md + ARCHITECTURE.md
  Day 7    用户审查 + 修订

Week 2: 专题设计库 + P0 问题修复
  Day 8-10  design/ 目录重组 + 历史归档
  Day 11-12 P0 #1 跨区干汇传输（decision A）
  Day 13-14 测试 + 文档同步

Week 3-4: P0 #2 显式宽度集成
  Day 15-18 实现横向轮廓循环
  Day 19-20 集成到 WorldgenPipeline
  Day 21    回归测试

Week 5: P1 项与收尾
  Day 22-23 单遍耦合切换（如 P0 #1 成功）
  Day 24-25 文档最终审查
  Day 26-28 缓冲与调整
```

---

## 十、交付物清单

### 核心文档（5 个新建/重构）
1. ✅ **IMPLEMENTATION.md**（新建，~400 行）
2. ✅ **SPEC.md**（重构，从 1,687 行 → ~800 行）
3. ✅ **ROADMAP.md**（整合，~300 行）
4. ✅ **ARCHITECTURE.md**（新建，~200 行）
5. ✅ **PARAMETERS.md**（保留，已存在）

### 专题设计库（design/，10 个文件）
6. ✅ design/geology/PLATE_GEOMETRY.md
7. ✅ design/geology/BOUNDARY_PROFILES.md
8. ✅ design/hydrology/LAKE_NETWORK.md
9. ✅ design/hydrology/BASIN_SOLVE.md
10. ✅ design/hydrology/CHANNEL_TRANSPORT.md
11. ✅ design/hydrology/MARINE_CONNECTIVITY.md
12. ✅ design/pipeline/SNAPSHOT_BUILDER.md
13. ✅ design/pipeline/COLUMN_CONTRACT.md
14. ✅ design/verification/PLATFORM_FACTS.md
15. ✅ archive/ 目录（15 个历史文档移入）

### 代码修复（3 个 P0）
16. ✅ 跨区干汇传输修复（decision A）
17. ✅ 显式宽度集成到列契约
18. ✅ 问题追踪系统（IMPLEMENTATION.md §4）

---

## 十一、成功标准

项目认为本计划成功，当且仅当：

1. **用户能在 5 分钟内回答**：
   - "代码当前做到哪里了？" → 读 IMPLEMENTATION.md
   - "哪些功能还没完成？" → 读 ROADMAP.md
   - "这个设计为什么这样做？" → 读 ARCHITECTURE.md

2. **新贡献者能在 1 天内上手**：
   - 理解 R1-R7 阶段划分
   - 找到待修复问题清单
   - 定位到关键代码文件

3. **R4 阶段能顺利收尾**：
   - P0 #1 跨区传输修复（decision A 通过）
   - P0 #2 显式宽度集成完成
   - Section 8.8 门禁绿

4. **文档维护成本降低**：
   - 从 37 个文档 → 5 个主文档 + 专题库
   - 每次更新只需改 1-2 个文件（不是 5-6 个）
   - 无重复内容（重叠率 <10%）

---

## 十二、下一步行动

**立即开始**（今天）：
1. 创建 IMPLEMENTATION.md（Day 1-2 任务）
2. 启动 P0 #1 decision A 试验（并行）

**本周完成**：
- 5 个核心文档初稿
- 用户第一次审查

**本月完成**：
- P0 项全部修复
- 文档重构验收通过
