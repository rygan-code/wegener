# 魏格纳（Wegener）—— 0.6.0（陆地山脉与海洋山脉更新）

基于地球物理与地貌成因链**从零重构**的 Minecraft 1.21.1（NeoForge）世界生成模组：
板块运动与漂移 → 共享地质与岩性场 → 大气降水行进与微气候群系 → 连续河湖/溪流/峡湾水文 → 侵蚀沉积、喀斯特与海底微地貌 → 构造三级成矿与原位落块 → Distant Horizons / DH Turbo 远景桥接。

模组默认覆盖原版 `minecraft:normal` 主世界预设（新建世界与服务端 `level-type=minecraft:normal` 即使用魏格纳生成），同时保留 `wegener:wegener` 向后兼容。

**当前状态与迭代记录只看 [docs/STATUS.md](docs/STATUS.md)。**

## 宣传预览（Showcase）

| | |
| --- | --- |
| ![魏格纳主页横幅](docs/promo/01_hero_banner.png) | ![地质锤与地热红杉生存探索](docs/promo/02_exploration_showcase.png) |
| ![板块构造与连续流域水系](docs/promo/03_tectonics_hydrology_map.png) | ![大气水汽行进与 13 大自定义群系](docs/promo/04_climate_biomes_map.png) |

![冰川峡湾高反差剖面与三级构造矿省](docs/promo/05_fjord_ores_showcase.png)

## 核心特性（0.6.0 陆地山脉与海洋山脉更新）

- **宏观板块、陆地山脉与高反差侵蚀地貌**：欧拉极板块镶嵌、陆-陆碰撞/俯冲/洋脊/裂谷/岛弧造山、非周期沉积岩层序、黄石型破火山口、干盐湖盐滩、高山冰斗、喀斯特峰林与封闭溶潭、冰川 ↔ 冰缘寒漠边界自然羽化、活火山无悬空遮挡熔岩流；`0.6.0` 新增三源地质驱动板内穹隆（远场挤压拱隆 + 古缝合带重活化核 + 动力地形上涌热穹，取代随机 `DOME_GRID`）、强分段多脊古缝合带残山与大陆洪泛玄武岩（大陆 LIP），引入双尺度 **`MountainFastScape`**（`2048×2048 @ 128m` 宏瓦片 + `512×512 @ 16m` 细瓦片隐式河流侵蚀与坡面扩散）协同 3A 谷底水文路由，并完成沙漠边缘 `ergDamp` 连续平滑过渡；内陆沉积盆地正堆积地貌与真海岸线解耦（含 DH 远景 LOD 同步），全局非崖壁坡度门限放宽至 **1.80 格/格**，冰川峡湾侧壁以截断山嘴突岩绝壁与雪槽破除单调斜坡；北方酸沼具备泥炭丘—积水潭微地貌与完整植被/结构生成。
- **海底构造起伏、3 大海洋群系与 4 组海底微地貌**：
  - **构造驱动海洋山脉与海底地形**：深海丘陵纹理、洋中脊张裂断块脊、陆架滩脊与陆坡海底峡谷、俯冲海沟壁（在常规渲染与 DH 远景 LOD 中同步保持海岸带与 `-56` 下限安全）；`0.6.0` 新增俯冲双弧增生楔、Uyeda–Kanamori 弧后边缘海、宽洋盆剥离微陆块与被动陆缘沉没微陆块/海岭、大洋压扭转换脊、热点/洋脊大火成岩省海台（含冰岛型洋脊火山台地），以及严格 4-连通海蚀洞/凹槽外海连通；
  - **3 个海洋群系与 14 种自定义群系**：`wegener:kelp_forest_ocean`（巨藻林海）、`wegener:hydrothermal_ridge_ocean`（洋中脊热液海）、`wegener:abyssal_trench_ocean`（深渊海沟）完备接管水下表层、生物刷怪、原版标签与海洋成就；`0.5.0` 新增第 14 种自定义群系 **`wegener:great_marsh`（大泽湿地）** 及水生植物 **`wegener:cattail`（香蒲）**、**`wegener:marsh_reed`（芦苇）**；
  - **新增 4 组海底微地貌**：下沉平顶海山（Guyot）、碳酸盐海洋蓝洞（Blue Hole）、海沟/陆坡深海冷泉与卤水池（Cold Seep + 冒泡气泡柱）、巨藻岩礁高柱林与洋脊玄武枕状熔岩裂隙脊。
- **全流域水文守恒与 0.5.0 统一水体**：Budyko 沿程流量守恒与完整 Manning 明渠连续性统一河流/小溪宽深与零逆流拓扑，次湿润平原与孤立半岛水系门槛对齐，入海口守恒分汊并消除急弯台阶与干支流交叉；`<63` 内陆盆地三态水文闭合（内流湖 / 干洼 / 满溢外流）与四类成因湖泊共用水量平衡；新增山麓冰川指状湖（`GlacialPiedmontLakes`）、山前泉眼绿洲/岩溶接触泉（`PiedmontSprings`）、海岸潟湖与河口浑浊羽流；独立**大泽湿地（`wegener:great_marsh`）**采用 `73×73` Barnes Priority-Flood 真实地形淹没，支持跨河/侧向/多入流终端绿洲三态拓扑、异源支流避让、锐角引排水汊道与无崖壁缓岸；全水层统一高海拔软上限（`ElevationCap`）并集成 `WegenerBiomeLocator` 定向 `/locate biome` 加速，搭配三维深层岩溶暗河与干燥溶洞体系。
- **生存勘探、指南手册与泥炭闭环**：
  - **地质锤（`wegener:geologist_hammer`）** & **魏格纳地质手册（`wegener:geology_handbook`）**：地质锤对齐**石镐**攻速/伤害，非魏格纳维度安全提示；右击采样触发粒子声效与动态适配宽度的右上角 HUD 勘探卡（含目标矿脉推荐 Y 层与药水图标避让）；32 页生存向双语群系地质手册（含高对比羊皮纸配色与群系勘探指南）仅限合成获取；
  - **黑暗厌氧泥炭腐殖（`wegener:peat_block`）**：泥巴或沾泥红树根在天光为 `0` 且不透天封闭水体旁、上方覆苔藓或泥炭时于约 10–15 分钟内缓慢转化为泥炭块（禁用骨粉催化）；
  - **完整配置界面、双语本地化与探索成就**：游戏内 NeoForge 原生配置界面（`wegener-common.toml` / `wegener-client.toml`）与完整简中/英文双语键，搭配覆盖全部 14 种自定义群系与水文地貌的探索成就体系（含大泽湿地、山麓指湖、山前清泉等新增成就）及 F3 物理气候/构造叠加。

## 目录

| 路径 | 内容 |
| --- | --- |
| `src/` | 源码：核心地质气候水文侵蚀链（`terrain/`、`climate/`、`hydro/`、`erosion/`）、区块与结构适配（`worldgen/`）、地质锤与 HUD/成就（`item/`、`client/`、`advancement/`）、DH 兼容（`compat/dh/`）及双端配置 `WegenerConfig` |
| `docs/` | 现行文档：[STATUS](docs/STATUS.md)（状态统领）、[SPEC](docs/SPEC.md)、[ARCHITECTURE](docs/ARCHITECTURE.md)、[ROADMAP](docs/ROADMAP.md)、[ENGINEERING_DISCIPLINE](docs/ENGINEERING_DISCIPLINE.md)、[PARAMETERS](docs/PARAMETERS.md)、`design/`、`decisions/` |
| `docs/history/` | 早期原型历史归档与过程截图，只读 |
| `gradle.properties` | 构建基准（Minecraft 1.21.1 / NeoForge 21.1.250 / Java 21 / Gradle 8.9），`mod_id=wegener` |

## 离线校验与构建

```powershell
# 在仓库根目录执行
.\gradlew.bat offlineCheck --offline
```

`offlineCheck` 串联执行 `build`、`determinismCheck`、`featureOrderCheck`、`w1Check`、`tectonicCheck`、`w2Check`、`w3Check`、`w4Check` 与 `w5Check` 共 9 项离线门禁。
