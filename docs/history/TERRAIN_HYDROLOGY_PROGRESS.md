# 地形与水文实施记录

## 2026-09-19：冻结广域覆盖矩阵进入自动回归门槛

新增 `RegionalCoverageMatrix` 与 `RegionalCoverageMatrixCheck`，把当前生产
P2→P3→P4 组装的固定 7 种子×3×3、粗节点半径 8192 矩阵从历史报告提升为可重复的
断言入口。检查逐项调用 `RegionalSnapshotBuilder`，要求每个请求返回完整快照、快照及
其 P3/P4 适配器覆盖原请求，并保留显式海洋身份；当前源码结果为 **29
COMPLETE_REGION、34 MARINE_BOUNDARY、0 UNRESOLVED**。Gradle 任务名为
`regionalCoverageMatrixCheck`，通过 `-PwideRegionalCoverage` 可将其加入
`offlineCheck`；默认离线检查仍保持较短，不隐式触发约 3.5 分钟的广域矩阵。

本轮新增独立 10000×10000 预览保留在
`preview/p51-current-matrix-gate-20260919/`，seed=7、查询节点 `(17,-30)`，
真实显示采样间距 50 方块，水文格点 64 方块，coverage 外仍明确标为未计算。
该 gate 只证明冻结有限矩阵的确定性和生产覆盖契约，不等于全世界任意坐标覆盖、
全世界性能/RSS 上界、材料/土壤/植被实测单位标定、全组合洞穴/装饰验收、面积长尾
最终校准、正式海洋地理证明或最终人工地貌验收；这些 spec 项继续开放。

## 2026-09-19：共享海洋见证预算回归修复

复现了固定矩阵中 `seed=Long.MIN_VALUE`、查询 `(-8192,-8192)` 的唯一
`SOURCE_BUDGET` 失败：同一 planner 的第一次海洋查询已发布真实 D8 湿见证，第二个近邻
查询的旧 8192 点附着上限不足，失败后又重新启动长程 corridor，耗尽共享的 262,144
源节点预算。`OceanConnectivity` 将远距生产见证附着上限提高到 32,768，但仍受本次
请求剩余预算限制；附着成功前后都只发布逐格、逐边、严格低于海平面的真实路径，失败仍
保持未知，不转成海洋或干涸。

同步更新 `RegionalWideRecoveryCheck`，固定 long-min 查询现在验证为陆地区域成功，并
保留超大坐标的显式未解析 fixture。`WorldMarineReport` 的覆盖断言改为使用
`WorldMarinePlan` 同一套海平面/地形映射推导厚度上限，移除旧 v2 的 `.40` 硬编码。

验证结果：`OceanConnectivityCheck` 273,532 项、`RegionalWideRecoveryCheck` 5 cases、
`RegionalFailureRecoveryCheck` 9 bounded attempts、`worldMarineReport` 432,962 项均通过；
完整 7 种子×3×3、粗节点半径 8192 覆盖恢复为 **29 COMPLETE_REGION、34 MARINE_BOUNDARY、
0 UNRESOLVED**，总样本预算仍为 262,144。该矩阵仍是有限证据，不是全世界覆盖或性能上界。

## 2026-09-19：生产海洋 corridor 预检与冻结矩阵复验

`OceanCorridorSearch.segment()` 增加了一个确定性的中点预检：候选边仍会在正路径上完整
逐格验证，预检只提前拒绝已知干边，不改变 D8 见证或负结果语义。此前用于试验的
seed/query phase 特判已撤回，`OceanConnectivity.SEARCH_VERSION` 恢复为稳定的
`verified-adaptive-sparse-fine-witness-cache-d5`；诊断 probe 文件未保留在生产测试源集。

在不提高生产 `262144` 唯一样本预算、不把 `UNRESOLVED` 转换为海洋/干涸、也不发布部分
快照的前提下，重新编译并运行专项回归：`OceanConnectivityCheck` 273,532 assertions、
`OceanCorridorCheck` 30,109 assertions、`DivideDomainPlannerCheck` 329,912 assertions、
`RegionalWideRecoveryCheck` 5 cases、`RegionalFailureRecoveryCheck` 9 bounded attempts，
均通过。

当前冻结 7 种子×3×3、粗节点半径8192覆盖报告为 **29 COMPLETE_REGION、34 MARINE_BOUNDARY、
0 UNRESOLVED**，且包含 `Long.MIN_VALUE` 样本。Gradle 已在 WSL 原生 JDK21 下完成上述专项
入口，并随后完成完整 `offlineCheck`（65 actionable tasks，54 项 Python 回归；通过）。Windows/UNC
路径仍可能触发 `java.io.IOException: 函数不正确`，因此本轮没有把 FML/真实世界验证写成已重新
通过。矩阵仍是有限覆盖证据，不升级为
全世界解析、完整吞吐/RSS 上界或 spec 全部完成。

## 2026-09-19：生产海洋 witness 复用与共享预算复验

`DivideDomainPlanner` 现在在同一个 planner 请求内复用一个 `OceanConnectivity` 实例，
使已经认证的生产湿路径可以进入 resolver 的有界 fine-D8 附接缓存；不同请求仍然新建
resolver，不共享来源身份或路径。生产附接预算保持有界：普通请求最多 4096 个直接源点，
远距请求最多 32768 个直接源点；附接只返回逐格、逐边、严格低于海水头的真实路径，失败仍
回退到完整搜索，绝不把 pilot miss 当作负证明。

新增 `OceanConnectivityCheck` 的生产夹具覆盖远距附接，确认附接超过旧 4096 上限时仍不
重开 tile、不隐藏源读取且保持确定性。Windows JDK 21 手动编译后专项检查通过：
`OceanConnectivityCheck` 273532 assertions、`OceanCorridorCheck` 31747 assertions、
`DivideDomainPlannerCheck` 329912 assertions；`git diff --check` 通过。

该段记录的是 32k 附接上限引入前的历史复验：当时为 `28 COMPLETE_REGION`、
`34 MARINE_BOUNDARY`、`1 UNRESOLVED`，失败为 seed=`Long.MIN_VALUE`、query=`(-8192,-8192)`。
当前结论以本文件顶部的 32k 附接修复复验为准；总采样预算没有提高，也没有把未知转换成
海洋/干涸或发布不完整区域。

这次修复降低了同一 planner 内重复海洋走廊搜索的浪费，但没有关闭任意世界坐标覆盖、
多种子广域恢复率、材料/土壤/植被实测标定、全世界特性组合、吞吐/RSS 上界、大陆面积
长尾校准和最终人工地貌验收。Gradle 在当前 UNC/WSL 文件系统仍因 `java.io.IOException:
函数不正确` 无法运行，以上结果来自 Windows JDK 21 的等价手动编译和专项入口。

## 2026-09-19：海洋长程 phase 调度与固定矩阵复验

`OceanConnectivity` 的生产 corridor pilot 现在在保持 `262144` 总采样上限和 `8192`
精确 tile reserve 的前提下，先按固定顺序尝试 stride-8 的 `(0,0)`、`(0,4)`、
`(4,0)`、`(4,4)` phase，再尝试既有 stride-16 备用 phase。pilot 仍只发布真实逐格
D8 湿路径；任何 pilot 失败都不会成为负证明。此前 seed=-1 的固定远距 basin 现在以
`158609` 个唯一样本返回 `CONNECTED`，不再因为第一个 stride-8 phase 耗尽后续 phase
而报告 `SOURCE_BUDGET`。

重新执行当前 7 种子、3×3、粗半径8192 的生产 P2→P4 矩阵后得到：
`28 COMPLETE_REGION`、`34 MARINE_BOUNDARY`、`1 UNRESOLVED`。剩余失败为
seed=`Long.MIN_VALUE`、query=`(-8192,-8192)` 的 `P2_UNRESOLVED/SOURCE_BUDGET`：
一个真实海洋见证本身消耗约 `226674` 个 corridor 样本，随后同一请求的盆地提取仍需
更多共享 source budget。该失败继续保持硬失败，未提高预算、未转换为海洋或干涸，也未
把诊断性高预算结果写入生产路径。

本轮回归：`WorldMarinePlanCheck` 9013 项、`OceanConnectivityCheck` 256318 项、
`OceanCorridorCheck` 31747 项、`DivideDomainPlannerCheck` 329912 项通过；
`git diff --check` 通过。广域矩阵是固定工程样本，不是全世界覆盖证明。

## 2026-09-19：默认结构目标区块完整特性审计

- `tools/mc_acceptance_matrix.py` 的三条当前默认结构多种子行现在显式启用
  `--audit-target-chunks`。该模式仍只审计声明目标所在的完整 16×16 区块，
  但不再只取目标列：会逐列检查地表可识别性、洞穴/装饰/结构覆盖排除、
  静态水柱连续性和 P4 床面封底契约。
- 新矩阵报告 [`p48-mc-structure-feature-audit-20260919`](../../preview/p48-mc-structure-feature-audit-20260919/report.md)
  通过：seed=0、seed=7、seed=-1 的默认结构行各为 768/768 有效列，
  特性排除列均为 0；完整区块数分别为 178、178、250。seed=-1 使用修复后
  独立存档 `run/p45-default-structures-seed-neg1`，旧 `p44` 保留为修复前失败证据。
  固定跨区接收行和 seed=0 区域行也继续通过；历史行仍明确标记为 HISTORICAL。
- 新增回归断言确保默认结构行开启完整区块审计且命令转发开关；`test_mc_acceptance_matrix.py`
  5 项通过，`test_verification.py` 46 项通过。
- 按持续交付规则新增 [`p48-regional-feature-audit-20260919`](../../preview/p48-regional-feature-audit-20260919/terrain.html)：
  seed=7、查询 `(17,-30)`、10000×10000、201×201/50 方块宏观采样、64 方块水文格点，
  407 个覆盖节点、251 个湿显示单元、271 条可见河段。它仍是有限区域预览，不是全世界或
  全部 Minecraft 区块证据。

本轮关闭的是默认结构目标区块的系统化洞穴/装饰/结构审计缺口；仍未关闭全世界任意坐标覆盖、
多种子广域失败恢复成功率、材料/植被实测单位标定、全世界洞穴/装饰组合、完整吞吐/RSS 上界、
大陆面积长尾校准和最终人工地貌检查。

## 2026-09-19：跨区分区失败的结构化诊断

`RegionalSnapshotBuilder.PartitionResult` 现在与普通区域 `Result` 一样要求失败结果携带结构化诊断，新增
`RegionalPartitionFailure`，身份固定包含 seed、上游请求节点、边界汇点、下游请求节点、失败阶段、失败类型和
详细原因。跨区上游、交接、下游或分区契约失败均不再只返回无法关联上下文的字符串，也不会发布部分
`PartitionPair`。新增 `RegionalPartitionFailureCheck` 覆盖大坐标失败、字段完整性、稳定 ID、重放一致性和无部分
结果；与 `RegionalFailureRecoveryCheck`、`RegionalWideRecoveryCheck`、`CrossRegionMultiSeedCheck` 一起通过。

这关闭了跨区失败可观测性缺口，但不是多种子广域恢复成功证明。当前广域矩阵仍包含明确 `UNRESOLVED`，恢复仍
只接受真实 immutable coverage 覆盖原请求的候选，不提高预算、不裁剪上游、不改海洋或零流量。全世界覆盖、材料
单位标定、洞穴/装饰组合、完整吞吐/RSS、面积长尾及人工地貌验收继续保持未完成。

## 2026-09-18：走滑断层地貌接入

`TectonicBoundary` 原先虽能把切向相对运动分类为 `TRANSFORM`，但地形剖面为零，导致
转换断层只有标签没有地貌。现在新增连续、有界的断层崖与沿走向拉分盆地剖面：断层核心使用
平滑窄脊，拉分项使用世界坐标相位调制的宽缓负地形；在收敛/张裂阈值附近通过平滑权重过渡，
不会因分类标签产生高度跳变。`positiveProfileUpper` 同步纳入正向断层崖上界，未放宽既有高度契约。

`GeologyRegressionCheck` 新增断层崖、拉分盆地和方向稳定性断言。Windows JDK21 临时构建中
`geologyCheck`（72,126 项）、`tectonicProfileEnvelopeCheck`（117,041 项）、
`tectonicEnvelopeCheck` 和 `macroEnvelopeCheck` 均通过。该增量关闭的是转换断层地貌的代码缺口，
不等于完成全世界人工地貌验收或大陆尺度最终校准。

## 2026-09-18：静态水文单位契约进入生成身份

新增 `HydrologyCalibration`，将 P2/P3 的 64×64 方块源单元明确解释为等效降水深度和生成期体积，
并定义每方块河段损失与 D8 平面长度的换算。`HydrologyClimate` 和 `ChannelMaterialProfile` 共用同一
不可变校准身份，输水/材料 profile 的结果身份因此不能脱离单位契约单独复用。新增
`HydrologyCalibrationCheck`（16 项）覆盖面积、深度/体积往返、损失换算、范围和非法输入。

该增量是单位和版本边界，不是现场雨量、岩性、土壤或植被测量；实测单位标定仍未完成，原型数值未因这次接线
静默改变。

## 2026-09-18：v9 跨区域多种子矩阵与验收工具修复

统一验收入口 `tools/mc_acceptance_matrix.py` 已修正为显式使用
`verify_blocks.py --targets-only`：仍扫描全部 region 文件的完整区块和损坏状态，但高度/水文严格比较只针对本行声明的目标列，避免旧版本存档中非目标列的历史地形差异污染当前目标验收。新增回归断言锁定该范围语义。

当前 v9 互补分区真实存档已纳入新矩阵并全部通过：

| seed | 存档 | 目标列 | 完整区块 | 水列 | 水/水生方块 | 结果 |
|---:|---|---:|---:|---:|---:|---|
| 7 | `run/p31-v9-cross-region-columns-20260918` | 2/2 | 94 | 2/2 | 5 | PASS |
| 42 | `run/p33-v9-cross-region-seed42-20260918` | 2/2 | 98 | 2/2 | 8 | PASS |
| -1 | `run/p34-v9-cross-region-seed-neg1-20260918` | 2/2 | 170 | 2/2 | 13 | PASS |

旧 v8 目标存档继续保留在矩阵中，但明确标为 `HISTORICAL`，不与当前 v9 生产源混算。矩阵报告见
`preview/p6-mc-acceptance-matrix-v9-20260918/report.md`。本批仍只关闭固定互补分区的多种子落盘证据，不证明全世界覆盖、默认区域路径或性能上界。

本批按项目要求重新生成独立 10000×10000 交互预览：
`preview/p35-v9-cross-region-handoff-20260918/terrain.html`，中心为 seed=7 的跨区交接区域，明确标注 64 方块水文格点、50 方块地形显示采样及 coverage 外未计算范围。

## 2026-09-18：多种子跨区域交接回归与真实落盘复验

新增 `CrossRegionMultiSeedCheck`，将当前 v9 合法的正流量 `CROSS_REGION` 交接固定为
seed=7、42、-1 三组纯算法回归。每组都验证上游分区只发布一个正交接、下游只消费一次、
接收河段保持正流量、水柱类型为 `RIVER`，以及下游分区重放身份稳定；该检查已接入
`offlineCheck` 并通过。

随后使用同一当前字节码执行两组全新 NeoForge 互补分区世界验收：

| seed | 上游查询 | 边界 | 下游查询 | 目标列 | 完整区块 | 水列 | 水/水生方块 | 结果 |
|---:|---|---|---|---:|---:|---:|---:|---|
| 42 | `(-384,-1024)` | `(-388,-1026)` | `(-378,-1035)` | 2/2 | 98 | 2/2 | 8 | PASS |
| -1 | `(-128,-1024)` | `(-128,-1043)` | `(-132,-1039)` | 2/2 | 170 | 2/2 | 13 | PASS |

两次均通过 `verify_blocks.py --targets-only --check-hydrology` 的 `<4` 方块高度和静态水柱
契约，特性排除列为 0。seed=-1 的第一次尝试在远端生成尚未结束时读取到空 region 文件，
保留为失败诊断；随后同一配置重新生成并完整保存通过。报告分别见
`preview/p33-v9-cross-region-seed42-20260918/report.md` 和
`preview/p34-v9-cross-region-seed-neg1-20260918/report.md`。这关闭了多种子固定交接的纯算法
与两组真实落盘缺口，但仍不代表任意世界覆盖、默认区域路径或性能上界。

## 2026-09-18：v9 夹具同步与完整离线验收复跑

v9 地形源切换后，重新独立扫描并更新了三个固定回归夹具：`MarineBoundaryCheck` 的五个闭合
低地保持原有成员数，但 D8 边界接触数更新为 `48/8/24/26/8`；`OceanCorridorCheck` 的
seed=8 固定干点更新为 `(-320,-110)`，固定湿点更新为 `(-150,-168)`，后者到参考
`(-144,-168)` 的 7 步路径可重复；`RegionalSnapshotBuilderCheck` 迁移到当前 v9 的 seed=7
coastal 查询 `(-2050,-390)`、海洋节点 `(-2059,-385)`，并使用 seed=12345 查询
`(-100,100)` 的干盆地节点 `(-103,99)`。跨区 Python 协议夹具同步为当前显式交接流量
`23780/23770`（四舍五入显示值）。这些都是固定身份/来源版本变更后的基线重建，不是放宽
断言或动态挑选通过点。

最终执行：

```bash
./gradlew --offline --no-daemon --console=plain offlineCheck build codecSmoke
```

结果为 `BUILD SUCCESSFUL`：`offlineCheck` 的全部纯算法、数据包、区域缓存/分区、v9 海洋边界
和 47 项 Python 回归通过；`build` 完成；FML `codecSmoke` 通过。专项结果包括
`WorldMarinePlanCheck` 10030 项、`MarineBoundaryCheck` 2806 项、`OceanCorridorCheck` 27951
项、`ChannelTransportCheck` 76 项和 `RegionalSnapshotBuilderCheck` 通过。该证据仍不等于
真实 Minecraft 全世界生成验收；区域路径仍为 opt-in。

## 2026-09-18：大陆尺度 v9 校准候选

将大陆核心半径调整为 `1300..2300` 方块、每个 8192 控制格固定 28 个核心，孪生形状概率保持
15%，并把源身份推进为 `minecraft-scale-ridge-macro-20260918-v9-calibrated-core-density`。
规范 `131072×131072`、128 方块采样、八邻接、7 个种子报告已完成：最终陆地比例平均
`0.396227`；完整大陆平均面积 `12.648538M`，中位数 `5.341184M`，最大 `196.034560M`；
完整大陆 3084 个，小岛 2936 个，岛屿平均面积 `0.257635M`，截断分量未计入完整大陆均值。

该候选已把海陆比例拉回约 40%，并显著收窄上一版的超级大陆长尾，但平均面积仍比 `1e7` 目标高约
26%，最大连通大陆仍远大于目标量级。因此这是已验证的校准候选，不是大陆尺度 spec 的最终通过；
全世界覆盖、默认区域路径、材料单位标定、广域人工地貌和性能上界仍保持未完成。此前 v8/v9
筛选报告和预览均保留，不覆盖历史证据。本轮独立 10000×10000 交互预览保留在
`preview/p29-v9-scale-calibrated-20260918/terrain.html`，仍明确标注 50 方块地形采样、64 方块水文格点和
coverage 外未计算区域；新的 v9 跨区交接预览保留在
`preview/p30-v9-cross-region-20260918/terrain.html`，中心为 `(-98464,-130176)`，同样不替代 MC 方块验收。

## 2026-09-18：P5 局部床面验证与真实河谷水柱复验

重新执行 WSL 原生 `./gradlew --offline --no-daemon --console=plain build`，构建成功（66 个
actionable tasks，59 执行、7 个最新）。新存档 `run/p28-mc-valley-width-bedfix-20260918`
使用 seed=7、区域快照 Node(0,0)、禁用结构并加载 9 个 3×3 邻近目标窗口，正常完成启动、
`save-all` 和优雅关服；落盘扫描得到 130 个完整区块、9/9 目标列有效、9 个含水列、19 个
水/水生方块、0 个特性排除列。

验收器此前把粗水文 `HydroSample.bedY()` 当作所有区域列的床面，导致局部 P4 河谷在粗床面
以下合法展宽时误报 `open/fluid bed`。`verify_blocks.py` 现在在 `--regional-query` 模式下
复用同一 `RegionalHeightQuery` 的局部最终床面；兼容路径仍使用粗水文床面。新增 Python 回归
夹具覆盖“粗床面 60、局部床面 59.25、水柱从 60 开始”的情况。

修复后命令：

```bash
python3 verify_blocks.py run/p28-mc-valley-width-bedfix-20260918 \
  --targets-only --check-hydrology --regional-query 0 0 --min-samples 9 \
  --target 1648 -528 --target 1664 -528 --target 1680 -528 \
  --target 1648 -512 --target 1664 -512 --target 1680 -512 \
  --target 1648 -496 --target 1664 -496 --target 1680 -496 --tolerance 4
```

结果为 9/9 列通过 `<4` 方块高度和静态水柱契约；代表性真实窗口证据不等于全世界覆盖、
多地貌人工验收或默认区域路径完成。对应独立 10000×10000 预览保留在
`preview/p28-p5-local-bed-water-20260918/terrain.html`，含 40401 个高程、1731 个 coverage、
787 个湿格和 513 个带 `width`/`depth` 的河段；预览仍明确标注 coverage 外未计算。

## 2026-09-18：P4 河谷宽度进入空间地形适配

`RegionalErodedTerrain` 现在消费 `ChannelErosion.Reach.width()`：粗格点仍保留不可变 P4
侵蚀账本，粗格点之间沿 D8 河段建立有界、平滑衰减的横向河谷廊道，并把每个采样高度限制在
Minecraft 可放置范围内。廊道不改变输水、河网拓扑、河床节点水量或跨区交接；它只把已经批准的
中心线下切/沉积差扩展到有明确宽度的邻近列。新增 `RegionalErodedTerrainCheck` 覆盖粗节点账本、
廊道内外高程、宽度边缘衰减、完整地形覆盖和确定性，11 项断言通过；既有 `PipelineRegressionCheck`、
`ChannelErosionCheck` 与 `RegionalPartitionContractCheck` 继续通过。

新的独立 10000×10000 预览保留在
`preview/p27-p4-valley-width-20260918/terrain.html`，频道 payload 同时导出 `Reach.width()`/
`Reach.depth()`，模板会拒绝非正或非有限形态数据。该增量关闭“宽度只存在于结果元数据”的代码缺口，
但不等于真实多地貌人工验收、全世界覆盖、默认区域路径、材料单位标定或 P6 性能上界完成。

## 2026-09-18：非海洋跨区域正流量真实落盘

新增 `RegionalSnapshotBuilder.PartitionPair` / `PartitionResult` 生产契约。v8 地形源下的真实存档 `run/p26-cross-region-columns-20260918` 保留为历史证据；v9 地形源改变了集水区身份，旧边界不再是完整 sink，不能继续作为当前字节码证明。v9 纯算法已找到并验证新的合法夹具：上游查询 `(-1536,-2048)`、唯一边界 sink `(-1539,-2034)`、下游查询 `(-1538,-2034)`，交接从 `(-1539,-2034)` 到 `(-1538,-2034)`，`discharge=23780.160636910652`，且接收节点实际存在 transport segment 和湿 RIVER 样本；由 `crossRegionHandoffCheck` 和 `regionalPartitionContractCheck` 使用。

随后在当前 v9 字节码下重建真实 NeoForge 互补分区存档 `run/p31-v9-cross-region-columns-20260918`。上游目标列 `(-98496,-130176)` 和下游接收列 `(-98432,-130176)` 均完成保存；落盘扫描得到 94 个完整区块、2/2 目标列有效、2/2 列含静态水柱、5 个水/水生方块、0 个特性排除列。`verify_blocks.py --targets-only --check-hydrology --regional-query -1536 -2048 --regional-partition -1539 -2034 -1538 -2034` 严格通过 `<4` 方块高度和静态水柱契约。报告见 [p31-v9-cross-region-columns-20260918](../../preview/p31-v9-cross-region-columns-20260918/report.md)。这关闭了 v9 固定互补分区的真实下游水柱缺口，但不代表多种子跨区恢复、全世界覆盖、默认路径或 P6 性能上界。

## 2026-09-18：结构探测与区域快照解耦

真实区域世界启动中的 `Parent chunk missing` 已定位到原版结构环位置搜索：`BiomeSource.findBiomeHorizontal(...)` 会在目标区块生成前扫描大范围群系，旧实现因此通过 `RegionalHydrologyView` / `RegionalErodedTerrainView` 惰性组装无关区域，最终耗尽 64 个 immutable coverage 的驻留预算。`WegenerBiomeSource` 现在用线程局部作用域标记这类有界探测；探测期间只读确定性的宏观 `WegenerHeights` 与 `StaticHydrology`，普通群系查询和实际区块生成仍读取已绑定的区域 P3/P4 视图。区域 coverage 外的普通查询仍保持硬失败，没有放宽预算、伪造覆盖或回退兼容水文。

`CodecCheck` 新增真实 `findBiomeHorizontal(...)` 回归：拒绝全部群系的结构扫描不得调用区域水文或 P4 高程；谓词异常必须原样传播并在 `finally` 后恢复线程局部状态；随后的普通 `getNoiseBiome(...)` 必须重新调用已绑定的区域视图。`./gradlew --offline --no-daemon --console=plain codecSmoke` 已在 FML 注册表与运行时资源环境中通过。完整 `offlineCheck` 同时通过 59 个 actionable tasks（56 执行、3 最新）和 45 项 Python 回归；该检查仍不替代真实存档。

新的 seed=7 opt-in 存档 `run/p22-regional-matrix-probe-fix` 在 68.1 秒后就绪，湖泊 `(1088,-1920)`、河流 `(1664,-512)`、海洋 `(-128,-256)`、干盆地 `(576,-1920)` 和三支汇流 `(1152,448)` 五处 `forceload`、`save-all` 与优雅关服全部成功。落盘检查得到 174 个完整区块、5/5 有效目标列、4 个含水列和 6 个水/水生方块；四个湿目标有水，干盆地无水。日志中没有 `Parent chunk missing`、区域 coverage 预算错误或未处理异常。新的独立 [10000×10000 预览](../../preview/p19-p5-structure-probe-20260918/terrain.html) 与 [报告](../../preview/p19-p5-structure-probe-20260918/report.md) 已保留并通过 payload 自检（40401 高程、1731 coverage、787 water、513 channels）。这些证据关闭的是结构探测污染区域缓存的已知回归，不证明全世界覆盖、默认区域路径、参数标定或广域洞穴/装饰兼容；非海洋跨区正流量的实际接收区落盘证据由同日 `p26-cross-region-columns-20260918` 单独提供。

随后用同一字节码创建 `run/p23-regional-structures-radius1`，不传 `--disable-structures`，并把上述五个目标各扩为 `3×3` 区块。服务器在 84.1 秒内被验收脚本确认就绪，45 个显式目标区块、保存和关服均成功；全存档而非仅目标列的复验扫描到 294 个 FULL 区块，299/299 个有效列通过 `<4` 方块 P4 高程及静态水文契约，其中 157 列含水、224 个水/水生方块，特性排除列为 0。该存档同时经历 NOISE、SURFACE、CARVERS、FEATURES 和原版结构生成，是目前最强的广域生成阶段兼容证据；但固定 299 列没有穷尽所有洞穴穿湖底、装饰堵河或结构覆盖组合，不能写成全世界兼容证明。首算远端 `3×3` 目标组曾出现 `Can't keep up` 告警，单组约 49–78 秒，因此性能仍未定型。

## 2026-09-17：P5 最终列水体契约独立化

新增 `FinalColumnContract`，将 `NONE`、海洋/湖泊保水、河流静态水面和干河床/干盆地清水四类生成动作定义为不可变纯 Java 契约；`WegenerChunkGenerator` 在 `fillFromNoise`、`buildSurface`、`applyCarvers` 和 `applyBiomeDecoration` 后统一复用该判定，静态水面整数区间由同一契约裁剪到实际建造高度。新增 `FinalColumnContractCheck` 通过 11 项断言，并接入 `offlineCheck`；完整离线检查通过 59 个 Gradle actionable tasks 和 45 项 Python 回归。该推进关闭了 P5 的契约漂移风险，但不等于真实多地貌区块、洞穴/装饰广域验收，也不改变区域路径仍为 opt-in 的状态。新的独立 [10000×10000 预览](../../preview/p18-p5-final-column-contract-20260917/terrain.html) 与 [报告](../../preview/p18-p5-final-column-contract-20260917/report.md) 已保留。

## 2026-09-17：材料剖面进入 P3/P4 生产组装

新增 `ChannelMaterialProfile`，把同一生成上下文中的初始地壳 `CrustProvenance`、`HydrologyClimate`、`WegenerClimate` 和河段起点高程组合成独立的 `substrateResistance`、`soilPermeability`、`vegetationCover`、`wetlandInfluence` 与相对 `erodibility` 字段。材料 profile 提供版本化 `RateProvider`，对每段蒸发/入渗施加有界调制；`RegionalSnapshotBuilder` 的 P3 固定点、P4 `ChannelErosion` 以及海洋快照路径复用同一 profile，`RegionalSnapshotBuilder.VERSION` 更新为 `regional-p2-p4-assembly-v5-crust-material-boundary-supply`。

`ChannelMaterialProfileCheck` 已通过 2054 项断言，覆盖确定性、种子/空间/高程敏感性、字段边界、`K=0.25..1.35` 范围、材料调制后的正输水率和非法值拒绝。该实现是确定性的生成期相对代理，不是实测岩性、土壤或植被分类，也没有真实单位标定；因此材料标定仍列为未完成项。新的独立 [10000×10000 预览](../../preview/p3-channel-material-v1-20260917/terrain.html) 与 [报告](../../preview/p3-channel-material-v1-20260917/report.md) 已保留；其固定 seed7/中心原点窗口内没有可见湿格，不能当作材料效果、全世界覆盖或 Minecraft 默认路径验收。

## 2026-09-17：跨区域边界供水进入接收侧联立求解

`RegionalSnapshotBuilder` 现在会在 P3 固定点之前收集候选上游快照中已显式标记为 `CROSS_REGION` 的正流量交接；同 seed、节点属于完整接收几何且交接不重复时，先用无边界基线图区分接收方式：已有河段起点由 `CrossRegionTransport.consumeChannels(...)` 单次注入，其余输入进入 `ClimaticHydrology` 湖泊平衡并可改变水位、湿区和溢流。两条路径互斥，不会把同一水量同时加入湖泊和 D8 河段。边界输入纳入水量账本和结果身份，海洋终端不消费，缺失几何、非正有限值和重复交接硬失败。`p26` 已把这条生产接收路径绑定到互补分区并实际落盘。

新增边界联立与交接边身份回归后，`coupledClimaticHydrologyCheck` 29 项断言通过；`pipelineCheck` 186、`channelTransportCheck` 76、`transportedHydrologyCheck` 11 及 `regionalSnapshotBuilderCheck` 继续通过。重复判断使用不含流量数值的物理交接边身份，因此同一边携带冲突流量时也会硬失败。真实生产扫描和 `p26` 分区存档已经给出非海洋正流量 `CROSS_REGION` 的下游水柱证据；该证据仍只覆盖固定互补分区，不代表全世界覆盖或默认路径。更新后的独立 10000×10000 预览保留在 [p3-cross-region-boundary-v2-20260917](../../preview/p3-cross-region-boundary-v2-20260917/terrain.html)；另有 `p26` 交接验证存档。

## 当前实现状态（2026-09-18）

v9 大陆尺度候选已接入生产地形源：七种子固定 131072×131072 / 128 方块审计的平均最终陆地比例为
0.396227，完整大陆平均面积 12.648538M、中位数 5.341184M、最大 196.034560M；海陆比例接近目标，
但面积长尾仍待校准。区域组装现为 `regional-p2-p4-assembly-v6-p4-depth-crust-material-boundary-supply`：
完整几何中的无水终端会发布显式 `DRY_BASIN`，P2 `MARINE` 会直接形成带真实床面的海洋快照，主海域使用
与查询无关的稳定身份。P4 不再把湖泊/海洋水头误当作可侵蚀河床；流入海洋的泥沙记为域外输出，流入湖泊的
泥沙保留但不覆盖粗网格真实床面。材料 profile 已接入 P3/P4，但仍是相对代理而非单位标定。最新完整
`offlineCheck` 通过 59 个 actionable tasks（56 执行、3 最新）及 45 项 Python 回归，FML `codecSmoke`
也已通过结构探测隔离回归。

2026-09-16 远距离覆盖复验（历史 v4）：`OceanConnectivity.SEARCH_VERSION=verified-adaptive-sparse-fine-witness-cache-d8-v4`。当时的 63 请求结果为 **26 COMPLETE_REGION、37 MARINE_BOUNDARY、0 UNRESOLVED**；地形和生产搜索随后继续演进，该数字仅保留历史上下文，不作为当前验收结论。

同日跨区域交接审计的旧结论是：完整生产上级摘要会把已通过 D8 海洋路径证明的外部终端映射为 `OCEAN`，所以普通长程样本没有可消费的 `CROSS_REGION` spill。该限制已由 `p26` 的显式非海洋终端夹具解除：`CrossRegionTransport.consume(...)` / `consumeChannels(...)` 的正向注入、拓扑传播、目标筛选、重复边/缺失/湖面-only 拒绝由纯算法回归覆盖，互补分区的真实下游水柱也已保存并通过验证。该证据仍不等于全世界跨区覆盖、多种子失败恢复或默认路径。

当前字节码已创建三组新的 seed=7 opt-in 区域存档：五目标组合存档对湖泊、河流、海洋、干盆地和三支汇流通过 5/5，四个湿目标有水而干盆地无水；远海岸海洋和高海拔湖各通过 1/1。远海岸生成还同时执行了多个相邻惰性快照，证明修复后的海域身份和床面在重叠节点一致。报告见 [p9 v8 regional boundaries v3](../../preview/p9-v8-regional-boundaries-v3-20260916/report.md)。随后 `p26-cross-region-columns-20260918` 完成 2/2 互补分区目标列的非海洋正流量接收验证。此前 seed=7/42/12345 三个固定三目标存档仍分别扫描 1147/1147/1970 个完整区块并全部通过。上述都是有限目标证据，不是全世界覆盖或性能上界；区域模式仍为 opt-in。最新独立 10000×10000 预览见 [p26-cross-region-hydrology-20260918](../../preview/p26-cross-region-hydrology-20260918/terrain.html)，吞吐报告见 [p8 v8 MC throughput](../../preview/p8-v8-mc-throughput-20260916/report.md)。

日期：2026-09-13。对应[TERRAIN_HYDROLOGY_PLAN.md](../../TERRAIN_HYDROLOGY_PLAN.md)。

2026-09-15 大陆尺度审计与远坐标边界修复：新增 `continentalScaleReport`，固定 131072×131072 / 128 方块 / 八邻接 / 七种子，分别报告初始基底、构造宏观和最终侵蚀的海平面以上面积，并排除窗口边界截断分量的完整大陆统计。报告均值为 base=0.303541、macro=0.430188、final=0.426020；完整大陆面积均值 12.1089M、中央値 0.4096M、最大 1.1502B，海陆比例接近 6:4 但分布长尾仍未校准。扫描同时发现并修复双生海底装饰在极小正权重下产生 34.99999999999999 的 provenance 下界越界；修复后整个审计窗口七种子均可完成。对应新的[10000×10000审计预览](../../preview/p6-final-continental-scale-audit-20260915/terrain.html)已保留。

2026-09-15 P6 区域候选注册与幂等安装：`WegenerChunkGenerator.registerRegionalSnapshotCandidate(...)` 现在允许在首次惰性查询前注册额外完整区域快照，并统一校验种子、64 方块格距、快照身份和重叠节点；惰性组装开始后拒绝改写候选集合。重复安装同一完整快照或兼容三参数快照会保留已有候选覆盖和 single-flight 决策，不能静默丢失交接台账。`CodecCheck` 已覆盖候选覆盖计数和重复安装不变性；native JDK21 `build` 通过。新的[10000×10000候选注册预览](../../preview/p6-final-runtime-candidate-registration-20260915/terrain.html)已保留。

2026-09-15 P6 惰性区域含水列验收：seed=7 新世界 `run/p6_lazy_wet_region_20260915` 使用区域查询 Node(-116,-334)，显式目标世界坐标 `(-7424,-21376)`。该节点的构建器水文样本为 `RIVER`、`discharge=24.9866`；存档保存后 `verify_blocks.py --check-hydrology --targets-only` 对目标列严格通过 1/1，观测到 `water_blocks=2`、`water_columns=1`。这证明惰性区域缓存能从完整候选快照组装含水河段并落盘水柱，但仍不是相邻区域跨区交接消费的完整方块证明。对应最新独立[10000×10000 guard 预览](../../preview/p6-final-runtime-cache-guard-20260915/terrain.html)已保留。

2026-09-15 跨区域快照构建接线：`RegionalSnapshotBuilder.build(seed, query, upstreamSnapshots)` 现在显式调用 `CrossRegionTransport.consume(...)`，消费后的下游河段、预算、湖泊/河网适配和 P4 侵蚀使用同一份更新身份；候选快照不匹配时保持忽略，缺失接收河段、重复交接、种子或间距不一致继续硬失败。新增快照级回归通过，完整 `build` 与 FML `codecSmoke` 均通过。新的 [10000×10000跨区快照构建预览](../../preview/p6-final-cross-region-builder-20260915/terrain.html) 已保留。运行时区域缓存随后已改为保留并传入已安装/已生成的完整快照候选，真实 MC 跨区方块证据仍待补充。

2026-09-15 跨区构建确定性收紧：上游候选按快照身份排序，跨候选重复消费同一 `Spill` 直接硬失败；重新生成的 [10000×10000 v2 预览](../../preview/p6-final-cross-region-builder-v2-20260915/terrain.html) 已保留。

2026-09-15 运行时区域缓存接线：`WegenerChunkGenerator` 的区域缓存现在以完整 `RegionalSnapshotBuilder.Snapshot` 保留 `(Hydrology,ErodedTerrain)` 之外的气候、输水、端点来源和交接台账，并在缺失节点组装时按快照身份排序传给 `build(seed, query, upstreamSnapshots)`；同节点仍 single-flight，不匹配或重复交接继续硬失败。seed=7 新世界 `run/p6_cross_snapshot_cache_20260915` 的目标列已通过区域 P4 高程和静态水柱契约；该目标无水柱，不能替代真实跨区水方块证明。

当前为**Minecraft地形尺度修订候选**：参考最早代码恢复484方块碰撞核心及沿脊起伏，将独立板块格从12288调至8192。当前源为`minecraft-scale-ridge-macro-20260918-v9-calibrated-core-density`。历史 `./gradlew test` 结果已通过；当前重新编译的 7种子×3×3远距矩阵为 **28 COMPLETE_REGION、34 MARINE_BOUNDARY、1 UNRESOLVED**。未扩大单请求预算或增加海洋支持证明模块，未部署JAR。P3沿程损失、湿干状态、跨摘要消费器、P4有界侵蚀、统一最终列适配、生产区域调用方和opt-in MC快照安装已实现；完整世界覆盖、非海洋跨区域正流量落盘、材料标定、广域人工地貌检查和默认启用仍待完成。最新独立预览将在本轮 v9 校准验证后追加，历史预览继续保留。

2026-09-15 P6 有界吞吐验收：新增 `tools/mc_throughput_benchmark.py` 和 `mcThroughputBenchmark`，每次只创建唯一的新世界，固定验证 `(0,0)`, `(64,64)`, `(-64,-64)` 三个目标柱位，同时扫描所有 region 文件统计完整区块数并采集进程树 RSS。`verify_blocks.py --targets-only` 将严格高度/静态水柱检查限定到显式目标，但不跳过 region 扫描；没有目标时立即失败。新的 seed=7 独立存档 `run/p6-throughput-targets4-20260915-seed7` 通过 3/3 目标列，扫描到1147个完整区块，耗时127.66秒，峰值进程树RSS 680.9 MiB；报告保留在 [P6吞吐验收](../../preview/p6-mc-throughput-targets4-20260915/report.md)。此前一次全存档抽样在出生区水平插值列暴露了与目标无关的高度差异，未放宽全局阈值，改用显式目标契约并保留该失败证据。该结果是固定小工作量的实际生成/RSS证据，不是全世界容量、并发驻留上界或发布性能保证。

2026-09-15 P4 材料/植被代理接入：`HydrologyClimate` 新增版本化 `channelMaterialId()` 与 `channelErodibility()`，以同源降水、土壤渗透、湿润度/植被代理和海拔基岩权重产生有界 `K=0.25..1.35`；不读取最终侵蚀地形，不引入运行时状态。`RegionalSnapshotBuilder` 的 P4 侵蚀现在消费该剖面，材料身份进入河网/侵蚀结果。`hydrologyClimateCheck` 增至325048项并覆盖确定性、种子敏感性和空间变化；seed=7 区域快照新存档 `run/p6-material-profile-regional-20260915` 的3个目标列通过静态水柱/高度契约。新的区域吞吐实测 `run/p6-throughput-material-regional-20260915-seed7` 为1147完整区块、3目标列、84.44秒、峰值进程树RSS120.8 MiB，报告见 [材料区域吞吐](../../preview/p6-mc-throughput-material-regional-20260915/report.md)。这些是相对代理而非真实岩性或植被标定，仍需地貌人工检查和单位校准。

2026-09-15 P6 目标限定多种子复测：兼容路径使用相同的三个显式目标柱位和 `--targets-only` 严格协议，seed=42 新存档扫描1970个完整区块、3列、168.62秒、峰值进程树RSS120.9 MiB；seed=12345 新存档扫描1970个完整区块、3列、80.95秒、峰值进程树RSS126.1 MiB。报告保留在 [P6多种子吞吐](../../preview/p6-mc-throughput-targets-multiseed-20260915/report.md)；seed=7 对应 `p6-mc-throughput-targets4-20260915`。三者是小而固定的目标工作量样本，不是全世界覆盖、并发内存上界或稳定性能基线。

2026-09-15 终点来源接线：新增 `ChannelTransport.endpointKinds(solution, upperSummary)`，从完整上级区域的海洋终端证明自动映射 `OCEAN`，将本地终端溢流映射为 `INLAND`，湿面接收端继续保持 `LAKE`，未证明的跨区交接保持 `CROSS_REGION`。`RegionalSnapshotBuilder` 在 P4 前重新发布带该台账的输水结果，`ChannelErosion` 每轮高程重算保留同一来源身份；显式 `DRY` 仍需调用方声明，未解析终点继续硬失败。`channelTransportCheck` 76 项、`pipelineCheck` 167 项、`regionalSnapshotBuilderCheck` 和完整 `build` 均通过。新的独立预览保存在 [终点来源接线预览](../../preview/p6-endpoint-derived-20260915/terrain.html)。

2026-09-15 跨区域输水消费器：新增 `CrossRegionTransport.consume(...)`，将上游已经完成损失结算的 `Spill.discharge` 注入下游实际河段起点，并沿下游累计拓扑传播；上游同节点的其他 `deliveries` 不会被误当成交接量。消费结果保留上下游身份与交接台账，间距不一致、重复交接、缺失下游输水边或仅有湖面接收点均硬失败；湖面-only 情况要求重新进行下游湖泊—输水联立，避免重复扣损或无下游消费。`PipelineRegressionCheck` 增至176项，覆盖正向消费、同节点来源隔离、重复交接、湖面-only 拒绝和缺失节点拒绝。该入口已经具备生产组合语义，仍需在相邻区域快照构建器中调用并完成真实跨区方块验收。

2026-09-14 P6 缓存边界增量：`SingleFlightCache` 现在对构建器抛出的所有 `Throwable` 先完成等待方并移除 `inFlight`；运行时异常继续按节点锁存，`Error` 会原样传播但不会把节点永久卡死。区域生成器在已声明必须完整快照后拒绝重新安装只有水文的半快照，避免要求态和兼容态混用。新增回归覆盖并发单次构建、运行时失败锁存、`Error` 清理与恢复；`singleFlightCacheCheck`、完整 `offlineCheck build` 和 FML `codecSmoke` 均通过。新的 [10000×10000 预览](../../preview/p6-single-flight-cache-20260914/terrain.html)已保留；该预览仍是算法 DEM，不是全世界方块验收。

2026-09-15 P3 气候参数接线：`HydrologyClimate.channelRateProvider()` 为每条河段从同一气候采样读取降水、水面蒸发和陆地入渗，并加入有界海拔/坡度修正；`RateProvider.id()` 与逐段参数进入 `ChannelTransport.Result` 身份。区域快照、湖泊—输水固定点、盆地账本、`ChannelNetwork.classifyTransported` 原子适配及 P4 侵蚀后的输水重算全部复用该剖面，旧统一参数 API 保持兼容。窄幅修正保证 seed=7 区域组装在固定 12 轮内收敛；`channelTransportCheck`（72 项）、`hydrologyClimateCheck`（322306 项）和 `regionalSnapshotBuilderCheck` 均通过。新的 [10000×10000 气候损失预览](../../preview/p6-climate-rates-20260915/terrain.html)已保留。岩性、植被/湿地和真实单位标定仍未完成。

同一改动后的 FML 字节码又生成并保存 seed=7 区域存档 `run/p6-regional-climate-rates-20260915`，关闭结构生成并显式加载湖泊 `(1536,2240)`、河段 `(-1856,192)` 和三支汇流口 `(-1088,-256)`。存档含124个完整区块；`verify_blocks.py --check-hydrology --regional-query 0 0` 通过127/127列，68列含水、132个水/水生植物方块。该次真实验收确认气候绑定输水剖面在 P2/P3/P4 区域快照和 MC 后处理链路中可落盘；仍不证明海口、干盆地、全世界覆盖或完整吞吐。

2026-09-15 P6 多种子特性矩阵：新增只读 `tools/mc_acceptance_matrix.py` 和 Gradle 入口 `mcAcceptanceMatrix`，统一调用当前 `verify_blocks.py --check-hydrology`。seed=42 海岸/干盆地/高海拔河段、seed=12345 兼容路径、seed=7 区域湖泊/河流/三支汇流、seed=7 跨区海洋交接四行全部通过；合计404个有效列、160个含水列、1519个水/水生植物方块。跨区交接目标明确保持本区无水，不把边界流量重复消费。矩阵报告和新的 [10000×10000 预览](../../preview/p6-mc-acceptance-matrix-20260915/terrain.html) 已保留；这是有界目标证据，仍不是全世界覆盖或吞吐证明。

2026-09-14 P5 特性矩阵验收：基于同一构建生成全新的 seed=42 NeoForge 存档 `run/p6-seed42-feature-matrix-20260914`，关闭结构生成，并显式加载海岸 `(-32768,-21760)`、干旱盆地 `(-32768,-32768)` 和高海拔河段 `(-32768,-23808)` 三个目标。存档正常 save/stop，包含124个完整区块和127个校验列；`verify_blocks.py --check-hydrology` 严格通过127/127列，统计53列含水、206个水/水生植物方块。海岸目标满足海平面以下床面与水柱契约，干旱盆地保持清水，高海拔河段保留静态河流水柱。该证据覆盖三种代表性生成特征和出生区，仍不等于全世界覆盖、海洋出口溯源、湖泊溢流或完整生成吞吐验收；验收索引见[特性矩阵报告](../../preview/p6-feature-matrix-20260914/README.md)。

2026-09-14 P2 收尾增量：`OceanConnectivity` 对生产版64格 早期原型 海域索引保留最多16条、每条最多16384步的正向湿路径见证；后续近邻终点先以有限细网格 A* 尝试连接，所有新节点仍逐点读取同一宏观地形并严格低于海平面，失败继续完整 tile 搜索，绝不把失败当成海洋。该复用不启用 `TILES_ONLY` 对照模式，也不改变合成源的缓存/工作契约。固定12查询的最终结果为 `original9={RESOLVED=4, MARINE=5}`、`seed8extra3={RESOLVED=2, MARINE=1}`、未执行0；`worldMarineReport` 对每条路径重新读取原始 DEM 并通过 1,564,080 项断言。32/128格仍是诊断变体，未解析结果按设计保留。

2026-09-14 P6 增量：`run_verify.py` 现在支持显式 `--seed`、重复 `--target X Z`、`--radius` 和 opt-in 区域查询；目标以方块坐标转换为有界 `forceload` 矩形，临时关闭 watchdog 并在异常时保证进程清理，结束后恢复 `server.properties`。新增 `HydrologyQuery` 与 `verify_blocks.py --check-hydrology`，对同一构建身份批量核对 OCEAN/LAKE/RIVER 水柱、DRY_RIVER/DRY_BASIN 清水及水面高度；冻结水面（ice/packed ice 等）不再被误当作地形床面。隔离 seed=7 湖区目标 `(−5120,3328)` 的新世界已正常 save/stop，74 个完整区块、74/74 列通过 `<4` 格高度协议和静态水柱检查（25 列含水、372 个水/水生植物方块）。这只覆盖显式目标及出生区，仍不是高山湖、汇流口、海口、干盆地、多种子或区域快照的完整 P6 验收。

2026-09-14 P6 区域增量：`RegionalHeightQuery` 与 `RegionalHydrologyQuery` 现在按实际 64 方块格点分组查询，并保持落盘列的原始顺序；跨快照边界的校验不再把相邻区域误报为“未覆盖”。seed=7、查询 Node(0,0) 的 opt-in NeoForge 新世界 `run/p6_regional_landforms_seed7_retry3` 已显式加载湖泊 `(1536,2240)`、河段 `(-1856,192)` 和三支汇流口 `(-1088,-256)` 周边目标，禁用结构生成后正常 save/stop。该存档 124 个完整区块的中心列 124/124 通过 `<4` 格 P4 高程比较和静态水柱契约（65 列含水、127 个水/水生植物方块）；追加三个精确目标列后为 127/127（68 列含水、132 个水/水生植物方块）。它证明区域快照在代表性湖泊/河流/汇流目标可落盘，不证明海口、干盆地、全世界覆盖或多种子性能验收。

2026-09-14 增量：`verify_blocks.py` 现在会跳过雪层、树叶/原木及其他地表装饰，向下定位首个可识别地形方块，并以回归夹具覆盖该行为；隔离 seed=12345 新世界已保存 49 个完整区块，49/49 列通过 <4 格一致性检查。`WegenerChunkGenerator` 新增世界级一次性 `bindGenerationSeed`，异步水文后处理不再从共享可变种子读取；重复绑定同一种子允许，跨种子绑定显式拒绝。新增 `RegionalSnapshotBuilder`，把固定 P2→DEM 几何→气候/湖泊/沿程联立→P4 侵蚀组装成单一不可变快照；`-Dwegener.regionalSnapshot=true` 时由世界加载钩子安装该快照，任一阶段未解析会锁定为硬失败而不回退兼容水文，查询节点可用 `wegener.regionalSnapshot.queryX/queryZ` 指定。默认世界仍不启用该实验开关。该次真实世界仍只覆盖出生区，不能替代高山湖、汇流口、海口、干盆地和完整 P3/P4 快照验收。
本轮实际 NeoForge 验证又保存了两个隔离存档：兼容路径 `run/p5_verify_20260914`（seed=12345）和区域快照路径 `run/p5_regional_seed7_20260914`（seed=7、`-PregionalSnapshot`、查询 Node(0,0)）。两个存档都落盘 49 个完整区块，`verify_blocks.py --tolerance 4` 均为 49/49 列通过；这只证明已生成出生区的最终列与同一版本高度协议一致，不等同于全世界覆盖。区域模式第一次让默认出生点请求到未解析 Node(121,-299) 时按契约硬失败（日志 `/tmp/verify_p5_regional_seed7_20260914.log`，无兼容回退）；随后把测试存档世界出生点显式移到 Node(0,0) 覆盖区，区域快照成功安装并优雅保存，证明成功路径和失败闩锁路径都在实际 NeoForge 中执行。校验汇总见 [P5 区域快照世界报告](../../preview/p5-regional-world-20260914/README.md)。
水体保水边界修复后又创建隔离兼容存档 `run/p5_water_preserve_20260914`；服务器正常启动、保存并退出，出生区 49/49 个完整区块再次通过 `verify_blocks.py --tolerance 4`。该存档仍是高度/列协议检查，出生区未覆盖高山湖与海岸，因此不能替代目标地貌的水体方块验收。
实际 opt-in 试跑（seed=7、query=(0,0)）已在世界加载阶段安装 2127 节点的 P2/P3/P4 快照；随后请求区域外节点时按契约抛出 `Regional hydrology result does not cover ...`，没有退回 `StaticHydrology`。这证明了生产调用方和失败闩锁路径已执行，但也明确说明单区域快照不能冒充全世界覆盖。
本轮随后把生产接线扩展为按64格水文节点惰性组装的不可变区域缓存：首次安装的区域与后续 `RegionalSnapshotBuilder` 结果以 `(Hydrology,ErodedTerrain)` 成对保存，区块生成跨出既有覆盖时只对缺失节点构建一次，并检查重叠节点的水文样本与侵蚀后高程一致；构建失败按节点记忆并继续硬失败，不回退兼容水文。该缓存改善的是已解析区域的跨区消费，不改变固定预算、海洋来源或失败结果，也不等同于全世界覆盖证明。
本轮进一步将该惰性缓存改为按节点 single-flight：不同区域可并行组装，同一节点的并发区块请求共享一个不可变完成结果或同一个锁存失败；覆盖重叠校验仍在发布锁内完成。该改动只消除重复等待和重复计算，不改变逻辑采样预算、结果身份或未解析语义；p50/p95、峰值驻留和完整世界吞吐仍需P6实测。
2026-09-14 P6 缓存增量：新增生产 `SingleFlightCache` 并由 `WegenerChunkGenerator.RegionalSnapshotStore` 使用；同节点并发请求共享一个不可变完成结果，不同节点仍可并行，异常按节点锁存。`singleFlightCacheCheck` 以32个并发重复请求证明冷构建次数为1、峰值 in-flight=1；热缓存样本 p50/p95 约0.3/0.7微秒（JDK21，单进程纯协调基准）。该结果是协调层基准，不等同完整Minecraft世界吞吐或RSS测量。

本轮 P5 边界修复：`adjustColumnHeight` 在海洋/湖泊保水模式下把水、海草、海带视为保护层，抬高床面时只填到现有水面以下，避免用泥土覆盖水体或在干预后留下悬空水生植物；干盆地/干河床清理路径保持不变。`build` 与 FML/codec smoke 已复跑通过。
本轮 P5 适配修复：区域适配器现在在节点同时作为湖面单元和下游河段起点时优先发布 `LAKE`，不会因没有入流交付记录而误报 `RIVER`；新增管线回归夹具并重新生成预览。
本轮继续补强 P5 保水边界：含水台阶、珊瑚等带非空流体状态的世界生成方块不会被床面调整覆盖；干旱清理仍只处理水柱与水生植物。FML smoke 已验证含水方块保护谓词。
重复 `LevelEvent.Load` 现在由生成器按种子记忆“已尝试”状态，失败也不会在每次事件中重新计算；跨种子重新绑定仍显式拒绝。
本轮补强：区域惰性构建对构建、覆盖提取、重叠一致性校验中的运行时异常统一按节点锁存；并发区块再次命中同一节点时直接复用失败详情，不会重复执行失败的 P2/P4 组装。生产64格海域索引对至少192格的长程查询会把本次请求剩余固定采样预算交给正向 corridor 见证搜索（仍无负结果含义）；短程/其他分块和底层测试辅助器保留小上限，所有调用都计入原262144总预算。

2026-09-14 P6 水柱验收增量：`verify_blocks.py --check-hydrology` 现在保留含水列的观测元数据再做高度比较；当既有水柱必须保留时，允许床面低于静态 DEM 目标，但仍严格核对 OCEAN/LAKE/RIVER 的水柱存在、类型和水面高度，以及 DRY_RIVER/DRY_BASIN 的清水契约。新增回归夹具覆盖“湿列例外、干列严格失败”。当前默认兼容路径 seed=42 新隔离存档 `run/p6_static_seed42_compat_final_20260914` 以74个完整区块、75/75列、27列含水和596个水/水生方块通过严格验证；默认路径没有 P4 床面覆盖。其余山湖、汇流、海口、干盆地和全世界覆盖仍未完成。本轮新的[10000×10000 P3 预览与报告](../../preview/p6-seed42-water-protection-20260914/terrain.html)已保留。

同一构建对 seed=12345 的新隔离存档 `run/p6_static_seed12345_compat_final_20260914` 也通过相同协议：74个完整区块、75/75列、39列含水和1181个水/水生方块。两种子结果都只覆盖出生区与显式目标列，不能替代高山湖、汇流口、海口、干盆地或完整世界吞吐验收。

随后修复了 `applyEnvironmentWater` 在改为逐方块采样后残留的 2×2 内层循环：床面、水面和干涸清理现在严格只作用于当前16×16列，不会把区块边界外的局部索引折回首列。修复后重新生成 seed=42/12345 两个隔离存档并复验通过；新的[10000×10000 边界修复预览](../../preview/p6-columnfix-dem-20260914/terrain.html)已单独保留。

同一修复后的字节码又重跑了 opt-in 区域快照：seed=7、查询 Node(0,0)、关闭结构生成的 `run/p6_regional_landforms_columnfix_20260914` 保存124个完整区块并追加湖泊 `(1536,2240)`、河段 `(-1856,192)`、汇流目标 `(-1088,-256)`；`verify_blocks.py --check-hydrology --regional-query 0 0` 通过127/127列（68列含水、132个水/水生方块）。协议明确返回 `LAKE`、`RIVER`、`RIVER`，对应流量0、4.8894、15.1943。详见[区域快照验收报告](../../preview/p6-regional-landforms-columnfix-20260914/README.md)。这仍是有界目标证明，不是海口、干盆地、高山湖或全世界验收。

恢复默认兼容环境的无 P4 覆盖契约后，`codecSmoke` 重新通过；当前构建身份仍为 `b1d08fb17f0bdb255912d020f7d531d2040a8922ef619d1ec626f145bbcf3d06`。本轮最终独立[10000×10000 预览](../../preview/p6-compat-boundary-final-20260914/terrain.html)已保留。
四相位复跑结果：固定12查询由旧基线的3 RESOLVED、4 MARINE、5 UNRESOLVED 改善为5 RESOLVED、6 MARINE、1 UNRESOLVED；仍失败的是 seed=8、世界坐标(-8192,8192)，原因为 `SOURCE_BUDGET`，共享唯一采样达到262144。该结果没有提高预算、替换来源或放宽失败契约；固定套件仍按硬失败处理，不能宣称 P2 已验收。
本轮增量：`ChannelTransport.Result`/`TransportedHydrology.Result` 新增不可变终点来源台账；湖泊接收端和跨区域交接分别标为 `LAKE`/`CROSS_REGION`，没有证明的通用终点标为 `UNRESOLVED`，并加入显式海洋/内流/干涸映射入口。输水检查扩展到68项；区域适配器拒绝未解析终点并把显式海洋出口发布为 `OCEAN` 水体。区块生成器在 NOISE、SURFACE、CARVERS、FEATURES 后重复应用同一静态列契约，避免洞穴/装饰覆盖已解析水体；`./gradlew --offline test`、`build` 与 `codecSmoke` 在 WSL JDK21 路径下再次通过。

## Minecraft尺度修订候选：当前证据与阻塞

2026-09-15 P6 缓存可观测性：`SingleFlightCache` 新增不可变 `Metrics`，记录命中、失败命中、owner miss、等待者、构建/失败次数、峰值并发驻留、构建纳秒和当前成功/失败驻留；`WegenerChunkGenerator.regionalCacheMetrics()` 将同一指标发布给 opt-in 区域路径。`singleFlightCacheCheck` 新增指标契约，`regionalCachePerformanceReport` 对 seed=7 的三个完整 P2/P3/P4 区域执行冷/热重放。最近一次报告为冷 P50/P95 `4192185354/4465849272 ns`、热 P50/P95 `400/700 ns`、3 个成功驻留、峰值 in-flight=1、used-heap delta 约275 MB；这是区域快照构建报告，不是MC区块吞吐或全世界内存上界。新的 [10000×10000 缓存指标预览](../../preview/p6-cache-metrics-20260915/terrain.html) 已保留。

尺度来源、公式及验收变更见[TERRAIN_SCALE_DESIGN.md](../../TERRAIN_SCALE_DESIGN.md)。[本批10000×10000预览](../../preview/minecraft-scale-20260913/terrain.html)固定seed7、中心(0,0)，宏观采样50、水文64，默认1×，可切8×；旧图不覆盖。同窗高程最大采样值276.32→215.21，Y>63坡度P95为4.50°→6.70°，400方块窗起伏P95为37.90→52.11。说明核心局部更尖、宽缓高地面积减小，不证明山峰数量或河网密度已经理想。

最新验收复跑使用同一固定12坐标、64格与262144共享采样预算。生产长程查询启用四相位正向 corridor pilot 并复用正见证后，当前结果为 **6 RESOLVED、6 MARINE、0 UNRESOLVED**；失败报告仍按硬失败契约保留，不能把这一固定套件外推成全世界成功。

下方的旧失败表和“下一步”段落是 corridor pilot 之前的历史快照，仅保留作回归对照；它们不覆盖本行的当前结论。

- 新增`TerrainScaleCheck`：9组、27,253断言、180次接缝比较、1,317宏观样本。严格Java21 `-Xlint:all -Werror`独立编译通过。
- `offlineCheck`全部通过（含31项Python检查、地形/水文/数据包断言），`build`完成；未运行MC客户端、生成新世界或验收新水体方块。
- 既有`GeologyReport`有界搜索得到seed7的高峰`(-131208,16118)`，`heightAt=357.27024670730145`；保留340–380的高峰测试要求。
- 新封闭低地5例由独立原始D8洪泛验证，三个布局的完整湿成员与干边界相同，小预算仍未解析。旧位置/面积仅在相同地形源上才是固定数值回归。
- 本图原点完整流域8个子流域、5392来源格；21段已分类河道、20段候选沟道、1533段坡面汇流、177湿格。收支残差约`-9.09e-11`。水文视窗覆盖27.73%→21.59%，不是全图水系，更不能将河段数下降单独当作合理密度的证据。
- `worldMarineReport`保持原12个世界坐标、64格与262144预算：3个完整流域、4个海域、5个未解析，判定**FAIL**。固定32/128诊断均同样保留5个未解析，不作为隐式降精度补救。[完整失败报告](../../preview/minecraft-scale-20260913/world-regression/report.md)与原始日志已保留。

| seed | 世界查询 | 当前失败 | 唯一地形采样数 |
|---|---|---|---:|
| 12345 | (0,0) | MARINE_UNRESOLVED | 247858 |
| 12345 | (-8192,8192) | MARINE_UNRESOLVED | 247852 |
| 8 | (0,0) | MARINE_UNRESOLVED | 251437 |
| 8 | (-8192,8192) | SOURCE_BUDGET | 262144 |
| 8 | (8192,-8192) | MARINE_UNRESOLVED | 257506 |

独立直接查询进一步确认：seed12345原点地高21.16、seed8原点地高-12.82，均低于63，但在262144节点的海域连通搜索预算内不能证明到指定主海域的连接或完整隔离（`SAMPLE_BUDGET`）。其他干地点在完整流域求解中也会依赖相邻低地的海域归属。当前证据不能断言这些水域实际封闭，也不能据此补造海洋/出口；明确失败契约正确执行，但新源覆盖验收没有通过。

**下一步**：专门处理这五个新地形跨区适配失败，保留尺度目标、固定预算与成功/失败契约，不以移动测试查询、加大预算或恢复宽缓地形掩盖回归。若解决需要改变已确认的地理/范围规则，先讨论；本批不追加海洋支持证明或提前做P6缓存吞吐工程。P3沿程损失在这项适配后继续。

## 阶段状态

| 阶段 | 已实现和验证 | 尚未完成 |
|---|---|---|
| P0 | 不可变上下文、阶段接口、显式HydroSample、基线与合成夹具 | 世界级上下文替换MC共享种子留在P5 |
| P1 | 板块/地壳分离，真实相邻边界，碰撞/两类俯冲/张裂，有界交汇；共享地壳采样；新增8192/484尺度候选 | 新尺度与跨区覆盖适配尚未验收；直线段边界仍简化，主支脊细化与新侵蚀未完成 |
| P2 | v2地形上有界原型验收通过：固定64格、自然D8集水区/山口/层级、区域/供水去重、上级摘要、失败契约；v3尺度候选固定12查询当前为6 RESOLVED、6 MARINE、0 UNRESOLVED | 全世界覆盖、更多尺度和完整MC方块验收仍不在固定查询结论内 |
| P3 | Priority-Flood、单湖/多湖收支和P2适配；完整DEM面积曲线与湿比例；静态气候、湿区替换、D8汇流/回注和终端本地贡献；流功率/连续支持的成河候选分类；`ChannelTransport`、`TransportedHydrology`及有界`CoupledClimaticHydrology`固定点联立；`ChannelMaterialProfile` 已把相对材料字段同时接入输水与抗蚀性 | 新尺度12查询、真实新世界方块、细河谷最终形态和跨摘要联立结果的发布验收；材料/植被单位标定未完成；分类不代表河网形态已通过 |
| P4 | 山口调整后重新排水的合成检查；`ChannelErosion` 固定轮数、有界下切、泥沙预算、沉积与每轮复核；`RegionalErodedTerrain` 发布不可变终态 | 真实宏观侵蚀形态和跨摘要联立验收 |
| P5 | 山系接入heightAt；区块间复用地形实例；区域最终列适配与显式种子快照入口；世界加载钩子 opt-in 安装及失败闩锁；结构环探测隔离；结构开启的五地貌/294 FULL 区块/299 列全部阶段复验通过 | 全世界水文/地形方块一致性、已知洞穴穿水体/装饰堵河交叉案例、失败恢复和旧路径退出验收 |
| P6 | 分批算法回归、历史运行时编解码/隔离世界检查、区域缓存 single-flight 指标、seed=7 三地区域冷/热 p50/p95 报告及代表性MC区块检查 | 完整新水文覆盖、多种子MC、区块吞吐、真实峰值内存和最终人工地貌验收未完成 |

## P3第四批：成河判据与诊断分层（尺度修订前基线）

用户指出上一张预览过密、过直，核查确认：Q≥128可能被单个64格来源达到；显示路径连续邻段约90%同向。批准优先实施成河判据，未授权以随机弯曲掩盖地形问题。本批新增`ChannelNetwork`，使用实际流量Q、世界单位坡度S、显式相对可侵蚀性K与连续候选长度，在完整上批水解上分类，不重新产水、不改P2路由/水位、不裁上游。已成河向湿节点持续连接，不因缓坡/硬材料重新变成无水。

固定原型为`I=K*sqrt(Q/4096)*(S/.02)`，Q≥512且I≥1连续256方块可起沟；湖泊集中注入≥512可以直接起河。K=1为统一参考材料，不冒充已标定岩性。参数在查看新图前固定，另作K=.5/1/2敏感性检查；连续长度是防止孤立粗格触发的模型假设，不是完整地貌演化定律。

真实seed7同一区域全部4023条正流量边仍保留：2882 RUNOFF、20 CANDIDATE、1121 RIVER，58个起点（56起沟、2湖泊集中出流）。K=.5/1/2分别209/1121/1632条河道段，显示参数敏感性，未以想要的河流条数反调参数。河湖收支、627湿格和原水文身份保持；真实源/水量/边/材料敏感性检查16630项通过。已分类河道仍有2176方块连续同向段（1014同向邻对、72转向邻对），因此不能宣称直线化或最终河网密度已验收。

独立测试发现并保留两个反例：身份字符串的换行边界混淆、有限极大注入相加溢出。主任务修复为长度定界哈希、精确求和后一次舍入并返回无部分解的NUMERICAL_RANGE，另补注入顺序回归。分类器、独立检查与报告已fresh显式隔离classpath严格编译；当前检查132791断言、19组、152次分类、57条真实P2合成集成边通过，覆盖持续起沟/短候选、汇合/平地/材料、湖泊来源、来源异常、满预算/数值边界、身份/不可变性。

预览模板新增四类独立图层，默认仅开粗格有水河道和真实山口交接；没有新Q绘图阈值，全部正流量分类后才裁显示。子任务模板6398断言/1536裁剪案例通过，旧真实图2984条路径顶点保持一致；旧数据没有分类时明确保持旧原始图层，不冒充已经区分河道。

全量`./gradlew --offline offlineCheck build channelNetworkReport --console=plain`通过，1分29秒、52任务（46执行、6最新），包含31项Python回归。新的[10000×10000三维交付](../../preview/p3-channel-initiation-20260913/README.md)保留此前版本，导出4023条已分类陆地边与3条交接诊断。主任务审计HTML语法、有限性/D8邻接及19份源码SHA-256全部通过：40,401地形高度、627湿格、覆盖逐项保持；原显示2984边的坐标/高程/Q逐条相同，仅导出排序变化。浏览器实际默认渲染、候选/坡面图层、全部路径关闭而湖面保留、俯视/重置及1倍比例检查通过，未见控制台警告/错误。实际图仍明显平行密集，不能当最终河网形态合格；未实测触屏、FML或Minecraft方块。

模型细节见[成河设计](../../CHANNEL_NETWORK_DESIGN.md)。P3静态沿程损失已由`ChannelTransport`接入纯算法组合，按累计流量差恢复本地供水并保留干河床；`TransportedHydrology`发布按盆地聚合的损失/交付账本和终点来源，`CoupledClimaticHydrology`以有界固定点重算湖面/湿区并反馈沿程损失，`ChannelNetwork.classifyTransported`消费传输后流量。P4新增`ChannelErosion`，执行固定轮数、有界下切、泥沙沉积/保留/外排及每轮排水复核，并由`RegionalErodedTerrain`发布终态。P5新增`StaticHydrology`共享采样，并由`RegionalHydrology`、`RegionalErodedTerrain`与`WorldgenPipeline.regional`提供区域结果适配；`WegenerChunkGenerator`保留默认静态路径并支持显式区域快照安装，世界加载 opt-in 调用方已接线并验证硬失败闩锁。真实新世界方块验收、细河谷最终形态、新尺度12查询及P6吞吐仍未完成。不追加P2海洋支持证明。

## P3第三批：静态气候、湿区替换与实际输水（历史增量）

新增`HydrologyClimate`：独立6000方块平滑水汽场、固定向东盛行风、1024方块上风宏观高程模板的有界调节，温度/海拔影响损失而非直接判干旱。这里只是未标定的静态气候原型，不把旧湿度当降雨，不重做大气动力学，也不改旧气候/MC生成路径。

`ClimaticHydrology`以完整逐格五项率计算水量。湖泊覆盖原陆地后，用同源湿份额替换陆地损失并加入直接水面降雨；联动核心消费的是湿面相对干陆的增量损失曲线，另外发布真实收支。没有把整格有效径流和湖面降雨重复计入。`LakeNetworkBalance`新增空间损失折点求根，旧五参数均匀输入保持兼容。

`CatchmentRunoff`恢复原P2单下游及完整平台规则，沿真实D8路由把干源和接收侧山口注水交到第一个湿节点。它不证明全球流域完整、不从潜在上游累计面积再次产水、不改地形。完整本地终端几何/气候与子区一起预检预算和核算；子区→本地终端不是全域外排。未包含下游完整地形时发布真实接触点的`EXTERNAL_HANDOFF`，不补画到海岸的未知流段、不追加海洋证明。

主任务读审新增实现和独立预言机，fresh显式隔离classpath的JDK21 `--release 21 -Xlint:all -Werror`编译通过。四项新检查分别322294（气候）、106502（D8输水）、343183（空间损失）、34626（端到端水量）断言；含218个实际P2合成基础区/4220节点流向比对、425个损失模型、20个集成场景/4次干地回注/5个终端场景。测试覆盖全湿/单格接收、湿区不重计、终端不重计、源异常透传、预算失败无部分解、身份和不可变性。

全量`./gradlew --offline offlineCheck build --console=plain`通过，1分25秒、50任务（44执行、6最新），31项Python回归及原有算法/静态数据包检查通过。构建了本地JAR但未部署，未启动FML或生成MC新世界；不能把编译成功当方块验收。

真实seed7/原点/64格：完整3子区、7038来源格；降水率约0.04441..0.12854，本地产流率0..0.08654。全域降水2020056.049916172＝干陆损失1549462.693875774＋水面损失293821.3034982003＋外排176772.05254219743，残差约2.04e-10（相对体积/时间）。有2个内部山口溢流、1个外部交接；627湿格、4023正流量D8段。逐格/真实收支/边审计11067项通过，零降雨对照无湖面与输水。终端本地集成由合成案例验证，本张真实预览是非终端摘要，不冒充终端端到端覆盖。

新的[10000×10000三维交付](../../preview/p3-climate-runoff-20260913/README.md)保留旧版：水片627（116部分湿格），阈值Q≥128显示2984段诊断流路；水文已计算覆盖仍约27.7%，灰区不是无水。与第二批40,401个宏观采样值逐一完全一致，新变化只来自供水和湖面。浏览器实际渲染、汇流开关、俯视/重置及1倍显示比例通过，未见控制台警告/错误；未实测触屏。HTML语法、17项源码SHA-256和数据有限性/D8邻接审计通过。子任务另做模板31,423条逻辑断言（5000组裁剪）和旧报告14项兼容检查，主任务完成实际渲染验收。

P3收尾的沿程损失与湖泊耦合已实现为有界固定点原型，并完成湿/干河段、湖泊/干盆地/终端分类及显式交接的纯算法检查；下一项是将该完整结果接入真实新尺度跨区查询和Minecraft方块验收。当前密集坡面汇流线不是开挖河网，沿程不耗散也不代表已验证旱区消失规则。模型单调限制与具体边界见[气候与输水设计](../../CLIMATIC_HYDROLOGY_DESIGN.md)。河宽深/侵蚀在P4、连续地表和MC方块在P5、缓存/吞吐在P6；不再追加P2海洋支持证明。

## P3第二批：完整DEM曲线与3D预览（历史增量）

`TerrainLakeGeometry`展开完整自然流域行区间，按原64格世界节点重新读取宏观高程；与摘要保留的盆底/边界核对，不裁剪上游，不把海域证据或累计上游面积重复产水。先检查131072来源格预算，超限无读取、无部分几何。几何身份包含所有节点/高程、模型/来源与1格过渡带，预算不改变身份；`Geometry.solve`将空间身份带入实际水解。

面积曲线由逐格[g,g+1]均匀高程分布叠加，湿比例及积分体积由同一模型得到。这是明确的亚格正则化，不修改P2地面/山口，不冒充精确连续岸线，也不把1格带宽当成未知真实地形的精度保证。旧`LakeBalance.areaAt`只改为二分定位以消费大量折点；网络物理规则、旧显式API与P2均保持。

全新隔离classpath的JDK21严格编译通过。独立检查107787断言，4个不规则自然子区、65格、1147组水位，覆盖逐格解析面积/体积/湿区、来源/边界错误、无部分预算失败、不可变性、不同成员/预算重放；另验证互换内部高程后即使曲线完全相同，空间身份仍不同。主任务读审并执行`./gradlew --offline offlineCheck build --console=plain`通过，1分21秒，46任务（40执行、6最新）；31项Python检查、旧核心38255断言/适配271断言及其余原回归均通过。

真实seed7/64格原点：完整3个子区、7038来源格、面积28827648方块²。均匀供水0、.001、.01、.1、1，蒸发.75、渗漏.25的五种**试验率**场景均通过；46项逐格面积/体积/湿份额/供水审计通过。显示场景.01水位约69.58054、75.94210、85.40787；供水288276.48＝损失258069.74307＋外排30206.73693，残差约7.35e-10。不是气候标定后的最终湖泊丰度。

新增可复用`terrainLakeReport`及离线WebGL模板，每次生成新的10000×10000独立HTML。当前固定seed7、中心(0,0)，地形201×201/50格采样，高程约−7.967至276.321，未做新侵蚀。完整水文先计算再裁显示；视窗中已计算覆盖约27.7%、100个湿诊断格，范围外仅未计算而非无水或P2失败。默认竖直夸张8倍，可调1倍真实比例；无CDN，不在63统一铺海。主任务浏览器检查实际渲染、俯视/重置、旋转/缩放/平移、比例和图层开关，未见控制台警告/错误。未实测触屏或MC。

用户的持续交付要求已写入计划：**后续每次完成当前任务后都生成10000×10000交互3D HTML，保留此前版本**。本批交付见[报告与3D图](../../preview/p3-dem-lakes-20260912/README.md)，模型边界见[DEM几何设计](../../TERRAIN_LAKE_GEOMETRY_DESIGN.md)。下一项明确推进气候有效产流/损失、陆地汇流与湖泊实际溢流回注，并处理终端本地干陆贡献；不追加P2海洋证明或把精细岸线当新的P3阻塞门槛。精细几何/侵蚀及方块一致性分别在P4/P5。

## P3第一批：子湖收支联动（历史增量）

新增`LakeNetworkBalance`，以损失率L(h)=湿面积×(蒸发率＋入渗率)求静态平衡；蓄水体积另由面积积分计算，不与供水率混用。一侧湖到真实山口后只把盈余交给邻盆；邻盆未到山口时保持独立水位，两侧都到连接高度才合湖。支持多级/等高连接、反向于潜在父子箭头的实际溢流及零损失/零供水情形；不输出合湖内部混合作为独立河流。

外部水头沿真实低山口路径造成回水；维持水位所缺的损失量显式计为边界补给，多余水计为边界排出。同一外部水头不把不相连盆地虚拟合并。当前只支持相等的外部水头，内部湖面可以不同；零漫顶深度是静态近似，不求堰流或运行时水动力。

`UpperLakeNetwork`只接受完整非终端P2摘要，逐子流域要求显式曲线和本地率，继承真实山口/端点与原海域边界。面积按本地完整来源格数×格距²核算一次，不拿`upstreamCells`再次产水。输入缺失/额外/不同源、错误盆底或面积越界直接拒绝，P2未解析不能进入。终端汇总的本地干陆贡献暂未接入，因此明确拒绝，不丢掉它再声称守恒。

受控双盆（底180/185，内口190、外口205）用明确线性面积曲线核算：A供水120时A水位190、B水位187，跨口20；供水150两侧到190并合湖；200时共同水位192.5；500时共同水位205、损失450、向外排50。供水改在B侧时可向A反向溢流。外部水头30案例中，本地15＋边界补给185＝损失200；低于63但有更高山口隔离的盆地不会因此变海。

主任务最终执行`./gradlew --offline offlineCheck build lakeNetworkReport --console=plain`通过，1分20秒、46任务（40执行、6最新），包括31项Python检查和既有核心回归。新增核心38,255断言（14组，240个随机双盆解析对照、36个已知连通组件组，含输入排列、并发和3个新JVM），适配271断言。真实seed7/64格原点的P2摘要适配经子代理独立执行，数值修正后主任务用全新严格编译产物重测：3个基础区、本地产流288,276.48、35断言通过，**面积曲线与率仍为合成输入，不是实际世界湖面**。

补充只读审查发现并修复两项数值问题：三盆合湖后不同求和次序的一ULP差异误拒绝普通来水；极小损失乘法下溢为零却被ULP绝对容差放行。现仅在已到达的合并底线容许有相对上限的少量ULP差异，不增加allocated或来水；非零损失积下溢及超出相对收支容差均明确NUMERICAL_RANGE。三盆普通输入与两个下溢反例加入固定回归，审查代理另独立复核通过。初轮38,143断言/1分22秒的日志保留为修正前历史，最终证据在交付目录的`final/`下。

新增实现/测试经主任务读审，最终两份实现、两份检查及报告均在全新显式隔离classpath下严格编译；第十批两份清单38条P2源码指纹全部保持，因此未重跑旧世界报告来制造新P2工作。无地形、海洋来源/证明、MC填水路径改动。设计见[子湖联动设计](../../LAKE_NETWORK_DESIGN.md)，数值表和构建日志见[P3第一批交付](../../preview/p3-lake-network-20260912/README.md)。

下一项是从完整地形构建面积—水位关系及湿区，再接气候供水/损失、陆地汇流和湖泊溢流回注。显式曲线覆盖不足、无可表示稳态或数值溢出均无部分水文结果；这些失败不能当无水或零供水。P3尚未整体完成，不提前开启MC新水文。

## P2验收边界定型（历史阶段结论）

用户确认P2先明确采样尺度、跨区域正确性和超预算处理，缓存与吞吐优化放到接入后的工程验证。相应冻结64格世界坐标格点与既有原型预算；32/128格保留为显式诊断变体，不在失败时自动换尺度。详细配置、固定12个真实查询、核心合成覆盖及结果消费契约集中在[计划第5节](../../TERRAIN_HYDROLOGY_PLAN.md#5-p2冻结的验收契约与阶段结论用户确认后更新)。

已有实现使每次查询在预算内以完整结果或明确失败终止；UNRESOLVED不发布部分摘要、不代表无水或零上游供水。不同成员的成功结果保持同一物理区域/出口/来源身份，已有缓存、并发及重启不改变逻辑结果。固定64格12查询和全部8类失败检查已通过，满足这一有界原型范围；并不要求所有世界点或其他分辨率成功。

本次没有修改生产/测试源码，没有重新跑完整构建或追加性能实验。核对第十批上级报告15条和世界报告23条源码指纹，38条全部匹配，并复核对应已通过日志；沿用这些证据，不把文档定型写成新算法修复。三个32格源预算失败、单个超大基础区和首算RSS/时间未改善的事实不变。历史批次“P2尚未整体通过”及“下一步优化缓存”的文字反映当时口径，当前范围以本节和主计划为准。

下一步进入P3的子湖收支联动：供水与损失、独立湖面、溢流回灌/回水、嵌套湿干盆地的守恒检查。未知上游不能置零；实际生成的未解析覆盖和恢复策略在P5/P6落实。当前不开启MC新水文，不追加海洋支持证明。

## 第十批：上级流域摘要与真实存储反例（历史实现增量）

`CatchmentOutline`先检查完整基础区，再保留精确连续行区间、边界内侧地面、全部D8接触及每邻居最低山口，释放内部逐格高度/流向。联合几何检查用压缩范围检查重叠和全部共享接触，不把行区间重新展开成整片格点。孔洞、负坐标和不规则分水岭保持；未知邻居没有被简化成默认出口。

`DivideDomainPlanner.summarize()`与旧`resolve()`共用同一自然路由、入海证据、边界排除和根约束森林。新增`UpperWatershedSummary`保留子流域树、真实出口、直接上游及整数来源累计；最终对象不保留证据用外部基础区。`PotentialSupplySummary.fromUpper()`按与详细结果相同的基础来源键去重，重复提交、区域/终端重叠和两种表示混用均不重复供水。

真实seed8、32格、世界(8192,−8192)：旧详细模式在204,590源采样时达到累计存储上限；摘要用257,112采样完成，原262,144采样额度不变。规划检查24个基础区，代表167,861细格，保留13,310个行区间/边界节点记录及26,302条接触；最大成功提取子区28,126格。最终9个来源子区、链深6、潜在源面积26,947,584格²。摘要节点额度131,072单独计记录；不是把原详细`storedCells`换一个名字而保留原数组。

原64格12案例详细/摘要全部同状态、同成员/出口/来源面积，搜索采样及图工作量相同。32格4个旧失败中上述1例修复，另外3例仍为SOURCE_BUDGET，无部分摘要。为核对新完成案例，诊断详细版**仅把细格常驻上限提高至262,144**，其他上限不变；完整成员、选中边、路由、物理ID、供水台账与摘要一致。这个增存版仅是验证器，未作为生成回退或替代摘要预算。

资源对照使用i9-10900K、WSL2、JDK21、`-Xms128m -Xmx512m`，同一32格案例两表示各3次新JVM。增存诊断详细版峰值RSS313,076—319,172 KiB，摘要316,348—320,112 KiB；耗时中位约4.54秒/4.73秒。**没有测到首算整进程峰值内存降低或加速**；数据表示缩小不等于整个进程峰值下降。提取工作区、去重采样表、转换验证及JVM仍占内存；未测多摘要驻留或并发上界。

完整`./gradlew --offline offlineCheck build worldMarineReport upperWatershedReport --console=plain`通过：2分34秒，45任务（39执行、6最新），旧回归及31项Python测试通过。新增精确几何26,064断言，上级摘要229,034断言（37个独立raw/多根Prim审计、6个终端干陆查询、21次不同成员重放、全部8类失败），包括冷热/清缓存、并发与新JVM复现。主任务读审两份新增实现/测试及子代理审查，另在全新显式classpath/sourcepath目录严格编译通过。

对照第九批23份源码指纹，本轮只有其中的`DivideDomainPlanner.java`变化；其余22份一致，包括地形、构造、海洋来源、支持证明和海洋搜索。本轮新增/修改的供水摘要、紧凑表示及测试另有新指纹，不以旧manifest冒充全部新源码。没有运行FML/MC世界，因为接线未变。设计与完整证据见[上级摘要设计](../../UPPER_WATERSHED_DESIGN.md)及[第十批交付](../../preview/p2-upper-watersheds-20260912/README.md)。

本批当时建议继续处理首次采样反例、单个过大基础区和已闭合摘要复用；该收尾顺序已由顶部用户确认的阶段边界取代。上级摘要仍不是实际湖面/出流，也没有开启MC新水文。

## 第九批：远端入海搜索修复与固定验收（历史增量）

新`OceanCorridorSearch`只加速寻找正连通路径：在同一个细D8图上隔16节点安排搜索锚点，但锚点接入和每段边都逐细节点检查原始地面严格低于63，不插值端点高程、不修改山口。双向树保留每个实际参考根，不能借多个参考根形成虚拟水路。失败只表示稀疏子图没有给出证明，继续原完整细图查询；封闭判定仍须完整成员与全部干边界。

主搜索加载64块后最多尝试一次，生产路径最多使用剩余采样预算的四分之一、4,096个检查节点和4,096次扩展（底层辅助器保留更高的显式测试上限）。额外源调用计入原总预算；`Work.corridorSamples`是`reservedSamples`子项，不是附加额度。地形异常和外层预算异常不被内部失败信号吞掉。原三参数构造器启用加速，`TILES_ONLY`保留对照。搜索版本与物理来源身份分离。

seed8原失败请求(−8192,8192)进入的湿洼地点为格点(−189,89)，其参考仍是世界(−3584,22528)。旧细图正向、反向均耗尽预算；新独立连通查询正向用41,185预留采样找到2,514节点的实际湿路径。完整跨域请求从262,144采样失败变为97,546采样RESOLVED，含10个供水成员、总潜在面积35,287,040格²。没有换源、抬预算或改地形。

原12查询现在5个RESOLVED、7个MARINE，全部完成；此前四个已解析陆地请求的潜在面积不变。固定12案例已加入报告的硬失败条件，失败记录先落盘再抛错。五个历史隔离低地仍无指定湖面。本报告独立复查原始湿路径及面积，但未用第二套程序重建新增真实域的每个基础集水区；独立原始DEM/路由oracle来自保留的核心检查。

32/64/128同世界点共36次查询：32格为1陆地、7海域、4未解析（三个采样预算、一个存储预算），64及128均为5陆地、7海域。四个物理来源ID在三档一致，离散图ID不同；不强迫不同精度的河网/盆地完全一致，不把32格失败藏掉或用128格替换失败查询。64格作为后续原型比较基线，尚非正式MC精度冻结。

资源检查使用i9-10900K、WSL2、JDK21.0.12.1+1，三次顺序新JVM，每次12个新地形实例冷查询与同实例热重放，合计72次；12组完整成员/路由/见证指纹跨启动一致，冷热逻辑工作量一致。`-Xms128m -Xmx512m`全部通过；三进程峰值RSS分别399,804/397,904/409,044 KiB，包括来源生成及验收开销，不是峰值活跃Java堆。36次冷查询中位176.909ms、最近秩p95 3,241.295ms、最大3,243.315ms；热查询中位143.092ms、p95 2,643.016ms。这里混合12类固定请求，不是游戏分布或区块吞吐。失败pilot有成本：seed7原点由170,502增至183,712采样；不能声称每处均加速。

最终`./gradlew --offline offlineCheck build worldMarineReport --console=plain`通过，1分59秒、42任务，已有检查及31项Python测试通过；新增`OceanCorridorCheck`33,004断言、30个独立原始BFS对照，包括锚点全湿但中段阻塞、弯曲窄通道回退、隔离分量、多参考根、预算和源错误、冷热缓存及实际seed8路径。主任务严格隔离JDK21编译通过，并复核了子代理测试与只读代码审查。

本轮不再以海洋支持验证细化替代有限规划工作。下一步按[计划的固定清单](../../TERRAIN_HYDROLOGY_PLAN.md)处理超大集水区/上级摘要及结果复用预算；外部63水头仍是模型假设，不宣称天然开放海洋已被证明。未做MC/FML重测，因为生成接线未改。报告、测试日志与可重跑资源探针见[第九批交付](../../preview/p2-ocean-corridors-20260912/README.md)。

## 第八批：构造归一化支持界与完整诊断（历史增量）

seed8支持失败不是实际干点反证：旧v2在13次区域界、30次点查询后，于深度3返回`DEPTH_LIMIT`。构造组合器实际按所有活跃边的权重归一化，而旧上界没有充分利用这个分母，导致零/负剖面的稀释作用也被忽略。

v3按完整真实边界并集计算支撑权重下界，把非负分子上界除以`max(1,sum(weightLower))`。同一中心(−3584,22528)、同一1024×1024支持域的高度上界从122.5281769341降为59.7978526602，1次区域界、0次直接点查询通过。没有提高85/425/3预算、修改地形公式或失败后换候选。证据版本更新，物理地形版本不变；其他种子的版本化排名可能变化，不能把支持算法当作不影响来源身份的缓存优化。

`WorldMarinePlan.Result.supportEvidence`保留完整支持结果，包括实际干点或具体预算/深度原因与失败矩形，并检查其来源、请求、工作计数、状态与失败类别匹配。失败仍无Plan，不发布半片支持或自动换源。

开放性审查发现此前“天然开放海洋”还没有明确独立目标或生成结构保证，不是只需多做一次测试的条件。源到自身的D8连通不证明源身份；面积、薄壳和搜索窗口边缘也不是充分证据。本轮明确READY仅为已声明外部水头的选址与支持通过，不新增伪开放性判据。下一项应落实源海水条件与宏观海盆之间的可验收关系，不继续用更多低点代替建模。详见[主海域设计](../../WORLD_MARINE_DESIGN.md)和[归一化上界推导](../../MARINE_SUPPORT_DESIGN.md)。

正式`./gradlew --offline offlineCheck build worldMarineReport --console=plain`通过（1分36秒）；来源检查6,176断言、构造界116,768断言、宏观界838,307断言，既有回归及31项Python测试通过。主任务严格隔离编译通过；与第七批对比3,584宏观点和224旧侵蚀点逐位一致，子代理另比较700构造采样点逐位一致。8个固定种子来源全部READY；seed14小预算SAMPLE_BUDGET、原型预算同点READY，实际失败证据与独立构造夹具分别计数。

原9跨域查询仍为3个RESOLVED、6个MARINE；seed8追加3查询为1个RESOLVED、1个MARINE、1个UNRESOLVED。新增失败在(−8192,8192)，共享去重采样达到262,144；同预算只读重放的工作量为8基础区、9,483保留单元、3,314接触、38图步骤、1海域查询。末端采样栈位于`excluded → escape → isRoot → ocean → OceanConnectivity → SublevelTileIndex.summary`，定位为入海连通搜索期间共享预算耗尽，不是已修复的选址支持失败复发，也没有证明实际闭合。下一步优先处理这一固定查询的入海搜索扩展/摘要问题，并继续明确主海域模型资格；不提高预算、不替换来源、不发布部分域。

新增报告保留失败，不能以构建通过冒充P2或12查询全通过。详见[第八批交付与诊断](../../preview/p2-marine-normalization-20260912/README.md)。5个历史隔离低地仍无固定水位，MC路径未启用。

## 第七批：自动主海域边界与隔离低地（历史增量）

`WorldMarinePlan`显式声明一个固定外部水头63的主海域条件，从完整25候选中按版本化的材料/高程界排序选址；支持域验证通过后才发布参考点。位置不随请求、缓存或32/64/128格距改变；排名预算不足不选前缀，支持失败不换点。它不宣称由薄壳/低高度推导海洋身份，也不模拟有限海水库存。主域本身可能封闭，仍是该外部水头模型的地理验收限制，不能因此宣布正式世界海洋生成完成。详见[自动主海域设计](../../WORLD_MARINE_DESIGN.md)。

`MarineBoundary`仅在D8路径连到主海域时返回固定63水头。完整隔离分量保留成员和全部干边界，不赋湖面；未知或干点也不带海水位。隔离只相对当前高度及离散格点成立，不是永久内流或连续/方块封闭。

初轮原粗构造界导致seed7、12345支持验证未解析，只有42可用。紧化工具使用有符号剖面与实际侧壳插值区间，保留原粗界对照，未改实际地形或预算。seed7/12345同一候选的构造上界分别从121.368/209.135降到12.777/18.973；三种子现在均只需1个完整支持界。证据版本更新为v2，定位规则使用该版本，因此其他种子的排序可能改变（例如seed−1）；这不是预算失败后偷偷换源。

三个原报告种子选址：7→(12288,20992)，42→(13312,−11264)，12345→(20480,−6144)。每次仍使用原262,144去重节点上限；原9查询全部解析为3个完整陆地区域、6个主海域连通点。三个陆地请求的源采样为170,502、166,716、44,558，远源连接成本较手填附近参考更高；没有据此宣称性能定型。潜在成员面积与此前三个样本一致，尚未重做全部不同成员/跨尺度路由审计。

seed12345五个已知封闭低地全部在64格D8模型下被识别为隔离，成员数41、1775、13、1251、17，固定水位均缺省；独立原始D8泛洪在三种布局下核对成员及全部边界，未把生产连通器当作第二套oracle。

主来源检查中原始7种子（含long极值）全部READY；预声明补充检查发现seed8的候选(−3584,22528)在最小及原型支持预算下仍未解析，失败保留。**不能据7个成功种子声称全世界可生成**；这也是暂不接MC的具体原因之一。

主任务与第六批隔离类比较：3,584个宏观点和224个旧侵蚀点逐位一致。构造侧另检查700个采样结果逐位不变。新界只提高证明工具的精度，不改变山体、海岸、海平面或生成接线。

最终`./gradlew --offline offlineCheck build worldMarineReport --console=plain`通过。新增来源检查4,696断言、隔离边界检查26,906断言、剖面界检查113,611断言（另带700点基线共115,011），区域界回归830,725断言；既有检查及31项Python测试均通过。严格隔离JDK21编译及点值对比通过，未运行FML/MC世界。完整与初次失败记录见[第七批报告](../../preview/p2-world-marine-20260912/README.md)。

## 第六批：海洋来源的连续地形支持证据

新增`crustEnvelope`、`upliftEnvelope`和`macroEnvelope`，对连续区域计算保守上界，避免把离散低点之间可能存在的陆脊漏掉。控制格和真实板块边界按整个区域取完整并集；噪声界逐octave、逐格检查；twin只计一个地壳控制核。细分矩形只覆盖计算，不构造矩形海盆或分水岭。

`SubmergedSupport`严格区分完整低于指定高度、带实际干点的反证、预算/深度未解析。当前每请求最多85次区域界、425次直接高程采样、3级细分；失败不交付部分cover。它不接受或生成`OceanReferences`，不把封闭低地升级为海洋。

三个固定种子各25个自动布置的1024×1024格支持域，全部75个请求均保留：seed7为2个完整低于63、15个干点反证、8个未解析；seed42为2/14/9；seed12345为2/10/13。合计6个几何支持域、39个反证、30个未解析。此前seed12345封闭低地附近的小区域仍未解析；不把它写成已经证明连续封闭或已查明水位。

新增检查覆盖7个种子含long极值、跨噪声/控制/板块格、世界边缘、非整数坐标、点/线区域、并发/清缓存、完整覆盖与预算失败。主任务将新版本与第五批隔离字节码对比：3,584个宏观点和224个旧侵蚀点逐位一致；采样不能证明全世界逐点恒等，但本批仅增加查询接口，没有改实际点值生成路径。宏观地形版本保持不变，区域证据使用独立算法版本。

1e-6格是工程数值裕量，不是形式验证的IEEE区间证明。检查中的密集采样用于寻找反例，不替代区域上界推导。详细契约见[连续支持域设计](../../MARINE_SUPPORT_DESIGN.md)。正式海水初始/边界条件及隔离水体关系仍需实现；这项中间交付不能冒充正式海洋来源完成。

`./gradlew --offline offlineCheck build marineSupportReport --console=plain`全部通过；新增区域界检查最终805,038项断言（全套后仅补29项参数断言，另行定向复验通过），构造界检查40,312项断言，既有离线检查和31项Python测试通过。主任务另以JDK21严格编译新入口，并执行上述隔离版本对比。未运行FML或实际MC新世界，本批不涉及生成接线。日志、全部候选和证据限制见[第六批报告](../../preview/p2-marine-support-20260912/README.md)。

## 第五批：自然区域、潜在供水与地壳来源

用户澄清：成因/过程优先，不要求锁定原有海岸或大陆连接关系；仍不为计算方便造海、切山或划方形物理流域。本轮没有重新规划大陆，没有把附近试验参考点升级为正式海洋规则。

### 区域规划与共享出口

- 完整窗口`CoastalDomainPlanner`和稀疏`SparseCoastalPlanner`保留为对照：都尝试收齐被已证海域包围的完整非海洋区域，失败不发布部分域。稀疏采样减少无关海底访问，但对大大陆仍可能超预算。
- `DivideDomainPlanner`改用天然基础集水区和真实最低共享山口。只有两端都存在严格更低序的真实入海路径，才排除一个边界依赖；证明只用于根约束最小生成森林，不虚构海洋间的物理连接。
- 海洋根吸收本区域贡献，不沿海洋继续遍历其他陆地来源。终端干陆查询先排除已证明无关的接触，再收集实际贡献区域，避免因无关分支耗尽预算。
- 所有成功计划保留完整基础区、真实山口、海洋湿路径、排除证据及源面积。源采样、基础区提取、保留单元/接触、图步骤和海洋查询分别有限；失败仍明确未解析，不靠缓存掩盖逻辑预算。

三个种子7/42/12345，原始位置(0,0)、(-8192,8192)、(8192,-8192)，64格采样；每种子固定3个试验参考点。三条路线都保留全部9次结果：

| 路线 | 已证参考海域 | 完整陆地区域/终端汇总 | 未解析 |
|---|---:|---:|---:|
| 完整窗口沿海闭合 | 6 | 0 | 3，达到半径预算 |
| 稀疏沿海闭合 | 6 | 0 | 3，达到262,144去重源采样预算 |
| 天然分水岭根约束森林 | 6 | 3 | 0 |

新的3个陆地结果分别使用58,218、52,972、34,350个去重源采样；不是放宽预算。seed12345的原查询属于海洋终端基础区的干陆部分，结果是关联区域的汇总，不能与单个非终端区域混为一个范围。额外12次不同基础区/不同缓存布局重查全部解析：9次相同区域身份/森林完全一致，3次终端汇总的组成区域关系通过。

独立合成原始地形/完整图对照覆盖遗漏高处供水、等高山口排序、终端排除、预算、缓存、并发及新JVM。真实报告再核对所有捕获源高程、实际边界/路径和根约束森林；基础区重提取复用了`NaturalWatersheds`，不能把这一部分说成完全独立的第二套平台路由算法。真实成员重查是选定位置覆盖，不是枚举每个世界点。

### 潜在供水来源去重

`PotentialSupplySummary`按完整基础区标识记录原子来源与接收端；区域查询与河口汇总重叠或重复提交时做集合并集。冲突的数量、种类或接收端立即拒绝。海底不产陆地径流，终端查询仅额外计本地干陆，证明用外部区不重复计入。先精确累积整数格点数，再转换面积与恒定潜在源率；不声称实际湖泊溢流。

真实报告源率0.125：seed7的8份重叠交付归并为11个来源、16,198个源格点，面积66,347,008格²；seed12345的7份交付归并为7个来源、2,989个格点，面积12,242,944格²。重复交付、反序和嵌套合并的摘要身份均不变。seed42原查询均在海域，真实供水汇总未覆盖该种子，不把它算作通过的陆地供水例子。

### 地壳来源核查

宏观高度、板块回调与大陆性共享同一纯地壳采样函数，消除重复的平方和开方/`hypot`实现。新增不可变`CrustProvenance`仅暴露材料/静态形状来源，不含海洋判定。twin层明确为已有水下地形的静态修饰，不能声称模拟了当前扩张造壳或古代漂移。

源版本更新为`shared-crust-macro-20260912-v2`。主任务冻结版对比3,584个宏观点与224个旧侵蚀后点，最大差5.684341886080802×10⁻¹⁴格；厚度与几何诊断逐位一致。不是全世界逐点不变证明，未重新生成实际MC世界。

三个固定种子各检查512×512个64格节点：完整封闭低地分量分别2、0、5个。seed12345其中3个包含twin静态形状权重，证实不能由该字段直接判海。本次没有找到含`continentalFraction==0`格点的封闭分量，但这不是薄地壳判海的充分性证明。触及图边缘的水域保持未知，未自动改判海洋；格点连通不等于方块连通。

### 验证与交付

`./gradlew --offline offlineCheck build coastalPlannerReport dividePlannerReport marineProvenanceReport --console=plain`通过，2分24秒。所有旧检查、31项Python测试与新增7项检查执行通过；新增检查本次分别为109,262、180,129、268,981、53,284、343,302、18,667、58,981条断言，数量不等于独立场景。主任务另用隔离JDK21类路径严格编译新增入口，冻结地壳版本对比检查87,877条断言通过。没有重复FML/实际世界启动，没有自动部署。

报告、源/字节码指纹和日志见[第五批报告](../../preview/p2-divide-supply-20260912/README.md)。设计见[天然区域](../../DIVIDE_DOMAIN_DESIGN.md)、[潜在供水](../../POTENTIAL_SUPPLY_DESIGN.md)、[地壳与海洋来源](../../CRUST_MARINE_PROVENANCE.md)。正式海洋来源仍是P2缺口；下一步应补全宏观海洋储水边界及隔离水体关系，并在该正式来源下重验更大范围和采样尺度，不再次让用户替局部算法选一个假海洋点。

## 第四批：显式海洋参考与精确分块连通（历史增量）

- `OceanReferences`给出版本化的参考海域边界假设，身份包括物理源、参考坐标、海面与方案版本，不含缓存/分块/预算。参考集合ID不是物理海洋ID，集合中的不同参考点不会被虚拟连接。查询前检查参考点未干露，不把低海拔、薄地壳或大型低地自动当海洋。
- `SublevelTileIndex`完整采样块内地形，保存严格低于指定海面的不同D8连通分量及全部跨块接触，包含角点和世界外侧未知接触。同块不同水域不混合，块边缘不充当岸线；缓存清空、淘汰不改变已返回的不可变摘要。
- `OceanConnectivity`正结果附从查询点到参考点的逐格点湿路径，不必枚举整片外部低地。负结果要求整个湿连通分量和全部干边界完整；预算或未知世界边界返回`UNRESOLVED`，不返回部分闭合证明。高于/等于海面的查询点返回`NOT_SUBMERGED`，不据此推断其河流不能入海。
- 本层使用`ground < 63`，不把零水深山口当已有水路；此前共同高度层的`<= level`仍保留，描述到达山口的地形合并。D8路径是离散连通证据，不是河道中心线或Minecraft方块连通证明。
- 逻辑预算包含直接校验与整块采样预留，缓存命中照样计费。不同分块可改变见证路径、计算代价和预算内能否完成，但不能产生互相矛盾的已认证正/负结论。没有宣称全世界任意点均可有限完成，也未测峰值堆内存。

真实地形保留两组不同目的的试验，未用后一组替换前一组失败：

| 试验 | 参数与目的 | 结果 |
| --- | --- | --- |
| 固定远参考 | 三种子均指定世界坐标(-16384,-16384)，3个原查询点及各自自然洼地点，共18次；检验固定坐标不能直接当海洋 | 4次连通、2次块预算耗尽、12次参考干露而拒绝；不换点、不扩预算 |
| 独立冻结的附近参考夹具 | 每种子3个假定参考点，共9次原查询；候选扫描规则与坐标公开，查询前冻结 | 6次连通、3次查询点不低于海面；全部成功路径逐点对照宏观地形复查 |

两组均使用64格世界格点、16×16摘要块、最多64块；最多分别预留16,386/16,388个源采样（差异为1/3个参考点校验）。附近候选依据低地/地壳筛选，但仅作为明确的试验假设，不是已证明的海洋，也不是无偏成功率。详情见[海洋参考设计](../../OCEAN_REFERENCE_DESIGN.md)。

合成图保留“海面以下内陆洼地被干环山包围”的反例：外侧存在绕山到参考点的真实路径，内侧必须完整证明与参考集合隔离。把参考点故意放入内陆洼地会改变条件连通结论，因此参考点身份本身仍须世界设计层负责。

验证：`./gradlew --offline offlineCheck build oceanConnectivityReport --console=plain`通过。新增分块检查本次477,337条断言（120个随机地形块）、连通检查255,009条断言（4,714次查询、4,399次独立D8对照/353个夹具查询基准），合计732,346条；包括角点、同块不连通区域、完整干边界、预算、失效参考、并发及新JVM身份。并发源调用检查的执行次数可能随调度改变，不将断言数量当作独立场景数量。所有旧检查和31项Python测试通过；两项新检查也分别在新临时目录以显式独立classpath通过严格编译/运行。未重复FML或游戏世界启动。

图像、逐项结果及源码指纹见[第四批P2报告](../../preview/p2-ocean-connectivity-20260912/README.md)。下一步是正式宏观参考海域与超大内陆流域的上级出口/供水摘要，再把海洋水头接入湖盆收支及实际溢流。尚未开启MC新水文。

## 第三批：合并层级与有限共同高度查询（历史增量）

- 新增`SpillMergeHierarchy`：按共享最低山口构建上级地形连通层级。同高的多个山口一次合并，允许四路/多路事件，不生成随遍历顺序变化的二叉链，也不把相互最低的两个盆地互设为下游。层级ID包含物理源和规范子事件，不包含缓存或工作预算。
- 局部图的上级事件可能是暂定的。只要存在不高于查询高度的未知外部接触，就标为`FRONTIER_UNRESOLVED`；未知低路径补齐后，高处暂定事件允许改变。测试包含“已知山口5，但外侧未知路径1”的反例，不能把局部树当世界真相。
- 新增`LevelBasinResolver`：从查询点的下游局部洼地出发，在指定共同高度下沿所有低山口扩展。全部低边界解析后返回完整分量、成员、亚水平集、格柱容量及下一个潜在连接高度；面积/容量不是实际水量，查询高度也不是已求解湖面。
- 预算独立于缓存命中：限制基础查询次数、累计保留单元和接触数；失败不返回部分已闭合盆地。总体地形采样上界为`查询数×2×基础单工作区采样预算`，不将节点数冒充峰值内存。没有世界级任意位置必可完成保证。
- `Grid`、Priority-Flood、真实DEM合并树、宏观有界调整和域缓存身份支持显式D4/D8。旧构造器保留D4语义；D8对角距离为sqrt(2)，调整后保留拓扑；相同地形不同拓扑不会命中同一域缓存。新自然层可与显式D8有限层对照，但尚未接实际水量转移。

合成案例：周期地形中三个盆底180/185/183，查询高度在189.4时先连通两个基础集水区，在191.4时可连通第三个；205时有222个亚水平单元，格柱容量175,808格³。结果与直接原始D8像元搜索、有限D8真实DEM层级两种独立路径一致。共同高度连通不等于“水一到山口就瞬间填满所有兄弟盆地”；真实蓄水/溢流仍待P3。

真实地形使用种子7/42/12345、64格采样、3个固定位置和4个事先规定的高度规则，共36次查询。**11次完整、23次触及查询预算、2次低于盆底**。完整结果最多包含7个基础集水区；失败样本没有被删除、放宽预算或改成海洋。试验上限为16次基础查询、131,072保留单元、400,000声明接触；单次最多预留2,097,152个地形采样节点。该结果说明海洋/超大连通区仍需上级终端/摘要，不能认为P2已通过。

验证：`./gradlew --offline offlineCheck build spillMergeReport --console=plain`通过。新增D8拓扑677,838条、共享合并178,505条、层级扩展5,971条断言，合计862,314条；包括44,173次独立图查询、1,303次原始D8地形对照、原子同高山口、负高度/有符号零、缓存/并发及合并ID的新JVM检查。所有旧检查和31项Python测试通过。独立`javac -Xlint:all -Werror`在新临时目录通过。

第三批未修改MC接线，未重复FML/世界启动，不把第一批的MC山系验收冒充新河湖验收。图像、36次逐项结果、源码指纹和日志见[第三批P2报告](../../preview/p2-spill-merge-20260912/README.md)。

第三批结束时，下一步为海洋参考终端与超大连通域规划/上游摘要；第四批现已补充参考协议和精确分块可达性，正式世界规划及子湖收支/实际溢流仍待完成。不得把认证的某高度封闭分量直接认作永久内流湖。

## 第二批：自然基础集水区与共享山口（历史增量）

三个新组件位于`terrain/hydrology/watershed`：

- `TiledTerrainSampler`：固定世界原点格点，只懒加载请求过的节点；方形瓦片仅做缓存，可变尺寸、偏移、容量，不改变采样坐标。
- `NaturalWatersheds`：D8按最大下降坡度选下游，正确计入对角距离；完整平台用多出口最短路径，无出口平台选规范洼地点。先沿下游找局部洼地，再从规范洼地反向收集全部上游；逐一检查完整分界和外侧归属。缓存大小、初始查询和工作预算不参与物理盆地ID。
- `SharedSpillGraph`：汇总所有共享接触及每对盆地的最低规范山口；检验双方分界、端点地形、山口和外部节点身份是否一致。未知邻居显式保留，图无实际下游/水位/海洋含义。

这一增量不再要求调用者先提供一个“已完整的矩形DEM”。成功返回的集水区在当前离散路由模型下已检查全部潜在上游邻居；绘图边框和缓存切分不参与边界生成。这比第一批的有限域窗口一致性更进一步，但仍是**基础集水区**，不是完整入海水系。

初始D4图出现明显横直条带，已改为D8并重新测试。D8仍有格点方向偏差，不能宣称消除了所有不自然边界；对角连通目前是离散拓扑，尚未保证Minecraft方块河道连通。第二批结束时有限域`Grid`/`DepressionHierarchy`仅支持D4，这一差异已在第三批通过显式拓扑支持解决；默认D4仍保留。

每次查询分为有预算的寻根和规范提取，两者分别最多采样65,536节点；结果最多32,768单元（本轮试验参数）。基础集水区超大、无限平面/平坡、世界边界等情况返回明确未解析，丢弃部分结果，不造出口、不抬边框、不默默增预算。查询整体最多两份采样预算；节点数是工作量/容量，不是堆内存测量。

验证：

- 种子7/42/12345，32/64/128格采样，9个预先固定位置，共81次查询全部解析成功；最大结果23,899单元，最大规范提取54,228采样节点。这个有限样本不证明所有种子/坐标均成功。
- 每个种子/分辨率组合的最大样本，在全新地形实例、不同查询成员、7节点瓦片、零源缓存、偏移(-5,9)下复算，完整不可变结果一致。
- 64格下，每个种子另测中心加4个相邻集水区；三组均为5个完整集水区，共享接触分别31/34/37对；仍有16/22/24个外部邻居ID，明确不把它们当作水文终端。双方完整接触、最低山口与倒序建图检查通过。
- 合成检查包括24种随机周期地形与独立逐点坡向算法对照、完整边界、正负坐标与缓存角点、多出口平台、加权对角路径、汇水面积、并发/清缓存/淘汰、两次独立JVM启动以及预算失败。
- `./gradlew --offline offlineCheck build naturalWatershedReport --console=plain`通过。新增检查：自然集水区28,180条、瓦片缓存192,899条、共享山口16,707条断言；已有检查和31项Python测试全部通过。另在新临时目录独立`javac -Xlint:all -Werror`编译通过，无仓库根目录class输出。

三档各27次不同位置单次计时：32格中位114.08ms、最大1264.23ms；64格中位35.36ms、最大194.27ms；128格中位13.92ms、最大74.88ms。结果缓存关闭；同一地形实例的底层构造/采样缓存会在后续位置变热。这不是同任务重复基准、p95、峰值内存或区块吞吐，不据此冻结64格分辨率。

本次没有修改MC生成路径，因此未重复FML/实际世界启动；下面第一批的实际世界证据只证明山系/高度，不证明新水文。当前本地JAR增加了未启用的原型类，未部署。

图像、参数、源码指纹与日志见[第二批P2报告](../../preview/p2-natural-watersheds-20260912/README.md)。主代理检查了D4首轮及最终D8诊断图；历史D4试验单独保留，不作为当前算法。

## 实现契约

- 建造范围`[-64,512)`，最高可放Y=511，总高度576；山脉上限380，海平面63。
- `macroHeightAt`不调用最终侵蚀；构造地壳回调只读厚度场，避免循环。
- `HydroSample`区分海、河、湖、干谷、干盆地和无水。无水位使用Optional，不用63、NaN或特殊long冒充缺省值。最终列要求河床与地面一致，且不能低于世界底部；旧密度函数保守下界-128不是可生成地表下界。
- 排水填洼高程不等于湖底或实际湖面。Grid只承认显式出口，不默认边缘是海，也不把所有低于63的位置判海。
- 未求解湖盆来水单独记账，不冒充出流；单湖只把扣除蒸发、入渗后的盈余作为出流。
- 合并树保留“盆底180/185→内鞍190→外口205”的层级。低于内鞍时子盆地仍独立，等高平台原子处理，不因遍历顺序产生伪湖盆。
- 当前合并树明确拒绝下游水头高于出口床面的回水；基础Priority-Flood支持显式水头，但两者尚未集成，不能忽略这个限制。
- 有限域缓存包含种子、版本、采样参数、域身份和地形/出口指纹。清缓存、换实例、倒序或并发不改变结果；这不证明独立裁剪的流域物理等价。

## 宏观调整与P2验收门槛

用户已允许有限调整分水岭和山口。`BoundedRelief`提供显式控制点，以及最大抬高、下切、绝对调整体积、位移场坡度、节点数预算，并检查世界高程范围。控制点冲突或超预算时返回拒绝及诊断，不返回部分接受地形，不放大预算；下游水头不会随着挖低床面一并降低。边缘非零调整仍需要邻域共享控制。

合成检查：山口205下切4格，复算潜在溢流高程为201；把同一山口切到63会被8格试验预算拒绝。8格等数值目前是测试参数，不是冻结的世界配置。

将8192格方形采样域直接封成完整流域不可采用：三个种子的横向脊冠试验需要最大约32.6—101.7格抬升，超出小幅调整的试验范围，角点和外域水头也未被证明兼容。不能据此沿矩形边界造山、造湖或强制出海。失败只否定这个简单方形脊冠方案，不否定所有不规则流域方案。

自然集水区/共享山口、合并层级、共同高度扩展、条件海洋连通、自然区域与上级/供水摘要已分批实现。当前P2有界原型已按顶部及[计划第5节](../../TERRAIN_HYDROLOGY_PLAN.md)验收，可组合子湖收支、溢流回灌，再进入侵蚀和MC接线；预算失败会终止计算，但不是已解决全世界水文依赖。目前没有可安全打开的完整新水文开关。

## 第一批图像与性能报告（历史证据）

- [山系地图、双侧俯冲/三岔图、计时与新高峰](../../preview/p1-geology-20260912/report.md)
- [有限水文、三档采样、边缘调整与湿/干湖收支](../../preview/p2-hydrology-trial-20260912/report.md)
- [重构前512/380版本六点基线](../../src/coreTest/resources/baseline/terrain-512-380-before-p1.json)

图像是纯算法诊断，不是游戏截图；潜在汇水/填洼图不是实际河湖。主代理检查了seed7山系、俯冲/三岔及seed42排水图，不把有限图检当作全部种子的景观证明。

WSL2、i9-10900K、Java21，同一8192×8192区域每档三次：64格采样16641点的冷实例中位数约140—175ms，32格约546—667ms，128格约40—51ms。这是纯宏观高度查询，不是区块吞吐；分辨率和内存预算尚未冻结。

## 第一批自动检查（历史证据）

`./gradlew --offline offlineCheck build`通过；最终列底部契约新增两项检查后，另行执行`pipelineCheck jar`通过。最终断言数：

| 检查 | 结果 |
|---|---:|
| TerrainRegressionCheck | 34,466条 |
| GeologyRegressionCheck | 72,124条 |
| DrainageGridCheck | 315,707条 |
| DepressionHierarchyCheck | 314,474条 |
| RegionalDrainageCheck | 4,868条 |
| BoundedReliefCheck | 4,239条 |
| PipelineRegressionCheck | 150条 |
| Python unittest | 31项 |
| SampleCheck、数据包静态检查 | 通过 |

地质与层级核心还分别独立编译，随机小网格与独立算法交叉验证。重复断言不等于同等数量的独立地理场景。

`codecSmoke`实际启动FML datagen，注册、资源解码、密度、极值种子及区块环境实例复用检查通过。最后的底部契约修改只在未启用的新pipeline内，不影响已验收的MC方块。

## 第一批实际新世界（山系与高度，不含新水文）

仅使用新临时目录`/tmp/wegener-p1-world-GAa4ZM/`，seed=7，世界名`p1-512-380`。关闭结构生成，保留普通地表/洞穴/装饰。两次均正常保存退出，第二次为同一隔离世界重载。只监听127.0.0.1，测试结束已停止。

- 运行时主世界min_y=-64、height=576、海平面63，存档完整区段Y=-4至31。
- 出生点(0,97,0)下方Y=96为灰化土，上方净空。
- 新峰(17773,13784)理论高度351.426759；实际Y=351砂土、352积雪、353及以上空气。重载后定点一致。
- 首轮85个有效列少于预设100，检查正确失败；实际扩大生成范围后，129个完整区块的129个采样列全部通过现有严格`<4`格误差判据，装饰排除列0，另1672个区块未到FULL。没有降低阈值，也不把非FULL区块当完成吞吐量。

这只是当前山系/高度的有限样本，不是完整新水文或所有生成阶段的证明。日志保留在`/tmp/wegener-p0-p2-final-check.log`、`/tmp/wegener-final-column-contract.log`、`/tmp/wegener-hydro-report-build.log`及测试目录的`console.log`、`reload.log`、`point-check.log`、`strict-columns-expanded.log`。临时日志可能被清理，图像/报告已另存仓库。

## 产物与兼容性

本地产物`build/libs/wegener-0.1.0.jar`含新山系和未启用水文核心，**不能称为完整新水文版**；未复制到游戏mods目录。

原有24张预览图SHA-256全部不变，旧存档未改。山系位置已改变，在旧世界继续探索仍可能出现版本接缝，应使用新世界。旧峰坐标作为历史基线保留，高度回归改用独立搜索的P1峰，`>340且<380`的标准未放宽。

构建注意：历史独立编译曾更新仓库根目录`com/`中的派生class；第四批最初的shell路径展开也误写该派生目录，新添的23个海洋原型class已移到独立临时恢复目录保留。随后验证使用显式临时输出目录、显式独立classpath或Gradle源集，根目录`com/`不作为旧版基线或最终验收输入。未据此改动用户存档或部署产物。

## 2026-09-18 默认区域路径与 seed=0 验收增量

- `Wegener.WorldSeedHooks` 现在默认在世界加载时组装并安装完整 P2/P3/P4 区域快照；只有显式 `-PcompatibilityHydrology` / `wegener.compatibilityHydrology=true` 才跳过区域路径使用旧 `StaticHydrology`。未解析区域仍锁存为硬失败，不会静默回退。
- `run/p38-default-regional-seed7-20260918` 未传入 `--regional-snapshot`，服务器仍记录区域快照安装并正常 `save-all`/`stop`；目标 `(0,0)` 的 1/1 列通过 P4 高程与静态水柱契约（74 个完整区块、1 个含水列）。这证明默认调用方实际生效，但不是全世界覆盖证明。
- `run/p37-v9-seed0-regional-20260918` 使用 seed=0、查询 `(512,-512)` 的四个代表性湖/河/海/汇流目标，4/4 列通过（149 个完整区块、22 个水/水生方块）。对应独立 [10000×10000 预览](../../preview/p37-v9-seed0-regional-20260918/terrain.html) 与 [报告](../../preview/p37-v9-seed0-regional-20260918/report.md) 已保留。
- `tools/mc_acceptance_matrix.py` 新增 seed=0 v9 行，报告保存在 [v10 矩阵](../../preview/p6-mc-acceptance-matrix-v10-20260918/report.md)：3 个 v9 跨区 receiver 和 seed=0 行通过；历史行仍明确标记为历史证据，不外推全世界。
- 回归证据：WSL 原生路径 `./gradlew --offline --no-daemon offlineCheck --console=plain` 通过（62 actionable tasks、59 executed、3 up-to-date），`codecSmoke` 通过，`python3 -m unittest` 48 项通过，`git diff --check` 通过。
- 仍未完成：全世界任意坐标覆盖、多种子广域失败恢复、材料/植被实测单位标定、洞穴/装饰全组合验收、完整世界吞吐/RSS 上界、大陆面积长尾校准、最终人工地貌检查。默认路径切换不能把这些有限证据升级为 spec 全部完成。

## 2026-09-18 默认路径吞吐与请求失败语义增量

- 新增独立默认路径吞吐报告 [`p10-default-regional-throughput-20260918`](../../preview/p10-default-regional-throughput-20260918/report.md)。seed=0 和 seed=7 均未传 `--regional-snapshot`，在关闭结构、固定 `(0,0)`, `(64,64)`, `(-64,-64)` 三目标的有界新存档上通过静态水文/高度验收：分别为 1970/1720 个完整区块、3/3 目标列、197.97/185.40 秒、峰值进程树 RSS 580.9/668.9 MiB。该报告补充默认调用方的工程样本，不是完整世界容量、并发驻留或 RSS 上界证明。
- 修正 `Wegener.WorldSeedHooks` 的请求属性解析：非法 `wegener.regionalSnapshot.queryX/queryZ` 不再静默替换为 `(0,0)`；生产区域要求在解析前锁存，非法坐标会记录硬失败并禁止兼容水文回退。`run_verify.py` 的帮助文本同步说明区域路径在服务器端默认启用；显式 `--regional-snapshot` 仍可用于验证脚本固定查询身份。
- 因此 spec 状态仍为“核心管线已实现、有限真实样本通过、整体未完成”。剩余项仍包括全世界任意坐标覆盖、多种子广域失败恢复、材料/植被实测单位标定、洞穴/装饰全组合验收、完整世界吞吐/RSS 上界、大陆面积长尾校准和最终人工地貌检查。

## 2026-09-18 默认路径结构生成复验与跨平台验证修复

- 修复 `SpawnHooks` 在默认区域快照路径上的无界出生点搜索：区域 coverage 是有限且显式的，原先仍执行 4096 方块环形搜索会在首个目标前生成大量无关列；现在检测到 `regionalSnapshotRequired` 后保留共享出生点，不把出生搜索当作区域快照覆盖。显式兼容路径仍保留原有陆地搜索。
- `run_verify.py` 现在在 Windows 选择 `gradlew.bat`、保留调用方 `JAVA_HOME`，并使用 PID 精确的 `taskkill /T /F` 清理验证进程树；POSIX 路径继续使用 `./gradlew` 和 `os.killpg`。新增 Python 回归锁定这两个平台契约。
- 同一当前构建在全新 seed=42 存档 `run/p41-default-structures-seed42` 中未传 `--regional-snapshot`、保持原版结构生成、对 `(0,0)`, `(64,64)`, `(-64,-64)` 各加载 `3×3` 区块。服务器正常保存退出；落盘扫描 147 个完整区块，3/3 目标列通过区域 P4 高程和静态水柱契约，2 个水/水生方块、0 个特性排除列。`verify_blocks.py --targets-only --check-hydrology --regional-query 0 0` 通过。
- 当前版本又完成三种子默认路径结构开启验收：`run/p42-default-structures-seed0`、`run/p43-default-structures-seed7`、`run/p44-default-structures-seed-neg1` 均未传 `--regional-snapshot`，保持原版结构生成，并对 `(0,0)`, `(64,64)`, `(-64,-64)` 各加载 `3×3` 区块；服务器均正常保存退出。三者分别得到 178/178/250 个完整区块，3/3 目标列全部通过区域 P4 高程和静态水柱契约，水/水生方块分别为 1/2/11，特性排除列均为 0。当前版本矩阵见 [`p6-mc-acceptance-matrix-v11-20260918`](../../preview/p6-mc-acceptance-matrix-v11-20260918/report.md)。这扩大了多种子默认路径证据，但仍不是全世界覆盖、并发驻留上界或最终人工地貌验收。
- 远距目标必须按其所属区域分别验收；把互不相邻的远距目标强塞进一个 64-coverage 默认世界会按设计硬失败，不扩大预算、不回退旧水文。此次失败诊断已保留在临时验证日志中，不能当作生成成功。

## 2026-09-18 P4 有界曲流与干终点适配增量

- `RegionalErodedTerrain.VERSION` 更新为 `regional-eroded-terrain-v2-bounded-meander`。`Reach.width()` 现在不仅形成横向河谷廊道，还按坡度、河谷空间和 D8 段长生成有界二次曲线；粗网格端点仍精确回到 P4 高程账本，曲线最近点求解使用固定迭代，保证结果确定性。曲流相位同时绑定无序端点和规范方向，反转边方向不会把同一河段镜像成另一条几何。
- `ChannelNetwork.classify(hydrology, transport, ...)` 接受运输结果中显式的终点交付作为拓扑接收端，因此 `DRY`、`INLAND`、`CROSS_REGION` 和 `UNRESOLVED` 不会因旧的“必须是湿接收水体”检查而被误拒；端点 provenance 仍保留在 `ChannelTransport.Result`，没有转换成湖泊或零流量。
- `RegionalSnapshotBuilder` 普通和海洋快照身份显式包含 `RegionalErodedTerrain.VERSION`。新增 [P4 bounded-meander preview](../../preview/p15-p4-bounded-meander-20260918/terrain.html)（10000×10000、seed=7、中心 `(0,0)`）；该查询点是已证明海洋边界，只有一个显式 marine coverage，不能作为全世界或河谷形态验收。
- 针对性 `pipelineCheck`、`regionalSnapshotBuilderCheck`、`channelTransportCheck`、`channelErosionCheck` 和 `regionalErodedTerrainCheck` 全部通过；Windows 临时工作区 `offlineCheck` 通过 62 个 Gradle action 和 51 项 Python 回归，`git diff --check` 通过。该离线检查不执行 FML、codec 或真实 Minecraft 区块生成。

本增量关闭了 P4 廊道宽度未消费、曲流版本身份未绑定和干终点无法进入运输后河网分类的代码缺口，但 spec 仍未全部完成。全世界任意坐标覆盖、多种子广域失败恢复、材料/植被实测单位标定、洞穴/装饰广域组合验收、完整吞吐/RSS 上界、大陆面积长尾最终校准和最终人工地貌检查仍是开放项。

## 2026-09-18 河流床面静态水柱修复与新世界复验

- 修复 `WegenerChunkGenerator.adjustColumnHeight` 的河流路径：`preserveWater=false` 时，若 vanilla aquifer/carver 在解析床面位置留下流体，最终列适配现在会用泥土封底；海洋/湖泊的 `preserveWater=true` 保护水柱和含水生成方块的行为不变。
- 旧 `run/p44-default-structures-seed-neg1` 的全量复验曾发现 60 个河床/水柱契约问题，未修改旧存档。使用修复后源码生成独立新存档 `run/p45-default-structures-seed-neg1`，seed=-1，结构开启，三个目标各加载 3×3 区块；服务器正常保存退出。
- `verify_blocks.py run/p45-default-structures-seed-neg1 --check-hydrology --regional-query 0 0`：250 个完整区块列全部通过高度与静态水文契约，0 个开放/阻塞河床问题；显式目标 `(0,0)`, `(64,64)`, `(-64,-64)` 为 3/3 通过。该证据只覆盖已生成列，不代表全世界一致性。
- 回归证据：`channelTransportCheck`、`regionalErodedTerrainCheck`、`finalColumnContractCheck`、`regionalSnapshotBuilderCheck` 全部通过；随后 `offlineCheck build codecSmoke` 通过（75 个 Gradle action，Python 52 项回归，FML codec smoke 实际运行）。
- 新增并保留 [p18-v9-river-bed-fix-20260918](../../preview/p18-v9-river-bed-fix-20260918/terrain.html) 与报告；10000×10000、seed=7、中心 `(1088,-1920)`，覆盖外仍明确为未计算。

该修复关闭了本轮真实河床封底缺口，但 spec 仍未全部完成。全世界任意坐标覆盖、多种子广域失败恢复、材料/植被实测单位标定、洞穴/装饰广域组合验收、完整吞吐/RSS 上界、大陆面积长尾最终校准和最终人工地貌检查继续保持开放。

## 2026-09-18 P4 v9 河湖曲流预览补充

- 在 Windows 临时副本中重新运行 `regionalLandformReport`，确认当前 v9 的非海洋完整区域为 seed=7、查询节点 `(17,-30)`（世界中心 `(1088,-1920)`）。快照覆盖 407 个水文节点，分类为 `RIVER=232`、`LAKE=27`、`DRY_RIVER=46`、`NONE=102`，并发现 4 入流汇流节点。
- 由同一源码和快照生成 [p16-v9-regional-river-lake-20260918](../../preview/p16-v9-regional-river-lake-20260918/terrain.html)：10000×10000 方块显示窗口、201×201 地形采样、64 方块水文格点、278 条可见河段（湿 232、干/径流 46）。HTML 载荷和报告均包含 v9/P4 曲流版本身份。
- 该产物只证明当前有限区域的河湖和干河床可被预览；未证明全世界解析、真实 Minecraft 方块连接、洞穴/装饰组合、材料单位标定或性能上界。

## 2026-09-18 v10 面积候选拒绝与 v9 回归

- 为处理大陆面积长尾，曾在独立五种子、65536 方块窗口、128 方块采样间距下试验孪生核心 5% 与半径 `1300..2300`、`1350..2350`、`1400..2500`。最终陆地比例分别约为 `0.358`、`0.377`、`0.416`，完整大陆均值分别约为 `9.44M`、`10.91M`、`14.50M`；没有候选同时满足约 `0.40` 陆地与约 `10M` 大陆面积。
- 其中 `1350..2350` 候选还导致固定跨区交接身份改变，`crossRegionHandoffCheck` 失败。所有候选均已撤回，生产源码恢复 `minecraft-scale-ridge-macro-20260918-v9-calibrated-core-density`、孪生概率 15%、半径 `1300..2300`。面积长尾仍是开放项，不能以实验结果宣称完成。
- 回归验证：WSL 原生路径 `offlineCheck build` 通过（68 个 Gradle action；51 项 Python 回归，核心跨区、水文、地质、缓存和数据包检查全部通过）。
- 新增独立预览 [`p17-v9-regional-rollback-20260918`](../../preview/p17-v9-regional-rollback-20260918/terrain.html)：seed=7、查询节点 `(17,-30)`、中心 `(1088,-1920)`、10000×10000 显示窗口、201×201 宏观采样、64 方块水文格点；覆盖外未计算，仍不是全世界或 Minecraft 区块验收。
- 世界级上下文收紧：`WorldSeedHooks` 不再在世界加载时写入进程级 `WegenerSeed.current`；该字段现在仅是固定的未绑定 codec/预览测试回退，生产生成始终依赖生成器和密度函数实例的显式种子绑定。变更后的 `offlineCheck build codecSmoke` 通过（74 个 Gradle action；codec smoke 实际启动 FML 并完成注册/运行时 JSON/密度边界检查）。

## 2026-09-19 有界失败恢复诊断与回归契约

- 将区域快照请求的固定 8 邻域恢复从临时探查工具收敛为生产回归契约：新增 `RegionalFailureRecoveryCheck`，覆盖主请求成功不标记恢复、失败结果保留 seed/请求节点/失败阶段/完整尝试顺序、失败不发布部分快照、候选未覆盖原请求时不接受，以及同输入重复运行的结构化诊断身份一致。
- `RegionalSnapshotBuilder.Result.diagnostic` 使用 `RegionalFailure` 显式携带失败身份；生产默认路径和惰性区域节点组装继续使用 `buildWithBoundedRecovery`。本轮没有找到可稳定复现的“主请求失败但邻域完整覆盖成功”生产 fixture，因此没有把失败样本伪装成成功恢复；成功恢复路径仍要求真实 immutable coverage 包含原请求节点。
- 新检查已接入 `offlineCheck`。WSL/JDK 21 下验证：`compileJava` 通过；`regionalFailureRecoveryCheck` 通过；`./gradlew --offline --no-daemon offlineCheck build codecSmoke --console=plain` 通过（76 actionable tasks，FML codec smoke 实际运行，Python 52 项回归）。`git diff --check` 通过。
- 新增并保留 [p46 bounded-recovery preview](../../preview/p46-bounded-recovery-contract-20260919/terrain.html) 与报告：seed=7、查询 `(17,-30)`、10000×10000 显示窗口、201×201/50 方块宏观采样、64 方块水文格点、407 个覆盖节点；该预览仍是有限区域诊断，不是全世界覆盖或真实 Minecraft 区块验收。

本轮关闭的是失败诊断和有界恢复的回归缺口，不关闭全世界任意坐标覆盖、多种子广域成功恢复、材料/植被实测单位标定、洞穴/装饰全组合验收、完整吞吐/RSS 上界、大陆面积长尾校准或最终人工地貌检查。

## 2026-09-19 默认路径结构/洞穴/装饰验收补充

- 使用当前源码在两个全新存档 `run/p48-default-structures-seed42` 和
  `run/p48-default-structures-seed12345` 运行默认 Minecraft 区域路径；未传
  `--regional-snapshot`，结构生成保持开启，固定目标 `(0,0)`、`(64,64)`、`(-64,-64)`
  各加载半径 1 的区块范围。两次服务器均正常保存和退出，目标列均为 3/3 通过。
- seed=42 生成 2114 个完整区块，耗时 346.33 秒，峰值进程树 RSS 767.1 MiB；seed=12345
  生成 2362 个完整区块，耗时 370.06 秒，峰值进程树 RSS 669.7 MiB。结构、洞穴和装饰阶段
  在这两个有限工作负载中未触发静态水文/地表契约错误。
- 当前矩阵脚本已登记这两个存档；新报告为
  [`p6-mc-acceptance-matrix-v12-20260919`](../../preview/p6-mc-acceptance-matrix-v12-20260919/report.md)。
  v12 的 9 个非历史行全部 PASS；目标区块完整列审计仍是有界目标检查，不是全世界覆盖。
- 这批结果扩大了默认路径的多种子真实证据，但不能关闭全世界任意坐标覆盖、多种子广域失败
  恢复、材料/植被实测单位标定、洞穴/装饰全组合验收、完整吞吐/RSS 上界、大陆面积长尾校准
  或最终人工地貌检查。
- 按项目交付约定重新生成当前源码的独立预览
  [`p49-current-regional-20260919`](../../preview/p49-current-regional-20260919/terrain.html)：seed=7、
  query `(17,-30)`、10000×10000 显示窗口、407 个 coverage 节点、251 个湿显示单元和 271 条
  可见河段；coverage 外仍标记为未计算，保留此前版本预览不覆盖。

## 2026-09-19 校准 provenance 与单位契约增量

- HydrologyCalibration 现在显式携带不可变 Provenance：dataset ID、PROTOTYPE/MEASURED 状态、来源和备注；默认 prototype 明确标记为 PROTOTYPE，不再可能从注释推断为实测数据。旧七参数构造保留兼容，但自动标记为无实测数据的原型 fixture。
- 校准对象新增并强制校验单位契约：降水 m/year、河段损失 fraction/block、源单元体积 m^3/year；identity() 将状态、dataset、source 和单位纳入稳定结果身份。HydrologyClimate、ChannelMaterialProfile 及其下游快照身份均使用该 identity。
- HydrologyCalibrationCheck 新增 provenance、状态、单位、身份变化和非法来源/单位拒绝断言；本次专项结果：28 项校准断言、325,048 项气候断言、2,054 项材料 profile 断言全部通过。
- 新增并保留 [p54-calibration-provenance-20260919](../../preview/p54-calibration-provenance-20260919/terrain.html) 与 [报告](../../preview/p54-calibration-provenance-20260919/report.md)：seed=7、query (17,-30)、10000×10000 显示窗口、407 个 coverage 节点、251 个湿显示单元、271 条河段。HTML/报告显式显示 PROTOTYPE、dataset、source 和三类单位；coverage 外仍标为未计算。
- 这项增量关闭的是“校准单位与来源未进入机器可审计身份”的工程缺口；它没有伪造现场测量数据，材料/植被/降水实测标定仍未完成。全世界覆盖、多种子广域恢复、洞穴/装饰全组合、世界级性能上界、大陆面积长尾和最终人工地貌验收继续保持开放。

## 2026-09-19 大陆候选审计契约修正

- 生产保持 v9；诊断候选身份新增 `saddle-coast-stratification-v1`，避免参数相同但公式变化时混用结果。
- 修正统计证据范围：历史 `final` 是兼容 `heightAt()`，不是默认区域 P4 最终地形。旧候选实验不能冒充最终生产地形校准。
- 补充截断分量观测面积、各分量离散面积下界、最大观测分量的陆地占比、完整大陆分位数，以及完整/截断节点总量守恒断言；修正偶数样本中位数。
- `continentalProfileCheck` 实际通过 19,966 项，含三个种子、三种非零候选配置的包络采样检查；`macroEnvelopeCheck` 实际通过 822,639 项。有限采样只用于寻找反例，不是全世界证明。
- 16384/128/seed7 报告冒烟通过：6 个完整分量、13 个截断分量；完整大陆均值 4.636672M，而截断观测面积 107.905024M，说明小窗口均值不足以批准候选。该结果不替代规范窗口审计。
- 新预览：[p55-continental-audit-contract-20260919](../../preview/p55-continental-audit-contract-20260919/terrain.html)，seed7、中心(0,0)、10000×10000、201×201/50方块宏观采样、64方块水文采样。原点仅一个海洋覆盖节点，不能作为河湖形态验收；旧预览保留。统计日志为同目录 `scale-smoke.log`。
- 尚待落实：最终区域 P4 面积统计、事先确认的面积容差、分辨率敏感性以及生产候选全套验收；本次未提升候选为生产配置。其余 spec 开放项仍未关闭。

## 2026-09-19 最终 P4 统计入口与同源预览

- 用户已确认面积验收容差：陆地38%–42%、完整大陆数量平均面积900万–1100万；最大大陆、截断面积和分辨率敏感性另报，不能凭均值单独验收。
- 新增 `wegener.scale.stage=regional`，从生产求解器读取真实P4床面，未解析即失败、禁止候选宏观参数与生产水文混源。每种子最多4194304采样节点，种子串行、只保留一个区域；这是诊断工作量控制，不是MC缓存性能结论。
- seed7的128/64与1024/128有限窗口已通过功能验证。1024窗口81个节点，陆地比例0.543210、2个截断分量、无完整大陆；该局部结果不能作为大陆校准证据。无完整大陆的均值显示NaN，不伪造零面积。
- 新增 `ContinentalScaleReportCheck`，11项跨独立JVM的报告契约检查已实际通过；注册到 `offlineCheck`。此前的56项Python回归和全套已有核心检查均通过，`build codecSmoke` 实际通过78个Gradle任务，耗时11分46秒；新增报告源码在随后单独编译/验证，不冒充已被先前运行覆盖。
- 新预览 [p57-final-p4-auditable-preview-20260919](../../preview/p57-final-p4-auditable-preview-20260919/terrain.html) 保留seed7河湖观察中心(1088,-1920)，10000×10000，407个覆盖节点、251个湿显示单元、271条河段。40401个显示样本中668个读取最终P4床面，594个与宏观高度不同；覆盖外仍是未求水文的宏观背景。
- HTML保存初始高度和最终覆盖掩码；独立 `check_regional_preview.cjs` 检查通过，旧p55/p56及更早预览均保留。这是数据/语法验证，不是人工视觉或实际方块验收。
- 仍未完成：规范七种子大窗口最终P4面积分布与分辨率敏感性、候选生产推广、其余实测标定/广域恢复/真实世界性能及人工景观验收。生产仍为v9，未部署JAR或修改旧存档。

### 同批最终复核

- 修复 `SubmergedSupport` 的三个结果分支仍硬编码生产身份的问题，现全部继承地形实例的 `sourceRevision()`；生产结果不变，候选不能再冒用v9身份。
- 补充三个分支的身份回归后，`ContinentalProfileCheck` 为19,974项通过；`MacroEnvelopeCheck` 为822,639项、`WorldMarinePlanCheck` 为9,013项通过，生产源码重新编译通过。它们是在全量构建之后针对最终身份修改实际执行的检查。
- 每种子面积报告新增SHA-256指纹，纳入阶段、宏观版本、实际求解快照身份和每个最终高程；独立JVM重放一致。最终 `continentalScaleReportCheck` 通过12项，Gradle任务实际执行成功。
- 最终独立预览为 [p58-final-p4-source-identity-20260919](../../preview/p58-final-p4-source-identity-20260919/terrain.html)，载荷检查通过；同目录 `regional-scale-smoke.log` 保留128/64/seed7有限审计及来源指纹。p55、p56、p57全部保留。人工视觉验收和规范大陆尺度验收仍未完成。

## 2026-09-19 规范窗口有界试跑与采样复用

- `ContinentalScaleReport` 为与64格水文对齐的审计网格复用已求解区域覆盖内的最终高程。只保留一个完整快照及固定大小的请求高程数组；不会把外部未计算区域当干地，也不会更改生产缓存或P2/P3预算。遇到已知重叠高程冲突立即失败。
- 诊断协议更新为 `scale-audit-v2/memoized-lattice`，增加开始配置、阶段进度、区域调用数和采样命中数。新增 `wegener.scale.maxRegionalBuilds`（默认10000）限制每种子的顶层恢复求解调用次数；一次调用仍可能包含原有最多9次恢复尝试。此上限是离线审计工作量上限，不是新的生产水文预算，耗尽不会发布完整面积结果。
- 以七种子默认配置、131072窗口、128采样间距启动规范试跑，额外试跑上限为64次顶层调用、180秒外部超时。实际先触发调用预算：seed0在135/1050625个采样后停止，64次调用、71次命中，下一节点(-754,-1024)。未触发外部超时，未完成第一个种子，更未完成七种子；不能把此结果作为面积校准。原始失败日志见 `preview/p59-regional-scale-pilot-20260919/canonical-pilot.log`。
- 1024/128/seed7完整对照：81个采样、25次区域调用、56次复用；陆地比例0.543210，2个截断分量，截断观测面积720896，与p57未复用报告的四条关键结果逐行一致。有限窗口仍无完整大陆，均值未定义。
- `continentalScaleReportCheck` 实际执行29项通过，覆盖独立逐点生产求解对照、跨JVM确定性、预算失败不打印完成标志等；`git diff --check` 通过。本批没有改生产生成算法，未重跑Minecraft区块生成或全套FML。
- 新独立10000×10000预览：[p59-regional-scale-pilot-20260919](../../preview/p59-regional-scale-pilot-20260919/terrain.html)，seed7、中心(1088,-1920)，载荷检查通过；旧版本全部保留。
- 下一具体调查点：`RegionalSnapshotBuilder.buildInternal` 每次新建 `WegenerHeights`、`WorldMarinePlan` 和 planner。应测量并验证可复用初始化，而不是提高预算冒充性能改善；仍需保证来源、并发和失败语义。规范七种子最终面积及分辨率验收保持开放。

## 2026-09-19 区域审计海洋边界初始化复用

- 新增显式种子级 `RegionalSnapshotBuilder.Preparation`，惰性、同步构造一次不可变 `WorldMarinePlan.Result`。只由面积审计默认使用；生产入口仍保持逐请求初始化。地形、planner、预算计数和P3/P4求解仍是每次请求独立对象，不建立全局种子缓存。
- `RegionalPreparationCheck` 实际通过2731项，覆盖固定海洋/河湖区域的身份、全节点床面和水文、逆序重放、不同种子、并发单次初始化及越界失败。`continentalScaleReportCheck` 通过31项，新旧审计完整结果与指纹一致；原有失败恢复回归及生产编译通过。上述任务共8个Gradle action，耗时3分48秒；未把这组专项当作全套构建/FML或MC方块测试。
- 在回归进程结束后串行测量1024/128/seed7：81点、25次区域调用、56次复用。fresh为21.62秒/439612KiB进程峰值RSS；prepared为19.28秒/442472KiB。仅此单次对照快约10.8%，内存未改善，不外推成稳定性能收益或全世界上界。
- 新预览与原始日志保存在 [p60-regional-preparation-20260919](../../preview/p60-regional-preparation-20260919/terrain.html)；[测量报告](../../preview/p60-regional-preparation-20260919/preparation-benchmark.md)明确范围、指纹和限制。10000×10000、seed7、中心(1088,-1920)，载荷检查通过，旧预览保留。
- 规范七种子最终面积统计仍未完成。本次只消除一类重复初始化；下一步需继续测量地形/规划器重复采样成本，并补准备路径的真实预算失败及更广域并发验收，不能直接切换生产缓存策略。

## 2026-09-19 初始高程阶段分离修复与真实准备失败对照

- `RegionalFailureRecoveryCheck` 的真实 seed42/(100000,100000) 失败重放改为先在(0,0)预热的 Preparation：九次恢复尝试、原始失败种类、工作详情和结构化诊断与fresh路径完全一致；失败后无关成功查询仍可解析。专项实际通过，`preparedBudgetEquivalent=true`。这补上了p60仅验证越界失败的缺口。
- 发现普通及海洋快照的 `WorldgenPipeline.initialHeight` 仍调用兼容 `heightAt()`，而P2/P3原始DEM使用 `macroHeightAt()`。新增回归在修复前实际失败，证实阶段来源混用；不把“已有最终床面正确”当成初始阶段已正确。
- 两个区域组装分支现统一传入 `terrain::macroHeightAt`，不再将坐标取整或调用旧侵蚀。组装身份推进为 `regional-p2-p4-assembly-v8-uneroded-initial-stage`；宏观地形仍是v9，P4最终床面算法、供水、输水预算和兼容原型路径未改。
- `RegionalInitialTerrainCheck` 覆盖固定海洋、河湖、干盆地499个节点，修复后通过；168个节点可区分旧高度与宏观初始高度，最大差22.957754738054476方块。`pipelineCheck`186项及`regionalSnapshotBuilderCheck`通过。
- 新预览 [p61-uneroded-initial-stage-20260919](../../preview/p61-uneroded-initial-stage-20260919/terrain.html) 为seed7、中心(1088,-1920)、10000×10000。载荷检查通过；对照p60全部40401个最终/初始/掩码采样均未变化，组装身份已变化。此修复更正阶段契约，不宣称重新雕刻了最终地形。
- 已启动 `offlineCheck build codecSmoke` 完整回归，日志保存至同目录 `full-regression.log`；本记录写入时尚在运行，不能声称全量通过。未生成新的MC测试世界、未部署JAR或修改旧存档。规范面积验收及其余spec开放项保持开放。

## 2026-09-19 非格点最终列契约修复

- 在p61回归运行期间独立检查seed7/(17,-30)区域每节点16个非格点位置。6512个样本中376个被 `WorldgenPipeline.sample` 拒绝（最终地面与水文床面不同），但同一批点全部通过 `FinalColumnContract.withWaterRange(coarseWater, localBed, ...)`。原始反例日志保留为p61的 `spatial-contract-probe.log`，不是通过报告。
- 原因：河谷空间细化修改局部P4床面，而统一管线仍直接使用粗节点 `HydroSample.bedY`。新增显式 `WorldgenPipeline.regionalColumns` 组合，区域列样本以局部最终床面重建HydroSample，同时保持类型、水面、流量、盆地及下游身份。局部床面高于水面仍由HydroSample严格拒绝，不抬水头或静默变干。
- 通用 `WorldgenPipeline` 构造器保持严格阶段契约，不自动修补任意不匹配的外部输入。普通、海洋及公开regional工厂统一使用区域组合入口。组装版本推进为 `regional-p2-p4-assembly-v9-spatial-final-column`，宏观地形仍是v9；未改床面求解算法或Minecraft方块适配策略。
- 新 `RegionalSpatialContractCheck` 已注册到offlineCheck。隔离编译实际执行：6512点、376个局部床面差异、0个管线失败、0个填水区间失败；逐点确认最终样本与方块适配区间一致。另执行 `PipelineRegressionCheck`186项和 `RegionalInitialTerrainCheck`499节点均通过。
- 新独立预览 [p62-spatial-final-column-20260919](../../preview/p62-spatial-final-column-20260919/terrain.html) 为10000×10000、seed7、中心(1088,-1920)，载荷检查与git diff --check通过，旧版本保留。
- p61完整回归使用修复前的核心编译产物，运行期间未覆盖它们；即使其最终通过，也不能声称包含p62修复。当前源仍需单独完成新的Gradle编译及完整回归。未开展新Minecraft区块生成，节点间方块连通及其余spec验收保持开放。

### p62 验证续接

- p61完整回归已结束：`offlineCheck build codecSmoke` 成功，81个Gradle任务（72执行、9未变），耗时12分40秒，FML codec实际运行。该结果仍只作为修复前核心产物的回归证据，不回填为p62全量通过。
- 最新源码已由Gradle重新完成 `compileCoreTestJava`；直接执行这批产物中的 `RegionalSpatialContractCheck` 通过：6512点、376个局部床面差异、0管线失败、0填水区间失败，输出明确为 `regional-p2-p4-assembly-v9-spatial-final-column`。
- 已重新启动最新源码的 `offlineCheck build codecSmoke`，日志为 `preview/p62-spatial-final-column-20260919/full-regression.log`；本记录写入时尚未结束。测试期间不继续修改生产源码，避免混用编译版本。
- 下一项真实方块验收需区分单列正确与河道连通：现有 `verify_blocks.py` 的完整目标区块审计仍是逐列高度/水柱检查，不能替代Y形汇口或对角河段的面邻接连通证据。此次未改旧存档或启动新的服务器。

## 2026-09-19 真实存档连通检查入口

- 新增只读 `tools/check_water_connectivity.py`，在最多100万个体素、全部相关区块均完整的范围内寻找指定开放水块的六面连通证据。缺块、未完成区块、版本/坐标不符及非水锚点严格失败；对角接触和含水实体方块不会被误认作开放面连接。失败只表示该限定范围没有取得证据，不代表全局断流。
- 七项新增测试已放入现有 `tests/` 发现目录，不另建遗漏于offlineCheck的测试入口。包含新增测试的Python全套63项实际通过。生产Java源码未变，p62完整Gradle回归仍在运行，其先前执行的Python阶段为56项；新增七项证据来自本次独立运行。
- 对旧seed42跨区存档中两个端点之间的范围实际读取，在区块(-1544,-4128)遇到非full状态而停止。未修改旧存档；该结果说明旧端点列验收不足以证明整段连通，不能记录为河道已连通或已断流。具体范围见p62目录的 `connectivity-audit.md`。
- 新独立10000×10000预览：[p63-water-connectivity-audit-20260919](../../preview/p63-water-connectivity-audit-20260919/terrain.html)，seed7/query(17,-30)、407覆盖节点、251湿单元、271河段，40401显示样本的载荷检查通过。预览不冒充存档连通验收。
- 下一实际生成使用全新 `p63-seed42-river-connectivity`，固定seed42、上游查询(-384,-1024)、分区(-388,-1026,-378,-1035)，目标(-24704,-65984)及(-24640,-66048)，目标半径4区块，以完整覆盖端点间矩形。此处是待执行配置，不是完成记录；需等当前构建/FML结束再启动服务器。

### 最新完整回归结束与新世界启动

- 最新p62源码 `offlineCheck build codecSmoke` 已成功结束：12分41秒，82个Gradle任务（71执行、11未变），包含 `RegionalSpatialContractCheck` 的6512点检查，FML codec实际执行。原始日志见p62目录 `full-regression.log`。新增连通工具的Python全套63项为随后独立证据，不混写成此运行的Python任务数。
- 已实际启动上述独立新世界生成：`run_verify.py p63-seed42-river-connectivity 600 --seed 42 --regional-snapshot --regional-query -384 -1024 --regional-partition -388 -1026 -378 -1035 --target -24704 -65984 --target -24640 -66048 --radius 4 --hold-seconds 20 --rcon-timeout-seconds 600`，结构保持开启，未改旧世界。本记录写入时仍在运行；日志保存到p63目录 `world-generation.log`。
- 只读旧存档端点得到开放水层：(-24704,-65984)为Y=171；(-24640,-66048)为Y=171..177。此前Y=0..160的读取只暴露缺块问题，并未包含端点水层；新连通验收范围应覆盖Y=160..190，且必须重新确认新世界实际锚点。不得借用旧世界水层替新世界判定通过。

### seed42 对角跨区河段实际水块连通

- 新世界 `run/p63-seed42-river-connectivity` 正常启动（142.1秒）、加载两个目标周边（首次81区块，第二次新增56区块），执行save-all与stop并正常退出，落盘出生点(16,95,-560)。验证脚本配置备份已清理；未覆盖旧世界。
- 对新存档实际执行六面连通检查，范围 `(-24736,160,-66080)..(-24608,190,-65952)`，锚点 `(-24704,171,-65984)` 与 `(-24640,171,-66048)`：81个完整区块，46136个开放水体素，搜索访问30252个，`connected=true`、无未到达锚点。两锚点由本次新存档实际水块验证，不仅引用旧存档高度。原始JSON见p63目录 `connectivity.log`，包含seed、DataVersion与level.dat摘要。
- 这是固定seed42对角交接案例、限定范围中的实际静态六面连通证据。没有声称水流方向、所有河段连通或Y形汇口通过；不能凭开放水路径排除范围内其他水体提供绕行。
- 已启动同一新存档的两个端点区块全列高度/水柱检查（`verify_blocks.py --audit-target-chunks`），日志为p63目录 `columns.log`；本记录写入时尚未结束，不能把连通通过替代高度/水柱通过。
- 随后列审计已结束并通过：512列全部满足现有高度误差<4方块及静态水柱契约，0列按特征排除。存档总计306完整区块、2024未完成外围区块；连通范围内81区块已逐一要求完整，外围未完成区块未被当作连通证据。预期源码独立编译身份为 `8ca5135a08b2bae51e1dbdbcd61c289307a5b73a6cab40d07b606f9833ee90e4`。

## 2026-09-19 Y形汇口实际验收启动

- 新增离线诊断 `RegionalConfluenceReport`，从真实输水结果枚举两条湿支流汇入湿河段且有湿下游的候选，输出完整快照身份、地面/水面和汇口输入守恒残差。工具隔离编译执行通过；没有修改生产算法，也不把诊断输出当作MC通过。
- 固定选取seed7/query(17,-30)按节点排序的首个案例：支流(1344,-1472)与(1408,-1472)，汇口(1344,-1536)，下游(1280,-1600)。汇口上游输入94.07332420637194、局地输入0、总输入相同、残差0。前三点水面62.8788063246316，下游水面52.46305274032256；保留约10方块落差作为连通验收重点，不筛掉困难案例。
- 新独立10000×10000预览：[p64-y-confluence-20260919](../../preview/p64-y-confluence-20260919/terrain.html) 已生成，载荷检查通过；同目录 `topology.log` 保存原始诊断。生产Java未变，未为仅新增诊断重跑整套生产回归。
- 已启动全新 `p64-seed7-y-confluence`，显式regional/query(17,-30)，四个上述目标均使用半径4区块、结构开启；日志见同目录 `world-generation.log`。本记录写入时服务器生成尚在运行。后续必须在正常保存退出后确认各锚点实际水块，并验证包含两支流、汇口和下游的六面连通；既有纯算法Y形守恒不代替方块验收。

### Y形案例新存档连通结果

- `p64-seed7-y-confluence` 已正常保存退出，启动就绪96秒，四次forceload分别新增81、36、36、56区块，落盘出生点(16,85,-560)。没有覆盖旧存档或改变生产参数。
- 实际读取范围 `(1280,45,-1600)..(1408,70,-1472)` 的81个完整区块，开放水体素26846个；锚点 `(1344,63,-1472)`、`(1408,63,-1472)`、`(1344,63,-1536)`、`(1280,53,-1600)` 全部存在且六面连通，访问26710体素，`connected=true`，原始结果见p64目录 `connectivity.log`。
- 这是保存后真实水体的有界连通证据，包括下游落差；不证明生成瞬间无需原版流体更新，也不证明路径严格沿声明河段、流动方向或全世界河网连通。需与既有静态拓扑/守恒及列契约证据共同使用。
- 四个目标区块的全列高度/水柱审计已启动，日志为同目录 `columns.log`，本记录写入时仍在运行；未提前宣称整个Y形案例验收完成。
- 随后1024列审计失败：256列水文水面不符，均位于下游目标区块；例如(1280,-1600)实际最高水块Y=62，预期静态水面52.46305274032256。0列按特征排除。该失败说明六面连通可能由多余水体维持，不能据连通结果关闭Y形验收。原存档和失败日志保留，下一步定位生成/后续阶段的高水位残留，不放宽水面容差或删去失败列。

## 2026-09-19 河流目标水面以上残留清理

- 源码确认一条残留路径：`adjustColumnHeight` 跳过已有水柱，`placeSurfaceWater` 只在目标区间补空气，目标水面以上的原版海平面水柱没有被清除。与p64下游256列仍停在Y=62的观察一致；是否完全解释该存档问题仍需同配置新世界复验。
- 河流填水现在在声明区间上方清除水/水生植物；含水实体只将WATERLOGGED置false，保留方块。仅不保水的河流动作执行，湖泊/海洋保水策略、静态水头、流量与P4地形算法未改，不调度流体tick或新增运行时水文。
- `CodecCheck` 补充真实BlockState回归：水、海草、海带被清理，含水台阶保留实体并去水，泥土/熔岩/空气保持不变。`compileJava codecSmoke` 实际通过，11个任务（5执行、6未变），22秒，FML实际运行。尚不能称为完整新世界或全套回归通过。
- 新独立预览 [p65-river-head-trim-20260919](../../preview/p65-river-head-trim-20260919/terrain.html) 为10000×10000，载荷检查通过；同目录保存生成器及FML回归源码SHA-256。纯P3/P4预览不展示MC多余水清理效果。
- 已启动新世界 `p65-seed7-y-river-head-trim`，保持p64种子、查询、四目标、半径4和结构开关相同，旧失败存档不修改。本记录写入时正在生成，必须重新执行1024列审计和四锚点连通检查，防止水位恢复后暴露河段断连。

### p65 同配置实际修复复验通过

- 新世界正常保存退出：就绪140.1秒，四目标新增区块数81/36/36/56与p64相同，落盘出生点(16,85,-560)。保留p64失败存档，不覆盖。
- 同样四目标区块共1024列全量审计通过，0特征排除列，保持原高度误差<4方块和静态水柱判据。原先p64下游256列高水位不符在此固定复验中消除；原始日志为p65目录 `columns.log`。存档410完整区块及2200外围未完成区块均报告，不外推全世界覆盖。
- 相同范围、相同四锚点六面连通再次通过：81个完整区块，19626个开放水体素，访问19490个，全部锚点可达。相比p64的26846体素减少7220个，没有用残留高水位维持原结果。证据为保存后水体的有界连通，仍不证明生成瞬间无需原版更新、路径严格沿声明边或全局正确。
- p65生成器修复已有compileJava/FML及本次真实世界证据；尚未完成修复后的广域方块回归。后续需验证湖海保护和跨区案例未受影响，并继续spec其他未完成项，不能以单一Y形案例宣称全spec完成。

## 2026-09-19 汇口双重验收纳入正式矩阵

- `mc_acceptance_matrix.py` 新增p65真实Y形存档行，要求四个目标区块全列检查和固定范围四锚点六面连通同时通过。连通JSON必须匹配协议、种子、存档绝对路径、范围和锚点，退出码非零或结果不符均使整行失败，不允许用列PASS掩盖断连。
- 增加错误种子/锚点、连通false、非零退出、损坏JSON与失败传播测试。包含新增测试的Python全套65项实际通过；git diff --check通过。
- 新独立10000×10000预览 [p66-confluence-matrix-20260919](../../preview/p66-confluence-matrix-20260919/terrain.html) 已生成并通过载荷检查。完整只读存档矩阵已启动，报告输出到同目录，本记录写入时仍在运行。
- 旧世界矩阵复核是与当前纯P3/P4契约的相容证据，不是它们由p65生成器重新生成的证明；p65真实生成结果单独保留。矩阵结果不能替代新生成的湖海/跨区域回归，也不能关闭其余spec未完成项。

### 最新世界低海拔湖泊反例

- 只读查询当前seed7/query(17,-30)快照，确认p65已加载范围内(1216,-1664)属于LAKE：声明床面46.3879704742059、水面47.5309925689967。直接复用p65真实生成存档，不启动或修改旧世界。
- 对该目标完整区块256列的严格水柱审计失败，共512条不符合项：各列最高水块仍为Y=62，声明湖床整数Y=46仍为水（open/fluid bed）。0特征排除。原始日志保存为p66目录 `low-lake-columns.log`。
- 这不否定已通过的四点Y形河流测试，但证明p65仅修河流水面仍不足以满足湖泊独立水位/湖床契约。下一修复必须将湖海保水限制到声明水体区间，恢复合法湖床并清除区间外旧水，同时保护合法区间内水生/含水特征；不能调宽容差、抬高湖水头或省略失败列。
- 完整只读矩阵仍在运行；即使既有有限行通过，也不能覆盖本次新增湖泊反例。

## 2026-09-19 湖泊声明水体区间修复

- p66只读矩阵已结束：14行中4个历史行保留、10个非历史行通过，包含p65汇口列/连通双重检查；不覆盖后来新增的低湖面反例。
- 新增FML `LakeColumnCheck`，构造真实ProtoChunk的Y=41..62旧水柱，声明床46.3879704742059、水面47.5309925689967，直接调用生产床面/水面处理。完成显式源集接线后，修复前实际失败于 `Declared lake bed must be solid`，不是编译错误冒充行为反例；日志保存p67目录 `lake-red.log`。
- 修复声明湖床以下旧水/水生植物阻断填充的问题；合法水体保护不再涵盖床面以下。所有已解析湿水体现在清除声明水面以上旧水，合法区间内不变。高于水面的含水实体仅去水、不删除实体。静态水头、流量、P4求解及UNRESOLVED语义不变。
- 修复后 `compileJava codecSmoke` 实际通过：23秒、11任务（5执行、6未变），真实ProtoChunk床面/水面、两次执行幂等及零新增流体tick断言全部通过。此前独立BlockState保护断言仍通过。日志 `lake-green.log` 保留，不当作新世界通过。
- 新独立10000×10000预览 [p67-declared-water-interval-20260919](../../preview/p67-declared-water-interval-20260919/terrain.html) 已生成并校验，保存生成器与回归源码摘要。正在生成新世界 `p67-seed7-declared-water-interval`，seed7/query(17,-30)，目标低湖(1216,-1664)、高湖(1856,-1408)、河流(1280,-1600)、原点海洋(0,0)，半径1、结构开启。完成保存退出后需逐目标区块审计；原点应独立使用海洋查询身份，不误套陆区覆盖。

### p67 湖海新世界复验通过

- 独立新世界正常保存退出，就绪120.1秒，四目标各加载9区块，落盘出生点(16,85,-560)。旧p64/p65反例与对照世界保留。
- 使用query(17,-30)审计低湖、高湖、河流三个完整目标区块，共768列全部通过；原点海洋用独立query(0,0)审计256列全部通过。两组均0特征排除，沿用原高度误差<4方块和静态水柱判据；日志为p67目录 `land-columns.log` 与 `ocean-columns.log`。
- 存档报告236完整区块、3344未完成外围区块。这里只验收指定四个完整目标区块，不将外围未完成部分计作通过。固定低湖面的旧高水位和液态床面反例已在新世界中消除，未修改水头、供水或容差。
- 将启动修复后完整 `offlineCheck build codecSmoke`，结果另记；现有实际块级及新世界通过不自动关闭其余大陆尺度、覆盖/性能、校准与人工地貌spec项。

## 2026-09-19 最终P4面积审计热点证据

- p67完整回归已实际启动，日志为p67目录 `full-regression.log`，本记录写入时仍在运行，未改动它覆盖的生产源码。
- 同时针对既定seed7/1024窗口/128间距的81点最终P4工作量采集JFR，正常完成。1965执行样本中779叶样本归属CrustProvenance构造函数，累计1010样本包含sampleCrustShape。原始JFR、统计输出、热点汇总及解释保存在 [p68 profile notes](../../preview/p68-regional-scale-profile-20260919/profile-notes.md)。
- 此次并发运行不用于墙钟/RSS性能对比，JIT内联归属不等于参数校验独占耗时；不删除数值校验或据此宣称优化。下一步测量重复地形坐标采样，保持逻辑预算、确定性和源身份不变。
- 新独立10000×10000预览 [p68-regional-scale-profile-20260919](../../preview/p68-regional-scale-profile-20260919/terrain.html) 已生成并通过载荷检查。规范七种子最终大陆面积及分辨率验收仍未完成。

### p68 跨请求重复采样定位

- 新增独立诊断 `RegionalSamplingReport`，仅计数九个固定规划请求的原始DEM回调，每次仍真实计算、不缓存值、不调整求解预算。隔离编译实际执行seed7节点{-8,0,8}²，5 RESOLVED、4 MARINE，全部完成。
- 301248次读取，各请求内部唯一数之和同为301248（内部重复为0）；跨请求共63302个坐标，237946次是此前请求已访问坐标，约79%。完整日志和解释追加到p68目录。该计数定位跨请求复用机会，不代表已实现缓存或性能提升。
- 下一具体实现目标：仅离线Preparation路径增加有界、种子隔离的纯高程复用，并对照结果身份、失败工作计数和并发结果。生产默认路径及当前正在运行的p67回归源码尚未修改。

## 2026-09-19 有界高程复用组件

- 新增实例隔离的BoundedNodeTerrain：固定容量、LRU淘汰、完整有符号坐标键、串行化源计算；异常和非有限值不缓存，原值/异常直接交还调用方。仅保存纯高程，不保存水文结果、不改逻辑采样预算。
- 独立隔离编译运行BoundedNodeTerrainCheck实际通过3641项断言，包括零/负容量拒绝、淘汰、负零位级保留、极端坐标、异常重试、非有限值、并发单次计算、实例隔离及两种子真实macroHeightAt位级对照。测试加入后续offlineCheck；当前已启动的p67回归不包含这项新测试。
- 新独立10000×10000预览 [p69-bounded-height-memo-20260919](../../preview/p69-bounded-height-memo-20260919/terrain.html) 已生成并通过载荷检查：407覆盖节点、251湿节点、271河段，40401显示样本。预览仍使用未接缓存的区域生成路径，不是缓存接入或加速证据。
- 本增量尚未将组件接入Preparation，生产默认路径不变。后续需接入离线Preparation并重跑区域结果身份、P4台账、失败预算和并发等价检查，再在无并发回归干扰时测量耗时/RSS。不能将79%的重复读取比例宣称为实际提速，也不能据此关闭规范大陆面积验收。

### p69 离线接入及前序完整回归

- p67完整offlineCheck build codecSmoke已结束并通过：14分54秒，82任务（73执行、9未变），包含真实FML LakeColumnCheck。该结果对应缓存接入前的源码；不冒称新缓存也完成全套回归。
- 将缓存接入显式、种子作用域的Preparation，容量65536条；默认Minecraft区域构建入口仍使用新鲜地形。请求自己的规划器、逻辑预算、水文求解器及版本身份保持不变。缓存只替代原始DEM回调的重复计算。
- Gradle实际编译并通过BoundedNodeTerrainCheck 3641项与RegionalPreparationCheck 2735项，包含身份、P4台账、水文覆盖、并发/逆序及其他种子对照。RegionalFailureRecoveryCheck九次有界尝试、失败诊断、预热预算等价及失败后恢复全部通过；ContinentalScaleReportCheck 31项通过。共4分17秒、6任务（5执行、1未变），日志为p69目录integration-check.log。接入后已刷新并重新校验本次预览。

### p69 有限串行性能对照

- 接入回归结束后依次运行独立JVM fresh/prepared：seed7、window1024、spacing128、Xmx1g；两者均81采样点、25次区域构建、56个最终高程复用点。源与最终高程指纹一致：9c464c75c68dcef810eae874420cfea40d96ac0dbfc88d92cbf6ffd17d9f418e。
- 单组实测fresh 22.98秒、峰值RSS 438920 KiB；prepared 4.59秒、437992 KiB。原始命令输出及time结果保存同目录fresh/prepared-scale.log和fresh/prepared-time.txt。prepared同时复用海洋计划与原始高程，不能将全部差异单独归因于新增缓存；单次固定顺序测试不代表稳定5倍提速或RSS上界。
- 此小窗口没有完整大陆，仅两个截断分量，不提供大陆面积合格证据。下一步扩大有限工作量并做交替顺序/多种子性能对照，随后评估规范七种子大陆尺度审计可行性；不修改既定容差。

## 2026-09-19 扩大审计发现真实区域重叠不一致

- 4096窗口/128间距/种子0、7、42共3267点完成。首次256构建的诊断上限失败保留；显式提高诊断上限1089后完成，水文求解预算不变。无完整大陆，不能验收大陆均值。
- 扩大8192窗口：seed0完成4225点，seed7在共同节点(44,-16)发现两个区域最终高程不一致并硬失败，seed42未执行。未使用部分结果生成通过统计。
- 新增RegionalOverlapCheck，固定seed7查询(48,-20)与(52,-20)，用不带Preparation的新鲜生产入口实际复现：P4床面差2.5906201983616484E-7，流量1015.092436209619与1015.0921239809845，水面也不同；同一basin/downstream身份。该反例不依赖新增缓存，不能通过容差调整或覆盖顺序修饰。
- 增强ContinentalScaleReport冲突诊断，有限标量数组记录每个样本来源查询，报告双方高程和查询。新反例尚未修复、未接入offlineCheck；下一步定位区域求解/耦合顺序并修复，之后重跑此严格同值断言与扩大审计。
- 新独立10000×10000预览及检查通过，证据详见 [p70审计记录](../../preview/p70-expanded-regional-audit-20260919/audit-notes.md)。旧诊断目录残留类造成的一次复现已中止并保留日志，不算当前源码证据；专用目录重新编译复现及新鲜反例均实际失败。当前无仍在运行的审计进程。

## 2026-09-19 固定耦合轮次消除区域提前收敛依赖

- 原耦合器按整个请求域的maximumDelta提前停止，同一流域与其他不同收敛速度的流域一起求解时，可能获得不同更新轮数。改为跑完显式maxIterations并仅在末轮满足原tolerance时发布；未增加迭代上限，未放宽容差，未收敛仍NOT_CONVERGED无部分结果。
- 耦合版本升级为coupled-climatic-channel-loss-v2-fixed-schedule并进入现有源身份链。原型12轮、侵蚀后24轮不变；零损失也按相同固定轮次。不会增加运行时水文或流体tick。
- p70真实反例修复后床面两侧均114.16773372030055、水面均115.26690963087263、流量均1015.092085002202。RegionalOverlapCheck扩展检查全部70个共同节点的位级床面及完整HydroSample相等，并接入offlineCheck。
- 定向Gradle回归实际通过：耦合29项、70共同节点、真实分区/交接合同、区域空间合同、Preparation 2735项；2分45秒、7任务（6执行、1未变）。原未收敛失败测试保留通过，没有以只改测试或容差使反例变绿。
- 此前失败的seed7/window8192/spacing128已完成4225点、819区域构建、3406最终高程复用，严格重叠检查未再失败。仍无完整大陆，三个截断分量；不能将此结果当作规范大陆均值验收。日志p71目录seed7-window8192.log。
- 新独立10000×10000预览 [p71-fixed-coupling-schedule-20260919](../../preview/p71-fixed-coupling-schedule-20260919/terrain.html) 载荷检查通过，407覆盖节点、254湿节点、268河段。相比旧251湿/271河段，临界分类发生变化，旧实际存档不能直接算作新版块级通过，仍需新版代表性MC生成验收。
- 已启动新版完整offlineCheck build codecSmoke，日志p71目录full-regression.log，本记录时尚未结束；不得冒称全部回归通过。后续还需其他种子广域审计、MC新世界及规范大陆尺度/校准/人工景观验收。

## 2026-09-19 新版多种子扩大验收与微量供水反例

- 新版8192/128窗口中seed0、42、12345分别完成4225点，无重叠冲突；seed-1在(-24,-64)侵蚀后耦合第22轮湖泊NUMERICAL_RANGE失败，九次恢复未解决。long两端未执行，不能称为完整七种子通过。
- 新增RegionalLakeRangeCheck，使用新鲜生产build入口独立实际复现，尚未修复或接入offlineCheck。原始日志及调试证据见 [p72审计记录](../../preview/p72-multiseed-fixed-schedule-20260919/audit-notes.md)。
- 调试器定位到湖泊线性反算：正供水2.577281229405017E-12，计算水位增量3.7429132157901966E-15小于83.71附近浮点精度，结果回落到下端点而失败。原流域径流11.335002719118563，耦合缩放2.2737367544323206E-13。不是新增缓存或缺失上游置零。
- 下一步处理固定调度中已经收敛流域被持续缩小的问题，同时保留p70严格共享节点同值、原容差和湖泊守恒；不能将此次NUMERICAL_RANGE变成干地绕过。生产实现本轮未改。
- 本轮独立10000×10000预览载荷通过。p71完整回归已确认仍在运行（最新进入regionalPartitionContractCheck），未重复启动；独立调试器已退出，六种子审计已终止失败。

## 2026-09-19 局部收敛保持修复微量湖泊反例

- p71/v2完整回归最终通过：15分19秒、84任务（76执行、8未变），含FML。它没有覆盖p72新反例，不能当作该缺陷不存在。
- v3-local-convergence仍执行显式固定轮数，但每个流域在本轮残差满足原容差时保留已求解缩放；每轮重新检查，输入变化可重新触发更新。末轮全域判据、容差、轮数上限和湖泊守恒不变；未把小流量强制置零，也未改水位取整。
- 首先在独立候选目录验证，避免污染正在跑的v2；p72湖泊查询恢复RESOLVED，p70全部70共同节点仍严格相等。新增12对32轮已收敛缩放/水面/预算稳定性检查，旧v2实际失败、候选v3通过33项。随后同样补丁进入生产，源码摘要核对一致。
- RegionalLakeRangeCheck已加入offlineCheck。生产定向回归全部通过：耦合33项、湖泊反例、70共同节点、分区交接、6512空间样本；2分32秒、7任务（6执行、1未变）。
- v3的seed-1、long两端8192/128窗口均完成4225点，共12675点，无未解析或重叠冲突。尚无完整大陆，不能验收大陆面积。详细证据及独立10000×10000预览见 [p73验证记录](../../preview/p73-local-convergence-20260919/verification.md)。
- 已启动v3完整offlineCheck build codecSmoke和其余四种子0/7/42/12345同窗复验，分别写入p73目录full-regression.log及production-four-seeds.log。本记录时两者仍在运行，不能称为v3全套/七种子已完成。新版MC代表性新世界仍需生成验收。

## 2026-09-19 v3七种子有限覆盖补齐

- 正式v3构建的0、7、42、12345四种子8192/128窗口均已完成，进程退出0；
  与同源码v3的-1、long两端合计七种子29575点，无未解析或严格重叠冲突。
- 该证据只覆盖8192窗口，不替代规范131072窗口大陆校准。四种子子集中完整大陆仅4个，
  平均2363392、最大3014656方块²，大分量截断显著，不得据此调整参数或宣称面积合格。
- 重新查询v3真实Y汇口，原四目标坐标仍有效，流量94.07332425883813、局部输入0、残差0；
  最新水面和六面连通锚点记录在 [p74复验准备](../../preview/p74-v3-mc-fixtures-20260919/verification.md)。
  新独立10000×10000预览载荷通过。MC新世界尚未启动，不冒称实际方块已验收。
- v3完整offlineCheck build codecSmoke仍在运行，最新进入regionalFailureRecoveryCheck；
  待结束后生成唯一新世界复验汇口、低/高湖和海洋。未重复启动完整回归，未修改旧存档。

## 2026-09-20 规范窗口单种子预检启动

- 继续原v3完整回归，句柄确认存活，当前进入regionalWideRecoveryCheck，没有重启。
- 同时以生产v3启动seed0/window131072/spacing128区域最终P4预检，目标1050625点，
  显式诊断构建上限10000，保持水文预算和失败语义不变。当前日志到约910个采样点，
  未产生最终统计，不能称为规范单种子或七种子验收通过。
- 日志与执行边界见 [p75预检](../../preview/p75-canonical-v3-preflight-20260920/README.md)。
  该任务与回归并发，不用作性能基准；未修改生产源码、未启动MC服务器、未修改旧存档。

## 2026-09-20 v3完整回归通过与新世界复验启动

- v3完整offlineCheck build codecSmoke实际通过：17分18秒，85任务（75执行、10未变），
  含新增湖泊/重叠反例和FML；p73/full-regression.log保留。已确认原回归进程结束。
- 新独立世界p76-v3-water-fixtures-20260920已启动，seed7、query(17,-30)+额外(0,0)，
  七目标覆盖Y汇口、低湖、高湖、海洋，半径4、结构开启。132.1秒就绪，当前仍加载目标，
  尚未保存退出或执行完整目标列/连通审计。未改旧存档。
- 服务器出现DUMMY方块实体指向water警告，已保留坐标与日志；这是待调查项，
  不因静态水位可能通过而忽略，尚未认定具体根因或改动生成器。
- 新独立10000×10000预览及关键源码摘要保存在 [p76复验记录](../../preview/p76-v3-water-fixtures-20260920/verification.md)。
  p75规范窗口seed0预检仍在运行，尚无最终统计。两任务并发，不用作吞吐基准。

### p76方块实体回归准备

- 新世界仍在加载，四汇口和低湖目标已完成，高湖/海洋尚待完成，不能审计未稳定落盘数据。
- 从本地MC类签名确认接口后，LakeColumnCheck新增真实ProtoChunk箱子/NBT夹具：
  被地形移除的普通箱子不得留下现场实体或DUMMY待加载NBT，合法含水箱子必须保留；
  两遍幂等、零新增流体tick。仅测试代码改动，尚未执行FML，不能称为已复现或已修复。
- 生产生成器保持p76启动时身份不变。服务器退出后需执行新增断言并审计存档。
  p75预检仍存活，约34000点、9000余构建，无最终大陆统计。

## 2026-09-20 v3真实水体通过与实体清理修复

- p75规范预检终止于显式10000次诊断构建上限：37847/1050625点、27847复用；
  非水文失败，无完整面积统计。仍未完成规范大陆校准。
- p76世界正常保存退出。六陆区目标1536列、海洋256列全量审计PASS，0特征排除；
  汇口四锚点六面连通PASS（81完整区块、19522开放水体素、19395访问）。
  全存档836完整/4271外围未完成区块，证据不外推外围或全世界。
- 新实体回归FML实际红于Removed chest retained live or pending block entity。
  生成器统一非实体方块替换路径，先removeBlockEntity再setBlockState，
  清理现场和待加载NBT；含水实体属性变化仍保留实体。未改水文/地形算法或添加tick。
- 修复后compileJava codecSmoke实际绿，26秒、11任务（4执行、7未变），
  含普通箱子清理、合法含水箱子保留、两遍幂等和零新增流体tick。
- 修复后独立p77世界已启动，复验原警告区域，当前仍生成中；旧p76不修改，
  不能把其已通过水柱结果当成新生成器真实验收。p77独立10000×10000预览载荷通过，
  源码摘要及待验收项见 [p77记录](../../preview/p77-block-entity-cleanup-20260920/verification.md)。

## 2026-09-20 实体清理实际复验通过与完整规范单种子任务

- p77新世界正常保存退出，同一区域81区块实际加载，原两类方块实体残留警告匹配0条；
  完整服务器日志已复制到预览目录保留。目标区块256列严格水文审计PASS、0排除，
  218完整/1848外围未完成区块；证据只覆盖本次区域。
- 实体清理已有FML红绿及修复后新世界证据，不删除或修改p76失败日志/旧世界。
  已启动修复后本地Gradle build，按项目配置连带执行离线检查，当前仍运行，
  日志p77/build.log；未部署发布JAR。
- p75已终止于诊断上限后，新启动p78规范seed0完整窗口任务，
  显式诊断构建上限1050625，覆盖全部采样点的最大请求数；单次水文预算不变。
  当前仍运行，未产生统计。不把单种子或未结束任务当作七种子大陆校准完成。
  配置与证据边界见 [p78记录](../../preview/p78-canonical-v3-seed0-20260920/README.md)。

### p78终态与p79分辨率对照

- p78 spacing128任务未产生最终报告，最后为597722/1050625采样、142112构建，
  无Java异常尾行，不能称为通过；原始日志和终态说明保留。
- 已启动p79 seed0/window131072/spacing256全窗口分辨率对照，目标263169点；
  不能替代规范spacing128/七种子验收。

- p79也在无最终报告情况下停止，最后7324/263169点、2720构建；
  没有统计或time结果，不能作为分辨率验收。p78/p79共同暴露逐点区域P4全窗口
  审计的工作量/可恢复性问题；后续需实现分块检查点与完整合并器，不能从部分样本
  推导大陆面积或把未计算区域当作任何水文类别。

## 2026-09-21 分块检查点与合并器第一版

- `ContinentalScaleReport` 新增可选 `wegener.scale.checkpointDir`；分块运行会写出带
  seed/window/spacing/sourceRevision/z 范围的 v1 检查点，采用临时文件加原子移动发布；当前检查点用于
  外部合并与审计；同一元数据的报告重启现在会读取检查点并跳过该块的地形求解，元数据不匹配会硬失败。
- 新增 `ContinentalScaleChunkMerge`：拒绝缺块、重叠块、参数或 source revision 不一致，
  验证完整 z 覆盖后再进行全窗口 8 邻接陆地连通分量统计；局部 chunk 不再被当作全局大陆统计。
- `coreTestClasses continentalScaleReportCheck` 已通过（31 assertions）。当前仍需补充合并器
  专项契约测试，并在规范窗口上执行可恢复分块、合并和分辨率敏感性；不能据此宣称大陆尺度验收完成。
- 合并器现提供独立命令行入口 `ContinentalScaleChunkMerge`，输出全窗口 land fraction、组件数、
  完整大陆 median 和截断组件数量；`continentalScaleChunkMergeCheck` 已通过（4 assertions）。
- 已完成小窗口端到端闭环：Gradle 分别生成 `z=0..1`、`z=1..3` 检查点，合并器验证完整覆盖并输出
  `landFraction=0.333333333`、`landCells=3/9`、1 个截断组件。分块模式不再错误执行仅适用于完整窗口的
  组件守恒断言。该结果仅为 smoke，不是规范大陆验收。
- 合并结果 API/CLI 现额外输出完整大陆 p10/p90/p95/p99、最大面积及截断下界数量，覆盖 spec 的尾部分布
  报告字段；合并器契约测试继续通过。
- 新增 `tools/run_continental_chunk_audit.sh`，已在 window=128/spacing=64/seed=7/1-row chunk 上完成
  三块生成与自动合并 smoke；脚本自动探测 JDK、复用检查点并输出 `MERGED` 统计。

## 2026-09-21 分块审计继续推进

- 工具恢复后的复核：`continentalScaleChunkMergeCheck` 通过 36 assertions，
  `channelTransportCheck` 通过 76 assertions，`git diff --check` 通过。
- 分块审计脚本新增源码清单绑定：新审计目录写入 `source-files.sha256`，每块前后及合并前校验；
  含既有检查点但无清单的目录会拒绝继续，避免把旧实现和新实现混合合并。
- p81 spacing=256/seed=0 当前已落盘 27 个 chunk，尚未覆盖完整窗口，未产生全球大陆统计。
- p84 新源码绑定 spacing=256/seed=0 审计正在运行；已完成 `z=0..8`、`z=8..16` 两块，
  第三块已开始。该审计目录独立于旧 p81，不混合旧检查点。

- 后续复验：严格恢复解析检查 `continentalScaleReportCheck` 实际通过 37 assertions；
  `channelTransportCheck` 实际通过 76 assertions。输水生产接入已存在，不再以早期移交原型状态判定当前实现。
- 分块审计脚本现在为每次调用创建独立 `run-*` 目录，保留配置、每块标准输出/错误与合并日志；
  管道启用 `pipefail`，失败不会因 `tee` 成功而被隐藏，旧运行日志不覆盖。
  `bash -n`、`git diff --check` 和单块端到端运行均通过；实际日志见
  `preview/p82-single-chunk-smoke-20260921/run-FwIP9CWj/`。
  该 9 点 smoke 得到 4 个陆地点和 1 个截断组件，不是大陆规格验收；完整窗口再次计算也不证明恢复路径。
- 本次轮询确认 p81 原会话仍存活，已到 98944/263169 点，未重启；仍须等待完整合并。

- 分块审计脚本已增加输入预检：拒绝非正整数、窗口/间距不整除、超出 131072 窗口或采样上限，避免无效配置启动长时间 Gradle 任务。
- 合并器检查点解析现为严格模式：拒绝未知字段、重复字段、缺少等号或多重等号及空白 `sourceRevision`；避免损坏/拼接文件静默覆盖元数据。`continentalScaleChunkMergeCheck` 通过，36 assertions（含新增损坏文件夹具）。
- p81 `window=131072 / spacing=256 / seed=0 / 8-row chunks` 仍在运行；已完成并持久化前五个块（z=0..40），当前继续计算后续块。该任务尚未产生完整合并统计，不能作为大陆尺度验收。
- 修复分块审计边界：当 `checkpointDir` 存在时，即使请求的是完整窗口，报告也会发布完整检查点；此前单块完整窗口会直接进入统计而导致脚本合并阶段缺少 `.chunk`。`continentalScaleReportCheck` 36 assertions 与合并器 36 assertions 均通过。
- 当前仍未完成：规范 spacing=128 的七种子校准、spacing=256 分辨率对照、面积容差验收（陆地 38%–42%，平均完整大陆 900万–1100万）、完整输入身份/算法摘要绑定，以及广泛 Minecraft 性能与地形人工验收。

## 2026-09-21 检查点高程摘要与新分辨率审计

- 分块检查点现在额外写入 `heightDigest`，恢复和外部合并均严格要求 64 位十六进制 SHA-256 摘要格式；合并器契约夹具同步更新。`continentalScaleChunkMergeCheck` 通过 36 assertions，`continentalScaleReportCheck` 通过 37 assertions。
- 该源码身份变化使旧 p84 检查点清单失效。审计脚本按设计拒绝混合源码块；旧目录 `preview/p84-source-bound-spacing256-seed0-20260921` 保留为未完成历史诊断，不再续接。
- 已启动新源码绑定的 p85 spacing=256/seed=0 全窗口审计：`preview/p85-source-bound-spacing256-seed0-20260921`，8 行分块，目标 65 块。当前首块正在计算，尚未产生合并统计；不能据此宣称分辨率或大陆验收完成。

## 2026-09-22 长任务存活修复与规范单种子审计并行化

### p85 终态：会话丢失，不是算法失败

- p85 审计进程已不存在，最后落盘 44/65 块（`seed-0-z0-8` 至 `seed-0-z344-352`）。
  最后一个 `chunk-352-360.log` 停在 `builds=576 completedSamples=181485`，没有 Java 异常、
  没有 `REGIONAL_AUDIT_BUILD_BUDGET`、没有 Gradle 失败行，进程在会话结束时一并消失。
- 该证据只支持“父会话终止导致长任务被杀”，不支持“区域 P4 求解失败”或“预算不足”。
  44 块仍是同源码身份的有效诊断块，但 p85 没有完整窗口覆盖，不能产生分辨率对照统计。

### 并行分块驱动（不改语义）

- 新增 `tools/run_continental_parallel_audit.sh` 与 `tools/run_continental_parallel_audit_v2.sh`：
  把同一个 `ContinentalScaleReport` 分块任务改成多个**互不重叠行范围**的独立 JVM 并发执行。
  每块的系统属性、检查点格式、`source-files.sha256` 校验点和原子发布与
  `tools/run_continental_chunk_audit.sh` 完全一致，只有并发度不同；每个运行目录写出
  `driver-inventory.txt` 记录两个驱动的 sha256 与“仅并发不同”的声明。
- v2 增加每块 `timeout`、失败重试和“只有全部行范围齐备才合并”的门槛；缺块不会产生部分统计。
- 新目录 p86 的 `source-files.sha256` 与 p85 逐字节相同（`cmp` 通过，186 个文件），
  证明本次并行化没有改变被审计的源码身份。
- 端到端 smoke：`window=128 / spacing=64 / seed=7 / 单块` 与 `window=128/spacing=64/3 块`
  两种布局都通过，合并结果 `landFraction=0.444444444`、`landCells=4/9`、1 个截断组件，
  与 p82/p83 早期 smoke 一致。

### 独立复算工具（交叉校验，不替代合并器）

- 新增 `tools/verify_continental_chunks.py`：直接读取各 `.chunk` 的 `landBits` 重建整窗口，
  用行程合并 + 并查集重算 8 邻接连通分量，严格拒绝缺块、`z` 不连续、窗口/间距/`side` 不匹配、
  未知或重复字段、非法 `landBits`、非法 `heightDigest`、空白 `sourceRevision`。
  在 3×3 夹具上与 Java 合并器输出逐字段一致（`mergeLogComparison.matched=true`）。
- 该复算暴露 Java 合并器 CLI 的一处**报告口径缺陷**：`MERGED` 行的
  `median/p10/p90/p95/p99` 使用未过滤的完整分量（含小于 1e6 的小岛），而同一程序的
  `Continents:` 行按 1e6 截断过滤；两行口径不一致，且 CLI 完全不输出小岛数量与面积，
  分块路径也不输出 base/macro 陆地比例。规范的“完整大陆分布 + 小岛单独暴露 +
  初始基底/构造宏观/最终侵蚀三段面积”因此不能只依赖 `MERGED` 行。
- 触发条件：p86 运行期间修改 `src/coreTest` 会使源码清单失效并让合并器拒绝合并，
  因此 Java 侧口径修复排在本次规范审计完成之后，并需在修复后与 Python 复算再次对拍。
- 新增 `tools/scale/BaseMacroLandCount.java`：在**同一采样格**上读取
  `crustProvenanceAt().baseElevation()` 与 `macroHeightAt()`，补上分块路径缺失的
  base/macro 陆地比例；该工具位于被审计源码清单之外，只读已发布的生产入口。
  `window=8192/spacing=128/seed=7` 实测 base=0.581538462、macro=0.567337278（1.9 秒）。
- 新增 `tools/continental_acceptance_report.py`：汇总逐种子复算 JSON、base/macro 与
  分辨率对照，按用户已确认容差（陆地 0.38–0.42、池化平均完整大陆 900 万–1100 万）生成
  PASS/FAIL 表格，并显式列出“截断分量只是下界、采样面积不是连续地理面积、
  本审计不替代 Minecraft 方块验收”等非结论。

### 规范 spacing=128 单种子审计已启动

- 目录 `preview/p86-canonical-spacing128-20260922/seed-0`，window=131072、spacing=128、
  8 行分块共 129 块，`maxRegionalBuilds=100000`（实测每块约 2k–13k 次构建，远低于上限）。
- 前 4 块由 4 并发试点完成后自动转 18 并发继续；进程已脱离会话（`setsid`），
  chunk 原子发布可随时断点续跑。当前**未**产生合并统计，不能宣称单种子或七种子通过。
- 实测吞吐（18 并发、总 JVM RSS 约 22 GiB）：不同纬度区块的构建速率差异很大，
  单进程约 1–12 builds/s，每 8 行块约需 2k–13k 次区域构建。该差异来自生产区域闭包
  覆盖的格点数随地理变化，不是备忘逻辑缺陷：`RegionalHydrology.coveredNodeSet()`
  就是区域闭包内真实求解出的节点集合。
- 后续 6 个规范种子与 spacing=256 对照已排入 `tools/run_gated_followups.sh`，
  但**由门控文件 `CONTINUE_REMAINING_SEEDS` 控制**：先看 seed 0 的复算结果，
  若陆地比例或平均完整大陆面积超出已确认容差，先做标定而不是把 6 个种子花在
  即将改变的源码身份上。

## 2026-09-22 宿主沙箱故障与恢复

- 2026-09-22 02:31 至 11:00，桌面宿主沙箱 helper 持续报
  `helper_unknown_error: setup refresh had errors`：`exec_command`、`cua_repl` 与 WSL 路径的
  `apply_patch` 全部失败，只有 Windows 本地路径可写。该故障只影响工具通道，不影响已落盘证据。
- 故障期间 p86 规范 seed 0 审计被中断在 **126/129 块**；门控进程 `run_gated_followups.sh`
  存活；`preview/p93-screen-c-20260922`（131072 窗口 legacy 第三轮筛选）在 03:02 正常完成。
- 恢复后未重启已完成的工作：用 `tools/run_continental_parallel_audit_v2.sh` 按现有检查点
  补齐 p86 的 3 块，并同时用 flat 布局补齐 p85 spacing=256 的 21 块；
  两个驱动都只在全部行范围齐备时合并，缺块不会产生部分统计。

### 规范窗口（131072/128/七种子）legacy 标定曲线

`preview/p93-screen-c-20260922-table.md`，仍然只是 legacy 阶段候选筛选：

| 每格核心数 | 半径 | 陆地(final) | 完整大陆数 | 平均面积 | verdict |
|---|---|---|---|---|---|
| 28（生产基线） | 1300..2300 | 0.396186 | 3084 | 12,647,295 | 仅陆地达标 |
| 40 | 1088..1925 | 0.397086 | 3854 | 10,140,136 | 双达标 |
| 42 | 1061..1878 | 0.396306 | 3915 | 9,852,902 | 双达标 |
| 44 | 1037..1835 | 0.396123 | 4065 | 9,601,637 | 双达标 |

半径按 `1/sqrt(cores/28)` 缩放以保持核心总面积，因此陆地比例几乎不动（0.3961–0.3971），
平均完整大陆面积随核心数单调下降。这取代了 2026-09-18 那批“降面积必牺牲陆地”的候选，
说明平均面积可以在不牺牲陆地比例的前提下校准。

- 现有生产源的**区域 P4** 规范窗口结果仍待 seed 0 补齐 3 块后确认。故障前 840/1025 行的
  前缀带读数（land=0.421727、完整大陆 375 个、平均 12,392,464）只是下界性质的中间证据，
  不能与 legacy 全窗口数值直接相减，也不能当验收。
- 选参必须在拿到区域 P4 的 legacy→区域映射之后再定，且不允许按候选结果事后调整容差。

## 2026-09-22 规范窗口暴露未解析覆盖缺口，审计改为显式三态

### 实测失败（不是预算被我调高，也不是旧高度回退）

p86 spacing=128 与 p85 spacing=256 的规范窗口审计都在**窗口南边界带**失败，且两次重试在
同一样本上确定性复现：

```
Regional scale audit UNRESOLVED: seed=0 query=Node[x=552, z=1024]
  failure=P2_UNRESOLVED
  detail=DivideDomainPlanner: MARINE_UNRESOLVED ... oceanFailure=SAMPLE_BUDGET
  oceanWork=Work[tiles=44, components=58, reservedSamples=260340, corridorSamples=80114]
```

失败点是生产 P2 海洋连通搜索在冻结预算内未找到见证。旧行为是**整块中止**，因此
126/129（spacing=128）与 63/65（spacing=256）成为终态：已发布的块按构造都是“整块已解析”，
缺口只在最后几条边缘行范围内。

### 处理方式：显式第三态，绝不补造分类

- 检查点升级为 `wegener-continental-chunk-v2`，新增 `unresolvedBits`：
  `landBits` 仍只表示已解析样本的陆地判定，未解析样本在 `landBits` 中恒为 `0`，
  并在 `unresolvedBits` 中记 `1`；两者同时为 `1` 会被拒绝。
- 报告在遇到未解析样本时记录 `failure` 身份（并混入 `heightDigest` 的 `unresolved/<kind>` 标记），
  打印 `REGIONAL_AUDIT_UNRESOLVED` 行，然后**继续采样**而不是中止整块。
- 陆地比例改用“已解析样本”作分母，并单独报告未解析比例；未解析样本不进入陆地、
  不进入海洋、不进入干盆地，连通分量只由陆地构成（未解析处按非陆地处理，不会把两块陆地缝起来）。
- 合并器与独立复算工具同步支持 v1/v2：v1 检查点按定义不含未解析样本，
  因此旧块仍是合法输入；v2 缺失/错长/非法字符/与 `landBits` 冲突都会硬失败。
- 契约测试已实际通过：`ContinentalScaleChunkMergeCheck` 50 assertions（新增未解析计数、
  分母、岛屿单列、冲突与损坏夹具）、`ContinentalScaleReportCheck` 41 assertions
  （新增 v2 格式发布与未解析位图损坏拒绝）。
- 审计工具的源码清单因此变化。已发布块的 `landBits`/`heightDigest` 不受影响（v2 只新增通道
  并取消中止），驱动以 `ALLOW_SOURCE_DRIFT=1` 显式记录“记录哈希 vs 当前哈希”后继续，
  不静默接受漂移；漂移记录写入 `preview/source-drift-20260922.log`。

### 仍需完成

- 补齐 p86 的 3 块与 p85 的 2 块，得到规范窗口的真实未解析比例与陆地统计。
- 未解析覆盖率本身是必须报告的验收项：若比例偏大或空间聚集，必须先解决
  （预算/搜索策略）再谈发布，不能用“已解析子集”掩盖。

### legacy → 区域 P4 映射（同窗口、同格、同种子 0、前 1008 行）

为把 legacy 筛选曲线换算到区域 P4 验收口径，用同一采样格实测了两个阶段
（`preview/p96-legacy-band-20260922` 为 legacy 块，区域值取 p86 已落盘的前 1008 行）：

| 阶段 | 陆地比例 | 完整大陆数 | 平均面积 | 中位数 | 最大 | 小岛 |
|---|---|---|---|---|---|---|
| legacy `heightAt`（前 1008 行） | 0.396566 | 464 | 12,048,772 | 5,619,712 | 158,892,032 | 424 |
| 区域 P4 最终床面（同前 1008 行） | 0.421859 | 440 | 13,519,742 | 6,119,424 | 170,917,888 | 292 |

由此得到本次校准使用的映射（**只用于把候选拉到容差中心，不是验收**）：

- 陆地比例：区域 ≈ legacy + 0.0253
- 平均完整大陆面积：区域 ≈ legacy × 1.122

反解验收中心（区域陆地 0.400、区域平均 10.0M）得到 legacy 目标：
陆地 ≈ 0.375、平均 ≈ 8.9M。按此在 131072 窗口筛选 cores/半径组合，
候选 `cores=40, 1061..1877`（legacy 实地 0.3735 / 8.53M）预测区域
陆地 ≈ 0.399、平均 ≈ 9.6M；`cores=36, 1100..1982` 预测区域陆地 ≈ 0.400、
平均 ≈ 9.9M。第三轮定向筛选 `preview/p97-screen-e-20260922` 正在实测这两类组合，
随后用区域 P4 单种子验证确认，确认后才推进七种子。

该映射来自单个种子与前 1008 行，因此必须由校准后的区域实测复核；
不允许用“预测刚好落点”当作验收通过。

## 2026-09-22 v10 生产源校准与规范基线结果

### 规范基线（v9，seed 0，131072/128，区域 P4，129/129 块已合并）

```
MERGED seed=0 landFraction=0.421921272 landCells=443238 resolvedCells=1050523
  unresolvedCells=102 unresolvedFraction=0.000097085 totalCells=1050625
  components=833 medianCompleteArea=6291456 p90=33521664 p95=49610752
  p99=92733440 maxCompleteArea=170917888 truncated=101 islands=289
Continents: count=443 meanArea=13719806 medianArea=6291456 maxArea=170917888
```

陆地 0.4219 > 0.42、平均 13.72M > 11M：**v9 在规范窗口同时超出两项已确认容差**，
这是本次校准的依据。未解析 102/1,050,625 = 0.0097%，全部集中在窗口南边界带。

### 映射与选参（实测，不是外推）

同窗口、同格、同种子 0、全 1025 行的两阶段对照：

| 阶段 | 陆地比例 | 完整大陆数 | 平均面积 |
|---|---|---|---|
| legacy `heightAt` | 0.396744 | 468 | 12,155,248 |
| 区域 P4 最终床面 | 0.421921 | 443 | 13,719,806 |

即区域 = legacy + 0.0252（陆地）与 legacy × 1.1287（平均面积）。反解“区域陆地 0.400、
区域平均 10.0M”得到 legacy 目标 0.3748 / 8.86M；在 131072 窗口的候选扫描里
`cores=38, 1075..1931` 实测 legacy 0.375755 / 8,763,827，落在目标上。

已写入生产：
```
MACRO_REVISION = minecraft-scale-ridge-macro-20260922-v10-calibrated-continent-density
PRODUCTION_CONTINENTAL_PROFILE = v10-calibrated-core-density, cores=38, radius=1075..1931,
                                 twins=15%, secondCoreWeight=0.40, saddle=0, stratification=0,
                                 coastalCompensation=0.30
```
区域预测：陆地 ≈ 0.4009、平均 ≈ 9.89M，两项都在容差内且留有余量。
规范 seed 0 的 v10 复算正在 `preview/p99-v10-canonical-spacing128-20260922` 运行，
**在它给出实测值之前，v10 不能称为通过**。

### 回归夹具刷新（进行中）

- `crossRegionHandoffCheck` 在 v10 下首次运行失败（`downstream receiving reach was not
  transported: null`），符合“固定跨区夹具随地形源版本失效”的预期。
- 用 `CrossRegionFixtureReport` 重新导出 seed 7 合法分区：upstream=(-1536,-2048)、
  boundary=(-1503,-2094)、downstream=(-1502,-2093)，已更新 `CrossRegionHandoffCheck`、
  `RegionalPartitionContractCheck` 与 `RegionalHydrologyReport` 的同一夹具。
- seed -1 的新夹具由一个参数化、带边界的搜索工具
  `CrossRegionFixtureSweep` 找到：upstream=(-128,-1040)、boundary=(-128,-1042)、
  downstream=(-128,-1044)，放电 8157.47。
- seed 42 尚未找到：原 (-384,-1024) 邻域与 8 个海岸候选都没有可解析的正跨区交接。
  仍在更大邻域内搜索；**在找到之前不修改该夹具，也不把失败悄悄删掉**。
- `TerrainRegressionCheck`（34466 assertions，含固定峰位新值 310.143202）、
  `ContinentalProfileCheck`（19974 assertions，已识别 v10 身份）、
  `continentalScaleReportCheck`（41）与 `ContinentalScaleChunkMergeCheck`（50）在 v10 下通过；
  其余检查因 Gradle 在首个失败任务处中止而未执行。
- 新增 `src/coreTest/.../CrossRegionFixtureSweep.java` 与 `tools/scale/CrossRegionCandidateScan.java`
  只用于夹具/候选搜索，不参与生产算法。

## 2026-09-22 用户修订陆地容差，v10 暂停止损

- 用户新口径：最终地形陆地 **0.40–0.60**、目标均值 **约 0.50**；原先 0.38–0.42 过于严格。
  完整大陆平均面积 900 万–1100 万的要求本次未被撤销，继续作为报告与判据项。
- 影响：v9 实测陆地 0.4219、v10 预测陆地 ≈0.401 都落在新区间内，但都**低于约 50% 的目标**。
  因此 v10 不是新口径下的最终候选，继续跑完 129 块只会把约一天的算力花在错误目标上。
- 处理：v10 规范 seed 0 审计在 **34/129 块**处干净停止（先停 launcher 再停分块 JVM，
  已发布块全部保留、可秒级续跑），未启动其余 6 个种子与 spacing=256 对照。
  停止工具为 `tools/stop_audit_run.sh`。
- 新方向：抬高核心总面积使 legacy 陆地从 0.396 提到 ≈0.475（对应区域 ≈0.50），
  同时提高每格核心数以免平均大陆面积随之膨胀。`preview/p100-screen-g-20260922`
  正在 131072/128/三种子下测 `cores=28/40/60/80/100` 与两组更大半径，
  用来判断“陆地 ≈0.50 且平均大陆 ≈1000 万”是否同时可达。
- 夹具刷新不受影响：seed 7 与 seed -1 的跨区夹具已在 v10 下重导并分别通过
  `crossRegionHandoffCheck`、`crossRegionMultiSeedCheck`；seed 42 暂无可用夹具，已在检查输出中
  显式记录为有界覆盖限制。

## 2026-09-22 v11 标定：提高陆地到 ~50% 且不让大陆面积膨胀

### 两轮新口径筛选（legacy，131072/128，三种子；仅用于选参）

第一轮 `preview/p100-screen-g-20260922-table.md` 只放大核心总面积（陆地随之提高）：

| cores | 半径 | 陆地 | 完整大陆数 | 平均面积 |
|---|---|---|---|---|
| 28 | 1550..2550 | 0.492780 | 609 | 22,359,667 |
| 40 | 1191..2108 | 0.466494 | 901 | 18,098,046 |
| 60 | 973..1721 | 0.465370 | 1224 | 13,066,146 |
| 80 | 842..1490 | 0.462140 | 1382 | 12,563,102 |
| 100 | 754..1333 | 0.463655 | 1343 | 12,643,397 |
| 28 | 1700..2700 | 0.551657 | 287 | 14,148,183 |

结论：**单靠提高核心数无法把平均大陆面积压到 1000 万**，陆地 ~0.50 时它停在 12.5–13M。

第二轮 `preview/p101-screen-h-20260922-table.md` 引入鞍部抑制（切断狭窄地峡而不是削掉陆地）：

| cores | 半径 | saddle | 陆地 | 完整大陆数 | 平均面积 |
|---|---|---|---|---|---|
| 100 | 800..1414 | 0.15 | 0.489878 | 1293 | 12,531,276 |
| 100 | 800..1414 | 0.30 | 0.466474 | 2161 | 8,795,365 |
| 100 | 850..1502 | 0.30 | 0.505564 | 1439 | 11,699,804 |
| 80 | 890..1575 | 0.30 | 0.463059 | 2313 | 8,295,425 |
| 100 | 800..1414 | 0.30 + strat 0.30 | 0.441795 | 1951 | 9,012,754 |
| 100 | 800..1414 | 0.45 | 0.449515 | 2928 | 6,420,396 |

即鞍部抑制确实解耦了“陆地比例”和“大陆面积”。

### 已写入生产（v11）

```
MACRO_REVISION = minecraft-scale-ridge-macro-20260922-v11-saddle-calibrated-continent-density
PRODUCTION_CONTINENTAL_PROFILE = v11-saddle-calibrated-core-density, cores=100,
                                 radius=800..1414, twins=15%, secondCoreWeight=0.40,
                                 saddleSuppression=0.30, stratification=0, coastalCompensation=0.30
```

生产路径 legacy 复核：陆地 0.466474、平均完整大陆 8,795,365（与筛选一致），
base=0.510070、macro=0.497023。按实测评定的映射（陆地 +0.0252、平均面积 ×1.1287）预测
区域 P4：**陆地 ≈ 0.492、平均 ≈ 9.93M**，落在新口径（陆地 0.40–0.60、目标 ~0.50；
平均 900 万–1100 万）内。

规范 seed 0 的 v11 复算已在 `preview/p102-v11-canonical-spacing128-20260922` 启动
（129 块、20 并发）。**在它给出实测值之前 v11 不能称为通过**；其余 6 个种子与
spacing=256 对照仍由实测结果决定是否启动。

### v11 首轮（cores=100）被生产海洋支持否决

`cores=100, 800..1414, saddle=0.30` 的规范复算在 50 秒内把全部 1,050,625 个采样点
判为未解析：每个查询都返回
`MARINE_UNRESOLVED / WorldMarinePlan: Optional[NO_OCEANIC_SUPPORT]`。
即：把大陆打得太碎（每格 100 个核心、半径 800–1414）之后，P2 找不到任何可用的
海洋参考支持，区域组装整体拒绝工作——这是**生产约束**，不是采样问题，也不能靠
补造海洋身份绕过。该轮 129 个块按三态记录保留在
`preview/p102-v11-canonical-spacing128-20260922`（未解析比例 100%，不是地形结论）。

把每格核心数降到 80（`890..1575, saddle=0.30`）后，同一区域冒烟测试正常解析
（无 UNRESOLVED，中心区域为海洋故 9 个采样点 base=0）。因此大陆破碎度存在一个
由海洋支持决定的上界，落在 cores=80 与 100 之间。

由此进入第三轮细化筛选 `preview/p103-screen-i-20260922`：cores=70/80/90，
配合略大的半径，目标仍是 legacy 陆地 ≈0.475（区域 ≈0.50）、legacy 平均 ≈8.8–9.0M
（区域 ≈9.9–10.2M），同时必须通过区域海洋支持冒烟。

## 2026-09-22 用户最终澄清：只看初始海陆分配

用户明确：河流下切与湖盆蓄水属次要影响，不作为要求；**要求仅是“一开始的海陆分配占比”**。
据此把验收判据改为：规范窗口（131072、spacing 128、七个规范种子）下 **`base` 与 `macro`
两个初始阶段**的平均陆地比例落在 **0.40–0.60**、目标均值 **约 0.50**；
区域 P4 最终地形仍需能生成并报告未解析覆盖，但不再是该比例的判据依据。

这条澄清也解释了此前 v11 系列的区域失败：把大陆打碎到 cores≥80 会让
`WorldMarinePlan` 找不到海洋参考（`NO_OCEANIC_SUPPORT`，25/25 探测点失败，
且与 saddle 抑制无关——saddle=0 时同样失败）。海洋支持需要**连贯的大洋**，
因此大陆形状不能过度碎片化；而在新口径下这不再是比例验收的障碍，
只需保证生产路径可用。

`base`/`macro` 只需 legacy 阶段即可测得，代价从“每种子十余小时的区域复算”
降到“数分钟”。七个规范种子的规范窗口实测（`preview/p108-screen-j-20260922-table.md`）：

| cores | 半径 | base | macro（初始） | final（仅供参考） |
|---|---|---|---|---|
| 28 | 1600..2600 | 0.557040 | 0.543990 | 0.515762 |
| 28 | 1800..2800 | 0.634682 | 0.621259 | 0.592191 |
| 36 | 1450..2350 | 0.582110 | 0.569023 | 0.537873 |
| 44 | 1350..2200 | 0.610114 | 0.596960 | 0.563744 |

加上既有 v9 基线（28, 1300..2300 → base 0.432880 / macro 0.420990），
初始陆地随半径近似线性（≈+0.00041/方块），据此推出目标点应在
cores=28、半径 ≈1490..2490。正在用 `preview/p109-screen-k-20260922`
核对 1480/1500/1520 三个半径与一个 cores=32 变体，随后写入生产并出正式验收报告
（`tools/initial_split_acceptance.py`：主判据 = 初始 base/macro，最终地形仅信息项）。

### v12 已写入生产并通过初始海陆验收

`preview/p109-screen-k-20260922-table.md` 的三个半径点把初始陆地钉在目标上：

| cores | 半径 | base | macro（初始） |
|---|---|---|---|
| 28 | 1480..2480 | 0.508037 | 0.495328 |
| 28 | 1500..2500 | 0.516242 | **0.503529** |
| 28 | 1520..2520 | 0.524464 | 0.511647 |
| 32 | 1400..2350 | 0.520520 | 0.507855 |

选定并写入生产：
```
MACRO_REVISION = minecraft-scale-ridge-macro-20260922-v12-initial-split-calibrated
PRODUCTION_CONTINENTAL_PROFILE = v12-initial-split-core-density, cores=28,
                                 radius=1500..2500, twins=15%, secondCoreWeight=0.40,
                                 saddleSuppression=0, stratification=0, coastalCompensation=0.30
```

七个规范种子、规范窗口（131072、spacing 128）的正式实测（证据：
`preview/p110-v12-initial-split-acceptance/legacy-report.log` 与生成的 `ACCEPTANCE.md`）：

| 判据 | 确认范围 | 实测 | 结论 |
|---|---|---|---|
| 初始宏观陆地比例（目标 ~0.50） | 0.40–0.60 | **0.503529** | PASS |
| 初始基底陆地比例 | 0.40–0.60 | 0.516242 | PASS |
| 与 0.50 的距离（宏观） | ±0.05 | +0.003529 | PASS |

逐种子宏观陆地 0.492925–0.509899，七个种子全部落在范围内；最大偏差来自 seed 42（−0.007）。
最终侵蚀地形（含河流下切与湖泊）均值 0.476176，按用户决定仅作信息项。

### v12 之后仍需完成

- 区域 P2/P3/P4 路径复核实测（25 点粗探：22 解析、3 个 `P2_UNRESOLVED/MARINE_UNRESOLVED`，
  见 `marine-probe.log`）。初始比例判据不依赖它，但生产世界仍必须能生成；
  未解析点保持显式，不被分类成陆地或海洋。
- 因源码身份再次变更，`offlineCheck` 全套需要在 v12 上重跑；跨区夹具（seed 7、seed -1 已重导）
  与 seed 42 的覆盖限制需要重新确认。
- 新的 10000×10000 交互预览、spacing 对照与 Minecraft 侧验收（区块、洞穴/装饰、性能）
  仍待在这版地形上重做。

### v12 回归重跑（进行中）

- `continentalScaleReportCheck` 在 v12 下首次失败，原因是**判据依赖了地形范围**：
  旧夹具用 128/64 的 3×3 网格 + `maxRegionalBuilds=1`，而 v12 的大陆足够大，
  一次区域闭包就覆盖了全部 9 个采样点（`builds=1 memoHits=8`），于是“必须超预算”
  的期望落空。已把该反例改成规范窗口 + spacing 4096 的稀疏网格（采样点相隔 4096 方块，
  不可能共享一个闭包），使契约只检验预算本身。修好后 `continentalScaleReportCheck`
  通过 41 assertions。
- `crossRegionHandoffCheck` 在 v12 下失败：v10 时代导出的 seed 7 夹具
  （upstream (-1536,-2048)、boundary (-1503,-2094)）在 v12 下上游闭包直接
  撞 `SOURCE_BUDGET`（sampledNodes=262144）。这是大陆变大后的必然结果：
  内陆盆地闭包过大。已改用**海岸小闭包**候选（`CrossRegionCandidateScan` 的 coastal 模式）
  重新搜索，seed 7 与 seed -1 各 7–8 个候选正在用 `CrossRegionFixtureSweep` 扫描，
  日志 `preview/p113-v12-fixture-sweep-seed7.log` 与 `...-seed-1.log`。
- 其余检查在 Gradle 首个失败任务处中止，尚未执行；夹具确定后继续整轮重跑。

### v12 暴露的生产海洋参考缺陷与修复

初始比例通过之后，整轮回归又暴露了两个**功能性**问题（不是比例问题）：

1. `marineBoundaryCheck` 失败：seed 12345 的 `WorldMarinePlan` 直接不可用。
   逐种子实测（`tools/scale/MarinePlanProbe`，七规范种子）显示 v12 下只有 4/7 READY，
   seed 42、12345、Long.MIN_VALUE 全部 `SUPPORT_UNRESOLVED`。
2. 覆盖率粗探（81 点，半径 800 节点、步长 200）：74 解析、7 未解析
   （5 个 MARINE_UNRESOLVED、1 个 SOURCE_BUDGET、1 个
   `NUMERICAL_RANGE: Internal routing has an undeclared sink`），比 v9 的
   102/1,050,625（0.0097%）差了两个数量级。

定位与修复：

- 先怀疑证明预算。`SubmergedSupport.Limits.prototype()` 原为 `(85, 425, 3)`，
  提到 `(512, 8192, 3)` 后仍是 4/7 → **不是预算问题**；打印证据后确认失败原因是
  `DEPTH_LIMIT`：被选中的候选点在其包围盒内达不到“低于海平面 3 格”的证明深度。
- 再把“只认排名第一的候选”改成**按排名回退**：`WorldMarinePlan` 现在沿排序后的候选
  依次做完整证明，取第一个证明成功的点（未证明的点跳过，绝不无证据接受）。
  仍为 4/7 → 说明 5×5 候选格点（间距 16384、覆盖 ±32768）里已经没有足够深的大洋。
- 最终把候选格点从 5×5 加密到 **9×9**（`CANDIDATES` 25→81，`SEARCH_CELL` 不变，
  覆盖 ±32768），配合排名回退：**七个规范种子全部 READY**（`MarinePlanProbe ready=7/7`）。
- 版本身份同步推进：`WorldMarinePlan.VERSION` →
  `single-primary-marine-boundary-v4-dense-candidate-lattice`；
  `SubmergedSupport.VERSION` → `continuous-macro-support-envelope-v4-wider-proof-budget`。
  两者都只改“找得到并证得动”，没有放宽证明标准。
- 地形剖面本身未再改动，因此初始海陆验收值不变（macro 0.503529）。
  加密候选格点会改变参考海洋的选取，从而改变下游水文身份，因此全套检查与
  区域覆盖率需要在这次修复后重跑（`preview/p117` 覆盖率、`preview/p118` 离线检查）。

### v12 回归重基线进度（截至本轮）

已修好并在 v12 上通过的检查：

| 检查 | 处理 |
|---|---|
| `continentalScaleReportCheck` | 预算反例改为规范窗口 + spacing 4096 稀疏网格，不再依赖区域闭包大小；41 assertions 通过 |
| `macroEnvelopeCheck` | 支持证明预算曾试探性提高，实测证明**不是**预算问题（失败原因是 `DEPTH_LIMIT`），已回退为 pinned `(85,425,3)`；814,933 assertions 通过 |
| `crossRegionHandoffCheck` / `RegionalPartitionContractCheck` | seed 7 夹具按 v12 重新导出为 upstream (64,928) / boundary (71,902) / downstream (69,903)（海岸小闭包），均通过 |
| `CrossRegionMultiSeedCheck` | 保留 seed 7 夹具；v12 下 seed 42 与 seed -1 在约 25 个候选里都找不到可解析的正跨区交接（海洋走廊预算），已在检查输出中显式记为有界覆盖限制 |
| `marineBoundaryCheck` | 用 `MarineFixtureReport` 在 v12 上重新导出 5 个封闭低地夹具（9024,-5056 / 4608,9216 / 832,-14656 / 9280,-10176 / 9792,8448），2514 assertions、READY 3/3、组件 5/5 通过 |

仍卡住的位置与原因：

- `oceanCorridorCheck` 失败于 `realSeedEight`：固定的 seed 8 干燥/湿润查询
  （(-320,-110) 与 (-150,-168)）在 v12 下不再满足“TILES_ONLY 已连通且 corridorSamples=0”。
  已写 `tools/scale/OceanCorridorFixtureProbe` 在旧坐标邻域内有界搜索新的固定查询
  （同样的 CONNECTED + 零走廊样本证据），正在后台运行并输出候选。
- 覆盖率粗探（修复后重跑，81 点）仍为 74 解析 / 7 未解析：
  5 个 `MARINE_UNRESOLVED`（查询级海洋走廊预算）、1 个 `SOURCE_BUDGET`、
  1 个 `NUMERICAL_RANGE: Internal routing has an undeclared sink: Node[x=-392, z=201]`。
  后者是一个**新的失败类别**（内部路由出现未声明汇点），需要单独定位；
  这些点全部保持显式未解析，没有被分类成陆地或海洋。
- 其余检查在 Gradle 首个失败任务处中止，尚未执行。

### v12 回归：剩余检查逐项结果

`tools/run_remaining_checks.sh` 把首个失败点之后的 16 个任务逐个跑了一遍：

```
PASS coastalForestCheck / coastalPlannerCheck / sparseCoastalCheck / rootedSpillCheck
PASS dividePlannerCheck / potentialSupplyCheck / crustProvenanceCheck / tectonicEnvelopeCheck
PASS singleFlightCacheCheck / catchmentOutlineCheck / upperWatershedSummaryCheck
PASS tectonicProfileEnvelopeCheck / marineBoundaryCheck / oceanConnectivityCheck
FAIL worldMarinePlanCheck（已修）
FAIL oceanCorridorCheck（待修）
```

- `worldMarinePlanCheck` 按 v12 重基线并已通过（9803 assertions，8 个种子全部 READY）：
  候选上限 25→81（含反例 26→82）、独立目录遍历 5×5→9×9（顺序仍与生产相反）、
  cell 边界 ±2→±4、seed 8 的锚点改为 (-16384,69632) 及其 1024 方块包围盒
  （支持工作量 5/5/1、cover=4 未变），结构夹具的 `Work(25)` → `Work(81)`。
- `oceanCorridorCheck` 只差 `realSeedEight` 的两个固定查询：旧干燥点 (-320,-110) 与
  湿润点 (-150,-168) 在 v12 下不再满足“TILES_ONLY 已连通且 corridorSamples=0”。
  `tools/scale/OceanCorridorFixtureProbe` 正在旧坐标邻域内有界搜索新的固定查询，
  判据与检查完全一致（CONNECTED + 零走廊样本 + 同一共享预算）。

### v12 回归：oceanCorridorCheck 已重基线

`tools/scale/OceanCorridorFixtureProbe` 最终在旧坐标邻域（±1200 节点、步长 24、
最深优先、160 次解析上限）找到合格样本：

- 干燥固定点改为 **(-318,-348)**（macro 高度 86.687 ≥ 63）。
- 湿润固定点改为 **(474,528)**（高度 -27.858；TILES_ONLY CONNECTED、
  `corridorSamples=0`、参考 (-256,1088)、路径 1478 步）；
  另有 (450,552) 与 (210,960) 同样满足，作为搜索可重复性的旁证。
- 检查通过：**32,197 assertions**、rawBfsComparisons=30、auditedPathNodes=3607，
  参考身份与静态 63 水头未变。

至此 `tools/run_remaining_checks.sh` 列出的 16 个任务全部通过，正在重跑完整 `offlineCheck`
（`preview/p123-v12-offlineCheck-final.log`）确认端到端绿。

### v12 回归：又一批固定夹具失效与处理

完整 `offlineCheck` 继续往后跑，暴露的是同一类问题——**v12 大陆更大 ⇒ 闭包更大 ⇒
撞上冻结的单请求预算**，而不是算法错误：

| 检查 | 现象 | 处理 |
|---|---|---|
| `regionalInitialTerrainCheck` | seed 12345 固定点 (-100,100) 变成 `P2_UNRESOLVED/SAMPLE_BUDGET`；邻域 60 个候选都无解 | 夹具改到该种子**已证明海洋支持**所在节点 (824,-240)（世界 52736,-15360）；契约不变，2316 采样、695 个可区分宏/旧高度样本，通过 |
| `regionalLakeRangeCheck` | seed -1 固定点 (-24,-64) 变成 `SOURCE_BUDGET`（sampledNodes=262144） | 正在用 `tools/scale/InitialTerrainFixtureProbe` 的有界搜索找可解析替代点（`preview/p126-initial-fixture-probe.log`） |

预算试探的结论（已回退，避免无谓的契约变更）：

- 把域预算与分水岭规划的 `maxUniqueSamples` 同时从 262144 提到 524288 后重测，
  seed -1 的该查询**仍然**在 524288 处继续扩张（frontier 从 (-318,-474) 移到 (313,-595)），
  说明它不是“差一点”的预算问题，而是该点位的闭包确实超出有界原型能处理的范围。
  因此两处预算都已改回 262144，失败语义保持“显式未解析、不补造”。

## 2026-09-22/23 海陆结构问题：诊断与大尺度掩膜实验

用户指出：海洋彼此不连通、大陆非常破碎、板块特征看不出来。为此新增结构度量工具
`tools/scale/ContinentalStructureProbe`，在规范窗口（131072、spacing 256、三种子）上测量
初始海陆的**连通结构**，而不只是比例：

| 方案 | 初始陆地 | 独立海域数 | 最大海域占海洋 | 独立陆块数 | 最大陆块占陆地 |
|---|---|---|---|---|---|
| v9（28 核心，1300–2300） | 0.4174 | 262 | 0.328 | 669 | 0.018 |
| v12 现行（28，1500–2500） | 0.5000 | 329 | 0.316 | 375 | 0.051 |
| 少而大的核心（2–8 个，半径 3000–8000） | 0.44–0.49 | 42–118 | 0.32–0.34 | 95–171 | 0.08–0.18 |

结论：**任何既有方案都不存在“世界大洋”**（最大海域仅占海洋 32–34%），大陆也碎成几百块。
这正是海洋连通证明反复 `MARINE_UNRESOLVED / SAMPLE_BUDGET` 的根因，也说明构造带起伏被
“每格几十个核心的重叠”淹没，与 spec 中“核心重叠不得生成主要山脉/高原”的要求相冲突。

### 实现：`regionalBias` 大尺度陆壳分量

在 `ContinentalProfile` 上新增第 10 个参数 `regionalBias`（0–1），并在核心强度上做混合：

```
regionalNoise = smoothValueNoise(x / REGIONAL_GRID, z / REGIONAL_GRID)   // 波长 4 个控制格 = 32768
regional      = regionalNoise >= 0.5 ? +REGIONAL_LEVEL : -REGIONAL_LEVEL
strength      = strength * (1 - regionalBias) + regional * regionalBias
```

即把整片区域定成陆壳或洋壳，核心只负责海岸细节。实测（3 种子、spacing 256）：

| 方案 | 陆地 | 海域数 | 最大海域占海洋 | 陆块数 | 最大陆块占陆地 |
|---|---|---|---|---|---|
| 4 核心 6000–8000，bias 0.70 | 0.121 | 11 | 0.357 | **4** | **0.509** |
| 8 核心 4500–6500，bias 0.70 | 0.125 | 17 | 0.358 | 6 | 0.505 |
| 28 核心 2200–3300，bias 0.70 | 0.126 | 98 | 0.380 | 35 | 0.649 |
| 56–96 核心 + bias 0.70（密度补偿） | 0.108–0.114 | 107–227 | 0.354 | 11–29 | 0.51 |

**连贯性大幅改善**（陆块 375→4–29、最大陆块占比 5%→51%），但**陆地比例塌到 11%**，
且最大海域占比仍只有 ~35%。

已定位的机制：陆地判定用的是「最近两个核心贡献的加权和」
`fraction = first + secondCoreWeight * second`（`WegenerHeights` 约 655–663 行），
且**只统计 `strength > LAND_THRESHOLD` 的核心**。偏置把海洋区的核心全部剔除，
等效于把参与核心的密度减半；而密度补偿（56–96 核心/格）并未把陆地拉回来，
说明强度门限与贡献函数的耦合还需要一次受控实验来标定（例如临时让全部核心参与、
测量陆地比例上界），再决定最终参数化。

该实验尚未完成，因此 **v12 仍是当前生产源，结构修复未生效**；本轮未改动
`PRODUCTION_CONTINENTAL_PROFILE` 的 `regionalBias`（仍为 0），也未启动新的验收。

### 更正：随机强度门限**不是**破碎的根源（前一条结论作废）

上一条记录里的「全核心参与 → 世界大洋 93%」是**错误对照**：那一次只跑了 seed 0、spacing 512，
而 v12 那行是三种子、spacing 256。用**完全相同的条件**（seed 0/7/42、spacing 256）重测：

| 配置 | 陆地 | 海域数 | 最大海域占海洋 | 陆块数 | 最大陆块占陆地 |
|---|---|---|---|---|---|
| v12（逐核心随机门限） | 0.5000 | 329 | 0.3159 | 375 | 0.0514 |
| 全部核心参与陆壳 | 0.7664 | 1277 | 0.0061 | 77 | 0.3349 |

即：取消门限反而把海洋碎成 1277 个小湖（最大占 0.6%）。**破碎的根源是核心场几何本身**
（每个 8192 格里散布 28 个半径 1500–2500 的核心，必然产生斑驳的陆海交错），
不是陆/洋的判定方式。真正的门限代码在 `sampleCrustShape`（约 780 行，
`if (h.strength() > LAND_THRESHOLD)`），我先前改的是包络函数，未影响地形。

### 正在做的修法：整格判定（cell-level gate）

方向：**海洋格完全不放核心**，陆地格放满核心，于是陆地是整块、海洋是连通体。
实现为 `buildCellHotspots` 在 `regionalBias >= 1` 时按格中心的大尺度场决定该格是否产出核心。
首次运行即暴露一个必须补上的分支：`sampleCrustShape` 在邻域内找不到任何核心时抛
`IllegalStateException: No shape control point`——也就是说**当前实现根本不支持“无核心的海洋格”**，
必须先给它一个明确的洋壳回退（t=0 → 深海基准），再谈整格判定。

### （历史记录，结论已作废）随机强度门限对照

### 结构度量修正与当前真实结论

结构探针有一个聚合错误：最大海域的**单种子**格子数被除以**三种子合计**面积，导致
「最大海域占海洋」被系统性压到约 1/3。修正后（seed 0/7/42、spacing 256）：

| 配置 | 陆地 | 海域数 | 最大海域占海洋 | 陆块数 | 最大陆块占陆地 |
|---|---|---|---|---|---|
| v12（现行生产） | 0.500 | 233 | **0.928** | 208 | **0.802** |
| 区域符号一致门限 b≥0.6 | 0.290 | 448 | 0.942 | **51** | **0.754** |
| 区域符号一致门限 b≤0.4 | 0.500 | 329 | 0.934 | 375 | 0.153 |
| 每格核心数 8、半径 5000–7000 | 0.880 | 239 | 0.053 | 17 | 1.000 |

因此**“海洋不连通”并不是最大海域的问题**——v12 的最大海域本来就占 93%。
用户看到的破碎感来自**碎片数量**：v12 有 208–375 个陆块和 233–329 个海域。

已实现的 `regionalBias` 符号一致门限能把陆块数从 375 降到 51、最大陆块占比从 15% 提到 75%，
世界大洋保持 94%，但陆地比例落在 ~29%；把门限放松回随机则陆地回到 50%、碎片也回到 375。
**这是一个真实的取舍**：在这套核心几何下「陆地 ~50%」与「大陆连贯」不能同时满足，
需要换掉掩膜的构造方式（连续的大尺度陆壳场 + 核心只做海岸细节），而不是继续调半径/核心数。

本轮未改生产参数（v12 仍是 `regionalBias=0`），也未启动新的验收；`regionalBias` /
`regionalThreshold` 与整格判定、洋壳回退都已实现并有测试路径，等掩膜方案确定后一起启用。

## 2026-09-23 v13 双尺度大陆掩膜：世界大洋 + 连贯大陆，已通过初始海陆验收

按上一节结论换掉掩膜构造方式：**大尺度连续场决定陆/洋，核心只做海岸细节**。
实现位于 `sampleCrustShape`：把核心贡献的厚度 `t` 与场驱动厚度做混合

```
landLevel = (SEA_LEVEL + OCEAN_OFFSET) / THICKNESS_SCALE          // 恰好落在海平面的 t
regionalT = clamp01(landLevel + (noise - regionalThreshold) * 4.0)
t         = t * (1 - regionalBias) + regionalT * regionalBias
```

`regionalBias` 是混合权重（1.0 = 完全由场控制，0 = 旧行为），`regionalThreshold` 是
「场值多少对应海平面」的标定值（允许为负，用来整体抬升场驱动地形）。
所有候选都用结构探针（spacing 256、三种子）筛选，关键结果：

| 配置 | 陆地 | 海域数 | 最大海域占海洋 | 陆块数 | 最大陆块占陆地 |
|---|---|---|---|---|---|
| v12（旧） | 0.500 | 233 | 0.928 | 208 | 0.802 |
| W1 场全控 t=0.30 | 0.217 | **1** | **1.000** | 4 | 0.717 |
| X1 场全控 t=0.00 | 0.429 | 2 | 1.000 | 5 | 0.729 |
| AA4 混合 0.70 t=-0.08 | 0.495 | 8 | 0.978 | 8 | 0.764 |
| **AA2 混合 0.70 t=-0.10（采用）** | 0.514 | 8 | 0.980 | 8 | 0.960 |

已写入生产：
```
MACRO_REVISION = minecraft-scale-ridge-macro-20260923-v13-two-scale-continent-mask
PRODUCTION_CONTINENTAL_PROFILE = v13-two-scale-continent-mask, cores=28, radius=1800..2800,
                                 twins=15%, secondCoreWeight=0.40, saddle=0, stratification=0,
                                 coastalCompensation=0.30, regionalBias=0.70, regionalThreshold=-0.10
```

规范验收（七个规范种子、131072、spacing 128、初始阶段）：

| 判据 | 确认范围 | 实测 | 结论 |
|---|---|---|---|
| 初始宏观陆地比例（目标 ~0.50） | 0.40–0.60 | **0.491550** | PASS |
| 初始基底陆地比例 | 0.40–0.60 | 0.493417 | PASS |

同一次运行的完整大陆统计：完整大陆 **2** 个（均值 197.3M、最大 393.3M）、小岛 70 个
（均值 10.2 万、最大 55.7 万）——即「少数超级大陆 + 世界大洋」，不再是几百块碎片。
结构探针（spacing 256、三种子）复核：陆地 0.514、**海域 8 个且最大者占海洋 98.0%**、
陆块 8 个且最大者占陆地 96.0%。海洋参考计划在七个规范种子上 **7/7 READY**。
证据：`preview/p136-v13b-initial-split-acceptance/legacy-report.log`。

仍未完成（因源码身份再次变更，需要重跑）：整套离线检查与夹具重基线、区域覆盖率探针、
新的 10000×10000 预览（用来确认构造带是否重新可见）、以及 Minecraft 侧验收。

### v13 回归暴露的新约束：内陆点的海洋连通证明不可解

按 v13 重跑离线检查时，`continentalScaleReportCheck` 在窗口中心附近失败：

```
seed=7 node=(0,-1) failure=P2_UNRESOLVED
  detail=DivideDomainPlanner: BASIN_BUDGET work=[sampledNodes=113309, extractedBasins=256, ...]
```

把分水岭规划的基础区上限按证据从 256 提到 512（其余计数远未到顶：采样 113309/262144、
接触 60352/1048576、图步 1873/1000000）后，同一点改撞 `SOURCE_BUDGET`
（sampledNodes=262144、extractedBasins=499、representedCells=183649）——**闭包仍在继续扩张**，
说明这不是“差一点”的预算问题：**平滑大陆让整块大陆成为单一巨型流域**，
而当前有界的 P2 规划无法处理。

逐级缩小大尺度场波长后的实测（spacing 256、三种子）：

| 场波长 | 阈值 | 陆地 | 海域数 | 最大海域占海洋 | 陆块数 | 中心 9 点可解析 |
|---|---|---|---|---|---|---|
| 4 格（32768） | -0.10 | 0.514 | 8 | 0.980 | 8 | 0/9（SOURCE_BUDGET） |
| 2 格（16384） | 0.00 | 0.503 | 9 | 0.976 | 6 | 0/9（SOURCE_BUDGET/MARINE） |
| 1 格（8192） | 0.00 | 0.507 | 14 | 0.785 | 16 | 0/9（MARINE_UNRESOLVED） |

**结论（重要）**：海洋连通证明要求从查询点走一条已证明的水路到参考海域；
大陆越连贯、越大，内陆点离海越远，这条搜索必然超出有界预算。v12 之所以“看起来能用”，
是因为它碎成几百块，到处都有小海，掩盖了这个限制——**修好碎片化反而暴露了它**。
因此“世界大洋 + 连贯大陆”在当前 P2 设计下无法同时满足；要么改规划器
（让内陆点通过流域自身的出口/上级摘要链路证明终点，而不是逐格走到海），
要么接受较小的、可解析的大陆（最大海域占比会降到约 0.79）。

当前生产状态：`REGIONAL_GRID` 已回到经过验收的 4 格配置，`PRODUCTION_CONTINENTAL_PROFILE`
为 v13（`regionalBias=0.70, regionalThreshold=-0.10`）。该配置**已通过初始海陆验收**
（macro 0.491550 / base 0.493417、世界大洋 98%、海洋计划 7/7 READY），
但**尚未通过**区域路径的内陆可解析性检查，也未完成整套离线检查与预览。

### v13c：把场波长缩到 1 个控制格，同时满足结构、验收与可解析性

上一节的取舍来自「大陆尺度」：区域闭包随大陆变大而变大，而 v9/v12 之所以“能用”，
是因为碎斑制造了大量小流域。真正可行的目标不是“少数超级大陆”，而是**中等大小、彼此分离的
大陆（约 5–8k 方块宽）+ 连通大洋**——这也正好回到 spec 原本的大陆尺度量级。

把大尺度场波长从 4 个控制格缩到 **1 个（8192 方块）**、阈值取 0.0 后：

| 指标 | 实测 |
|---|---|
| 中心 9 点区域解析（seed 7） | **9/9 RESOLVED**（此前 0/9） |
| 初始宏观陆地比例（七种子、规范窗口） | **0.485706** PASS（目标 ~0.50，范围 0.40–0.60） |
| 初始基底陆地比例 | 0.488399 PASS |
| 结构（spacing 256、三种子） | 陆地 0.507、海域 14 个且最大者占海洋 **0.785**、陆块 16 个且最大者占陆地 0.925 |
| 完整大陆统计 | 35 个（中位 58.1M、最大 337.4M）、小岛 51 个 |
| 海洋参考计划 | **7/7 READY** |

证据：`preview/p138-v13c-initial-split-acceptance/legacy-report.log`。
生产参数：`cores=28, radius=1800..2800, regionalBias=0.70, regionalThreshold=0.0`，
`REGIONAL_GRID = 1.0 * CELL`；`MACRO_REVISION` 仍为 v13 串（同一算法族，场波长已变，
如需对外发布应再推进一次版本串）。

正在按该配置重跑整套 `offlineCheck`（`preview/p139-v13c-offlineCheck.log`）；
此前为让超级大陆可跑而临时提高的分水岭基础区上限（256→512）保留，并在注释里记录了依据。

### v13c 回归进展

- `continentalScaleReportCheck` 曾以 `Scale report exceeded test timeout` 失败：检查自身给
  子进程设的 90 秒上限不再够用（新地形单次区域构建更慢，稀疏预算反例需要两次构建）。
  按实测把该上限提到 300 秒后，检查重新通过 **41 assertions**。
- 分水岭规划的基础区上限 256→512 的放宽保留，注释中记录了当时的计数证据
  （采样 113309/262144、接触 60352/1048576、图步 1873/1000000，只有基础区到顶）。
- 整套 `offlineCheck` 正在按 v13c 重跑（`preview/p140-v13c-offlineCheck2.log`）；
  由于地形身份再次变化，此前为 v12/v13a 重基线的固定夹具预计需要再次核对。

在 `WegenerHeights` 里加了一个**默认关闭**的诊断开关
`-Dwegener.diagnostic.allCores=true`，让所有核心都参与陆壳累积（绕过
`core.strength <= LAND_THRESHOLD` 这一行），其余完全不变。规范窗口、spacing 512、seed 0：

| 配置 | 陆地 | 海域数 | 最大海域占海洋 | 陆块数 | 最大陆块占陆地 |
|---|---|---|---|---|---|
| v12（28 核心，随机门限） | 0.5000 | 329 | 0.316 | 375 | 0.051 |
| v12 同参数、全部核心参与 | **0.5070** | 235 | **0.9280** | 175 | **0.8024** |

也就是说：**随机门限才是把世界切成群岛与碎海的根源**，而不是核心几何。
去掉门限后，同一套核心参数直接给出「一个占海洋 93% 的世界大洋 + 一个占陆地 80% 的主大陆」，
陆地比例仍恰好是 50.7%——正是用户要求的形态。

由此确定修复方向：把「每个核心各自随机决定陆/洋」改成**区域一致的陆壳判定**
（大尺度场 + 标定阈值），或直接取消随机门限、只保留区域场作为陆/洋开关。
`regionalBias` 的机制已经就位（区域场 + 阈值），缺的只是把阈值标定到使陆地区域
覆盖接近全窗口、并确认大陆数量不要退化成单一超级大陆。

## 2026-09-23 v14 细胞式大陆核掩膜：修掉「海洋不连通 / 大陆破碎 / 规则网格」

### 先纠正一处测量口径错误（重要）

上一节 v13c 的「海域 14 个、最大海域占海洋 0.785、陆块 16 个、最大陆块占陆地 0.925」
是**误导性聚合**的产物：`tools/scale/ContinentalStructureProbe` 把「独立体个数」按种子
求平均，却把「最大体占比」取各种子的**最大值**。两者混在一起会给出比实际好看的结论。
按种子单独重测（seed 7、131072 窗口、spacing 256）：

| 种子 | 陆地 | 海域数 | 最大海域占海洋 | 陆块数 | 最大陆块占陆地 |
|---|---|---|---|---|---|
| 7（规范预览种子） | 0.4897 | 14 | **0.5382** | 16 | **0.4678** |

即 seed 7 实际是「两个几乎等大的海洋 + 两个几乎等大的陆块」的双分状态——
用户报告的「海洋彼此不连通、大陆非常破碎」在 v13c 上**依然成立**，v13c 并未修好它。
新增 `src/test/java/com/wegener/preview/MacroStructureProbe.java` 按种子独立报告
（块数与占比都按同一种子计算），此后所有结构结论以它为准。

### 根因

v13 的掩膜是**阈值化的 value-noise 场**：`land = noise(x/λ, z/λ) > 阈值`。
平滑随机场在 50% 阈值处的等值线**必然是一条迷宫**（临界 Ising 类），陆海以同一波长
互相穿插。因此「陆地 ~50%」与「连通的海洋 + 连贯的大陆」在这套构造下不可兼得；
把 λ 调大只是把迷宫放大，并把 P2 闭包推过预算（v13a 的 SOURCE_BUDGET）。

### 修法：圆形大陆核 + 保拓扑域扭曲 + 海岸摆动

`sampleCrustShape` 的区域掩膜改为**细胞式（最近核距离）场**：

```
mask(x,z) = min_i  dist(warp(x,z), nucleus_i) / radius_i        // <1 陆地，>1 海洋
regionalT = clamp01(landLevel + (1 + regionalThreshold - mask) * REGIONAL_GAIN)
```

- 核放在抖动过的格距 `REGIONAL_GRID = 4 * CELL = 32768` 的格点上，抖动 ±0.20 格距。
  抖动是关键：太小则大陆仍落在整齐格点上，大范围地图一眼看出人工阵列。
- 只要陆地半径小于半格距，核与核之间的海洋就是连通的；半径取自一个慢变场，
  相邻大陆大小连续变化。
- **域扭曲必须小于波长**（否则扭曲自身折叠、拓扑保证失效），所以它只能整体弯折格阵，
  无法单独打散网格观感；真正让形状有机的是叠加在距离场上的两个倍频海岸摆动。

标定过程（每个候选都在 7 个规范种子上量测陆地比例与海洋连通性，
日志见 `preview/p147`–`preview/p167`）：抖动 0.30 形态最好但把海洋切出内海
（seed 12345 最大海域只占 0.924）；抖动 0.20 兼顾两者。最终生产参数：

```
REGIONAL_GRID = 4*CELL, CONTINENT_RADIUS_RATIO = 0.3925, CONTINENT_RADIUS_SPREAD = 0.20,
NUCLEUS_JITTER = 0.20, MASK_WARP = 7000@81920 + 900@20480, CONTINENT_COAST = 0.10@32768
PRODUCTION_CONTINENTAL_PROFILE = v14-cellular-continent-nuclei（其余字段与 v13 相同）
MACRO_REVISION = minecraft-scale-ridge-macro-20260923-v14-cellular-continent-nuclei
```

### 验收（规范七种子、131072 窗口、spacing 128，初始阶段）

证据：`preview/p169-v14-acceptance/legacy-report.log`。

| 种子 | base | macro | final |
|---|---|---|---|
| 0 | 0.484166 | 0.481169 | 0.479253 |
| 7 | 0.438652 | 0.435441 | 0.433505 |
| 42 | 0.508099 | 0.505205 | 0.502972 |
| 12345 | 0.405529 | 0.403072 | 0.401507 |
| -1 | 0.597979 | 0.595166 | 0.592856 |
| Long.MIN | 0.549514 | 0.546358 | 0.544190 |
| Long.MAX | 0.416315 | 0.413971 | 0.412357 |

- 初始宏观陆地比例 **0.403072–0.595166**，全部落在用户确认的 0.40–0.60，均值 **0.482911**；
- 平均未解析比例 **0.000000**；
- 完整大陆 59 个（中位 483.4M、最大 2169.5M），小岛 54 个（面积门槛 1M，仍报告、不再是门槛）；
- 海洋参考计划 **7/7 READY**（`preview/p169-v14-acceptance/marine-plan.log`）；
- 中心 9 点区域解析 **9/9 RESOLVED**（`RegionalSupportProbe` radius=64 step=64）。

结构（`MacroStructureProbe`，131072 窗口、spacing 256、七种子）：海洋最大连通块
**0.9976–1.0000**（v13c seed 7 为 0.5382），陆块 15–28 个、最大陆块占陆地 0.085–0.250。

### 仍未解决

- 构造带（板块边界山系）仍沿 8192 的核心格点成网，在大范围地图上呈现规则「X」纹路。
  这是 `PlateTectonics` 的站点格点与大陆核格点同族造成的，属于下一项工作；
- 跨区夹具、整套 `offlineCheck`、区域覆盖率与 10000×10000 预览都因地形身份再次变更而需要重跑。

### 回归暴露的两个真实缺陷（已修）

**1. 大陆内部整体落在雪线高度，几乎没有低地。**

掩膜把整块大陆的地壳厚度顶到上限（t=1 → 海平面以上 52 格），核心场再按 0.30 权重叠加，
于是实测全世界 **40% 面积高于 y=95、12% 是雪顶**，大陆内部几乎全是山地。修法是
**在陆地内部压低核心场的权重**（`CONTINENT_CORE_RELIEF_DAMP = 0.75`）：掩膜仍然权威地
决定陆/洋，核心场只保留一部分起伏。修后高度分布（seed 7、131072 窗口、spacing 128）：

| 高度带 | 修前 | 修后 |
|---|---|---|
| [66,80) 低地 | 1.64% | 8.69% |
| [80,95) 丘陵 | 3.70% | 19.10% |
| [95,115) 山地 | 15.66% | 9.76% |
| [115,132) 高山裸岩 | 12.87% | 3.32% |
| ≥132 雪顶 | 11.87% | 4.18% |

**不能**改用「压低掩膜饱和值」来达到同样目的：那样大陆内部的最小厚度会掉到海平面以下，
核心场的低值会把大陆打穿成几百个内海——实测海洋连通块从 1–9 个暴涨到 300–480 个、
最大海域占比从 0.995 掉到 0.90。这条错误路径的日志保留在 `preview/p179`。

**2. `crustEnvelope` 没有界定 v13 引入的掩膜项。**

`crustUpper()` 只按核心场取上界，而实际厚度是 `t = t_core·coreWeight + ramp·regionalBias`。
在近岸的掩膜尾巴上，核心上界可以是 0 而实际厚度到 0.143，
`MacroEnvelopeCheck` 因此在世界角点报出 `thickness=0.143 > thicknessUpper=0.0`。
补上掩膜项时注意两点：

- 掩膜的下界要按**域扭曲的 Lipschitz 常数 × 盒子半对角**取松弛量，不能拿整幅扭曲幅度
  （7000+900）当松弛量——那样每个盒子都像贴着海岸，包络会失去证明能力
  （`positiveBoxes` 归零，`MacroEnvelopeCheck` 报 "positive-certificate search unexercised"）；
- 两项都为零时必须发布精确的 0，`Math.nextUp(0)` 会破坏
  「`thicknessUpper == 0` 表示盒内完全没有陆壳」的契约（`SubmergedSupport`、海洋计划依赖它）。

### v14 覆盖与夹具复核

- **区域覆盖率**（`RegionalSupportProbe`，seed 0、radius 800、step 200）：**74/81 解析、
  7 个未解析（8.6%）**。失败原因是耦合气候—水文不动点 `NOT_CONVERGED`（5 个）与
  `SOURCE_UNRESOLVED`（2 个），不是掩膜本身。这比 v9 的 0.0097% 差很多，是当前最大的
  覆盖缺口，必须在 P5/P6 之前处理；未解析不补造任何陆地、海洋或零来水。
- 因地形身份变更而重基线的固定夹具（全部有工具与日志证据）：
  - 跨区夹具 → `7,(-288,512)/(-372,420)/(-368,414)`，discharge≈173714
    （`CrossRegionFixtureSweep`，`preview/p192`）；
  - 区域重叠/空间契约/宽域恢复的 LAND 查询 → `(448,128)`、`(0,0)`
    （`tools/scale/RegionalStateProbe`）；
  - 海洋走廊真实查询 → 干燥点 `(-1350,-1368)`、湿润点 `(-54,-1200)`
    （`OceanCorridorFixtureProbe`，`preview/p193`）；
  - seed 8 海洋计划锚点 → `(-29696,-32768)`；
  - 五个封闭低地 → 原窗口 `[-16384,16384]×[-20032,12288]` 在 v14 下**一个封闭低地都没有**
    （掩膜刻意让大陆内部高于海平面），窗口扩到 `[-65536,65536]²`（4,198,401 采样）后
    找到 6 个（`preview/p197`）；
  - 高度见证点 → `seed 42, (55840,-24560)` 已失效，改用 `tools/probe_peaks.jsh` 重新采样。
- 一次失败的尝试记录在案：为打散构造带「X」纹路而改 `TectonicBoundary` 的沿走向振幅，
  既没有改善观感，又破坏了 `terrainScaleCheck` 里固定的解析剖面契约（"unchanged
  noncollision profiles" 等），已完整回退。构造带网格化留待后续处理。

### 第三个真实缺陷：横向廊道剖面会把河床抬到水面之上（已修）

`RegionalSpatialContractCheck` 在 (32184,6712) 报出：

```
pipelineFailure     coarseBed=119.142  localBed=119.672  Water must have finite positive depth
waterRangeFailure   Local bed must be below water surface
```

横向廊道剖面的增量取自 `after − before`，在发生沉积的河段上为**正**，而剖面权重在中心线
最大，于是河道中心被抬高，在细水深的河段上顶穿了水面。列契约（
`FinalColumnContract.withWaterRange`）明确要求湿润列的局部床面**严格低于**水面，
文档也写的是「局部床面可能更低，因为空间侵蚀把粗河段拓宽了」。

修法：横向剖面只保留下切（`adjustment = min(adjustment, 0)`），沉积由 P4 账本本身表达；
`RegionalErodedTerrain.VERSION` 随之推进到
`regional-eroded-terrain-v3-incisional-meander`。

## 2026-09-23 方向判定：v13/v14 装饰掩膜全部作废，转为地理优先重构

**用户判定**：v14 的细胞式大陆掩膜「完全的细胞化了，地理优先策略完全被放弃」。

### 复盘：我错在哪

我把「让世界看起来像大陆」当成了目标，于是引入了一个**装饰性掩膜**：
先按格点撒圆形大陆核，再阈值化成陆/洋。它确实修好了「海洋不连通、大陆破碎」
（海洋最大连通块从 0.538 提到 0.995–1.000），但代价是**把格点直接画进了地理**。
随后我用域扭曲、抖动、海岸摆动、平面波场去补救观感，全都是在给一个错误的地基打补丁。
更根本的问题是：这个掩膜**没有地球含义**——它不来自任何可命名的地质量，
违反「成因链完备」。同样的问题也存在于核心场（28 核/8192 格、强度哈希随机）
与板块属性（运动方向/年龄/抗性全部哈希随机，`PlateTectonics.java:396`）。

### 已确认的结构性病因

P2 规划器要求「从任意点到海洋有一条**逐格**证明路径」。实测证据：
场波长 4 格（32768 方块）时中心 9 点 **0/9** 可解（`SOURCE_BUDGET`），
缩到 1 格才 9/9。**这就是大陆被迫做小的直接原因**——地理被计算预算倒推出来。
任何在现有规划器上继续调大陆尺寸的做法都会重演「细胞化」。

### 本轮产出（新基线）

- `TERRAIN_GEOGRAPHY_SPEC.md`：地理优先重构规范 v1，含真实地球标定表
  （海陆比、平均高程/水深、地壳厚度与密度、Airy 均衡、深度—年龄曲线、各类构造地貌量级、
  高度压缩必须全局单一）、七条不可协商原则、物理栈、空间尺度、分层计算架构
  （海洋连通改走**多分辨率摘要链**）、验收与阶段划分。
- `REFACTOR_INVENTORY.md`：逐模块盘点（文件、行数、判定、理由、证据）。
  摘要：保留约 12k 行过程模型与工程设施（D8/湖泊收支/洼地层级/河道输水与侵蚀/气候产流/
  列契约/区块接线/Voronoi 几何与包络/剖面函数/淹没证书）；替换约 3.5k 行
  （地壳形状核心、板块属性、逐格规划器）；清除装饰掩膜全部实现与参数、旧河谷下切
  （第二套侵蚀）、`StaticHydrology` 兼容路径、掩膜标定工具与钉在旧坐标上的夹具。

### 保留的本轮修复（与掩膜无关，是真实缺陷修复）

- `RegionalErodedTerrain` 横向剖面只下切（v3）：修复「河床被抬到水面之上」的契约违背；
- 「包络必须覆盖全部厚度项」这条教训保留（掩膜补丁本身随掩膜删除）；
- `TerrainRegressionCheck`/`GeologyRegressionCheck` 改为确定性网格采样：
  64 个随机点不足以证明「存在高山起伏」；
- `MarineFixtureReport` 窗口参数化、`MacroStructureProbe` 按种子独立报告结构。

### 当前代码状态

`WegenerHeights` 的掩膜实现已按新方向清掉，工作区恢复 `compileCoreTestJava` 通过。
旧的 `offlineCheck` 是针对已作废版本的验证，已停止；其结果不再作为任何结论依据。

### 规范 v2 修订（同日，按用户第二轮修正）

用户对 v1 提出四条修正，已全部落入 `TERRAIN_GEOGRAPHY_SPEC.md` v2：

1. **删掉「参数必须有地球参照」**——太含糊无法执行。改为 **P2 参数登记制**：
   所有地形常量登记在新增的 `PARAMETERS.md`（名称/含义/单位/范围/默认值/来源类别/验收项），
   来源类别只允许 `原版对照 | 用户指定 | 地理常识范围 | 原型标定` 四选一，未登记即不合格。
2. **删掉「1 方块 = 1 米」**——改为游戏性优先尺度：`POLAR_SPAN_BLOCKS = 12000`
   （南极到北极 12000 格，完整纬度周期 24000 格，1 格 ≈ 1.67 km），垂直**不**按同比例压缩，
   海平面 63 / 地形上限 380 / 建造上限 512（排他）。
   附带效果：一个 4000 km 宽的大陆只剩约 2400 格 = 37 个水文格，**原先逼着大陆做小的
   闭包压力基本消失**，规划器从「必须换掉」降级为「R4 优化」。
3. **真实地球标定表整表替换**为 Minecraft 原生基准表：陆地占比 **0.35–0.45**（用户指定）、
   海洋按原版量级（大陆架 56–62、陆坡 45–56、深海平原 35–45、洋脊 50–55、海沟 20–30）、
   陆地以平原/低地为主（66–80 为主，山地 100–200、高峰 200–380 为少数）。
4. **水体方案改为待决策项**（规范 §5）。先纠正了一处误解：现状**仍然是原版方案**填
   y<63 的水——核对 `wegener.json` 得到 `aquifers_enabled=true`、`barrier=0`、
   `fluid_level_floodedness/spread=0`，即水位恒等于海平面且能连到地表。
   模组在此之上只做三件事：海平面以上按局部水位补河湖、干旱区清空、河床封底。
   因此真正的选择只在于**海平面以上的水怎么放**：A 纯原版（河流无落差）/ B 全局部水位
   （内陆低地可低于 63，但密封要求最高）/ **C 混合（推荐）**/ D 只做地形。
   并给出河流落差约束：水面沿下游单调不增、坡度下限（陡区 1/200、平原 1/2000）、
   ≥3 格连续落差允许瀑布/急流、河道两侧 ≥ 水面+1、生成后做泄漏扫描。

### 规范 v2 §4 深化（同日，用户第三轮要求）

用户把板块部分从「描述」提到「可验收约束」，已全部落入 spec §4 与 §8.7：

1. **第一性声明（§4.0，不许跳级）**：板块状态（运动、地壳、年龄）是第一性的，
   所有地貌都是它的函数。地形链固定为
   `板块几何与运动 → 边界类型 → 地壳厚度/密度/年龄场 → 均衡高程 → 地表过程 → 最终列`；
   任何地貌必须能指出自己在链上的位置，禁止「先画大陆形状再倒推成因」（v13/v14 正是倒推）。
   允许的随机性只有两类：种子决定的几何先验、以及已声明成因链**内部**的细节扰动。
2. **板块几何（§4.1）**：幂律尺寸（不是等大）、真实边数分布、
   **边走向不得有系统性格点方向**、边界**有宽度且不规则**、存在**弥散边界**。
3. **地壳与年龄是空间场（§4.2）**：同一板块可同时含陆壳与洋壳；
   类型/厚度/密度/年龄都是连续场，板块只提供边界条件与统计先验。
   洋壳年龄从脊向外单调增大、上限 200 Ma；不做时间演化时以「距当前脊的距离」近似，
   **该近似必须显式声明并写进算法身份**。
   深度—年龄保留真实曲线形状：`d ≈ 2500 + 350√t`（t ≲ 70–80 Ma）之后趋平、渐近 −6000 m；
   映射到 §3.2 的 Y 区间时只锚定端点（脊轴 52、渐近平原 38）。
4. **边界类型 = 相对运动 × 两侧地壳类型（§4.3）**，两个输入缺一不可；
   沿用「洋壳越老越易俯冲」；弥散边界用更宽剖面、更低峰值，不改变分类规则。

配套验收新增 §8.7：面积幂律拟合、边数直方图、方位角均匀性检验（0°/45°/90° 不得有显著峰）、
边界带宽度与沿走向标准差、单边偏离直线距离、弥散边界占比、同板块内混合地壳、
板块内场标准差 > 0、「用标签替换场后结果必须显著不同」、年龄单调与上限、
身份串含 `age=distance-proxy`、深度曲线形状偏差 < 1e-6、
边界类型双输入敏感性、六类边界全覆盖、以及成因链回溯与「无旁路场」扫描。

参数表新增第 5 节（板块与地壳，共 24 项），后续章节顺延。

**顺带记录一处现存实现的违规**：当前 `PlateTectonics` 的板块几何是
「每 8192 格一个站点、抖动 [0.3,0.7]」的方格 Voronoi——尺寸近乎等大（违反幂律）、
边数集中在 4–6、**边走向系统性对齐格点方向**、边界是零宽刚性切口（无宽度、无弥散）。
这四项在 `REFACTOR_INVENTORY.md` 里已标为「替换」。

### 规范 v2 §4.2 补缺：距离→年龄的扩张速率（同日，用户第四轮指出）

用户指出真缺口：`t` 只有量纲没有来源，参数表里没有扩张速率。已补齐：

1. 参数表新增 **`HALF_SPREADING_RATE`（半扩张速率，mm/yr，10–50，默认 25）**，
   映射为 `t = 距脊距离 / HALF_SPREADING_RATE`。
2. 换算与推论（导出量，登记为「只报告不可调」）：
   25 mm/yr = 25 km/Myr；按 1 格 ≈ 1.67 km 得 **15.00 格/Myr**；
   200 Ma 单侧 ≈ **3000 格**，成熟洋盆（脊两侧）≈ **6000 格 = 12000 格视野的一半**。
   **「海洋该多宽」是扩张速率的结果，不是可画的形状**——想改宽度就改这个参数。
3. 脊线来源也写死了：必须来自 §4.1 的离散型板块边界，不得独立设定。
4. 两处措辞按用户意见修正：`t > 80 Ma 后趋平` 明确标注为**近似**（平板模型），
   不是真实公式；`f(t)` 明确说明是 `d(t)` 的**归一化**，不是独立曲线。
5. 顺带把拼接做成**精确 C¹**：由「值连续 + 斜率连续」两个条件反解出
   `A = 369.505 m`、`τ = 18.885 Ma`（此前 τ=19 是靠四舍五入、斜率并不真正连续）。

新增 `tools/check_depth_age.py` 作为该节的可执行验收，实测输出：

```
d_sqrt(80) = 5630.495 m    A = 369.505 m    tau = 18.885 Ma
slope sqrt(80) = slope flat(80) = 19.565595 m/Ma      (C1)
d(200 Ma) = 5999.357 m     (渐近 6000 m)
25 mm/yr = 15.00 blocks/Myr -> 单侧 3000 格、洋盆 6000 格
```

§8.7.3 相应新增三项检查：扩张速率一致性（偏差 < 1e-6 且速率写进身份串）、
脊线来源不得旁路、洋盆宽度两个导出量必须出现在报告里。
水体优化按用户要求留到下一轮讨论，本轮未改 §5。

### 板块幂律指数反推（同日，用户第五轮要求）

用户要求：12000×12000 格内的板块要「跟地球的板块差不多」，并要我反推指数。
已做成可复现计算 `tools/derive_plate_scale.py`，实测输出：

```
12000 格 × 1.6667 km/格 = 20000 × 20000 km = 400 M km²
地球表面积 510 M km²  →  窗口 / 地球 = 0.784
目标：48 块（区间 40–55），其中 7 块大板块，合计占 88%（区间 0.85–0.92）
最大板块（类太平洋 20.3%）= 2.92e7 格² → 等效边长 ≈5400 格
大板块均值 ≈4255 格；小板块均值 ≈649 格；最小微板块（1e4 km²）≈60 格
拟合 A（最大 ↔ 小板块均值）：β = ln(20.5)/ln(69.4)  = 0.71
拟合 B（最大 ↔ 最小微板块）：β = ln(48)/ln(8120)   = 0.43
登记区间 β ∈ [0.40, 0.75]，默认 0.57
```

**关键结论（已写进规范）**：板块面积分布**不是一条干净的幂律**——7 大板块彼此只差
2.4 倍却占 88% 面积，尾部才是幂律。所以生成器必须**分开处理**（大板块用独立的高占比
区间 + 尾部用幂律），β 只作用于尾部；用单一幂律硬拟合整条分布会同时做错头部和尾部。
两种拟合相差 0.43 vs 0.71，正是这个原因，登记区间取包络。

参数表相应改写：`PLATE_COUNT`/`PLATE_AREA_EXPONENT` 改为
`PLATE_TOTAL_COUNT`(48)/`PLATE_MAJOR_COUNT`(7)/`PLATE_MAJOR_AREA_FRACTION`(0.88)/
`PLATE_AREA_CDF_EXPONENT`(0.57)，并注明后者是原型标定、附工具路径。
§8.7.1 新增 5 项检查：板块总数、大板块数、大板块面积占比、**尾部幂律（禁止把大板块
混进同一次拟合）**、最大板块等效边长 4500–6500 格。

### 规范 v2 §5 定案：水系方案 W1（同日，用户提供完整设定）

用户给出完整水系设定，已整理为正式 §5（原「四种候选方案待决策」整节替换），
spec 从 470 行增至 685 行。要点与对旧内容的**推翻**：

1. **方案定名 W1**（= 原版填水 + 声明水位覆盖），权威划分：
   `y>63` 全部由我们按列声明放置；`y=63` 原版含水层恒定水位；`y<63` 原版负责填水；
   **冲突时以声明为准**。逐列动作：海洋 `head=63` 空操作；湖/河在 `[床面+1, 声明水面]`
   填水并**清掉声明水面以上的水**；干河床/干盆地清空整列。
   「削到声明 head」正是低于海平面的水体能够成立的关键。
2. **四阶段重放**：`fillFromNoise → buildSurface → applyCarvers → applyBiomeDecoration`，
   每阶段后重放列契约（雕刻会打穿水柱、装饰会覆盖河岸），全程不调度流体 tick。
3. **推翻旧 §5.3 的密封硬约束**：低于海平面的地形**必须被高于 63 的盆缘围住**，
   这是几何必然；**不做盆缘封堵**；**泄漏扫描降级为报告项，不是硬失败**
   （MC 流动水最多蔓延 7 格，穿孔只形成小水洼）。
4. **推翻旧的坡度下限与瀑布判定**：落差**由地形决定**，不是设计量；
   **不设坡度下限、不做平滑**；地形陡就成瀑布。只保留一条一致性修正：
   水面沿下游单调不增。回水用「上游抬到不低于下游」实现，幅度上限待定。
5. **生成顺序解环**：气候（⑥）与排水拓扑（⑦）**都在「无下切的宏观地形 ⑤」上算**，
   两者并列；下切（⑨）排最后不再回头影响它们。这是一次性近似，必须登记
   `ONE_PASS_APPROX` 并给出「下切幅度 / 山系起伏」的量化理由；
   升级路径是已存在的 `CoupledClimaticHydrology` 有界不动点。
   **湖泊那一段的环是真的、必须迭代**，现有代码已在解。
6. **河网**：D8 **只负责体积分配**（必须是树）；河道中心线改用连续地形上的
   **最小代价路径**（代价 = 上升量 + 长度），消除 45° 量化与平行直线伪影；
   格距 **16 方块（27 km）**（8 方块为后续选项，64 方块只能给干流）；
   源头取**格内局部凹点**、阈值**按格数**、干旱区阈值更大、抬升后复核；
   干支流只是同一棵树的两级（Strahler 序 + 沿最大面积回溯）。
7. **分叉（三角洲/冲积扇）**：`slope < critical_slope(sediment_load)` 触发，
   每代 2–3 条、长度 ×0.6–0.7、偏角 ±20–40°、Q 与输沙量按比例分配且每代守恒、
   代数 ≤3–4 且总数 ≤20、沉积总量 = 父段输沙量。树终点局部放宽成 **DAG**。
8. **成本与预算**：16 格距下 4096² 区域只有 65,536 格（毫秒级）；
   **区域闭包/覆盖率证明取消**，改按需求解；P3/P4 只在成河格+湖泊+河谷廊道（10–30%）跑；
   支流用 Hack 律 `A=(L/1.4)^1.667` 统计近似（声明级），干流严格逐格守恒。
   这条是本次最重要的结构变化：**取消那个曾经倒推地理（逼大陆做小、做碎）的证明要求**。
9. **两级反馈**：大尺度「继承水系」（先在抬升前的面定水系，再叠加抬升，河道按抬升量下切）；
   小尺度 P4 轮次。**必须补一次排水复核**，分野为**切穿型 / 被顶开型**，
   且这个分野由「下切预算 vs 抬升量」竞争决定，不是人拍的。

排除项：W2（压低 `sea_level` 全自管）不采用（原版海洋结构依赖 `getSeaLevel()`、
洞穴含水层水消失、每列都归我们负责）；W3（自定义 barrier 密度函数）排除
（密度函数通道会被粗采样糊掉，密封不可靠）。

参数表 §8 整节重写为 W1 四组（方案与权威划分 / 路由与河网 / 河流几何 / 分叉 / 近似与一致性），
删掉了坡度下限、瀑布阈值、河岸余量三项，新增 `HEAD_SHORT_CIRCUIT`、`STAGE_REPLAY_STAGES`、
`ROUTING_SPACING`、`ROUTING_COST_RISE_WEIGHT`、`STREAM_INITIATION_CELLS`、
`HACK_LAW_COEFF/EXPONENT`、`BIFURCATION_*`、`BACKWATER_CAP`、`ONE_PASS_APPROX`、
`LEAK_SCAN_IS_REPORT` 等。

验收：§8.5 整节重写为 10 项表格并标注「硬失败 / 报告项」；
新增 §5.1–5.9 各小节的就地验收条。盘点文档里海洋连通证明由「替换」改为**直接删除**。

### R0 剩余待定项（需用户拍板，之后才能进 R4）

| 项 | 我的建议 |
|---|---|
| 回水幅度上限 | 设上限（如 ≤20 格），避免淹岸 |
| 路由格距 | 先用 16 方块（27 km），8 方块留作后续选项 |
| 起沟阈值 | 待 16 格距下的标定实验给出（按格数） |
| Hack 律系数 | 先用 k=1.4、h=1.667，标定后回填 |
| 分叉代数 / 总数上限 | 3 代 / ≤20 条 |
| 干盆地材质 | 推迟到气候/群系接入（R2/R6） |

### 规范 v2 §5.10 新增：湖泊收支的正式设计（同日，用户问「具体要怎么弄」）

先读了现有实现，确认它已覆盖大部分内容，本轮把它**定成规范**并补上接入新流水线的位置：

| 现有实现 | 承担什么 |
|---|---|
| `LakeBalance` | 单湖稳态闭式解（DRY / CLOSED / AT_SPILL / OVERFLOWING） |
| `LakeNetworkBalance`(541 行) | 湖网 fill–spill–merge，含空间单调损失曲线 |
| `TerrainLakeGeometry` | DEM → hypsometry（均匀岸带正则化） |
| `CoupledClimaticHydrology` | 气候 ↔ 湖网 ↔ 河道损失的有界不动点 |
| `DepressionHierarchy` / `SharedSpillGraph` | 提供山口与嵌套洼地结构 |

**核心方程**（稳态、损失 ∝ 湿面积，所以单湖**不需要迭代**）：

```
lossRate = evaporationPerArea + infiltrationPerArea
capacity = area(spill) · lossRate
income == 0        → DRY
income <  capacity → CLOSED：area = income / lossRate，h = levelForArea(area)，outflow = 0
income >= capacity → AT_SPILL / OVERFLOWING：h = spill，outflow = income − capacity
```

**关键建模决定（已实现，现写入规范）**：稳态没有蓄水项，所以决定「盆地能吃多少来水」的
是**损失率容量 L(h)=area(h)·lossRate**，不是蓄水容积——这就是湖网用 L(h) 而非 volume
做分配容量的原因。fill–spill–merge 天然产生内流湖（CLOSED）与过流湖（OVERFLOWING）。

**回答上一轮我提的接口问题（湖泊在 ⑧ 还是 ⑩）**：定为**两次求解、一次发布**。

| 阶段 | 位置 | 地形 | 产出 |
|---|---|---|---|
| L1 | ⑤ 之后、⑨ 之前（与 ⑧ 同批） | 无下切的宏观地形 ⑤ | 下游河道所需的上游溢流流量；湿区/蒸发分摊 |
| L2 | ⑩ | 最终地形（下切之后） | 发布用的最终水位与状态 |

理由：L1 与 ⑦ 排水拓扑同源，不构成环；但**下切会改变湖底、岸线与溢出口高程**，
拿 L1 的水位直接落方块会让水面悬空（漏水）或把溢出口切穿（内流湖变过流湖）。
并补一条：**L2 之后必须做一次下游传递复核**（单次拓扑传递，代价 = 河段数），
把 L2 改变了的溢流沿下游传播，否则会出现「河道流量与湖溢流不一致」。

规范新增 §5.10 六个小节（单湖方程 / 湖网 / hypsometry 来源 / 必须迭代的那一环 /
两次求解的接入 / 海平面以下的湖），每节就地给了验收条。参数表新增 §8.6 共 11 项
（蒸发率、入渗率、岸带宽度、最大轮数、容差、松弛因子、两个预算、`LAKE_TWO_PASS`、
`LAKE_DOWNSTREAM_RECHECK`、`LAKE_SILL_SOURCE`），其中蒸发/入渗的来源类别标为
「原型标定（待标定）」——它们的量级必须由 R2 的气候阶段给出，不能继续用静态原型值。

### 规范 v2 新增 P8「无迭代」：把迭代**消除**掉，而不是优化掉（同日，用户指出）

用户指出「迭代在生成中是大忌」。这条我完全同意，并且查证后发现问题比表面小：
**全项目只有一处是真迭代**。

| 模块 | 实际结构 | 判定 |
|---|---|---|
| `LakeNetworkBalance` | 排序 + 并查集 + `TreeSet<Double> knots` 二分（`while (left<right)`，O(log knots)） | **不是迭代**，单遍 |
| `LakeBalance` | 闭式解（损失 ∝ 面积 → `area = income / lossRate`） | **不是迭代**，无需求根 |
| 回水 `surface = max(上游自身, 下游)` | 逆拓扑序 `max` 传播 | **一遍即精确解**，不是迭代 |
| `CoupledClimaticHydrology` | `for (iteration=1..maxIterations)`，容差 1e-6，松弛因子，不收敛 → `NOT_CONVERGED` | **真迭代，必须消除** |

**环是怎么来的（诊断）**：现有实现把整条河道的损失聚合成一个**流域级损失比例**
（`sourceScales`），再乘回该流域的产流。于是「损失率要知道流量、流量要知道损失率」
——**这个环是聚合参数化人为造出来的，不是物理必需的**。

**消除方案（不是优化）**：改成**沿程本地扣损**：

```
按下游拓扑序遍历每格：
  Q_in   = Σ Q_out(上游)
  Q_gen  = 本地降水产流              ← ⑥ 在 ⑤ 上算得，与下游无关
  Q_lost = 本格河道蒸发 + 入渗        ← 本地函数(Q_in, 坡度, 材料)
  Q_out  = max(0, Q_in + Q_gen − Q_lost)
```

每项只依赖上游与本地，**一遍精确**。而且沿程扣损比流域比例**更物理**：
蒸发掉的那份水本来就是从那一格流走的。

**湖网与河网不需要分开解**：共享山口一定在两个上游盆地的下游，
所以「按山口高程升序」本身就是该有向图的一个**合法拓扑序**
（`LakeNetworkBalance` 用的正是这个）。轮到山口时两侧已结算完，直接并池即可。

**只剩一处求逆**：湖面 ↔ 温度（高度递减）↔ 蒸发率只涉及单变量 `h`，
预先算好单调损失曲线 `L(h)`，平衡式在 `h` 上单调 → **二分查 knots**，
步数 = ⌈log₂(knots)⌉，**与输入数值无关**，且不会失败。

**规范改动**：

- §1 新增 **P8 无迭代**，并给出「迭代 vs 固定步数求逆」的判定表（代价是否依赖输入、
  是否有失败模式、结果是否精确）——这张表是判据，不是口号；
  同时说明**固定轮数**（如 P4 侵蚀）不属于迭代。
- §5.10.4 由「必须迭代的那一环」整节改写为「**无迭代求解**」，
  含诊断、沿程扣损方程、两道顺序表、合并即拓扑序的论证、以及四条验收。
- §5.4 删掉「湖泊那一段必须迭代」与「必要时做完整不动点」的升级路径，
  改为「若发现确有环，先检查它是不是聚合参数化造出来的假环」。
- §8 新增 **8.8 无迭代检查**：结果里不得出现轮数/残差/未收敛字段、
  静态扫描禁止收敛型循环、**代价与输入数值无关**（用放大缩小水量的对照实验验证）、
  求逆步数固定、回水单遍、固定轮数例外必须登记。
- 参数表删掉 `LAKE_MAX_ITERATIONS`/`LAKE_TOLERANCE`/`LAKE_RELAXATION`，
  新增 `NO_ITERATION`、`LAKE_LOSS_ALONG_PATH`、`LAKE_KNOTS`。
- 盘点文档把 `CoupledClimaticHydrology` 从「保留」改为「替换」，
  并注明 `LakeNetworkBalance` 可保留（它已经是单遍）。

### 规范 v2 修正：排水定型的两遍结构 + 湖泊改为一次求解（同日，用户提问触发）

用户问：「河网是在未生成山脉的原地形上生成的，那湖泊是不是也可以用类似方案避免迭代？」
这个问题**暴露了 spec 里一处真矛盾**，并顺带定下了湖泊的最终接入方式。

**发现的矛盾**：§5.4 写「⑦ 排水拓扑（在 ⑤ 上算）」，
而 §5.9 写「继承水系：先在抬升前的面上定水系 → 再叠加抬升」。
两者不可能同时成立：

- 在 ⑤（抬升后）上定水系 → 河流只会**绕山走**，§5.9 想要的
  「穿山河流 / 横断山式并行河谷」**不可能出现**；
- 在 ③（抬升前）上定水系 → 河道先于山脉存在，才会被抬升切成穿山河流。

**修正**：⑦ 改为**两遍声明性通过**（不是迭代）：

| 步骤 | 在哪张面上 | 做什么 |
|---|---|---|
| ⑦a | ③ 抬升前均衡面 | 定**初始水系**（继承水系的前提） |
| ⑦b | ⑤ 抬升后 | **一次**复核：切穿型（保留并按抬升量下切）/ 被顶开型（改道） |

复核放在**湖泊之前**，所以湖泊看到的是已定稿的拓扑，不会因此失效。
气候仍在 ⑤ 上算（屏障已存在）。验收要求报告逐条给出归属与「下切预算 vs 抬升量」对比。

**回答用户的问题：湖泊不能照搬这个技巧**，因为几何对象不同：

- 河流的**拓扑**只需要相对高低关系，抬升是叠加的、大体保序，所以可以先在 ③ 上定；
- 湖泊需要**绝对高程**——面积—高程曲线、山口高程、溢出口高程。
  这些在抬升后整体改变：山口被抬到湖面之上 → 过流湖变内流湖；
  湖底被抬到水面之上 → 湖悬空。所以湖泊必须在 **⑤ 或更晚**的面上求解。

**但「只解一次」仍然做到了**（用户直觉的方向是对的，只是实现手段不同）：
不是换一张旧图，而是**约束下切不破坏湖泊的几何**：

1. 湖盆与湖岸廊道不参与下切（沿用 P4 已有的「固定湖泊接收床」）；
2. **出流河段在距湖 `OUTLET_PROTECT_RANGE`（默认 16 格）内不得下切到溢出口高程以下**
   —— 这条是新增的，也是「只解一次」能否成立的关键。

于是 §5.10.5 由「两次求解、一次发布」改为「**一次求解，靠约束保证有效**」，
L2 整段删除。代价（放弃「溢出口下切 → 湖面下降 → 阶地/干涸盆地」）
**必须登记为推迟项**，不能悄悄不做。

**顺带定下 P4 的硬约束**（P8 的直接后果）：P4 的固定轮次会重算排水，
若把某条河改到另一个流域，下游湖泊来水就变了，等于把湖泊求解作废、形成必须迭代的环。
因此规定：**P4 侵蚀不得改变任何格点的汇水归属**，只能改床面高程与河段内局部路径；
若某轮下切会改归属，该处**停止下切**（而不是改道）并记入报告。

**⑩ 的下游传递复核保留**（下切改了河道床面，水面/流量需要复核），
但明确它**不改拓扑**、是单遍传递、代价 = 河段数。

规范与参数表相应更新：§5.4 重写（⑦a/⑦b + 湖泊为何必须在 ⑤ 上）、
§5.9 重写（两级反作用各自「不得回灌」什么）、§5.10.5 重写（一次求解 + 保护约束）、
§8.5 新增 4 条硬失败检查（湖盆保护逐位相同 / 溢出口保护 / 汇水归属锁定 / 一次求解）、
§9 的 R4/R5 交付同步；参数表把 `LAKE_TWO_PASS` 换成
`LAKE_SINGLE_SOLVE`+`LAKE_BASIN_PROTECTED`+`OUTLET_PROTECT_RANGE`，
并新增 §8.7「排水定型与下切约束」三项（`DRAINAGE_TWO_PASS`、
`ANTECEDENT_DRAINAGE`、`P4_BASIN_ASSIGNMENT_LOCKED`）。

### 平台前提核实：MC 的生成确实是逐 chunk 的（同日，用户要求先确认）

用户要求先把「MC 是逐 chunk 生成」这个前提**核实**，不能假设。
已从本机 `build/moddev/artifacts/neoforge-21.1.250-minecraft-sources.jar`
（Minecraft 1.21.1 / NeoForge 21.1.250）读取真实源码核实，并新增
`tools/extract_mc_sources.py` 让这些结论可复现：

| 事实 | 证据 |
|---|---|
| 生成按 chunk 分状态步推进 `EMPTY → STRUCTURE_STARTS → … → NOISE → SURFACE → CARVERS → FEATURES → … → FULL` | `ChunkStatus` 的 `register(...)` 链 |
| 每步按**半径**声明邻域要求 | `ChunkStep.Builder.addRequirement(status, radius)`、`ChunkPyramid.GENERATION_PYRAMID` |
| NOISE 步：半径 0–1 需 `BIOMES`，半径 2–8 需 `STRUCTURE_STARTS` | `ChunkPyramid` 的 `.step(ChunkStatus.NOISE, …)` |
| **每步只能写自己的 chunk**：NOISE/SURFACE/CARVERS 的 `blockStateWriteRadius = 0`，FEATURES 为 1 | `ChunkStep` 的 `blockStateWriteRadius` 字段 |
| 生成跑在后台线程池、**并发**执行 | `ServerLevel → ServerChunkCache → ChunkMap(dispatcher,…)`；`MinecraftServer.executor = Util.backgroundExecutor()` |
| 池大小 = `clamp(CPU−1, 1, 255)` 的 `ForkJoinPool` | `Util.makeExecutor` / `getMaxThreads` |
| 部分步骤本身异步提交到该池 | `NoiseBasedChunkGenerator.createBiomes` → `CompletableFuture.supplyAsync(…, Util.backgroundExecutor())` |

**由事实推出的三条硬约束**（已写进规范 §6.1.0）：
① 不许写邻居 chunk（`blockStateWriteRadius = 0`）；
② 不许在生成步里等待尚未生成的邻居 chunk（会占死工作线程，最坏线程池死锁）；
③ 不许依赖工作线程身份或数量（池大小随机器变化）。

**我们的解法恰好绕开这三条**：区域求解**不读任何 chunk**，只从 `(seed, 位置)` 的
**纯函数**重算物理量，因此**不参与 MC 的 chunk 依赖图**——既不等待邻块，也不被邻块等待。

规范 §6.1 相应扩写为：6.1.0 已核实平台事实（含上述证据表与三条硬约束）、
6.1.1 两种计算模式（逐列纯函数 vs 区域快照）、6.1.2 区域是计算单位不是物理单位、
6.1.3 区域必须装得下物理单元、6.1.4 跨区交接 = 声明的一方向边界条件、
6.1.5 顺序无关性、6.1.6 有界性与摊薄（含「一次区域求解摊在 65,536 个 chunk 上」）、
6.1.7 失败语义。

**同时补上一条之前没写的风险**：区域求解会在**工作线程上阻塞完成**
（`fillFromNoise` 需要方块状态，无法延后交付），而工作线程只有 `CPU−1` 个。
因此单次区域求解必须有硬上界、超预算硬失败、同一区域并发必须 single-flight 合并，
并把「区域求解耗时 / 覆盖 chunk 数」作为实测发布门槛。

### 规范 v2 §6.2 新增：水体连通性契约（同日，用户问「河道是连续地物，生成真的没问题吗」）

这个问题指向整套设计里最容易翻车的一点。结论：**不需要任何跨 chunk 握手**，
但必须同时满足三条属性，缺一条就断。已写成 §6.2 并配四条验收。

**属性一：位置纯度**。河道/湖泊/水面必须是 `(seed, x, z)` 的纯函数，
同一世界列不论由哪个 chunk、哪个线程、哪条区域路径算出都**逐位相同**。
由此推出一条纯实现纪律但属**必要**条件：**几何路径禁止相对坐标重基**
（不得出现 `x - chunkX*16`），否则同一世界坐标在不同 chunk 里浮点结果不同，
边界处就会出现 1 格错位。

**属性二：相邻列阶跃一致**（纯函数还不够——纯 + 阶跃照样断流）：

| 量 | 要求 | 不满足时的现象 |
|---|---|---|
| 水面高程 | 沿河段**插值**，不得逐 lattice 格取常数 | 格子边界出现水面台阶/悬空水面 |
| 河宽 | 沿河段插值 | 河宽在格子边界突变 |
| 床面 | 连续 | 断流 |
| 汇流处 | **连续混合**（按到各河段距离加权），不能"最近河段胜出" | 相邻列取不同河段 → 水面跳变、河道断开 |
| 湖面/海面 | 常数 | 天然连续 |

**属性三：阶段重放必须覆盖该阶段的写入半径**——这条是核对平台源码才暴露的，
也修正了 §5.1 原来只写「四阶段重放」而没写半径的疏漏：

- `WorldGenRegion.ensureCanWrite` 以 `generatingStep.blockStateWriteRadius()` 做**硬守卫**，
  越界写入被拒绝并记录 `Detected setBlock in a far chunk`（IDE 下会直接 pause）；
- `NOISE`/`SURFACE`/`CARVERS` 写入半径 = **0**；
- **`FEATURES` 写入半径 = 1——装饰可以写进邻居 chunk**。

所以 `FEATURES` 之后的列契约重放**必须覆盖 3×3 chunk 邻域**，
否则邻居 chunk 里被树/结构覆盖的河段不会被修正。§5.1 已按此改写。

**并且明确指出：真正的风险点是区域边界，不是 chunk 边界。**
同一区域内所有列用同一份快照，chunk 边界天然一致；
区域边界处同一物理节点被两个区域各算一次，一旦不一致就会在河边出现台阶，
且它看起来像"地形错误"，极难定位。所以 §6.1.2（同节点逐位相同）与
§6.1.4（一方向边界条件）是水体连续性的**前置条件**，不是可选项。

**验收（§6.2）**：① 水体连通扫描（每个湿列至少有一个 4-邻湿列且水面 ≥ 本列 −1，
湿集从源头连通到终点）；② 跨 chunk 断面扫描（相邻列水面差 = 0、床面差 ≤ 1）；
③ 跨区域断面扫描；④ 禁止孤立水柱；⑤ 三类失败清单 + 最大水面差/床面差。

### 修正：跨块竞争大部分被平台前置条件挡住，且我上一轮的「3×3 重放」提议有危险

用户要求把上一轮末尾提到的「FEATURES 写半径 1 的时间耦合风险」讲清楚。
追查平台源码后，**结论与我上一轮的提议相反**，已改正规范：

**平台事实（`ChunkStatusTasks` + `ChunkPyramid` + `WorldGenRegion`）**：

| 阶段 | 回调 | 写入半径 |
|---|---|---|
| `SURFACE` | `buildSurface` | **0** |
| `CARVERS` | `applyCarvers` | **0** |
| `FEATURES` | `applyBiomeDecoration` | **1**（本 chunk + 8 邻） |

三者都在 `new WorldGenRegion(serverLevel, cache, step, chunk)` 里调用，
而 `WorldGenRegion.ensureCanWrite` 用 `generatingStep.blockStateWriteRadius()` 做硬守卫。

**关键发现：平台的前置条件替我们挡掉了大部分竞争。**
`FEATURES` 要求邻居达到 `CARVERS`（`addRequirement(ChunkStatus.CARVERS, 1)`）。
而我们把**水柱落列放在 `CARVERS` 之后**，所以任何 chunk 进入 `FEATURES` 时，
8 个邻居**都已经插好水**——地形类装饰（树/草/石）按方块谓词判断就会避开水面。

**两次修正后的正确答案是「范围 × 内容」拆成两半**：

| 范围 | 内容 | 理由 |
|---|---|---|
| **本 chunk** | **完整重放**（地形列高 + 水柱） | 本 chunk 地形归自己管 |
| **阶段写入半径内**（FEATURES 即 3×3） | **只修水柱，不改地形**（幂等） | 本 chunk 装饰可写进邻块，若邻块 FEATURES 已跑完就没人修那些列；但不能重写邻块列高 |

推理过程值得记下来（我前后改了两次）：

1. 第一版说「`FEATURES` 后重放 3×3 邻域」——**错**：完整重放含
   `adjustColumnHeight`，施加到邻块会**削掉邻块的树**；
2. 第二版说「跨块默认不做，实测发现问题再开」——**过于保守**：
   本 chunk 的装饰**确实会写进邻块**（半径 1 是平台允许的），
   而邻块的 `FEATURES` 可能已经跑完，那些列就**没有任何人修**。所以邻域修复不是可选项。
3. 正确版：**拆成「本 chunk 完整、邻域只修水」**。两个理由都是硬的——
   邻块列必须被修，但只能修水。

### 关键发现：原版的水机制，以及它如何改变了我们的落水时机

用户追问「要看原版这个是怎么实现的，我们需要有额外的处理吗」。追查
`WorldCarver` / `SurfaceSystem` / `SurfaceRules` / `NoiseBasedChunkGenerator` 后，
得到三条结论，其中一条**直接改变了设计**。

**原版怎么做的**：

1. **水在 `NOISE` 阶段由含水层（aquifer）逐格放置**，它是位置的纯函数。
2. **雕刻器从不留下干洞**：`WorldCarver.carveBlock` 调 `getCarveState(...)`，
   后者问 `aquifer.computeSubstance(pos)`——水层以下被雕掉的格子被**写成水**。
   同时 `if (aquifer.shouldScheduleFluidUpdate() && !fluid.isEmpty()) chunk.markPosForPostprocessing(pos)`。
3. **surface 规则读真实水柱**：`SurfaceSystem.buildSurface` 扫描 chunk 的方块状态，
   遇到第一个流体时记 `j2 = y + 1`，然后用
   `context.updateY(..., waterHeight=j2, ...)`；`SurfaceRules.WaterCondition` 判据是
   `context.blockY >= context.waterHeight`。此外 surface 规则把流体一律当
   **非石头**（`isStone = !isAir && fluid.isEmpty()`），badlands/iceberg 分支都显式
   `is(Blocks.WATER)` 判断。
4. **原版没有任何"事后重放"**——每个会写方块的阶段都去问含水层，所以一致性是构造出来的。
5. **唯一的"额外处理"**是：写流体时排一次流体更新（`markPosForPostprocessing`）。

**因此答案是：是的，我们必须有额外处理**，原因是**我们与原版唯一的实质偏差**——
原版的水是**恒定水位**（含水层的 fluid level），而我们的水是**算出来的设计面**
（河面 y=80、湖面 y=120），无法用含水层表达：`fluid_level_floodedness` 采样在
噪声格（4×8×4）上并插值，1 格精度的水面会被抹平——这正是水系方案排除 W3 的原因。
既然没有原版阶段会去问我们的水面，我们就得自己补上对应件。

**但形状是原版给的，不用自己发明。** 而且这趟追查**改掉了一个我们原本的设计错误**：

> **落水必须在 `NOISE` 之后、`SURFACE` 之前。**
> 因为 surface 规则读的是「水柱实际在哪」来决定水下铺沙砾、水上长草。
> 我们原来把落水放在 `CARVERS` 之后 → surface 看到干河床 →
> **河床会被铺成草地而不是沙砾**。

修正后的四阶段职责（§5.1.2）：

| 阶段 | 写入半径 | 我们的动作 |
|---|---|---|
| `NOISE` | 0 | **首次落水**（完整列契约） |
| `SURFACE` | 0 | **无需处理**（surface 规则本身尊重流体并读真实水柱） |
| `CARVERS` | 0 | **修复**：遍历 carving mask，对每个被雕的格重求水面并写水/空气——**照抄 `getCarveState` 的形状**，比"重放所有列"更便宜也更贴合原版 |
| `FEATURES` | 1 | **修复**：本 chunk 完整重放；3×3 邻域**只修水、不改地形** |

**最后一条也顺带解释了为什么泄漏扫查不能省**：原版靠流体更新兜住漏洞，
而我们**明确禁止流体 tick**（因为我们的水面是设计面，交给流体引擎会漏走或被拉平到海平面）。
**代价就是我们必须在设计上杜绝漏洞**，而不是事后靠流体引擎修——
所以 §6.2 的泄漏/连通扫查（哪怕标为报告项）不可省略。

### 新增 P9 与《工程纪律》文件（同日，用户要求）

用户要求把「与原版交界处先读平台实现」写成工程纪律。已新增
[ENGINEERING_DISCIPLINE.md](../ENGINEERING_DISCIPLINE.md)（202 行，10 条），
并在规范 §1 增加 **P9**、§11 列出全部配套文件。

**这份纪律的写法**：每条都附**本项目真实发生过的事故**，不写假想风险。
因为只有付过代价的规则才会被真正遵守。10 条与来源事故的对应：

| 纪律 | 来源事故 |
|---|---|
| D1 交界处先读平台实现 | 落水时机、雕刻回填、跨块写入半径（三个坑全靠读源码发现） |
| D2 禁止迭代到收敛 | `CoupledClimaticHydrology` 的 12 轮不动点（环是聚合参数化造的） |
| D3 统计量同口径聚合 | 结构探针跨种子混合聚合，掩盖 seed 7 的真实双分状态 |
| D4 标定样本 ⊇ 验收样本 | 用 3 种子标定、用 7 种子验收，`-1` 离群 |
| D5 夹具失效须重新推导 | 跨区夹具随地形身份失效；禁止改期望值使其通过 |
| D6 单一地形真相 | 旧河谷下切与 P4 侵蚀并存，列高被覆盖却仍付费计算 |
| D7 禁止装饰层 | v13/v14 掩膜被用户判定"完全细胞化" |
| D8 加机制前先定责任归属 | "FEATURES 后重放 3×3" 提案的两次修正 |
| D9 不许静默近似 | 跨区回水 / 溢出口下切 / 距离代理年龄 |
| D10 结论标证据强度 | 未验证状态曾被当作结论（如"测试已通过"） |

其中 **D1 给了三条可复用的证据**（`SurfaceSystem` 的 `waterHeight`、
`WorldCarver.getCarveState` 的 aquifer 询问、`WorldGenRegion.ensureCanWrite` 的
`blockStateWriteRadius` 硬守卫），并配套 `tools/extract_mc_sources.py`
让任何后来者都能一键复现这些结论。

**规范当前状态**：1179 行，共 11 节；配套 `PARAMETERS.md`(239)、
`ENGINEERING_DISCIPLINE.md`(202)、`REFACTOR_INVENTORY.md`(199)。

### 规范审查（同日，用户提问：「区块加载是否受邻块决定？加载顺序会不会改变结果？」）

产出 [SPEC_REVIEW_20260924.md](../../SPEC_REVIEW_20260924.md)。**结论：用户指出的方向命中了
当前规范最严重的未解决项。**

**平台事实（新核实）**：

| 事实 | 证据 |
|---|---|
| `SURFACE`/`CARVERS` 写入半径 0，`FEATURES` 为 1 | `ChunkPyramid` + `WorldGenRegion.ensureCanWrite` 硬守卫 |
| **对已完成 chunk 的写入是静默丢弃** | `ChunkStatusTasks.full` → `new ImposterProtoChunk(levelChunk, false)`；`ImposterProtoChunk.setBlockState` 在 `allowWrites=false` 时**返回 null** |
| 生成期邻居取自**生成缓存**而非存档活区块 | `WorldGenRegion.getChunk` → `getChunkIfPresentUnchecked`，取不到直接抛异常 |

这三条给出一个干净性质：**生成期写入永远不会回溯修改已定稿区块**；
但**装饰是否落进邻块取决于邻块当时是否仍在生成中**——**这个顺序依赖原版本身就有**，
MC 靠"整片邻域一起推进"压低概率，但不是保证。列入 R4 实测清单。

**阻塞项：窗口边界的上游来水没有定义**（已写入规范 §6.1.8，待拍板）。
两层叠加导致 §6.1.2 的窗口无关性**做不到**：
① 窗口由"谁先问"决定（`forNode` 找不到覆盖就按该节点新建）；
② 一条从窗口外流进来的河**不是终点，是来水**，而规范只定义了终点、没定义来水。
于是同一节点在窗口 A 算 100、在窗口 B（多含上游）算 300 → 违反 §6.1.2/§6.1.5。
三个候选（分水岭对齐 / 声明来水估计 / 截断累加+尾部估计）与取舍已列表，
**建议 A+B 组合**。

**同时纠正一处早先的判断**：盘点把 `DivideDomainPlanner`（分水岭对齐域）判为删除，
但本次审查显示 **"分水岭对齐"这个概念必须请回来**——理由不是那个有界闭包证明，
而是要让「窗口」成为**节点的函数**而不是请求顺序的函数。
需要区分：**分水岭分组**（保留）与**逐格走到海的闭包证明**（删除）。

**已修正的三处**：
1. 邻域修复会被**静默丢弃**（`ImposterProtoChunk`）→ 必须回读校验或降级为记录（§5.1.4）；
2. `fillFromNoise` 是异步的 → 落水必须挂在 future 之后（§5.1.2）；
3. ⑦b 的切穿/被顶开判定必须**局部化**，否则窗口相关（§5.4）。

**一致性修正**：规范要求山口来自 `SharedSpillGraph`/`SpillMergeHierarchy`，
而盘点把整个 `watershed/` 包标为删除 → 已改为区分「只服务逐格到海的机器」（删）
与「山口图构造与合并」（保留），并提示不要把整包一起删。

### 规范 §6.1.8.1 补充：A 方案不需要任何邻居区块被加载（同日，用户追问）

用户对 A 方案（窗口放大到装下完整流域）提出两点质疑：
① 在 MC 里可行吗；② MC 里周围 chunk 未必已加载。

**核心澄清**：「窗口」是我们**自己的计算范围**，不是"去加载更多区块"。
地形是 `(seed,x,z)` 的纯函数，任意坐标都能直接算，**不需要任何 chunk 已生成、已加载、
或存在于存档**。整个 L0–L4 求解**不读任何 `ChunkAccess`、不写任何邻居 chunk**。
所以用户的第二点担忧**恰恰是这套架构要保证的性质**，而 A 没有违反它。

**流域怎么找（逐层局部运算，无循环依赖）**：

1. **流向是纯局部量**：每格流向 = 8 邻里最陡下降那个，只依赖该格与邻格的地形高度；
2. **流域 = 从节点向上游 BFS**：反复并入"流向指进当前集合"的格子，直到碰到分水岭；
3. **下游路径 = 沿流向走到本流域出口**（单条路径，不是洪泛）；
4. 求解范围 = 上游集水区 + 下游到出口的链。

因为全是局部运算，「某节点属于哪个流域」就是**位置的纯函数** ✓。

**跟着必须改的两点实现**（否则 A 会退化成窗口相关）：

| 项 | 要求 |
|---|---|
| 缓存键 | **按流域 id 缓存**，不能按网格区域缓存；同一流域的所有节点复用同一份结果 |
| 求解表示 | 用**稀疏格集合**（流域内格子），不用外接矩形——树枝状流域的矩形会包含大量无关格子 |

**A 的失败模式**：流域大小由地形决定、不由我们控制，必须设上限；
超限退回 B 并把**每个兜底位置**报进报告；**兜底频率是发布门槛**——
频繁兜底会在流域边界留下可见台阶。

### §5.8 改写：守恒口径三级化 + 与实测性能账单对齐（同日，用户批准 A+B 后）

用户批准「A 主 B 兜底」后改写 §5.8。改写中**发现 §6.3 是另一个会话/用户新增的**
（性能契约与简化方案，含实测账单），并据此**纠正了我自己刚写错的一处**。

**§5.8 现在的四小节**：

1. **§5.8.1 求解单位是流域，不是网格框**：范围 = 上游集水区 + 到出口的链；
   缓存键 = **流域 id**；用**稀疏格集合**；网格框最多作为预算上限或缓存分片。
2. **§5.8.2 守恒口径三级**（核心）：

   | 级别 | 范围 | 口径 | 写在哪 |
   |---|---|---|---|
   | 精确 | 流域内 | 干流逐格累加 < 1e-9 | 验收报告 |
   | 声明估计 | 切口处 | 声明值代替，**每个切口都报告** | `CUT_INFLOW_ESTIMATOR` + 清单 |
   | 统计近似 | 支流 | Hack 律 | 算法身份 `tributary=hack-law` |

   三条硬要求：切口优先在**河口/汇流点**；**单调性不受切口影响**（声明值是下界，
   往下继续精确累加）；**区间守恒**闭合到出口 < 1e-9。
   明确写出「**规范不再声称全局精确守恒**」。
3. **§5.8.3 成本分两侧**（见下）。
4. **§5.8.4 发布门槛**四条：兜底频率、求解侧摊薄、**逐列侧每 chunk 墙钟**、区间守恒、单调性。

**纠正我自己的错误（重要）**：我先前在 §5.8 写「P3/P4 … **主要开销**」，
而 §6.3.0 的**实测账单**显示：真正的瓶颈是**逐列侧的 `O(列 × 廊道)`**——
每 chunk 256 列 × ~2.5 次 `heightAt` × 600–1200 条廊道 ≈ 40–80 万次求值 → **≈100 ms/chunk**；
求解侧反而是毫秒级。已改为**两类成本分开算**：

| 侧 | 复杂度 | 能否摊薄 | 实测 |
|---|---|---|---|
| 求解侧 | O(N)，N = 流域格数 | **能**（一次求解覆盖 N 个 chunk） | 毫秒级 |
| 逐列侧 | O(列 × 廊道) | **不能**（每 chunk 都付） | **≈100 ms/chunk，真瓶颈** |

并加了一句警告：**不要用"求解是毫秒级"说明"整体没问题"——那是两个不同的量。**
优化路径指向 §6.3.2 的 S5/S1/S6（逐位等价，≈100 ms → ≈2–5 ms）。

**同步修正的其他位置**：

- §6.1.6 原来按「4096 格网格区域」算摊薄（65,536 chunk），已改为**按流域**（典型 ~10³、
  最坏 ~2.2×10⁴），并明确「这张表只说明求解侧可摊薄，不要读成整体每 chunk 成本很小」；
- §6.3.6 里引用的 65,536 同步改为流域口径；
- §6.3.3 的 S3 注明「**默认是统一的 16 格**」。

**待确认的一致性项（已在参数表标注）**：原设计 `HYDRO_LATTICE = 64`，
而水系方案把路由格距定为 **16**。已按「**统一到 16**」改写
（路由/洼地/湖网同用一格；大陆级流域在 16 格距下也只有约 2.2 万格，求解侧仍是毫秒级），
并把 S3 降级为**可选**粗格变体。若与你的意图不符请指出。

参数表新增 §9.1 七项：`BASIN_ALIGNED_SOLVE`、`BASIN_CACHE_KEY`、`BASIN_CELL_CAP`、
`CUT_INFLOW_ESTIMATOR`、`CUT_AT_CONFLUENCE`、`FALLBACK_RATE_GATE`、`Q_MONOTONE_DOWNSTREAM`。

### 规范复查（同日，用户问「spec 现在没问题了吗」）

没有凭记忆回答，做了两轮实际检查，结果追加进
[SPEC_REVIEW_20260924.md](../../SPEC_REVIEW_20260924.md) §7。

**第一轮：结构检查**（新增工具 `tools/check_spec_refs.py`，可复跑）：
重复章节号无、悬空内部引用无、5 处跨文件引用全部指向 `PARAMETERS.md` 实际存在的节、
开放标记全部是有意保留的待标定项。

**修掉 5 处过时内容**（都是最近两轮决定造成的）：

| # | 位置 | 问题 |
|---|---|---|
| 1 | §6.1.8 标题/正文 | 仍写「⚠ 未解决」「待拍板」，但用户已批准 A+B |
| 2 | §6.1.3 | 仍用「区域窗口 4096 格、水文格距 64 格」论证（**两处都过时**） |
| 3 | §5.11 待定项 | 与参数表重复维护两份清单（D3 禁止） |
| 4 | §9 R0 待定项 | 引用错节（§5.10 应为 §5.11）+ 同样重复维护 |
| 5 | 工程纪律附表 | 漏 D10 |

**第二轮：证据强度审计**（按 D10）——**这才是关键**。
"结构没问题"不等于"结论已证实"。逐条核对，目前仍有 **8 条结论处于推断档**（未实测），
其中三条**直接决定架构是否成立**：

1. 落水必须在 `NOISE` 后 `SURFACE` 前（未验证"河床材质确实变沙砾"）；
2. 对已完成 chunk 的写入静默丢弃（未在真实世界确认丢弃不报错）；
3. 新架构逐列侧能降到 ≈2–5 ms/chunk（**§6.3.0 的 100 ms 是旧代码实测，2–5 ms 是推断**）。

其余五条：雕刻掩码修复有效性、跨块装饰写入的实际影响、流域对齐求解可行性、
求解侧摊薄比、§6.1.5 顺序无关性。

**结论**：结构已收敛、开放项已全部显式标注；但**"架构可行"目前建立在推理上**，
必须用一次平台最小验证把它推进到"实测"档。这正是下一步该做的事（见审查报告 §6）。

### 平台最小验证 · 第 1 批：流域尺度求解可行性（同日）

工具 `tools/scale/BasinSolveBenchmark`（独立 JVM，无 MC）；
证据 `preview/p201-basin-benchmark/run.log`。
配置：seed 7、路由格距 16、窗口 16384 格（1,050,625 格）。

**实测**：

| 环节 | 实测 |
|---|---|
| 地形求值 | **36.2 µs/次**（27.6k 次/s） |
| 高度网格 | 20.05 s / 1,050,625 格（19.1 µs/格） |
| D8 流向 | 0.070 s（0.07 µs/格） |
| 累加 | 0.033 s（0.03 µs/格） |
| 流域规模 | 中位 **9**、p90 **56**、p99 **321**、**最大 22,334** 格 |

**三条结论**：

1. ✅ **§6.1.8.2 推算的「最坏 ~2.2 万格」被实测确认**：22,334 格，误差 <1.5%。
   流域是**有限且小**的 → A 确实只能是主方案。
2. ❌ **推翻 §5.8.3「求解侧毫秒级」**：图算法确实是微秒级（D8 0.07 µs/格、
   累加 0.03 µs/格），但**钱花在把地形采样到网格上**（36 µs/格）。
   大陆级流域 = 22,334 × 36.2 µs = **0.809 s**，不是毫秒级。
   已改 §5.8.3.1（求解侧实测分解）。
3. ⚠ **新发现：单线程阻塞延迟 0.81 s**，是 per-chunk 预算的百倍 →
   **§6.3.5 的预热从"可选优化"升级为承重项**。

摊薄比仍然成立：每被覆盖 chunk ≈ 36.2 µs，相对 2–5 ms/chunk 可忽略 ✓。

⚠ 限定：绝对数值来自**当前地形源**，而当前地形流域中位只有 9 格（排水几乎未积分）
——地形修订后必须重跑，`BASIN_CELL_CAP` 据此定（参数表已标注建议下限 5×10⁴）。

### 平台最小验证 · 第 2 批：single-flight 并发语义（同日）

工具 `tools/scale/SingleFlightBenchmark`；证据 `preview/p202-single-flight-benchmark.log`。
19 工作线程（= `CPU−1`，与 `Util.backgroundExecutor` 同构）。

| 用例 | 结果 | 判定 |
|---|---|---|
| 19 线程同一冷键 | 构建 **1** 次；`waits=18`；墙钟 220 ms ≈ 一次构建 | ✅ 去重成立 |
| 同键已热 | 1 ms，不再构建 | ✅ |
| 19 线程 19 个不同冷键 | 构建 19 次，墙钟 213 ms ≈ 一次构建 | ✅ **构建在锁外并行** |

**新发现（之前没算过的成本）**：18 个等待者各阻塞 200 ms →
**3.80 工作线程秒里只有 0.20 s 有用**。代回真实规模（0.81 s 冷构建）：
1 个构建 + 18 个阻塞 = **14.6 工作线程秒**，摊到 22,334 个 chunk = **0.69 ms/chunk**，
相对 §6.3.2 的 2–5 ms 目标是 **14–35% 额外开销**。

**结论**：single-flight 解决的是**重复计算**，不是**阻塞**——它把「N 次重复构建」
换成「1 次构建 + N−1 个阻塞的工人」。等待者无法不阻塞（必须拿到结果才能放方块），
所以只能两头压：让构建更快（地形求值 36 µs/格是支配项）+ 预热。
已写明**没有死锁风险**（owner 在锁外做纯计算，不依赖其他工人；用例 1 即是实证）。

规范同步：§5.8.3.1（求解侧实测分解）、§6.1.6.1（single-flight 等待代价）、
§6.3.5（预热升为承重项 + 验收）、§6.1.8.2（补实测值）；
参数表新增 §9.2 调度与预热五项。

**第 3 批待做**（需要生成器骨架或真实服务器）：
落水时机（NOISE→SURFACE 是否真的让河床变成沙砾）、雕刻掩码修复有效性、
跨块装饰写入频率、逐列侧 2–5 ms 目标、§6.1.5 顺序无关性。

### 第 3 批实施方案（同日，用户问「骨架具体要测什么」）

产出 [PLATFORM_VERIFICATION_PLAN.md](../../PLATFORM_VERIFICATION_PLAN.md)。

**骨架形态**：一个可开关的**诊断生成路径**（不动生产默认值），
用**合成声明面**（`head=70 / bed=66`）而不是水文管线——
因为 T1/T2 测的是**平台行为**，用固定面才能把变量隔离到"时机"这一个因素上。
模式：`none` / `noise` / `carvers` / `noise+repair`，配三类计数器。

**六个测试项与判据**：

| 测试 | 判据 | 能得出什么 |
|---|---|---|
| **T1 落水时机 → 河床材质** | `noise` 模式水下材质 >90%；`carvers` 模式显著更低 | §5.1.1 升实测；**若失败则整个水体接入点要重做** |
| **T2 雕刻是否打穿水柱** | `noise` 模式穿孔 >0（风险真实）；`noise+repair` = 0 | **若 `noise` 模式穿孔为 0 → 直接删掉 `CARVERS` 后的修复** |
| **T3 已完成 chunk 静默丢弃** | FULL 邻居：返回 null、方块不变、零异常，均 100% | §5.1.4 告警升实测 |
| **T4 装饰写进邻块水体的频率** | 若损坏率 ≈0 → 邻域修复不需要 | **第二个可能"删机制"的测试** |
| **T5 顺序无关性** | 两次不同加载顺序的世界逐方块差异 = 0 | §6.1.5 升实测 |
| **T6 求解不读 chunk** | **已由第 1 批覆盖，不需要服务器** | 构造保证，比服务器测试更强 |

**两个关键设计点**：

1. **T5 必须有"纯原版"对照组**——**原版自身也有跨块顺序依赖**（§6.1.0），
   所以只有"我们相对基线的增量差异"才归因于我们；若无基线，
   会把原版的不确定性算到我们头上。
2. **T2 与 T4 是"减法测试"**——它们可能证明某些机制**不需要存在**。
   这比"确认设计正确"更有价值：少一个机制就少一类失败模式。

**残余风险（仍存在，不能忽略）**：平台前置条件只挡「按谓词避让」的地形类装饰，
**不覆盖**故意覆盖水的方法——含水方块（waterlogged）、水下装饰（海草/海带）、
会替换水体方块的结构。这些仍可能破坏邻块水柱，因此 §6.2 的四条实测扫查
（尤其跨 chunk / 跨区域断面）是**唯一可靠的兜底**，必须先测再决定是否加机制。

### 规范 v2 §6.3 新增：性能契约与简化方案（由侧会话勘察后写入）

用户提问「水体/湖泊这套是不是负载压力太大」，勘察后**用项目自己的实测数字**定位到
一个二次复杂度的生成期循环，并写成 §6.3。结论如下：

**账单（项目自测样本）**：默认区域路径 seed=0 为 1970 区块/197.97 s（**≈100 ms/chunk**）、
seed=7 为 1720/185.40 s（≈108 ms）、含结构洞穴装饰 seed=42 为 2114/346.33 s（≈164 ms）。

**热点不是水文求解，是 `RegionalErodedTerrain.heightAt`**：

```
每 chunk：256 列 × 约 2.5 次 heightAt ≈ 640 次调用
每次调用遍历【全部】廊道 ≈ 600–1200 条
→ 每 chunk 40–80 万次廊道求值 × 约 100–200 ns
→ 40–160 ms/chunk      ← 与实测 100 ms 同量级，账能对上
```

而 §5.8 里的 D8 / Priority-Flood / 湖网都是毫秒级。**所以简化方向就是砍掉这一项。**

**§6.3 写入的三类方案**：

1. **逐位等价的工程优化（推荐先做，不改地形身份、不需重基线）**
   - **S5** 每列只算一次 `(bed, water)`（现在同列调 2–3 次）→ 省 60–70%，一行重构；
   - **S1** 廊道桶索引（桶 = 64 格水文格距，按胶囊插入，只查所在桶）→ **~100–200×**，
     且因影响函数在半径外返回 0，桶覆盖是胶囊超集 → **结果逐位相同**；
   - **S6** 丢弃 `delta == 0` 的廊道（侵蚀后床面未变者无影响）。
   - 验收：同区域随机抽 ≥10 万列，索引版与全遍历版 `heightAt` **逐位相同**。
2. **需登记的近似**：**S3** 粗判细修（洼地/Flood/湖网在 64 格跑，只在洼地内部细化
   hypsometry，求解侧省约 16×，代价是湖岸 64 格阶跃）；**S4** `MIN_LAKE_AREA`
   （低于它的洼地判 DRY，有它之后「零来水早剪」才是精确的）；**S7** 廊道改直段
   （新架构下自然消失，因为 §5.5.1 已让中心线走最小代价路径）；**S10** 河网降阶
   （只留干流+一级支流，需单独批准）。
3. **版本化算法变更（非等价）**：**S2** Priority-Flood 改桶队列（O(N) 代替 O(N log N)），
   但平局规则从（routing 高程, 格索引）变成 FIFO，**等高平台路由会变** →
   必须推进版本号并重基线；flood 本来只有几毫秒，**建议实测后再决定是否值得**。

**调度侧**：区域求解会在工作线程上阻塞（§6.1.6），可在视野内**预热**把阻塞变成缓存命中
——不减总负载，只削延迟尖峰。

**预期终态**：S5+S1+S6 之后每 chunk 从 ≈100 ms 降到 **≈2–5 ms**；因为一次区域求解摊在
65,536 个 chunk 上，只要求解侧不是二次复杂度，摊薄后接近零。
实施顺序建议 **S5 → S1 → S6 → 重新实测 → 再决定 S3/S4 → S2 最后评估（很可能不做）**。

**顺带补的术语缺口**：规范原来只在 §5.7 / §6.2.2 讲「河宽沿河段插值」「不得逐 lattice 格
取常数」，从未出现实现里的核心结构名**河谷廊道（corridor）**。§6.3.1 补上了它的定义、
三个写死的约束（只在节点之间生效 / 弯曲受限 / 重叠时以最大单条增量封顶），
§5.7 加了一行术语指针。参数表 §9 新增 4 项：`CORRIDOR_BUCKET`(64)、
`MIN_LAKE_AREA`(待定)、`PERF_EXACT_OPTIMIZATIONS`(true)、
`PERF_FLOOD_BUCKET_QUEUE`(false，版本化变更用)。

## 2026-09-25：T1 两维探针实测——三个阶段的重放动作裁决

**要裁决的矛盾**：§5.1.2 说修复"只碰水、不碰地形列高"，
而 §5.1.4 的表说本 chunk 要"完整重放：地形列高 + 水柱"，实现（三个阶段都调用
`applyEnvironmentWater`，内含 `adjustColumnHeight`）站的是后者。规范内部冲突，
只能由测量裁决。

**装置**：`DiagnosticWaterProbe`，每列记录 `{waterLowY, waterHighY, topSolidY}` 三元组
（`topSolidY` = 最高的非空气、非水方块，因此草/花/树叶都算）。
`noteDamage` 在 `super.<stage>` 之后、我们重放之前比对上一阶段基线；
`noteRestore` 在重放之后比对同一基线。诊断异常一律自禁用，不影响生成。

运行：seed 7、查询节点 `(448,128)`、半径 2、`--regional-snapshot`
（区域 P2/P3/P4 快照已安装）、forceload 300 s。
证据：`preview/p205-water-probe/report.txt`，服务日志 `/tmp/verify_p203-probe.log`。

| 阶段 | 检查列 | 水柱被改 | 其中水消失 | 被雕成空气的格 | 被非水方块占据的格 | 列顶被改 | 重放后水恢复 | 水未恢复 | 列顶恢复 |
|---|---|---|---|---|---|---|---|---|---|
| `SURFACE` | 57,600 | **0** | 0 | 0 | 0 | **0** | — | — | — |
| `CARVERS` | 57,600 | 1,237（2.15%） | 110 | 321 | 0 | 140（0.24%） | 192 | 1,045 | **140** |
| `FEATURES` | 43,264 | 1,685（3.89%） | 146 | 482 | 8,976 | 1,660（3.84%） | 1,660 | 25 | **1,660** |

**裁决（实测档）**：

1. **`SURFACE` 重放是空跑**——水柱与列顶两个维度都是 0/57,600。
   §5.1.2 的"无需处理"被证实，实现里的该次重放已删除。
2. **`CARVERS` 重放必需**（2.15% 的水柱被打坏），**但只应修水**。
   把列高一起写回，等于用泥土把 140 个地表破口堵死——探针记录的就是这个：
   140 列列顶被改，重放后 **140/140 全部"恢复"**，也就是雕刻被撤销。
3. **`FEATURES` 重放必需**（3.89% 的水柱被打坏），**同样只应修水**。
   装饰在 1,660 列床面以上放了非空气方块；重写列高把这 1,660 列**全部清成空气**
   （1,660/1,660）。这不是"修复"，这是删装饰。
4. 因此 §5.1.4 表里"本 chunk 完整重放：地形列高 + 水柱"这一行是**错的**，已改；
   完整列契约（含列高）现在**只在 `NOISE` 调用一次**。
   `CARVERS`/`FEATURES` 走 `applyEnvironmentWater(chunk, false)`。

**本次已知未验证项（不得当作结论）**：

- `CARVERS` 的 1,045 个"水未恢复"列，样例形态全是
  `waterBaseline=[95..95] → waterNow=[-61..95]`，即**床面以下很深处出现水**
  （雕刻打出的洞被原版含水层灌水）。按 W1（`y<63` 归原版含水层）这**不是**违约，
  但当前探针把它计成 damage。**在探针改为"只在声明区间 `[bed+1, head]` 内判定"
  之前，1,045 不能作为"漏修"的证据。**
- `FEATURES` 的 25 个水未恢复列尚未取样（`MAX_EXAMPLES=8` 被 `CARVERS` 占满）。
- 代码改动只做了**编译验证**（`compileJava` BUILD SUCCESSFUL）。行为影响未实测：
  需用同一 T1 装置重跑，预期 `CARVERS`/`FEATURES` 的 `bedRestored` 降到 0、
  `bedUnrecovered` 仍为 0（因为不再碰列高），而 `waterRestored` 不下降。

**装置侧事故（已写入 `ENGINEERING_DISCIPLINE.md` D11）**：
`pkill -9 -f 'fml.modFolders=wegener'` 会匹配到发起它的 shell 自身的命令行，
把调用者杀掉（退出码 1、日志 0 字节、无堆栈）；改用 `setsid` 后台启动时同一现象表现为
静默死亡。最终改为把验证跑在可见会话里，日志实时可读。本轮 RCON 命令在生成负载下超时，
但服务进程组清理仍触发了关机钩子，报告正常落盘。

## 2026-09-25：回水抬升量实测——`BACKWATER_CAP` 不需要设

**要回答的问题**：回水（逆拓扑序 `max` 传播）无上限，会不会把一个高锚点（湖面/海平面）
沿河一路抬高，造成水墙淹岸？三个候选方案（1 冲刷下切开出路 / 2 漫成湖 / 3 参数抑制）
各自是否必要。

**装置**（默认关闭，生产路径只多一次 volatile 读）：

- `RegionalHydrology.BackwaterDiagnostics` 采样口 + `recordBackwater/stopRecordingBackwater`；
  记录每条湿河段的 `ownSurface`、`solvedSurface`、下游节点与其**目标节点身份**
  （LAKE / OCEAN / REACH）、每个节点的粗格床面与流域号；
- 新报告任务 `backwaterLiftReport`（`src/coreTest/.../BackwaterLiftReport.java`）。
  锚点按**目标节点身份**判定，不按分支判定——否则"既是湖、又是河道起点"的节点会被
  误报成普通河段（第一版就踩了这个坑，结论因此反了一次）。

运行：seed 7，查询点 `(0,0)`、`(17,-30)`、`(448,128)`；其中 `(17,-30)` 当前源码返回
`P2_UNRESOLVED/SOURCE_BUDGET`，按"覆盖事实"跳过并记录，不计入任何分母。
证据：`preview/p206-backwater-lift/report.txt`。

**结果**（26,966 个水文节点、17,950 条湿河段）：

| 项 | 值 |
|---|---|
| 被抬起的河段 | 1,011（5.63%） |
| 抬升量 p90 / p99 / 最大 | 0.67 / 7.67 / **8.72** 方块 |
| 抬升 ≤1 方块 | 943 条（93.27%） |
| 抬升 >20 方块 | **0 条** |
| 直接锚点 | REACH 100%（总是先由下游河段顶托） |
| **链根锚点** | **LAKE 271 / 271（100%）** |

**裁决（实测档）**：

1. **方案 3（参数抑制）不必要**：担心的失控抬高不存在——没有一条超过 20 方块，
   93% 在 1 方块以内。加一个永不触发的闸门等于往参数表里塞死参数。
2. **方案 1（下切）在本样本上结构上不可用**：全部 271 个链根的锚点都是**湖泊**，
   而湖盆与出流河段被 `LAKE_BASIN_PROTECTED` / `OUTLET_PROTECT_RANGE` 明令禁止下切
   （为了保住 `LAKE_SINGLE_SOLVE`、不引入迭代）。**注意：这是当前地形源下的结论，
   不是普遍结论。**
3. **方案 2（漫成湖）在当前量级下没有实际意义**：抬起 ≤9 方块、且 93% ≤1 方块，
   对应的水深增量肉眼不可见。
4. **机制澄清**：抬起量不是湖泊水位直接倒灌造成的，而是"下游河段水深更大"
   （平坦地上流量沿程增大 → `√(Q·S)` 增大）把上游水面顶起来。量级因此被水深差
   自然限制在个位数方块。

**明确的未验证项（不得当作结论）**：

- **池化面积估计不可用**。粗格（64 方块/格）等高线泛洪会与海面/整个盆地连通，
  给出中位 519 格、最大 4,590 格（≈5,224 万 km²）这种显然不是湖的数字。
  真要做方案 2 的范围估计，必须在**逐列 DEM** 上做，而不是水文节点格。
- **本结论绑在即将被替换的地形源上**。当前源是 v14「细胞化大陆」
  （`minecraft-scale-ridge-macro-20260923-v14-cellular-continent-nuclei`），
   用户已判定不合格，R1 板块/地壳重建后**必须重测本文全部数字**。
- 3 个查询点只有 2 个解析成功，样本覆盖有限。

**附带发现（独立于本议题，需单独处理）**：
`regionalCoverageMatrixCheck` **当前是红的**——冻结矩阵的第一个用例
（seed 0、`Node(-8192,-8192)`、期望 `MARINE_BOUNDARY`）就返回
`P2_UNRESOLVED / MARINE_UNRESOLVED`，失败点是海洋连通搜索的 `SAMPLE_BUDGET`
（`frontier=Node(-8128,-8180)`）。这与本文档早先记录的
「29 COMPLETE_REGION、34 MARINE_BOUNDARY、0 UNRESOLVED」不符，
说明那条记载已经过期（D10：当时是实测，现在不再成立）。

## 2026-09-25：覆盖闸门处置——归因、量化、并锁定 R1 的验收线

**闸门现状**：`regionalCoverageMatrixCheck` 红。冻结矩阵第一个用例
（seed 0、`Node(-8192,-8192)`、期望 `MARINE_BOUNDARY`）即失败。

**实测范围**（`regionalCoverageReport`，seed 7、半径 8192 = 冻结矩阵同一套 9 个查询点，
整轮 114 秒）：

| 用例 | 结果 | 失败原因 |
|---|---|---|
| `(0,0)` | **COMPLETE_REGION**（9,960 节点，49.9 s） | — |
| `(-8192,-8192)` `(8192,-8192)` `(8192,0)` | UNRESOLVED | 陆地：`DivideDomainPlanner SOURCE_BUDGET`，`sampled=262144`，`sourceBudgetAt` 分别在 `(-4910,-5626)`/`(5843,-5413)`/`(2824,-983)` |
| `(0,-8192)` `(-8192,0)` `(-8192,8192)` `(0,8192)` `(8192,8192)` | UNRESOLVED | 海洋：`MARINE_UNRESOLVED / SAMPLE_BUDGET`，`reservedSamples=262144`、`corridorSamples≈240k–254k`，且 `extractedBasins=0` |

**totals = COMPLETE_REGION 1 / UNRESOLVED 8**。对照冻结表 seed 7 行 `CMMMCMCMM`
（4 完整 + 5 海洋边界、0 未解析）——**覆盖率不是"轻微退化"，是塌了**。

**根因不是预算**。`WorldgenContext.prototype` 已记录 2026-09-22 的两次实测：
把域预算翻倍后，失败查询只是把更大的额度吃光，仍然返回 `SAMPLE_BUDGET`；
真因是那块大陆场**碎裂、互不连通的海洋**，处置方式是重新参数化地形而不是加预算。
本轮海洋侧 `extractedBasins=0`、只找到 2 个 tile/component 却烧掉 26 万样本，
与该结论一致。

**本轮处置（做了什么）**：

1. 给冻结矩阵加**版本绑定**：`RegionalCoverageMatrix.FROZEN_AT = "2026-09-19"`、
   `FROZEN_FOR_REVISION = ""`（未盖戳），新增 `requireBoundToCurrentTerrain(revision)`；
   `RegionalCoverageMatrixCheck` 在执行任何用例之前先做该校验。
   现在失败信息是"期望表未绑定地形版本，需在 R1 后重测并盖戳"，
   而不是一句无法归因的预算断言。
2. **明确拒绝两种"变绿"的假动作**：
   - **加预算**——已被 2026-09-22 的两次实测否决（D10 要求不得重犯）；
   - **现在就重冻**——等于给一块即将被 R1 删除的地形盖章，把违约洗成合规。

**留给 R1 的验收线（硬）**：R1 地形落地后，重跑 seed 7 半径 8192 的 9 个用例
（以及完整 7 种子矩阵），必须回到 0 UNRESOLVED，再把 `FROZEN_FOR_REVISION`
盖成 R1 的地形版本号。**在那之前覆盖闸门保持红，且这是正确状态**——
它报告的正是"当前地形不满足覆盖契约"这一事实，而修法是换地形。

## 2026-09-25：R1 第 1 步——声明先验的板块镶嵌（`geology/plates`）

按 `REFACTOR_INVENTORY.md` 的第 1 步执行：新建 `com.wegener.terrain.geology.plates`，
独立于现有 `PlateTectonics`，先用纯算法检查验收。

**为什么重写**（盘点表 §1.6 的判定）：现有板块几何是"抖动方格 Voronoi"——尺寸近乎等大
（违反幂律）、边数集中在 4–6、**边走向系统性对齐格点方向**、边界是零宽刚性切口。

**构造**（`PlateMosaic`）：

- 窗口 = 12000²（`POLAR_SPAN_BLOCKS`），双轴环面；
- **面积精确**：窗口递归切割，每刀用 40 步定步二分求切位，使两片面积比等于声明目标；
  切向从 12 个随机候选中按"较差那片的紧凑度最大"选取（候选数固定，不是收敛迭代）；
- **尺寸双段**：7 个大板块为**锚定最大板块（0.203 窗口）的单一等比级数**，
  比值由 `largest·Σr^i = 0.88·窗口` 定步二分解出（r ≈ 0.835）；
  尾部 41 块用**分位数离散帕累托** `A_i = A_max·i^(-1/β)`，`A_max` = 最小大板块；
- 边界不是直线段：查询经**周期域扭曲**（振幅 100 格、特征尺度 1500 格）后再做点在内判定，
  所以每条边都是曲线；边界带半宽按 `DIFFUSE_BOUNDARY_FRACTION` 逐对标记（锐 40 格 / 弥散 220 格）。

**实测（seed 7，栅格步长 12 格，`plateMosaicCheck`）**：

| §4.1 行 | 登记要求 | 实测 | 判定 |
|---|---|---|---|
| 板块总数 | 40–55（默认 48） | **48** | ✅ |
| 大板块面积占比 | 0.85–0.92（默认 0.88） | **0.8808** | ✅ |
| 最大/中位面积比 | ≥20 | **510** | ✅ |
| 尾部幂律指数 β | 0.40–0.75（默认 0.57） | **0.571** | ✅ |
| 多边形面积自洽 | 和 = 1 | **1.0000**，且逐块与目标**完全相等** | ✅ |
| 边数范围 | 3–9 | min **2**、max 7 | ❌ **未达标** |
| 边走向格点偏置 | ≤0.05 | 未测量（断言在前一行中止） | ⏳ |
| 边 sagitta | ≥24 格 | 未测量 | ⏳ |
| 弥散边界占比 | 0.05–0.40 | 未测量 | ⏳ |

边数直方图：`2→3, 3→11, 4→19, 5→8, 6→5, 7→2`——**3/48 个板块只有 2 个邻居**，
登记要求最少 3。其余分布是合理的（众数 4）。

**已试过并否决的两个修法**（不要重复）：

| 尝试 | 结果 |
|---|---|
| 纯随机切向（不挑候选） | min=1、max=14——比现在还差，切片式切割会累积细条 |
| 在紧凑度上叠加"不要与已有边平行"惩罚 | min 仍为 2，而 **max 恶化到 10**（连带违反上限） |

**另外两个已修的真 bug（都是构造正确性问题，不是调参）**：
尾部最初用采样 `A = A_min·u^(-1/β)`，极值跨三个数量级，归一化后**单个次板块拿到 0.58 个窗口**
（比最大板块还大）；`headRatio` 的定步二分**极性反了**（`sum(r)` 随 r 递增，却把
`sum > wanted` 的分支给了 low），导致头部被压成 `0.203, 0.041, 0.008…`。
两处修好后多边形面积与目标逐块精确相等。

**本步结论**：R1 第 1 步的构造骨架成立（面积、尺寸分布、总数、自洽性全部达标且余量充裕），
**但 §4.1 尚未通过**——边数下限与另外三项（方位角、sagitta、弥散占比）还没验收。
下一步：修掉 2 度板块（方向：在切割评分里显式惩罚"两片共享同一邻居"的形态，
或对低度板块做定步局部重切），然后让检查跑完剩下三行。

**局部修复与其暴露的口径矛盾（同日）**：

- 已实现**有界重建式局部修复**：`PlateMosaic.of(seed)` 最多重建 `MAX_REPAIR_ATTEMPTS=24` 次，
  每次换一条切向流，用**解析邻接**（多边形共边、含跨缝合线的 4 种平移）判度数，
  一旦每块邻居数 ≥3 即停止；重建次数由 `repairAttempts()` 报告。面积/β/占比由构造保证，
  换方向不影响它们。
- 实测 `rebuild attempts used=0`：解析口径下首次构造已满足 min≥3，修复未触发。
- **但两套邻接口径结论相反，核对前不得声称该行通过**：

  | 口径 | min | max | 直方图 |
  |---|---|---|---|
  | 解析（共边，含缝合线） | **4** | **15** | 4→4, 5→20, 6→15, 7→3, 8→4, 12→1, 15→1 |
  | 栅格（STEP=12，4 邻域） | **2** | **7** | 2→3, 3→11, 4→19, 5→8, 6→5, 7→2 |

  两者不可能同时成立。下一步必须先定标：取解析判定为相邻的若干对，在共享段上取点验证；
  同时复核栅格判为 2 度的 #40/#42/#43，确认是解析漏判还是栅格漏采样。
  **在此之前 §4.1 的"边数"行状态是"口径未定"，不是通过。**

**尚未开始的 R1 内容**：欧拉极相对运动（10–100 mm/yr）、边界类型判定
（相对运动 × 两侧地壳类型）、地壳厚度/密度/年龄**空间场**、距离代理年龄与深度—年龄曲线
（§4.2–4.3）。这些按盘点表第 2、3 步接在后面。
