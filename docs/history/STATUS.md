# 早期原型 项目交接（2026-10-17）
> 2026-10-21 决策0026：魏格纳从零重构，本文件是 早期原型 的状态/计划记录，移入 history/ 归档；魏格纳现行状态见 [../STATUS.md](../STATUS.md)。

> 2026-10-21 决策0024：路段切方体积进入物料前向下舍入一次到 binary64（生成器 r10-…-vr1），以免精确分母超出封存物料引擎上限。

> 2026-10-20 决策0023：路段目标水深 min(原生, 4 格)（生成器 r9-…-dc4）。已批准的性能工作（按支撑稀疏计算与存储、确定性浮点预筛、浮点引导的根区间收窄、精简计数）在 m1 与回归上逐项证明输出等价；m1 完整域 3,420 s → 1,427 s，回归 561 s → 276 s。

> 2026-10-20 决策0019–0022：真实区域编译（真实 K、端口流量延续、多方格水体分组、入流截断）、任意大小窗口的新 P4、真实地形块格点真床（16×16 窗口 1,050,625 格点独立复核通过）。生成器 r8-…-wb1；回归 59/59（原 56 例不变）。性能改造（按支撑稀疏存储）进行中，16×16 尚未运行。

> 2026-10-20 决策0016–0018：孤立湖从自身原库存供岸堤料（生成器 r7-localcb-lv3-jb1-ps1-lk1）；固定接缝允许一级下台阶；每个真实区域新跑 P4。回归 56/56，m1-full-08 PASS（与 07 逐项相同）；多 owner 驱动 `run_multi_owner.py` 两例 commit-eligible。M4 默认 seed7 区域（4,096 节点、1,305 路段）外推约 319 小时，超出 12 小时上限，未运行，见 [m4 RESULT](../research/experiments/m4-real-regions/RESULT.md)。

> 2026-10-20 决策0015：0005 格点验收推广到所有非线性真床（含双线性）。**M3 完成**：回归 54/54，P4 切片与完整域 m1-full-07 均 PASS、0 未定。

> 2026-10-20 决策0011–0014：halo 下坡只看本路段的水；岸堤不填已声明端口面；岸堤只取同一 owner 侧切除；P4 端口接缝按逐位顶点证明（已实现，两次独立 owner 生成跨运行证明通过）。生成器 r6-localcb-lv2-jb1-ps1；m1-full-07 PASS，0 失败、0 未定。

> 2026-10-19 决策0008–0010：下坡判定按最近点切线；汇流水面改为区间内自有 grade 取最小（生成器 r4-localcb-lv1-jb1）；汇流节点只降式水池。**完整制造域 m1-full-05：PASS，0 失败、0 未定**（4,096 节点制造域，非 seed7，未接生产/Minecraft）。见 [0008](decisions/0008-nearest-tangent-direction.md)、[0009](decisions/0009-junction-blend.md)、[0010](decisions/0010-node-pool-direction.md)。

> 2026-10-19 决策0006/0007：汇流端帽水头改按供水路段判定（复核器）；新增登记岸堤沉积 LV1（生成器 r3-localcb-lv1）。完整制造域 m1-full-04：外岸 0、接触 0，仅剩 34→33 源节点旁 68 个源头水头失败与 35 个曲线方向/首接收未定。见 [0006](decisions/0006-junction-endcap-head-bound.md)、[0007](decisions/0007-bank-fill.md)。

> 2026-10-18 决策0005：连续P4核心水深与湿/干改为只在方块格点 `(x,z)` 验收，格点之间的数值仅作诊断（m1-full-01 中 3,012 个亚格水深下凹、207 条片内弯曲岸线）。见 [0005](decisions/0005-grid-point-acceptance.md)。

> 2026-10-18 重组：本文件原为根目录 `HANDOFF_CURRENT.md`。文中提到的根目录旧文档已移至 `docs/` 或 `docs/history/`，见 [RESTRUCTURE_PLAN](RESTRUCTURE_PLAN.md)。

本文覆盖项目目标、任务树、当前阶段、已完成与未完成项、瓶颈、工作目录及清理边界。依据本次直接核对的文件、Git 状态和历史聊天整理；这是交接文档工作，本次没有重跑水文实验或完整构建。

## 1. 接手先知道的六件事

1. **主工作仓在 `<workspace>/wegener`。** 当前聊天挂载的 WSL 目录是旧副本，不能在那里继续开发后误以为更新了主仓。
2. **R1–R3 地形基线已验收并冻结；当前主攻 R4 水文以及与 R5 侵蚀／材料的耦合。** 新版完整 R4、真实区域和 Minecraft 验收尚未完成。
3. **当前路线是 Streams 风格的有限对象直接生成。** 不再把全域共同水头 QP／LP／精确 KKT 当作新生成器的必经前置步骤。
4. **最新实验在 `preview/p4-continuous-source-integration-20261017/`。** JH1 已解决此前 SC1 的原人工完整端口水头问题；现在卡在累计侵蚀上界的保守选择，不能继续把 SC1 端口失败写成当前瓶颈。
5. **当前完整候选仍为 NO_GO，未接生产。** 已接通的“原实际输入”是 4096 节点的制造域，并非 seed7 真实区域；完整同次冷启动费用仍未知。
6. **大量最新成果没有提交到 Git。** `preview/` 包含实验代码、输入、原始日志与封存证据，不能当作普通图片缓存删除。

最新事实优先读：[本阶段结果](../preview/p4-continuous-source-integration-20261017/RESULT.md) → [接续说明](../preview/p4-continuous-source-integration-20261017/NEXT_HANDOFF.md) → [待决定方案](../preview/p4-continuous-source-integration-20261017/NEXT_DECISION.md)。根目录旧 `HANDOFF.md` 顶部停在 SC1，`README.md`、`MIGRATION.md` 和路线图下部也含历史状态；不能只取其旧“已完成”结论。

## 2. 项目究竟要做什么

早期原型 是 Minecraft 世界生成模组：从板块构造、地壳和边界地貌生成宏观地形，再由气候、有限排水网络、湖河和侵蚀形成能实际落成方块的世界。目标兼顾游戏性、地理合理性、确定性和有界计算成本，不是复现地球绝对尺度或求一个全世界稳态水文解。

技术基线：Minecraft 1.21.1、NeoForge、Java 21、Gradle；隔离水文候选主要使用 Python。海平面 63，建造范围和尺度按 [SPEC.md](SPEC.md) 与 [PARAMETERS.md](PARAMETERS.md) 登记。原生世界范围属于长期目标，当前没有任意位置均可解析或性能已达标的证据。

保留的工程约束：同一地形来源；种子／版本／参数进入身份；未解析与超预算显式失败；不靠补造结果兜底；不以改旧期望、缩案例或放宽断言取得通过。R1–R3 冻结包含已于 10 月 11 日批准并验收的邻接编号升序／身份更新例外。

## 3. 全项目任务树：R1–R7

| 阶段 | 交付内容 | 当前准确状态 |
| --- | --- | --- |
| R0 规范与参数 | 目标、参数登记、设计与验收口径 | 已建立；活动模型变更需与历史条款区分 |
| R1 板块与地壳 | 板块拓扑、运动、地壳厚度／密度／年龄 | 已验收、冻结 |
| R2 宏观地形与气候 | 海陆、高程、尺度及气候场 | 已验收、冻结 |
| R3 边界地貌 | 海沟／岛弧、高原、裂谷、转换崖及最终地形身份 | 已验收、冻结；R3-D 是地形身份收口，其河网报告不等于 R4 完成 |
| R4 水系与水体 | 排水、有限完整河路、湖泊、连续水面／床面、真实接收及接口 | 当前主线；组件与人工案例已有成果，完整新版尚未验收 |
| R5 侵蚀与沉积 | 原 P4 三轮、连续参考床、累计侵蚀、材料来源／容量／库存 | 有实现和组件证据；与新河槽耦合的完整对象验收未完成 |
| R6 Minecraft 接线 | 地形／水文查询、列契约、生成阶段修复、实际方块 | 已有 Java 接线及历史有限验证；最新隔离候选未接生产 |
| R7 总验收 | 真实种子、跨区、顺序与缓存、冷费用、方块和 Minecraft | 部分历史证据存在；新版整体未通过 |

R4 的原批次拆分为 A 前导排水与复核、B 流域对齐身份、C D8 河网与形态、D 湖网、E 四阶段水柱，后来增加 F 板域／单向跨区。这是历史任务坐标；当前 Streams 候选不能直接继承旧模型 A–F 的通过章。

历史上“R4–R7 已落地／Gradle 全绿”指当时配置的一批代码门禁。之后审计又发现河宽、连续床、材料与真实水体缺口，并多次更换候选；这些旧结论不能推出当前模组完工。

## 4. 当前采用的架构与子任务拆分

当前方向见 [Streams 优先计划](../preview/streams-first-generation-plan-20261017/PLAN.md) 和 [完整规则包](../preview/streams-rule-package-20261017/MODEL.md)。执行链是：

```mermaid
flowchart LR
    A[共享有限输入] --> B[完整河路与独立纵剖面 grade]
    B --> C[网络定案并冻结保护与材料输入]
    C --> D[原 P4 三轮或有等值证明的复用]
    D --> E[局部水面 H 与新增切除 J]
    E --> F[真实湿域与唯一材料结算]
    F --> G[方块与接口验收后整组发布]
```

网络纵剖面、水面和床面是不同字段。连续床采用真实参考 `Gb`，新床为 `G = Gb − J`；旧累计侵蚀为 `Cb`，要求 `Cb + J ≤ 5`。沉积不退还累计切除额度；多角色重叠的切除取逐点最大值，材料只结算一次。

| 当前子任务 | 已有成果 | 剩余工作／验收出口 |
| --- | --- | --- |
| 有限输入与来源闭包 | 制造域 4096 节点、4 条完整曲线、分类、保护及材料依赖已重新编译 | 扩展到 seed7 真实湖河，保持完整关联对象和来源身份 |
| 路径与纵剖面 grade | source-only frame0、稀疏有向图传播和完整曲线适配已具备 | 真实湖、非海接口及复杂接合覆盖 |
| 局部水面／交汇 JH1 | 原零权重岸点改从最近原完整河流 grade 取头；人工完整端口已通过 | 一般非线性真床上的湿界与端口尚未覆盖 |
| 坡段切除 SC1 | 原斜河由 7 个方块面连通分量变为 1 个 | 与原 P4 真床、可挖额度及完整实际对象联合通过 |
| P4 连续真床接线 | 原精确 Gb／Cb、精确请求后定向舍入、真床落块 floor 已接入 | 当前冻结 cap 必然拒绝原端点；最终精确全域运行未通过 |
| 材料 M1／LC1 | 原容量、来源 DAG、具名库存和唯一 max-J 材料工具；定点独立复核通过 | 完整连续对象的开挖／材料／接口共同验收；保留来源而不只校对总量 |
| 发布、缓存与生产适配 | 人工隔离会话已有顺序／中断控制；Java 服务与列契约存在 | 新模型完整事务、淘汰重放、7/42 跨区、Minecraft 与生产采用 |
| 费用与覆盖 | 局部计数、诊断时间和旧 P4 组件账可查 | 同次完整冷启动统一计量、Java／Python费用标定、真实覆盖和产品性能 |

这些是模块职责，不代表需要另开同名聊天。宽度、单遍、板域是上一阶段的三项拆分；本轮不能仅把这三项标绿就替代上述实际验收。

## 5. 最近推进到了哪一步

| 阶段／目录 | 已确认结果 | 对下一阶段的意义 |
| --- | --- | --- |
| `streams-direct-generation-validation-20261017` | 直接生成链路建立；斜河 66 水块却分成 7 个面连通分量，失败保留 | 连续水深合格不保证 Minecraft 方块连通 |
| `slope-column-generation-validation-20261017`（SC1） | 斜河变为 106 水块／1 分量，唯一切除体积 115→155；随后完整端口 H63.25 超源头63，停止 | SC1 修复斜河，未单独解决端帽水面 |
| `jh1-grade-collar-validation-20261017`（JH1） | 最终36例：20正例PASS、16负例按原期望拒绝；1,302,743项物理检查，正例0 UNKNOWN；端口体积92与66水块保持 | SC1 的原人工完整端口阻塞已解决，不能仍写“等待补 endpoint” |
| **`p4-continuous-source-integration-20261017`** | 完整制造来源、真床和材料接线交付；必要端点深度反例成立；完整候选NO_GO | **当前接续点**，下一步是审查局部 Cb 上界方案 |

证据入口：[SC1结果](../preview/slope-column-generation-validation-20261017/RESULT.md)、[JH1结果](../preview/jh1-grade-collar-validation-20261017/RESULT.md)、[当前结果](../preview/p4-continuous-source-integration-20261017/RESULT.md)、[机器可读收口](../preview/p4-continuous-source-integration-20261017/CLOSEOUT.json)。

## 6. 当前真正的瓶颈

原制造域端点 `n:35,32 = (2240,2048)`：

| 量 | 当前值／结论 |
| --- | --- |
| 原真床 Gb、该点旧累计切除 Cb | 66、0 |
| 固定水头 H、原目标深度 d | 65.5、约2.42 |
| 达到原目标必须新增切除 J | 约2.92 |
| 当前冻结规则给的共享可挖额度 | 约2.000000003 |
| 因此最大可能水深 | 约1.500000003，低于目标 |
| 邻接6个单位三角内的实际 Cb 最大值 | 约0.046875 |

原因是当前规则对单位三角使用相交的 **原64×64格单元全部四角** 的 Cb 最大值。远处约3格的旧侵蚀也被预留到当前单位三角，导致其额度只剩约2格。两份独立原输入重推给出同一必要失败：

- [原端点反例](../preview/p4-continuous-source-integration-20261017/reviews/original-endpoint-cap-counterexample-attempt-01.json)
- [第二实现复核](../preview/p4-continuous-source-integration-20261017/independent/independent_reference_endpoint_cap.json)

这次停止来自当前生成规则过于保守，**不是预算耗尽或超时，也没有证明累计5格物理约束无解**。无需再花二十分钟重跑整域来确认这条已证出的必要失败。

已有下一候选：[NEXT_DECISION.md](../preview/p4-continuous-source-integration-20261017/NEXT_DECISION.md)。对每个闭交片 `T∩C`，用其位于原格内的局部轴对齐覆盖矩形，以同一双线性 Cb 在矩形四角取安全最大值；保留边／点相交及共享额度。原端点局部估计约 `2.92 + 0.046875 < 5`，只消除这条必要反例，不保证全对象通过。

**该方案截至本次核对尚未批准、尚未实施。** 它会改变 cap、J、床面和材料，替换冻结规则 §5，不能称作原输出等价的性能优化。既有记录要求这类模型／规范决定先审阅确认；本交接仅登记这个边界，没有替用户批准下一模型。

## 7. 已完成、未完成与证据边界

已完成的可复用成果：

- R1–R3 的地形基线和获批确定性修复。
- Streams 直接生成、SC1 与 JH1 的人工范围实现及独立检查。
- 当前原来源配对：922,200项检查及12个篡改负控；rate4数值表等值后才复用原P4三轮，rate1仍保持4 RUNOFF／0 RIVER的零生成对照。
- 精确真床先算请求再定向舍入、真实 Gb−J 的方块 floor、完整曲线混合后一次舍入等组件能力。
- 人工36例回归；旧来源／终端来源的材料定点控制。限定工程修复发生在回归之后，其定点绿不能冒称最终全域运行已绿。

仍未完成：

1. 当前候选在原固定目标下通过端点深度门禁，以及最后修复版本的完整精确制造域运行。
2. 一般非线性真床跨零的连续湿界、非线性 P4 非海端口。
3. seed7 真实湖河、严格 seed7／42 跨区、新模型最终顺序／淘汰／事务与 Minecraft 验收。
4. 同次完整冷启动的费用、时间、内存和覆盖统计，以及正式生产采用。

当前制造输入为 dyadic-v-valley：4096节点、4原角色，rate4为4 RIVER／0湖；它不是 seed7，也不代表真实湖、非海端口均已通过。

旧完整运行 `logs/source-full-attempt-01/` 留有45648个三角及材料／列／接口产物，但用过后来修正的“先舍入床再算请求”路径，事务信息也不完整。它只作诊断，不能复用其旧 J／体积作为最终成果；最终精确系数全域重放尚未执行。

费用口径：原P4组件 `49,440,220 / 50M` 的通过保留；当前观测的 `426,985,321` 个Python原语事件与Java逻辑费用没有同价标定，不能相减、相加或据此宣布50M耗尽。旧诊断构造约1181秒也不是最终产品耗时。完整冷账 `null` 表示未知，不是零成本。各8M组件上限与50M隔离授权按各自范围理解，不当作每chunk或全管线统一门槛。

## 8. 什么是工作目录，代码在哪里

“工作目录”是新修改、构建和记录所针对的目录；不是聊天界面显示哪个路径，就自动以那里为最新主仓。

| 路径 | 用途与地位 |
| --- | --- |
| `<workspace>` | Windows项目容器，含外层 `AGENTS.md`／`tools` 和真正代码仓 |
| **`<workspace>/wegener`** | **唯一默认主工作仓**；源码、Gradle、规范与实验均从这里定位 |
| `<workspace>/wegener\preview\p4-continuous-source-integration-20261017` | 最新隔离交付包；已封存，下一轮应版本化新目录，保留本包字节与旧失败 |
| `<legacy-wsl-workspace>` | 旧WSL工作区；Linux路径 `<workspace>`。当前聊天仍挂这里 |
| `<local-build-dir>` | 早期Windows Gradle验证镜像，实际含源码及wrapper；不是当前主仓，也不是纯缓存 |

Java生产查询已核对：`WorldgenPipeline.prototype(seed)` 创建 `GeneratedHydrologyService`，经 `GeneratedRegionalSnapshotBuilder`、`GeneratedHydrology`、`GeneratedHydrologyColumns` 提供生成水文。**生产采用了 Generated 服务入口，不等于当前 Python SC1／JH1／连续真床候选已移植并验收。** 旧 `RegionalSnapshotBuilder` 等代码仍用于已有实现与回归，不应仅按旧名字删除。

代码导航：

| 位置 | 主要职责 |
| --- | --- |
| `src/main/java/com/wegener/terrain/geology/` | 板块、地壳及构造地貌 |
| `src/main/java/com/wegener/terrain/WegenerHeights.java` 等 | 宏观地形／气候来源 |
| `src/main/java/com/wegener/terrain/hydrology/grid/`、`watershed/`、`region/` | 排水格、流域、湖河、输水、侵蚀与材料 |
| `src/main/java/com/wegener/terrain/pipeline/` | 快照、查询服务、连续列及最终列契约 |
| `WegenerChunkGenerator`、`WegenerDensityFunction` 与模组入口 | Minecraft生成与落块适配 |
| `src/coreTest/`、`src/test/`、`tests/`、`tools/` | Java纯核心检查、MC专项、Python验证与运行工具 |
| `design/`、核心Markdown、`archive/` | 专题设计、现行规范与历史决策 |
| `preview/<阶段>/network,spatial,runtime,material,assembly,independent,...` | **可执行隔离实现及独立验收**，不仅是图像输出 |

当前包入口为 `run_source_candidate.py`、`run_source_replay.py`、`run_artificial.py`。具体输入与日志见下一节；旧失败未解除前，不把整域重跑作为默认下一动作。

## 9. Git、封存与迁移事实

本次核对分支为 `hydrology/reflow-redesign`，HEAD 为 `4f8e29ecc6d54610c5cb5d6b5b3212d1466ff5e4`。这个提交只是早期迁移时点，后续成果大量仍在工作树／未跟踪文件里。当前4个本地分支，9个 `origin/*` 分支引用；不要把旧“9分支都迁了”误读成当前9个本地分支。

- E盘 `origin` 的 fetch／push 仍指向旧WSL的 `.../wegener-v0`，不是异地备份；整删旧WSL会破坏该remote路径。
- 主仓有大量 `M`／`D`／`??`；`archive/`、`design/`、核心新文档及大量实验文件未获提交保护。旧根文档的 `D` 与文档重组有关，不宜直接 `git restore` 把整批工作覆盖。
- `git check-ignore` 已确认当前候选 `logs/.../termination-record.json` 被 `logs/` 忽略规则命中。**clone、git archive或只保存已跟踪文件会漏掉重要证据**；移交需覆盖未跟踪及必要忽略文件。
- 当前包 [SEAL_RECEIPT.json](../preview/p4-continuous-source-integration-20261017/SEAL_RECEIPT.json) 记录1106文件、约1.02GB；保护基线包括300份src与3根交接文档，并绑定旧JH1和来源。这里引用封存记录，不冒称本次重新全量哈希。
- “300src保持”仅指对应阶段相对其保护基线未变，不表示当前源码相对Git HEAD没有修改。
- 本次新建本交接及旧WSL外层导航，保留原 `HANDOFF.md`／`ARCHITECTURE.md`／`ROADMAP.md` 与全部候选封存字节。

## 10. 保留什么，哪些可以废弃

| 对象 | 处理意见 | 原因／前提 |
| --- | --- | --- |
| 主仓 `src/`、Gradle wrapper／配置、`tools/`、`tests/`、`design/`、规范及参数 | 保留 | 实际开发资产，部分尚未提交 |
| 当前P4交付、JH1、SC1、Streams规则包及其引用的前序输入 | 保留并版本化接续 | 源码／结果／材料与身份互相绑定 |
| `actual/`、`logs/`、`reviews/`、`independent/`、原夹具与期望、`MANIFEST`／`preservation`／`SEAL_RECEIPT` | 保留 | 失败attempt同样是证据；忽略文件也可能不可替代 |
| `archive/` | 保留、只读 | [归档规则](history/archive/README.md)明确保留完整历史、不删除 |
| 主仓 `build/`、`.gradle/`、`__pycache__/`、`*.pyc` | **可重建，属于可清理项** | 先停止占用；独有构建诊断、临时存档或需保留jar先另存；`.gradle`重建可能需联网 |
| 普通预览PNG和根部旧图片 | 可列清理候选，需逐项确认 | 先核对报告引用、唯一性及能否重现；不能等同整个 `preview/` |
| `<local-build-dir>\build`／`.gradle` | 缓存候选 | 与主仓同样先保留独有诊断 |
| 整个 `<local-build-dir>` | 可退役候选，**当前不能直接删** | 它含源码／wrapper，先比对独有修改和脚本依赖 |
| 整个旧WSL项目 | 可退役候选，**当前不能直接删** | 旧副本仍有脚本M、外层文件与origin用途，未完成差异及依赖清点 |
| `=`、异常 `Task…`、嵌套 `wsl.localhost/` 等 | 疑似路径／命令残留，待核查 | 名字异常不证明内容无用，本次未判定可删 |
| 与本项目迁移无关的 `minecraft.tar.gz` | 不纳入清理 | 旧迁移记录明确要求保留 |

可以停止投入、但证据仍须保留的路线：为水文改坏R3形态的connected-ocean方案；无界祖先／海洋负证明与排水闭包作为默认生成前置；已经停止的全域共同水头QP／LP／KKT求解路线；已失败版本的旧产物复用。旧数学／几何工具若被现行实现明确调用，仍属于依赖，不能连目录一起删。

**“方案废弃”是停止沿用其架构／结论；“文件可删”需要另行核对。** 本轮没有执行删除、清理、reset或生产切换。

## 11. 下一位接手者的执行顺序

1. 切到E盘主仓，先读本交接及当前包 `RESULT`／`NEXT_HANDOFF`／`CLOSEOUT`，核对工作树；保全未提交及必要忽略文件。
2. 读两份原端点反例和 `NEXT_DECISION`。先把局部Cb安全界的具体方案审清，沿用已有约束；模型／规范变更的确认只针对这一个具体决定，不重问已经选定的Streams方向。
3. 若该决定获准，在新阶段目录实现，保留当前封存；先验证格内／跨格／边点／负控及原端点，再做完整四曲线制造对象。
4. 通过后补一般非线性湿界、真床非海端口、材料与事务验收；最后扩大到seed7真实湖河、原7/42跨区、顺序／缓存及Minecraft。
5. 从同次完整冷输入记录统一费用、时间、内存与覆盖，给出独立结果后再审正式生产采用。人工例、组件通过、暖重放和拒绝全部对象均不能替代该里程碑。

主仓常规Gradle命令使用Windows本地目录和wrapper，例如 `Set-Location <workspace>/早期原型` 后运行 `./gradlew.bat offlineCheck`。Java21及依赖需就绪；本次未执行该命令。历史UNC路径的FileHasher故障及本地验证盘经验只作环境背景，不能推断本次环境已完整重验。

## 12. 当前交付包的定位表

| 需要看什么 | 入口 |
| --- | --- |
| 当前总状态、边界与下一决定 | [RESULT](../preview/p4-continuous-source-integration-20261017/RESULT.md)、[NEXT_HANDOFF](../preview/p4-continuous-source-integration-20261017/NEXT_HANDOFF.md)、[NEXT_DECISION](../preview/p4-continuous-source-integration-20261017/NEXT_DECISION.md) |
| 实现、源码差异及机器状态 | [IMPLEMENTATION](../preview/p4-continuous-source-integration-20261017/IMPLEMENTATION.md)、[implementation.diff](../preview/p4-continuous-source-integration-20261017/implementation.diff)、[CLOSEOUT](../preview/p4-continuous-source-integration-20261017/CLOSEOUT.json) |
| 当前完整制造输入与数值配对 | `preview/p4-continuous-source-integration-20261017/actual/source-attempt-02/`、[配对报告](../preview/p4-continuous-source-integration-20261017/actual/source-pairing-attempt-02.json) |
| 人工最终回归及材料 | `logs/regression-attempt-02-final/`、[汇总](../preview/p4-continuous-source-integration-20261017/reviews/final-regression-and-material.json)、[定点材料复核](../preview/p4-continuous-source-integration-20261017/reviews/material-final-verification.json)（均相对当前包） |
| rate1零生成、旧诊断运行 | 当前包 `logs/rate1-zero-generation-attempt-02-final/`、`logs/source-full-attempt-01/`；后者不作最终通过 |
| 保存范围与字节身份 | [MANIFEST](../preview/p4-continuous-source-integration-20261017/MANIFEST.json)、[preservation](../preview/p4-continuous-source-integration-20261017/preservation.json)、[SEAL_RECEIPT](../preview/p4-continuous-source-integration-20261017/SEAL_RECEIPT.json) |

本交接的核对范围：实际目录／Git配置与工作树；活动规则及最新三阶段报告、收口和接续文件；生产入口源码；旧聊天的阶段与迁移记录。未重新执行实验、全量封存哈希、Gradle或Minecraft验收。
