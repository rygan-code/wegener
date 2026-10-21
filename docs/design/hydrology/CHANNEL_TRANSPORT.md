# P3 静态河段输水移交文档

## 2026-09-19 预算回归修复补充

本轮修复了生产海洋见证缓存与区域共享采样预算的交互回归。第一次远距海洋查询已经
发布真实 D8 湿路径时，后续近邻查询不再受旧的 8192 点附接上限误导而重启长程 corridor；
远距见证附接上限现为 32768 点，并始终受当前请求剩余预算限制。附接只发布逐格、逐边、
严格低于海平面的路径，失败仍保持 `UNRESOLVED`，没有提高总的 262,144 样本上限。

`seed=Long.MIN_VALUE`、查询 `(-8192,-8192)` 的可复现 `SOURCE_BUDGET` 已恢复为完整区域
结果。当前 7 种子×3×3、粗节点半径 8192 矩阵为 **29 COMPLETE_REGION、34 MARINE_BOUNDARY、
0 UNRESOLVED**。新增/更新的 `RegionalWideRecoveryCheck`、海洋连接性回归和完整
`offlineCheck` 均通过。当前源码预览保留在
`preview/p50-current-regional-20260919/terrain.html`（seed=7、query `(17,-30)`、
10000×10000、407 coverage nodes、251 湿显示单元、271 可见河段）。

2026-09-19 状态补充：生产海洋 corridor 候选增加了安全的中点预检，正路径仍逐格逐边
D8 验证；不稳定的 seed/query phase 特判已撤回，生产搜索身份恢复为稳定版本。固定 7 种子×3×3
远距矩阵在不提高 262,144 样本预算的条件下复验为 **29 COMPLETE_REGION、34 MARINE_BOUNDARY、
0 UNRESOLVED**。这是有限广域样本的当前结果，不等于全世界覆盖；材料单位标定、洞穴/装饰
组合、性能上界和最终人工地貌验收仍未完成。

## 2026-09-18 默认路径更新

区域 P2/P3/P4 快照已切换为世界加载默认路径；旧静态水文只在显式
`compatibilityHydrology` 诊断开关下使用。`run/p38-default-regional-seed7-20260918`
验证了未传 `--regional-snapshot` 时仍能安装区域快照并保存目标列。seed=0 四目标区域验收及
独立预览见 `run/p37-v9-seed0-regional-20260918` 和
`preview/p37-v9-seed0-regional-20260918/`。以下早期“opt-in”文字保留为历史记录；全世界覆盖、
材料实测标定、广域洞穴/装饰、性能上界和最终人工地貌检查仍未完成。

默认路径的有界吞吐样本已补充到
`preview/p10-default-regional-throughput-20260918/report.md`：seed=0/7 均未传区域开关，
三目标新存档分别生成 1970/1720 个完整区块并通过 3/3 目标列验收，峰值进程树 RSS 为
580.9/668.9 MiB。该结果只证明固定工作量下默认调用方可运行，不是完整世界容量或 RSS 上界。
同时，非法 `wegener.regionalSnapshot.queryX/queryZ` 现在会硬失败；不会静默改用 `(0,0)`，
也不会回退旧静态水文。

默认区域世界的出生点搜索也已收紧：区域快照覆盖是有限的，`SpawnHooks` 不再在区域快照安装后
生成 4096 方块环形的无关列；它保留共享出生点，避免出生搜索耗尽 coverage。兼容静态路径仍使用
原有陆地搜索。`run_verify.py` 同步支持 Windows `gradlew.bat` 和 PID 树清理。

新的 seed=42 结构开启默认路径存档 `run/p41-default-structures-seed42` 在 `(0,0)`, `(64,64)`,
`(-64,-64)` 三个 `3×3` 目标窗口上通过 3/3 列验收（147 FULL、2 个水/水生方块、0 特性排除列）。
该结果补充默认路径的结构/洞穴/装饰阶段样本；不代表远距任意坐标覆盖或完整世界上界。

当前版本又完成 seed=0、seed=7、seed=-1 三个默认路径结构开启存档：
`run/p42-default-structures-seed0`、`run/p43-default-structures-seed7`、
`run/p44-default-structures-seed-neg1` 均未传区域开关，分别得到 178/178/250 FULL 区块，
3/3 目标列通过区域 P4 高程与静态水柱契约，水/水生方块为 1/2/11，特性排除列均为 0。
统一矩阵见 `preview/p6-mc-acceptance-matrix-v11-20260918/report.md`；这是多种子有限样本，
不升级为全世界覆盖、完整吞吐/RSS 上界或最终人工地貌验收。

当前版本又完成 seed=0、seed=7、seed=-1 三个默认路径结构开启存档：
`run/p42-default-structures-seed0`、`run/p43-default-structures-seed7`、
`run/p44-default-structures-seed-neg1` 均未传区域开关，分别得到 178/178/250 FULL 区块，
3/3 目标列通过区域 P4 高程与静态水柱契约，水/水生方块为 1/2/11，特性排除列均为 0。
统一矩阵见 `preview/p6-mc-acceptance-matrix-v11-20260918/report.md`；这是多种子有限样本，
不升级为全世界覆盖、完整吞吐/RSS 上界或最终人工地貌验收。

## 2026-09-18 增量：v9 多种子跨区矩阵已接入

`tools/mc_acceptance_matrix.py` 现使用 `--targets-only` 保证统一入口只比较声明的目标列，同时继续扫描所有 region 文件；旧版本存档行明确标为历史证据。当前 v9 seed=7、42、-1 三组互补分区均已通过 2/2 目标列、静态水柱和高度契约，详见
`preview/p6-mc-acceptance-matrix-v9-20260918/report.md`。

本轮保留新的 10000×10000 交互预览：
`preview/p35-v9-cross-region-handoff-20260918/terrain.html`。

`HydrologyCalibration` 现在把 64 格源单元面积、等效降水深度范围、生成期和河段每方块损失的
单位契约绑定到气候与材料 profile 身份；`HydrologyCalibrationCheck` 通过 16 项换算与边界断言。
这只关闭了“单位未显式进入结果身份”的工程缺口，不能替代真实岩性/土壤/植被观测和参数实测标定。

## 2026-09-18：局部床面水柱契约真实复验

新构建已在 `run/p28-mc-valley-width-bedfix-20260918` 完成 seed=7、区域快照 Node(0,0)、
9 个 3×3 邻近目标窗口的 NeoForge 生成、保存和优雅关服。落盘结果为 130 个完整区块、
9/9 目标列有效、9 个含水列、19 个水/水生方块、0 个特性排除列。

`verify_blocks.py` 现在在区域模式下用 `RegionalHeightQuery` 的 P4 局部最终床面检查水柱，
不会把低于粗 `HydroSample.bedY()` 的合法河谷展宽误判为开放床面；兼容路径仍按粗水文床面
检查。修复后的 9/9 目标列已通过 `<4` 方块高度和静态水柱契约。对应 10000×10000 诊断图
保留在 `preview/p28-p5-local-bed-water-20260918/`。这只是有限区域真实验收，不能替代全世界
覆盖、默认路径、多地貌人工验收或材料单位标定。

## 2026-09-18：结构环探测不再消耗区域快照预算

真实区域世界的 `Parent chunk missing` 根因已定位到原版结构位置搜索：`BiomeSource.findBiomeHorizontal(...)` 在实际目标区块生成前大范围调用 `getNoiseBiome(...)`，旧路径会为这些仅用于选址的坐标惰性组装完整 P2/P3/P4 快照，并耗尽 64 个 immutable coverage 的驻留预算。`WegenerBiomeSource` 现在用线程局部探测作用域让这类查询只消费宏观 `WegenerHeights` 和 `StaticHydrology`；普通群系查询和实际区块生成仍使用绑定的 `RegionalHydrologyView` / `RegionalErodedTerrainView`。没有提高缓存上限、伪造 coverage、隐藏河段或将 coverage 外的普通生成请求降级为兼容水文。

`CodecCheck` 已在真实 FML 注册表环境中验证：结构探测不调用区域水文/P4 高程，异常退出会恢复作用域，后续普通查询仍调用区域视图；`codecSmoke` 通过。新的 seed=7 存档 `run/p22-regional-matrix-probe-fix` 在 68.1 秒后就绪，五个地貌目标均成功加载、保存并优雅关服。`verify_blocks.py --targets-only --check-hydrology` 得到 174 个完整区块、5/5 有效列、4 个含水列和 6 个水/水生方块；四个湿目标有水，干盆地无水。日志中未出现 `Parent chunk missing`、coverage 预算失败或未处理异常。新的独立 [10000×10000 诊断图](preview/p19-p5-structure-probe-20260918/terrain.html) 与 [报告](preview/p19-p5-structure-probe-20260918/report.md) 已保留。

追加的 `run/p23-regional-structures-radius1` 保持原版结构生成开启，并把同一五目标分别扩展为 `3×3` 区块。全存档复验扫描 294 个 FULL 区块，299/299 个有效列全部通过 P4 高程和水柱契约；157 列含水、224 个水/水生方块、0 个特性排除列。它覆盖 NOISE、SURFACE、CARVERS、FEATURES 和结构生成后的较广样本，但不是所有洞穴/装饰与水体交叉组合的穷尽证明；远端冷生成仍有明显 `Can't keep up` 性能告警。

该结果关闭结构探测污染区域缓存的已知失败，但仍是固定 seed/目标的有限验收。默认路径切换已在后续
`p38-default-regional-seed7-20260918` 和 `p10-default-regional-throughput-20260918` 中单独确认；全世界覆盖、
材料/气候单位标定、广域洞穴/装饰兼容和长期并发性能上界仍未完成。合法非海洋 `CROSS_REGION` 正流量在相邻区域落盘由同日 `p26-cross-region-columns-20260918` 单独验收。

## 2026-09-17：P5 最终列契约补强

新增 `FinalColumnContract` 作为 P5 静态水体动作的唯一纯算法判定：海洋/湖泊保水、河流补水、干河床/干盆地清水和普通陆地保持明确动作；`WegenerChunkGenerator` 的噪声、地表、洞穴和装饰阶段统一调用该契约，水面写入区间也由同一规则按建造高度裁剪。`FinalColumnContractCheck` 通过 11 项断言，完整 `offlineCheck` 通过。该改动本身只收紧阶段间一致性；当时仍不能声称真实广域洞穴/装饰兼容、全世界覆盖、跨区域正流量落盘或默认 Minecraft 路径已完成，后续 `p26` 已单独关闭固定互补分区的跨区落盘项。

## 当前状态（2026-09-18）

本轮已完成材料 profile 的生产接线，并修正 P4 水面适配边界：`ChannelMaterialProfile` 将初始地壳 provenance、静态气候、土壤渗透、植被/湿地代理和河段起点高程组合为版本化字段，并同时调制 P3 蒸发/入渗与 P4 相对抗蚀性；`RegionalHydrology` 读取 `ChannelErosion.Reach.depth()` 生成河流水面，且干河段不再参与上游水面约束。`ChannelMaterialProfileCheck` 通过 2054 项断言，`PipelineRegressionCheck` 通过 186 项断言；这些值是确定性的相对生成参数，不是实测岩性、土壤或植被单位。跨区域真实非海洋正流量接收已通过固定互补分区的 Minecraft 落盘验收；全世界覆盖和材料/气候单位标定仍未完成，默认 Minecraft 区域路径已在后续增量中启用并单独验收。

本轮新增区域缓存驻留预算：最多 64 个 immutable coverage、100000 个 covered nodes，并对惰性节点结果使用同一 100000 上限。预算耗尽后锁存确定性硬失败，不驱逐既有快照、不重试、不回退兼容水文；`RegionalCacheBudgetCheck` 覆盖快照数上限、节点结果上限、失败对象复用以及既有 `SingleFlightCache` 结果不受影响。

本轮独立 P4 区域预览保留在 [p16-p4-regional-budget-20260917](preview/p16-p4-regional-budget-20260917/terrain.html)，对应 [报告](preview/p16-p4-regional-budget-20260917/report.md)。它是固定 seed=7、查询 Node(0,0)、中心原点的 10000×10000 诊断图：宏观地形 201×201、真实显示采样间距 50 方块；水文和河段使用 64 方块格点；默认垂直夸张 1×。本次有限快照解析 1731 个节点、787 个水面格点和 513 个可视河段；coverage 外未计算，不代表无水。

## 本轮推进（2026-09-17）

跨区域接收已从单一追加路径推进为显式、互斥的湖泊/河段消费：

- `ClimaticHydrology.solveWithBoundaryInputs(...)` 在完整几何内校验节点和正有限流量，将湖泊侧输入纳入结果身份和盆地收支，但不再把同一输入直接注入 D8 河段；
- `CoupledClimaticHydrology.solve(..., boundaryInputs)` 每一轮固定点都让湖泊侧来水参与水位、湿区和溢流求解；
- `RegionalSnapshotBuilder` 先用无边界基线图区分接收点：已有河段起点交给 `CrossRegionTransport.consumeChannels(...)`，其余点进入湖泊固定点，两条路径互斥；
- `CrossRegionTransport.HandoffKey` 以盆地和边界节点标识物理交接边，不含流量值；同一边携带相同或冲突流量都按重复交接硬失败；
- 新回归覆盖边界输入的收支、身份、确定性、几何外节点拒绝、指定河段单次注入和冲突流量重复边拒绝；`coupledClimaticHydrologyCheck` 29 项、`PipelineRegressionCheck` 186 项断言通过。

`p26-cross-region-columns-20260918` 是 v8 地形源下发现并验证的真实生产互补分区历史证据。v9 地形源改变了完整集水区身份，旧边界 `(-1526,-2030)` 不再是完整 sink；当前纯算法夹具已迁移到上游 `(-1536,-2048)`、唯一边界 `(-1539,-2034)`、下游 `(-1538,-2034)`，正流量交接为 `(-1539,-2034) → (-1538,-2034)`、`discharge=23780.160636910652`，且接收节点形成湿 RIVER transport segment。当前 v9 真实 Minecraft 互补分区存档 `run/p31-v9-cross-region-columns-20260918` 已重建：两端目标列均保存成功，2/2 列通过严格高度和静态水柱契约，报告见 [p31-v9-cross-region-columns-20260918](preview/p31-v9-cross-region-columns-20260918/report.md)。这只完成固定 seed/固定分区的真实落盘验收，不能外推为多种子跨区恢复、全世界覆盖、默认路径或性能上界。更新后的独立 10000×10000 预览保留在
`preview/p3-cross-region-boundary-v2-20260917/`；`p26` 仍作为旧版本证据保存，不改变预览覆盖范围。

`ChannelTransport` 已接入 `RegionalSnapshotBuilder` 的完整 P2→P3→P4 组合：材料 profile、气候速率、端点来源、跨区交接和侵蚀重算共享同一身份；当前区域组装版本为 `regional-p2-p4-assembly-v6-p4-depth-crust-material-boundary-supply`，区域水文适配版本为 `regional-static-hydrology-adapter-v2-p4-depth`，侵蚀版本为 `bounded-channel-incision-deposition-v3-fixed-ocean-bed`。本轮完整 `offlineCheck` 通过 59 个 Gradle actionable tasks（56 执行、3 最新）及 47 项 Python 回归；新增 `regionalCacheBudgetCheck`，并复验 `channelMaterialProfileCheck`、`pipelineCheck` 与 `regionalSnapshotBuilderCheck`。该检查仍是离线算法、数据包和验证工具检查，不等于全世界 Minecraft 区块生成通过。

2026-09-16 的 v8 字节码已在全新 seed=7 NeoForge 存档中逐项验证湖泊、河流、三支汇流、海洋、干河床/干盆地和高海拔湖。五目标组合存档通过 5/5 目标列，四个湿目标有水、干盆地目标无水；远海岸和高海拔湖存档各通过 1/1。`p26-cross-region-columns-20260918` 同样属于 v8 的跨区正流量落盘证据；v9 对应的固定互补分区已由 `p31-v9-cross-region-columns-20260918` 重建并通过 2/2 目标列验收。海洋试跑曾暴露同一海域身份随查询变化及海洋水头被误作河床侵蚀的问题；现已用全局主海域身份和固定受水体河床边界修复，并增加重叠快照回归。完整历史数据见 [v3 区域边界验收报告](preview/p9-v8-regional-boundaries-v3-20260916/report.md)。

这些结果完成的是固定目标、相邻快照一致性以及 v8/v9 各一个合法非海洋跨区正流量接收区落盘验收；完整世界覆盖和材料/植被标定仍未完成。当前生产地形源为 `minecraft-scale-ridge-macro-20260918-v9-calibrated-core-density`；默认路径与新吞吐基准见 `p10-default-regional-throughput-20260918`，旧吞吐基准见 [p8-v8-mc-throughput-20260916](preview/p8-v8-mc-throughput-20260916/report.md)。这些均是有界工程样本，不是容量上界。

历史 v4 远距生产覆盖复验使用 `verified-adaptive-sparse-fine-witness-cache-d8-v4`：7 个冻结种子 × 9 个 ±8192 粗节点请求曾报告全部解析（26 个完整区域、37 个海洋边界、0 个未解析），每次仍受 262,144 唯一采样节点上限约束。该数字随生产地形/搜索版本演进而失效，不作为当前结论；stride-8/16/1 自适应正向搜索和见证缓存只改善已证明主海域的计算路径，不改变海洋身份或失败语义。

跨区域消费器已接入构建器和纯算法回归；v8 的 `p26-cross-region-columns-20260918` 使用显式非海洋终端来源完成了相邻 MC 区域的正流量接收和水柱验证。v9 的 `p31-v9-cross-region-columns-20260918` 已重新证明同一固定互补分区在真实 MC 中的正流量接收和水柱结果；失败恢复、多种子扩展和全世界覆盖仍未完成，不能外推为全世界跨区覆盖。

日期：2026-09-15<br>
项目：魏格纳（Wegener）Minecraft 世界生成模组<br>
阶段：P3 河网与湖泊<br>
状态：静态河段输水、盆地账本及有界湖泊—沿程损失联立已接入默认区域快照路径；P4 深度已进入区域最终列适配并完成离线回归，代表性多种子方块验收通过；区域请求计划和有限预热已接入，完整世界验收仍未完成

最新 10000×10000 诊断预览：[p26-cross-region-hydrology-20260918/terrain.html](preview/p26-cross-region-hydrology-20260918/terrain.html)。该图以真实交接区域为中心，包含 1 条 `handoff` 图层交接边；结构探测阶段预览仍见 [p19-p5-structure-probe-20260918](preview/p19-p5-structure-probe-20260918/terrain.html)。

2026-09-15 运行时区域候选注册：生成器新增 `registerRegionalSnapshotCandidate(...)`，在首次惰性查询前注册额外完整快照，并校验种子、间距、重叠节点与对象身份；候选集合一旦开始惰性组装即锁定。重复安装相同完整快照或兼容三参数快照保持已有候选覆盖和交接台账。`CodecCheck` 已覆盖候选覆盖计数及重复安装不变性；对应新的 [10000×10000 预览](preview/p6-final-runtime-candidate-registration-20260915/terrain.html) 已保留。

最新惰性含水区域验收：seed=7 存档 `run/p6_lazy_wet_region_20260915` 在 Node(-116,-334) 目标列 `(-7424,-21376)` 通过 1/1 静态水文列检查，观测到 2 个水方块、1 个含水列；这是区域缓存组装含水河段的证据，不是跨区域交接消费的完整证明。

最新有界 Minecraft 吞吐验收：[p6-mc-throughput-targets4-20260915/report.md](preview/p6-mc-throughput-targets4-20260915/report.md)：seed=7 新存档扫描1147个完整区块，严格目标列3/3通过，峰值进程树RSS 680.9 MiB。该报告不是全世界容量或并发上界证明。

2026-09-15 的历史增量是显式跨区域消费器 `CrossRegionTransport.consume(...)`：只消费上游已完成湖泊/终端收支中的 `Spill.discharge`，把交接量一次注入下游实际河段起点，并按下游累计拓扑传播；不把同节点的湖泊入流误当成边界流量，也不把只有湖面、没有下游输水河段的接收点伪装成已消费。当前生产构建器在此基础上增加 `consumeChannels(...)` 目标筛选，并把非河段目标送入湖泊固定点。下游结果身份同时包含上下游身份和交接台账，缺失接收河段、重复物理边或间距不一致都会硬失败。

区域生产路径的材料剖面吞吐报告：[p6-mc-throughput-material-regional-20260915/report.md](preview/p6-mc-throughput-material-regional-20260915/report.md)：同样1147个完整区块和3个目标列通过，耗时84.44秒、峰值进程树RSS 120.8 MiB；与兼容路径样本不作直接回归比较。

兼容路径多种子目标限定报告：[p6-mc-throughput-targets-multiseed-20260915/report.md](preview/p6-mc-throughput-targets-multiseed-20260915/report.md)：seed=42 与 seed=12345 均 3/3 目标列通过，完整区块/RSS/耗时均保留。

## 本次推进（2026-09-13）

已将输水模块推进到可组合的静态传输阶段：`ChannelTransport.VERSION` 更新为
`static-channel-transport-loss-v2`，按“累计河段流量 − 直接上游累计流量”恢复本地新增水量，避免多段河流和汇流重复计水；结果保留完整河段拓扑，即使输出流量为零也不删除干河床。

已新增 `ChannelNetwork.classifyTransported(...)` 原子适配入口，并保留显式两步组合 API。新增 `ChannelTransportCheck` 覆盖 68 项静态传输、终点来源、数值边界、确定性和适配器断言；`CoupledClimaticHydrologyCheck` 覆盖 24 项联立收敛/失败契约。JDK21 直接编译、Gradle 离线测试、区域适配和相关检查通过；Windows UNC 目录仍可能触发文件系统 I/O 限制，已改用 WSL 路径执行。

纯算法层已通过 `CoupledClimaticHydrology` 做有界湖泊水位—沿程损失联立；新增 `RegionalSnapshotBuilder`，按固定预算串接 P2 海域/上级摘要、DEM 几何、气候与湖泊—沿程联立、P4 侵蚀，并只在全部解析后发布一份身份一致的快照。MC 生成器新增显式 `installRegionalHydrology(...)` 与 `installRegionalSnapshot(...)` 快照入口；设置 `-Dwegener.regionalSnapshot=true` 后，世界加载钩子会调用组装器，失败则禁止兼容水文回退。当前生成器还按64格节点惰性缓存后续区域快照，跨区时只构建一次并校验重叠节点；现已改为按节点 single-flight，不同节点可并行组装，同一节点共享完成结果，未解析节点记忆失败并保持硬错误。水体列契约会在 NOISE、SURFACE、CARVERS、FEATURES 各阶段后复核，仍需在目标区域完成真实方块验收。

本轮 P5 边界修复：海洋/湖泊保水模式下，水与海草/海带被视为保护层；床面抬高只填充到水面以下，不会把水柱覆盖成泥土，也不会在干预后留下悬空水生植物。兼容路径和区域路径的生成契约保持不变。

本轮 P5 适配修复：当湖面节点同时是下游河段起点时，区域结果优先保留湖泊身份；该冲突由 `PipelineRegressionCheck` 夹具覆盖。

本轮继续补强 P5 保水边界：任何带非空流体状态的 waterlogged 世界生成方块都受床面调整保护；干旱清理不会按此宽泛谓词删除完整方块。

2026-09-14 的实际 NeoForge 试跑已覆盖两条路径：默认兼容世界 `run/p5_verify_20260914`（seed=12345）和开启 `regionalSnapshot` 的 `run/p5_regional_seed7_20260914`（seed=7）。两者均保存 49 个完整区块，49/49 个地形列通过 `<4` 方块回归校验。区域模式在默认出生点触发未解析 Node(121,-299) 时记录硬失败且不回退；将测试存档出生点移到已解析 Node(0,0) 后，区域快照安装、区块生成、`save-all flush` 和优雅关服均成功。该结果只覆盖已生成出生区，不能替代跨海口/湖泊/干盆地的全世界验收；完整日志与限制见 [P5 区域快照世界报告](preview/p5-regional-world-20260914/README.md)。
2026-09-14 的实际 NeoForge 试跑已覆盖两条路径：默认兼容世界 `run/p5_verify_20260914`（seed=12345）和开启 `regionalSnapshot` 的 `run/p5_regional_seed7_20260914`（seed=7）。两者均保存 49 个完整区块，49/49 个地形列通过 `<4` 方块回归校验。新增 `run/p6_static_lake_seed7_clean` 使用显式 `--seed 7 --target -5120 3328` 生成并保存湖区目标，74 个完整区块的高度和静态水柱检查均通过（`verify_blocks.py --check-hydrology`）。区域模式在默认出生点触发未解析 Node(121,-299) 时记录硬失败且不回退；将测试存档出生点移到已解析 Node(0,0) 后，区域快照安装、区块生成、`save-all flush` 和优雅关服均成功。该结果只覆盖已生成出生区和一个显式湖区目标，不能替代跨海口/汇流口/干盆地/高海拔湖泊的全世界验收；完整日志与限制见 [P5 区域快照世界报告](preview/p5-regional-world-20260914/README.md)。

后续推进已增加：`TransportedHydrology` 发布按盆地聚合的输水账本；`CoupledClimaticHydrology` 以固定点联立湖面和通道损失；`ChannelErosion` 提供固定轮数、有界下切和泥沙收支；`RegionalHydrology` / `RegionalErodedTerrain` / `WorldgenPipeline.regional(...)` 将已解析的 P3/P4 结果接入统一最终列契约；`StaticHydrology` 与 `WegenerChunkGenerator` 继续提供兼容默认路径。上述模块均已有独立 JDK21 检查，但联立仍是按本地来源比例反馈的生成期近似，尚未完成真实新世界方块验收。

## 1. 本阶段目标

在不引入 Minecraft 运行时水文模拟的前提下，计算河流在世界生成阶段的一次性静态输水结果。

目标流程：
```text
静态降水与径流
  → 河网拓扑
  → 河段蒸发、入渗和滞留估算
  → 下游静态流量
  → 湿润河段或干涸河段
  → 湖泊、海洋或内流终点
```

这里的“输水损失”只用于生成最终地形和水体，不表示游戏运行时水量变化。

## 2. 已完成内容

新增文件：
```swift
src/main/java/com/wegener/terrain/hydrology/region/ChannelTransport.java
src/main/java/com/wegener/terrain/hydrology/region/CoupledClimaticHydrology.java
src/main/java/com/wegener/terrain/hydrology/region/ChannelMaterialProfile.java
src/main/java/com/wegener/terrain/pipeline/RegionalHydrology.java
src/main/java/com/wegener/terrain/pipeline/RegionalErodedTerrain.java
```

主要接口：
```
ChannelTransport.solve(
    List<ClimaticHydrology.Channel> routes,
    ChannelTransport.Parameters parameters
)
```

主要输出：
```
ChannelTransport.Result
```

结果包含：

- 每条河段的输入流量；
- 静态蒸发损失；
- 静态入渗损失；
- 下游输出流量；
- `WET` / `DRY` 状态；
- 总输入；
- 总蒸发；
- 总入渗；
- 总出口流量；
- 水量守恒残差。
- 终点来源 `endpointKinds`（`LAKE`、`OCEAN`、`INLAND`、`DRY`、`CROSS_REGION` 或显式未解析）；
- 可查询的未解析交付集合，不自动降级为干涸或海洋。

默认原型参数：
```
蒸发率：0.0005 / 方块
入渗率：0.00025 / 方块
干涸阈值：0.5
```

当前河段长度使用 D8 平面距离：
```scss
正交边：1
对角边：sqrt(2)
```

计算过程是一次拓扑排序和一次下游传递，不保存运行时状态，也不会调度 Minecraft tick。

新增 `CoupledClimaticHydrology` 作为有界固定点适配器：完整重算湖面/湿区、D8 汇流和
`ChannelTransport`，按各盆地本地来源水的比例把沿程损失反馈到下一轮供水。默认最多 12 轮，
松弛系数 0.75，源尺度变化小于 `1e-6` 才发布结果；不收敛只返回 `NOT_CONVERGED`，不发布部分湖面。
这个比例反馈是生成期静态近似，沿程水只在接收河段扣除一次，不表示运行时水量。

## 3. 当前计算模型

每条河段使用：
```ini
loss = incoming × (evaporationRate + infiltrationRate) × length
outgoing = max(0, incoming - loss)
```

实际代码会限制蒸发和入渗总和不超过当前河段输入，避免产生负流量。

当：
```
outgoing >= dryThreshold
```

河段标记为 `WET`，否则标记为 `DRY`。

如果河段连接到下游河段，计算后的流量会加入下游输入。如果没有下游河段，则作为域出口流量统计。

## 4. 当前未完成内容

### 4.1 区域结果已接入适配层和默认生产调用方

默认 Minecraft 区块生成路径现在是完整区域快照适配：
```
RegionalSnapshotBuilder
  → RegionalHydrology + RegionalErodedTerrain
  → WegenerChunkGenerator 后处理
```

世界加载钩子默认执行一次完整区域组装并安装 P2/P3/P4 快照；只有显式
`-Dwegener.compatibilityHydrology=true` 才使用旧 `StaticHydrology` 兼容路径。
生成器随后可按64格节点惰性组装并缓存其它区域，跨区结果在重叠节点校验后才可用。
未解析节点会硬失败并记忆失败，不会回退到兼容路径。默认路径已通过 seed=0、7、42、-1
的有限真实存档验收，但有限区域缓存尚不能替代完整世界验收。

2026-09-17 新增 `RegionalSnapshotRequest` 有界请求计划。区域模式继续使用
`wegener.regionalSnapshot.queryX/queryZ` 指定主查询；也可通过
`wegener.regionalSnapshot.queries=x,z;x,z` 声明最多 16 个不重复的格点，首个为主快照，
其余在世界加载时按固定顺序预热并注册为候选覆盖。请求解析错误会立即锁存区域硬失败；
单个预热候选未解析时保留为后续惰性请求，不会伪造覆盖，也不会切换到兼容水文。`run_verify.py`
对应提供可重复的 `--regional-query-extra X Z` 参数。这个机制只改善有限区域的启动确定性和
跨区候选复用，仍不证明全世界解析覆盖。

同日真实启动试验 `p19_regional_prewarm_20260917` 使用 seed=7、主查询
`(0,0)`、预热查询 `(-100,-309)`；日志确认两个快照均在首块请求前安装。随后
Minecraft 结构定位触发了更多远区节点，区域缓存按既定 `64` 个 immutable coverage
上限锁存硬失败（`RegionalCacheBudget`），没有静默回退或扩大预算。该结果证明了
原子发布竞态已消除，也明确显示当前有限区域模式仍不能作为默认全世界路径。

完整区域纯算法层及最终列适配已提供目标组合路径：
```
ClimaticHydrology
  → CoupledClimaticHydrology
  → ChannelTransport / ChannelNetwork
  → ChannelErosion
  → RegionalHydrology + RegionalErodedTerrain
  → WorldgenPipeline.regional
  → WegenerChunkGenerator.installRegionalSnapshot
```

没有安装区域快照时，MC 仍使用 `StaticHydrology` 兼容路径；安装后缺失区域会先尝试固定预算组装，解析失败才显式失败，不会退回局部启发式。正式调用方必须同时提供水文和侵蚀后的高程快照，不能只安装水文而继续发布未侵蚀地形。

`ChannelNetwork` 当前要求输入已经完成输水的河网；应使用新增的 `classifyTransported(...)` 或显式传入 `ChannelTransport.Result`，不能把原始河段误当作已完成输水的结果。需要按盆地汇总时使用 `TransportedHydrology.solve(...)`，不要把湖泊交付再次计入全域出口。湖泊—沿程联立应使用 `CoupledClimaticHydrology.solve(...)`，而不是在已发布湖面上二次扣损。

`ChannelNetwork.classifyTransported(...)` 现在同时提供带 `ChannelTransport.RateProvider` 的原子入口；生产适配应把
`ChannelMaterialProfile.channelRateProvider()` 传入该入口，保证分类、账本和侵蚀重算使用相同的逐段损失配置。若只需要气候基线，才直接使用 `HydrologyClimate.channelRateProvider()`。

跨区接收的生产适配把输入明确分成两类：没有既有河段起点的接收点使用
`ClimaticHydrology.solveWithBoundaryInputs(...)` 和
`CoupledClimaticHydrology.solve(..., boundaryInputs)`，只进入接收盆地的湖泊平衡；已有河段
起点使用 `CrossRegionTransport.consumeChannels(...)`，只在该河段追加一次流量并沿拓扑传播。
分流依据是不带边界输入的同一接收区基线图，同一 `Spill` 不会同时进入两条路径。输入节点、
目标盆地、物理交接边重复、流量数值和结果身份均显式校验。

### 4.2 气候绑定参数已接入，标定仍未完成

`ChannelMaterialProfile` 已把生成上下文绑定到逐河段的材料和静态损失剖面：

- 初始地壳 `CrustProvenance` 提供基质抗蚀性；
- 降水、水面蒸发和陆地入渗提供土壤渗透/干燥度输入；
- 温度、湿润度和低地位置提供植被覆盖与湿地影响代理；
- 派生的相对 `K=0.25..1.35` 同时进入 `ChannelErosion`，材料剖面还以有界因子调制每段蒸发/入渗；
- `ChannelMaterialProfile.id()`、`RateProvider.id()` 及每段参数进入结果身份，不会因缓存或请求顺序改变。

`RegionalSnapshotBuilder`、湖泊—输水联立、盆地账本和 P4 侵蚀后的输水重算均复用同一
上下文剖面。修正因子被限制在窄范围内，以保证 12 轮固定点仍能收敛。`ChannelMaterialProfileCheck`
已覆盖材料字段和速率调制；真实岩性/植被分类、单位标定和实测校准仍未完成，当前实现仍是
确定性的生成期原型，不代表运行时水量变化。

### 4.3 终点类型已显式保留，并已接入区域摘要映射

`ChannelTransport.Result.endpointKinds()` 现在随输水身份保存终点来源：由
`ClimaticHydrology` 湿接收端标记为 `LAKE`，跨区域交接默认保留为
`CROSS_REGION`；未提供端点证明的通用列表入口保留为 `UNRESOLVED`，并可通过
`unresolvedDeliveries()` 查询，不能被下游适配器默认为干涸或海洋。新增
`ChannelTransport.endpointKinds(solution, upperSummary)` 从完整上级区域摘要读取已证明的
marine terminal roots：有真实终端证明的交接标记为 `OCEAN`，本地终端溢流标记为
`INLAND`（已有湖面节点仍为 `LAKE`）。`RegionalSnapshotBuilder` 在 P4 前用该映射重建输水，
`ChannelErosion` 每轮高程重算继续携带同一端点台账。显式端点入口仍支持
`OCEAN`、`INLAND`、`DRY`；`RegionalHydrology` 拒绝未解析终点并将已证明的海洋交付发布为
`OCEAN` 水体，将 `INLAND` 映射为湖泊，将 `DRY` 映射为干盆地，并拒绝需要下游消费的
`CROSS_REGION` 交付。

- 海洋出口（完整上级摘要的终端证明）；
- 湖泊入口（湿面或本地终端接收）；
- 内流湖（本地终端溢流）；
- 干涸终点（显式 `DRY` 输入，零流量仍保留河床拓扑）；
- 跨区域交接（未证明为海洋时保留 `CROSS_REGION`）；
- 未解析终点（没有任何合法证明时保留 `UNRESOLVED`）。

`UNRESOLVED` 不能被转换成干涸或零流量；`OCEAN`、`INLAND`、`DRY` 不会由海拔阈值猜测，
其中 `OCEAN` 和 `INLAND` 已可由完整区域摘要自动映射，`DRY` 仍要求调用方明确声明。

### 4.4 湖泊耦合已实现为有界原型，仍需生产验收

`CoupledClimaticHydrology` 已在纯算法层闭合以下反馈：

- 湖泊入流；
- 湖泊溢流；
- 湖泊最终水位；
- 下游河流流量。

当前限制是按盆地本地来源比例分摊混合段损失，尚未将每个湖泊的入流、出流和水位作为独立的全量方程同时求解；跨区域交接仍保留显式。固定64格 12 查询已通过，Minecraft 方块世界仍只完成代表性区域验收。

正式流程需要确保湖泊和河网之间只使用一次水量，避免：
```
河流损失被扣除一次
湖泊收支又重复扣除一次
```

## 5. 必须补充的测试

已新增独立测试文件：
```swift
src/coreTest/java/com/wegener/terrain/hydrology/region/ChannelTransportCheck.java
src/coreTest/java/com/wegener/terrain/hydrology/region/CoupledClimaticHydrologyCheck.java
src/coreTest/java/com/wegener/terrain/hydrology/region/ChannelMaterialProfileCheck.java
src/coreTest/java/com/wegener/terrain/pipeline/PipelineRegressionCheck.java
```

最低测试集合：

1. 单段河流有损传输；
2. 多段河流流量逐段减少；
3. Y 形汇流；
4. 干旱区河流最终干涸；
5. 零损失参数保持流量；
6. 损失不超过输入；
7. 负参数被拒绝；
8. 环形河网被拒绝；
9. 重复起点被拒绝；
10. 水量守恒残差接近零；
11. 输入顺序改变不影响结果；
12. 相同输入产生相同结果；
13. 对角 D8 河段长度使用 `sqrt(2)`；
14. 湖泊溢流作为下游河流输入；
15. 跨区域交接流量保持显式，不自动补造下游。
16. 湖泊—输水固定点收敛、确定性、无损一轮闭合和不收敛无部分结果。

## 6. 接入建议

建议不要修改 `ChannelNetwork` 的原始输入语义，而是新增适配层：
```java
ClimaticHydrology.Solution climate = ...;

ChannelTransport.Result transported =
    ChannelTransport.solve(
        climate.channels(),
        transportParameters
    );

List<ClimaticHydrology.Channel> effectiveRoutes =
    transported.segments().values().stream()
        .map(segment -> replaceDischarge(
            segment.source(),
            segment.outgoing()
        ))
        .toList();

ChannelNetwork.Result classified =
    ChannelNetwork.classify(
        climate.id(),
        spacing,
        effectiveRoutes,
        climate.wetLevels().keySet(),
        lakeInjections,
        materialId,
        material,
        channelParameters,
        limits
    );
```

适配时必须注意：

- 河段从 `DRY` 变为零流量后，不能直接传给当前要求正流量的 `ChannelNetwork`；
- 应明确区分“干涸河床”和“无运输边”，不能丢失地形连通信息；
- 湖泊出口、海洋出口和跨区域交接不能被普通干涸运输逻辑覆盖；
- 不能通过隐藏河段来降低河网数量；
- 所有结果必须保留算法版本和输入源身份。

## 7. Minecraft 接入边界

本阶段不实现：

- 运行时水量模拟；
- 季节洪水；
- 玩家改道；
- Minecraft 流体 tick；
- 动态蒸发；
- 动态地下水；
- 服务器运行期间的水文重算。

本阶段只生成：

- 河流是否存在；
- 河段静态流量等级；
- 河床和河岸所需的输入；
- 湖泊是否有溢流；
- 干河谷或冲积地形所需的输入。

实际水方块生成属于 P5。

## 8. 验证状态

已完成：
```
git diff --check
ChannelTransportCheck（76 项断言）
ChannelErosionCheck（21 项断言）
TransportedHydrologyCheck（10 项断言）
CoupledClimaticHydrologyCheck（29 项断言）
ChannelNetworkCheck（132794 项断言）
StaticHydrologyCheck（10822 项断言）
PipelineRegressionCheck（186 项断言）
ChannelMaterialProfileCheck（2054 项断言）
```

已完成（当前可用的 WSL JDK21 环境）：
```bash
./gradlew --offline test
```

结果：`BUILD SUCCESSFUL`；执行了 57 个 Gradle actionable tasks（54 个实际执行、3 个已是最新状态）、
45 项 Python 回归、全部纯算法断言和数据包检查。实际 MC 区块生成及完整世界覆盖仍未
作为通过项声称；Windows UNC 目录直接运行 Gradle 仍可能触发
`java.io.IOException: 函数不正确`，应在 WSL 路径或正常 Linux 工作区执行。

本轮实际运行 `./gradlew --offline --no-daemon --console=plain codecSmoke` 已通过：NeoForge/FML
成功加载 mod、注册 dispatch codec、解析运行时 JSON，并完成 axes/seeds 边界检查；该烟测仍不
等于已保存世界或区块生成验收。

P6 区域目标补充验证：seed=7、查询 Node(0,0) 的 `run/p6_regional_landforms_seed7_retry3` 显式加载湖泊 `(1536,2240)`、河段 `(-1856,192)` 和汇流口 `(-1088,-256)`，共 124 个完整区块。`verify_blocks.py --check-hydrology --regional-query 0 0 --target 1536 2240 --target -1856 192 --target -1088 -256 --tolerance 4` 通过了 127/127 列的区域 P4 高程和静态水柱契约；这是代表性湖泊/河流/汇流目标证据，不是全世界覆盖或海口/干盆地验收。

P6 特性矩阵补充验证：seed=42 的全新存档 `run/p6-seed42-feature-matrix-20260914` 关闭结构生成，显式加载海岸 `(-32768,-21760)`、干旱盆地 `(-32768,-32768)` 和高海拔河段 `(-32768,-23808)`。存档正常 save/stop，124 个完整区块及 127/127 个校验列通过 `verify_blocks.py --check-hydrology`，统计 53 列含水和 206 个水/水生植物方块；该证据仍是有界代表性验收，不替代全世界覆盖、海洋出口溯源或湖泊溢流耦合。

P6 气候绑定区域复验：seed=7 的全新存档 `run/p6-regional-climate-rates-20260915` 关闭结构生成，显式加载湖泊 `(1536,2240)`、河段 `(-1856,192)` 和汇流口 `(-1088,-256)`。存档正常 save/stop，124 个完整区块及 127/127 个校验列通过区域高程和静态水柱契约（68 列含水、132 个水/水生植物方块）；该次运行确认上下文绑定的逐段损失参数贯穿区域快照到 MC 后处理。

本轮 P4 深度适配复验：新增 `regionalHydrologyReport` 生成 [p14-p4-regional-hydrology-20260917](preview/p14-p4-regional-hydrology-20260917/terrain.html)。报告验证 10000×10000、201×201/50 方块地形采样、64 方块水文 coverage、P4 深度水面和干河床图层；HTML payload 自检通过（40401 高程、1731 coverage、787 water、513 channels）。该图只代表 Node(0,0) 的有限区域快照，不能替代全世界解析或 Minecraft 区块验收。

本轮区域缓存预算补充：`RegionalCacheBudget` 已成为生成器和纯核心检查共享的策略实现；`RegionalCacheBudgetCheck` 验证 64 个 coverage、100000 个 covered nodes/节点结果上限，达到任一上限后同一异常对象持续复用，既有快照和 single-flight 命中不受影响。新的独立预览保留在 [p16-p4-regional-budget-20260917](preview/p16-p4-regional-budget-20260917/terrain.html)，对应报告记录了同一预算和有限 coverage 语义。

本轮真实 Minecraft 区块验收：全新 seed=7 存档 `run/p15-v6-regional-matrix-20260917` 的五个目标列（湖泊 `(1088,-1920)`、河流 `(1664,-512)`、海洋 `(-128,-256)`、干盆地 `(576,-1920)`、三支汇流 `(1152,448)`）通过严格区域高程/水文检查 5/5；结果为 4 个湿目标含水、干盆地目标无水，统计 174 个完整区块、5 个有效列、4 个含水列和 6 个水/水生方块。复验命令为：

```bash
python3 verify_blocks.py run/p15-v6-regional-matrix-20260917 \\
  --targets-only --check-hydrology --regional-query 0 0 \\
  --min-samples 5 \\
  --target 1088 -1920 \\
  --target 1664 -512 \\
  --target -128 -256 \\
  --target 576 -1920 \\
  --target 1152 448
```

该存档只证明显式目标列的当前字节码落盘，不证明全世界覆盖、非海洋跨区域正流量接收或默认区域路径。

## 9. 后续工作顺序

1. 用真实新世界区块继续检查高山湖、河湖汇口、海口、干河床和洞穴/装饰阶段兼容性；
2. 完成河床材料、植被/湿地影响和气候损失系数的生成上下文标定；
3. `RegionalSnapshotBuilder.build(seed, query, upstreamSnapshots)` 已将非海洋 `CROSS_REGION` spill 按基线接收图分为湖泊输入和已有河段输入，分别由固定点和 `consumeChannels(...)` 单次消费；`p26-cross-region-columns-20260918` 已完成固定互补分区的真实 MC 跨区方块验收，后续仍需扩展多种子、失败恢复和全世界覆盖；
4. 在 P5 接入完成后开展 P6 的摘要缓存、吞吐、并发驻留和多种子性能验收，并保留每次 10000×10000 HTML 预览。

## 10. 当前判断

静态河段输水在 Minecraft 世界生成中可实现。当前代码已经建立了独立计算模块，并提供区域 P3/P4 快照到最终列、P4 深度水面、干河床保留、世界加载默认安装及 MC 区块后处理的适配入口；当前冻结 7 种子×3×3、粗节点半径8192样本为 29 个完整区域、34 个海洋边界、0 个 `UNRESOLVED`。固定互补分区的非海洋跨区域正流量已完成真实上游/下游落盘验收，但真实完整世界方块覆盖、材料标定和最终地貌验收仍未完成。

P4 增量（2026-09-18）：`RegionalErodedTerrain` 已消费 `ChannelErosion.Reach.width()`，在粗格点之间
发布受界限的平滑横向河谷廊道；`RegionalErodedTerrainCheck` 通过，频道预览也导出了 width/depth。
这只关闭了“宽度停留在元数据”的适配缺口，不能替代真实多地貌人工形态验收。

下一位开发者仍需完成全世界覆盖、材料/植被单位标定、洞穴和装饰广域交叉验收、
多种子性能上界以及最终人工地貌检查，不能把当前模块或本次宽度增量视为整个 spec 已完成。

2026-09-18 补充：生产源保持 `minecraft-scale-ridge-macro-20260918-v9-calibrated-core-density`。
面积长尾候选（孪生 5%、半径 `1300..2300` / `1350..2350` / `1400..2500`）已在固定
跨区交接回归中拒绝并撤回；`offlineCheck build codecSmoke` 已重新通过。世界加载钩子也不再写入
进程级 `WegenerSeed.current`，仅保留未绑定 codec/预览的固定测试回退，避免多世界异步竞争。

## 2026-09-18 v9 河湖曲流预览补充

当前默认区域路径为：
```text
ClimaticHydrology
  → CoupledClimaticHydrology
  → ChannelTransport / ChannelNetwork
  → ChannelErosion
  → RegionalHydrology + RegionalErodedTerrain
  → WegenerChunkGenerator
```

旧 `StaticHydrology` 仅由显式 `compatibilityHydrology` 诊断开关启用；未解析区域锁存为硬失败，
不会回退兼容水文或伪造干盆地。`ChannelNetwork` 生产调用必须使用
`classifyTransported(...)` 或显式传入 `ChannelTransport.Result`。

使用当前 v9 源重新运行 `regionalLandformReport` 后，seed=7、查询节点 `(17,-30)` 的完整陆地区域
覆盖 407 个水文节点，包含 232 个湿河段、46 个干/径流河段、27 个湖泊节点和 4 入流汇流点。
由同一快照生成的 10000×10000 预览保存在：
`preview/p16-v9-regional-river-lake-20260918/terrain.html`。

该预览只证明有限区域的河湖和有界曲流几何可见；真实方块、全世界解析、材料单位标定、洞穴/装饰
组合、性能上界和最终人工地貌检查仍未完成。

## 2026-09-19 默认路径结构/洞穴/装饰补充

当前源码在默认区域快照路径下完成了两种新增种子的结构开启验收：
`run/p48-default-structures-seed42` 与 `run/p48-default-structures-seed12345`。
两者均未传入区域快照 opt-in 参数，均正常保存退出，并对 `(0,0)`、`(64,64)`、`(-64,-64)`
完成 3/3 目标列验证。seed=42 为 2114 个完整区块、峰值进程树 RSS 767.1 MiB；seed=12345
为 2362 个完整区块、峰值进程树 RSS 669.7 MiB。固定矩阵扩展报告见
[`p6-mc-acceptance-matrix-v12-20260919`](preview/p6-mc-acceptance-matrix-v12-20260919/report.md)。

该补充只证明两个有限工作负载中的默认结构、洞穴和装饰阶段兼容性；它不证明完整世界吞吐、
并发驻留/RSS 上界、全世界覆盖或最终人工地貌质量。材料/植被单位标定、全组合广域验收和大陆
面积长尾仍保持开放。

同日按交付约定保留新的独立 10000×10000 预览
[`p49-current-regional-20260919`](preview/p49-current-regional-20260919/terrain.html)，使用
seed=7、查询节点 `(17,-30)`。该快照有 407 个 coverage 节点、251 个湿显示单元和 271 条可见
河段；它只用于当前区域诊断，不改变全世界覆盖和最终地貌验收的开放状态。
