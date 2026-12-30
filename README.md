# 魏格纳（Wegener）—— 0.10.0（解析潜水面场、水体拓扑与河口重铸、双阶冰瀑及 DH/1×1 全链对齐）

基于地球物理与地质第一性原理**从零重构**的 Minecraft 1.21.1（NeoForge）世界生成模组：
板块运动与地壳均衡 → 双季大气热力学与行星洋流 → 共享 3D 岩层/风化与成矿场 → Fu–Budyko 水量平衡与 Manning 连续河湖水文 → 统一 3D 地层 FastScape 侵蚀与共轭节理喀斯特 → 波浪/CERC 沿岸输沙海岸动力学 → 原位落块与生态群落 → Distant Horizons / DH Turbo 远景桥接。

模组默认覆盖原版 `minecraft:normal` 主世界预设（新建世界与服务端 `level-type=minecraft:normal` 即使用魏格纳生成），同时保留 `wegener:wegener` 向后兼容。

**规范与参数基线见 [docs/SPEC.md](docs/SPEC.md) 与 [docs/PARAMETERS.md](docs/PARAMETERS.md)，历史演进记录见 [docs/STATUS.md](docs/STATUS.md)。**

## 宣传预览（Showcase）

| | |
| --- | --- |
| ![魏格纳主页横幅](docs/promo/01_hero_banner.png) | ![地质锤与地热红杉生存探索](docs/promo/02_exploration_showcase.png) |
| ![板块构造与连续流域水系](docs/promo/03_tectonics_hydrology_map.png) | ![大气水汽行进与自定义群系](docs/promo/04_climate_biomes_map.png) |

![冰川峡湾高反差剖面与三级构造矿省](docs/promo/05_fjord_ores_showcase.png)

## 核心特性（截至 0.10.0）

- **解析潜水面场、全流域水文/地貌重铸、双阶冰瀑与 DH/1×1 全链对齐（0.10.0）**：
  - **O(1) 无环解析潜水面场（`MacroGroundwater`）**：基于 Haitjema–Mitchell-Bruker 与 Dupuit–Forchheimer 渗透水头解析解，锚定海平面、常流河与 16m 湿湖，驱动河源基流闭合、低地湿地分带（`SWAMP`/`BOREAL_BOG`）、沙漠潜水绿洲与深部封闭含水层水头上限（严守干溶洞玩法不淹干洞）；
  - **水体拓扑、入海口、内流盆地与瀑布/河源重铸**：`MacroLakes`/`InlandBasins`/`GreatMarshes` 统一严格 4 邻域与单连通精化剪枝；落地 Veronese 第一性瀑布深潭冲刷、内嵌式溯源退缩瀑布、Pass-2 河源高程锚定、单调 Gilbert 三角洲、气候分异河宽缩放与 6 种子全域陡壁/筑墙门禁（`>=12` 陡墙与河溪湖岸 `>=4` 筑壁全清零）；
  - **双阶严寒冰瀑与生态分带修正**：按局地河温分为 `-5.0 °C` 实心竖向肋条冰瀑帘（配外挂冰柱与霜壳）与 `-5..0 °C` 敞开活水急流（侧翼冰柱），真区块/`BiomeMixin`/DH 近景三方同源；修正高山恶地 FastScape 剖析、地貌触发火山成就、红树林纯潮间带分带与水下入湖大泽；
  - **1×1 表面/植被/雪缘与 DH 分阶对齐**：消除过期 16×16 分块门控与 2 参无高程气温误判，表层/植被/风化全面升级 1×1 `SurfaceZoneMap`，并以 `MacroClimate.hasFeatheredSeasonalGroundSnow` 统一 MC 与 DH 寒带积雪 1×1 有机羽化边界；DH `d2` 纳入宽常流溪（`halfW >= 3.0`）、`d2..d4` 纳入冰川山麓湖与淡水湖岸、补齐温带干草原戈壁/黄土与石岸/红木林/大泽渲染并修复 `SNOWY_TAIGA`/`GROVE` 反显；
  - **高山 Stage-2 耦合溪流、现代冰川 ELA 相变冰舌拱门与暖湿三角洲大泽门控**：`Creeks` 高山段（`hMacro ∈ [160, 190]` 过渡）直接沿 Stage-2 16m 山谷追踪并加严重力/背崖护栏；`HydroSolver` 落地陆上纯陆邻域凸度律（抑制强发散凸峰假干流）与现代冰川平衡线（ELA）液固相变质量守恒分流（积累区锁冰下输、消融带融出并雕琢 3D 蓝冰舌拱门洞穴与侧终碛，DH 近景同源渲染），同时保护谷底河源对更新世 LGM 峡湾冰通量的继承；入湖三角洲 `GREAT_MARSH` 收紧至暖湿冲积/常规宿主湖，保持构造裂谷深湖与冰川湖清澈蓝水；
  - **两阶段云雨平流、近海真 D8 集水流域与双页图鉴地质手册（`0.10.0-rc.3..4`）**：`MacroClimate` 落地单位积分守恒 Smith–Barstad 两阶段水汽-云水-降水 ODE（$q_v \to q_c \to P$，$L_{\text{fall}} \approx 350\text{ m}$），平滑迎风至背风坡降水过渡并消除岛屿山脊骤崖；`HydroSolver` 改用真实 D8 集水面积与最长河链判据对齐 `Creeks` 864m 尺度边界，恢复岛屿与山地完整常流河网并修复咸水干湖入口平行干河槽收束；地质手册升级为带独立精装皮质封面（嵌宝黄铜搭扣与地壳罗盘徽章）的栗皮双页野外图鉴 UI（7 章节丝带标签、可点目录、11 张地质图版、合成/泥炭图解与《银河系漫游指南》页边注）且首次入服静默入包；
  - **海蚀崖溪口统一、山地深谷溪网复生、山谷小水潭、全回归修复与无损提速（`0.10.0-rc.5..6`）**：`CoastalDynamics`/`Creeks` 统一退缩海蚀崖基准地面并新增 Gate ⑪ 零波切台悬空河门禁；`MountainFastScape` 改用 $C^1$ 严格单调双曲渐近软下界，`Creeks` 落地 16m 对齐 `±16m` 山地深 V 谷中心差分、粗格 `cdir` 减拉扯、48/96/160m 最低垭口溢流与严守 `5×5` 窗的 `MTN_MAX_STEPS = 42`（`1008m`）及 `cutMax = 12.0` 防僵尸溪连坐；`Ponds` 新增第 7 成因山地谷底水潭（`GEN_VALLEY_POOL`，高程边界按古冰川物质平衡分流——冰川高山让给冰斗湖，暖湿无冰川高山延展至 `~255` 且严守凹谷底校验）；修复 `#27` 沙漠沙丘安息角（横向脊弯 + `λ=160` 保高控坡）与 `#37` 大泽临低河道 Dupuit 降水头闭合（零垫土零漏水且分汊水道 4-连通，`determinismCheck` `41/41` 全绿）；叠加全链路无损加速，`W5AcceptanceGate` 实测 `96.1 ms/chunk <= 100`。

- **板块构造、地壳均衡与群岛/海底山脉（Wave 1）**：
  - 欧拉极板块镶嵌与陆-陆碰撞、俯冲弧、洋中脊、裂谷与岛弧造山；物理地壳增厚（$\Delta T$）与 Airy 均衡决定构造山系与火山通量主导权；
  - 板块动力学重塑大洋群岛（分段洋弧、弧后边缘海花彩岛链、微陆块、热点海隆、海台/平顶海山）与洋脊/海沟/海底峡谷地形；
  - 三源地质驱动板内穹隆、多脊古缝合带残山与大陆洪泛玄武岩（LIP），全高程与 DH 远景 LOD 同步。
- **双季热力学气候、行星洋流与水体微气候（Wave 2 & 4E–4H）**：
  - 球面纬向双季大气热力学、无散 2D 表层洋流与水汽平流凝结（含雨影、大陆性与东西岸分异），覆盖全主世界 **64 种地表群系（含 14 种自定义群系）+ 3 种地下洞穴群系**，支持 `WegenerBiomeLocator` 定向 `/locate biome`；
  - 单向前向大湖/大河局地微气候层（大河冲积廊道低阶地增湿调温、大湖热容缓冲与下风向雪带），大湖水深热惯性碎冰缘与寒带冠层季节积雪；
  - 纯 Java 确定性极地蓝冰区重制（`BlueIcePlanner`：蓝冰原、雪浪脊、浅裂隙与非对称分层冰塔林）。
- **全流域水文守恒、流量耦合河岸、河心洲与三角洲贯通（Wave 3B–3C & 4D–5 & 0.8.1）**：
  - 物理 Fu–Budyko 水平衡与去扭曲 D8 路由、精确 Manning 明渠连续性 $Q=(1/n)W\bar{D}^{5/3}S^{1/2}$ 与 Howard–Knutson 河曲演化（多阶段动态牛轭湖）；
  - 16m 惰性湖岸等势线泛洪与真外泄隘口自洽、外流湖口水位顺平出流与高位湖泊—邻近低河谷单侧基岩分水岭保护（杜绝湖口斜向水墙与低河谷侧削导致的竖直岸堤）、侧向 2D 360° 围闭构造深槽回水 BFS 校验与无约束 `1:5` 几何天然堤，根除开放半地堑悬空水与突兀阻水堤墙；
  - `0.8.1` 全面升级河流形态与入海连通：河道适度拓宽（约 `+17%`）并与宏观平面蒸发解耦、流量与凹凸岸耦合的分级河岸（内侧点坝平齐、外侧凹岸随水量分级）、深潭–浅滩与岩性束窄展宽、**流量守恒冲刷展宽型植被河心洲**（精确双汊 Manning 守恒 + 河岸树）、浅滩 Shield 漂砾与陡峭凹岸基岩露头，以及大中型三角洲主河道全贯通入海（消除截断封堵与末端半圆湾）；
  - 统一冰川通量链 $Q_{\text{ice}}$（冰斗/峡湾 U 谷/冰碛湖/山麓指湖）、浅潜水面大泽湿地（`wegener:great_marsh`）及高热力学/地球化学门控的干盐滩与盐湖。
- **统一四大第一性侵蚀与海岸引擎（Wave 4B, 5 & 0.8.1）**：
  - **统一 3D 地层 `MountainFastScape` 引擎**：以 3D 岩层抗蚀度 `Geology.strataHardness`、板应力 ~60° 共轭节理 + 玄武岩盖层完整度场 `caprockIntegrity` 与 Hortonian 干旱暴雨超渗径流，在同一 PDE 框架内统一演化高山水系、三类恶地（`wooded_badlands` 平顶稀树 / `badlands` 宽红沙峡谷 / `eroded_badlands` 裸露彩陶与刀脊风蚀石柱）、平顶桌山与孤立多边形 Butte、以及 45°–65° 克拉通花岗岩岛山；
  - **共轭节理化学溶蚀喀斯特引擎**：以 ~60° 构造共轭节理与化学溶蚀成熟度 $M \in [0,1]$ 连续演化高原落水洞 → 峰丛洼地 → 孤立峰林 → 海岸沉溺峰林，并打通三维暗河/涌泉/干溶洞 `dripstone_caves` 全链路群系标记；
  - **第一性海岸动力学（`CoastalDynamics`）**：双季风场整流波能（含浅水底摩耗与极地海冰阻尼）、CERC 斜向沿岸输沙、2D 洋流羽流、Escoffier 潮汐口、O'Brien 分汊潮沟树、火山岛背风黑砂沙嘴与全母岩/气候分异海岸沉积（区块与 DH LOD 同步）。
- **地下岩层、构造三级成矿与生态群落（Wave 4A, 4C & 4H）**：
  - 5 大岩省 Heimsath 自上而下风化剖面与构造褶皱连续地层，拆分火山岩性与活动岩浆热液场；离散胡萝卜状金伯利岩筒（支持地下“顺岩找钻”）、真夕卡岩接触带、浅埋泥炭煤、高地真物源砂金与痕量陆壳背景矿；
  - 全局水陆集群植被分布（`WegenerAquaticFloraDecorator` 浅淡水挺水芦苇荡/海草草甸/海带林 + 陆生集群化，修复恶地枯木刷屏）及按水温/盐度分带的河湖淡水鱼类与鱿鱼生成。
- **性能大重构、8 线程并发去锁与 Distant Horizons 远近景全链对齐（0.9.0）**：
  - 无锁原语双代环缓存、分层 `CompletableFuture` 单飞 DAG（8 线程 `ColdMountain64` 阻塞率 `53.1% → 1.08%`、`Flight640` 3.10× 提速且 1T/8T 零差异）、4×4 火山外混合宏观插值、16m 坡度起伏缓存、跨阶段无锁 `ChunkAnalyticsCache` 与非结构区块深部地下直填，全图旅途实测提速 **`2.1×–10.6×`**（喀斯特 `10.58×`），独占 `W5AcceptanceGate` **`78.7–84.4 ms/chunk`**（`<= 100 ms/chunk`，重放与区块序差异全为 `0`）；
  - P3 单真源 `SurfaceMaterialResolver` 与共享 `SurfaceZoneMap`（同质 4×4 快跳 + 跨界 1×1 逐格精算，同步解除 `BiomeMixin` 薄雪片与冰河结冰对 4×4 群系格的硬绑定）统一 Chunk 与 DH 地表/积雪/峭壁/热力学盐滩/坏地层理与结冰判据；DH 按尺度分阶渲染（`d0–d1` 直接采样 5 类 `BiomeMicroLandforms`、`d2–d6` 走 Stage-1 128m 提速 `8.75×`、`d=7` 渲染真实内陆大湖、`d>=8` O(1) 提速 `67×–111×`，零主世界缓存污染）。
- **生存探索闭环、高空视觉与整合包兼容（0.9.0）**：
  - **地质锤（`wegener:geologist_hammer`）** 支持潜行+右键 **160m 八方位纯地质成矿梯度探矿**（不透视单矿方块，附定向粒子光束与方位读数）；新增异步 **`/wegener locate <landform|ore>`**（覆盖全部 48 种地表地貌、6 种宏观背景与 12 类构造矿省，附可点击 `/tp`）；首次入世默认发放 **32 页双语地质手册（`wegener:geology_handbook`）**（可在 Common 配置开关）；
  - 固定高云层高度默认抬升至 **`Y=344`**（Client 配置 `192..480` 可调，消除高山穿云），F3 显示局地微气候温湿度，客户端地热蒸汽粒子、5 个特色群系克制环境粒子/音效、破火山口山羊生态、出生点 128m 内有木软偏好；
  - 6 种自定义植物全部支持堆肥桶，泽苇与香蒲支持造纸，黑暗厌氧泥炭腐殖（`wegener:peat_block`），补齐浅层宿主岩矿石替换标签并将 NeoForge 最低兼容版本放宽至 **`21.1.70+`**。

## 目录

| 路径 | 内容 |
| --- | --- |
| `src/` | 源码：核心地质气候水文侵蚀链（`terrain/`、`climate/`、`hydro/`、`erosion/`）、区块与生态适配（`worldgen/`）、地质锤与 HUD/成就（`item/`、`client/`、`advancement/`）、DH 兼容（`compat/dh/`）及双端配置 `WegenerConfig` |
| `docs/` | 现行文档：[SPEC](docs/SPEC.md)（第一性规范）、[PARAMETERS](docs/PARAMETERS.md)（参数登记）、[ARCHITECTURE](docs/ARCHITECTURE.md)、[STATUS](docs/STATUS.md)、[ROADMAP](docs/ROADMAP.md)、[ENGINEERING_DISCIPLINE](docs/ENGINEERING_DISCIPLINE.md)、`design/`、`decisions/` |
| `docs/history/` | 早期原型历史归档与过程截图，只读 |
| `gradle.properties` | 构建基准（Minecraft 1.21.1 / NeoForge 21.1.250 / Java 21 / Gradle 8.9），`mod_id=wegener` |

## 离线校验与构建

```powershell
# 在仓库根目录执行
.\gradlew.bat offlineCheck --offline
```

`offlineCheck` 串联执行 `build`、`determinismCheck`、`featureOrderCheck`、`w1Check`、`tectonicCheck`、`w2Check`、`w3Check`、`w4Check` 与 `w5Check` 等离线门禁；单独构建发版包可执行 `.\gradlew.bat jar --no-daemon`。
