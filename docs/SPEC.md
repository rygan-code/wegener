# 魏格纳（Wegener）地形生成规范

> **2026-10-21 魏格纳适用边界（决策[0026](decisions/0026-from-scratch-rebuild.md)）。** 本规范的原则（P1–P9）、尺度（§2–3）与验收口径继续作为魏格纳从零重构的规范统领。但 §8 的阶段状态标记（✅ 冻结、90% 等）与门禁断言数是早期原型代码的验收记录，对本项目一律视为未实现、需随新代码重新验收；§5 中已被 2026-10-13 注记退役的旧精确水文模型正文仅作历史，水文模型与验收规则由魏格纳从零设计（决策[0028](decisions/0028-first-principles-design.md)），0002–0024 仅作参考；文中 `../preview/`、`../research/` 链接指早期原型实验证据归档（断链约定见 [STATUS.md](STATUS.md)）。

> **2026-10-17 预算与验收口径更正（不改物理／门限）。** generated backend/index的8M、用户50M隔离账及SRA1数学组件8M分别适用，不能混成全管线或chunk门槛。SRA1-DIR已批准的唯一最优／精确证书是隔离候选合同，尚非新R4生产验收的通用前提；本轮没有删除它或把未解析改为通过。旧P4组件通过保留，完整新版R4／Minecraft仍未验收；新选解与性能标准仅待审方案。见[预算与证明层审查](../preview/budget-proof-policy-audit-20261017/REPORT.md)。

> **2026-10-13 当前水文裁定：改用 Streams 风格生成模型。** 用户明确授权固定湖掩膜/平滑岸线、基础排水图累积及规则湖河水面，生产默认接线已切至 GeneratedHydrologyService（尚待新版完整验收）。活动模型定义与预算口径见 [MODEL.md](../preview/rule-based-hydrology-migration-20261013/MODEL.md)。本页后文关于精确湿面积、最低稳定水位、联合水头/容量证书及禁止规则水面的旧要求仅描述退役水文模型；不再作为新生成模型的验收门禁。P5显式失败、P6身份、D5不放宽断言、不改旧夹具、原预算及R1–R3冻结继续有效。旧模型通过/失败记录不改写，新模型不冒充旧物理证书通过。


**版本**：v3.2  
**日期**：2026-10-10  
**状态**：生产规范  
**基线**：R1-R3 冻结；2026-10-11批准邻接顺序及版本身份的有界例外；R4 部分完成，R5-R7 待定  

> 本文档定义 **魏格纳（Wegener）的验收标准**。实现状态见 [IMPLEMENTATION.md](history/IMPLEMENTATION.md)，开发计划见 [ROADMAP.md](history/ROADMAP.md)。

---

## 0. 定位

**目标**：在 Minecraft 框架下做一个遵循地球动力学因果链的地形生成器，在统一空间尺度压缩下兼顾地质第一性原理、可复现性与 Minecraft 游玩可读性。

**最高设计准则**：**地质第一性原理优先**——地形组织、相对尺度比与地貌主导权必须由板块运动、地壳增厚与岩浆/能量通量守恒决定。  
**基准**：Minecraft 原生参数（海平面 63、建造上限 512、原版海洋深度）  
**有界折中**：仅允许因①全局均匀尺度压缩、②Minecraft 方块高度/斜率可读性边界、③单列 O(1) 非迭代性能预算（P8）对物理细节作有限近似；禁止以"视觉/局部游戏性"为由破坏因果链或打补偿性补丁，所有折中须记录在 [PARAMETERS.md](PARAMETERS.md) 并经评审确认。当前已批准显式登记的有界折中：
1. **海洋垂向有界压缩（Wave 1）**：受 MC `min_y = -64 / MIN_HEIGHT = -56` 世界底限约束，水下 Airy 均衡灵敏度采用有界海洋标度 `GAMMA_SEA = 24.2 格/km`，将真实 `-4 km` 深海映射至 `y ≈ -40`、洋中脊脊轴 `y ≈ +12`、海沟最低 `-56`。
2. **次网格微水体参数化（Wave 3）**：对低于 16m DEM 分辨率的 4–12 格微洼地/山麓泉保留受浅层潜水面 $H_{\text{wt}}$ 与沉积层强门控的次网格参数化。
3. **深部干洞玩法保留（Wave 4A）**：浅层潜水面仅控制地表湿地、泉眼与浅层水体，不对 `y < 63` 深部常规探洞层实施全饱和淹水；在 `DeepCavernsPlanner` 中将非碳酸盐深暗洞室（`isDeepCheese`）与常规干通道（`spag`/`nood`）按玩法节奏保留，同时严格分离碳酸盐溶蚀腔（`isCarbCheese`）与难溶碎屑岩层间小腔（`isSedCheese`），恢复真实地质空腔分异（`湿润喀斯特 > 干旱灰岩 > 碎屑岩 > 结晶盾地`）且深部熔岩仅限真实活动岩浆带（`Geology.activeMagmaScore >= 0.25`）。
4. **陆壳痕量背景矿防软锁（Wave 4C）**：彻底删除跨岩性背景煤 `ore_coal_continental_bg`（煤严格归属生物成因沉积盆地/浅层泥炭，且木炭可彻底防软锁）；铁/铜/红石/青金石/金五类保留极低丰度陆壳痕量背景脉（`continental_bg`，压低至主矿带约 `3%–8%`，其中铁 `count=3`、铜 `count=2`、红石深部 `count=1`、青金石 `rarity=2`、金 `rarity=3`），以消除非热液/单一岩省早期生存软锁，同时保持主成矿带 `>10×` 绝对主导权。
5. **无迭代解析 Stommel–Sverdrup–f/H 二维流函数（Wave 2）**：在统一 `GAUSS1024_N = 21` 行星高斯网格（`landSmoothPlanetary` / `elevSmoothPlanetary` / `depthSmoothPlanetary`）上以 `12` 步展缩洋盆探针（`STOMMEL_OFFS = {1,2,3,4,6,8,11,14,18,23,28,34}`、`STOMMEL_DS`，覆盖 `17408` 格跨洋盆尺度）与倾斜 `rossbyShift512` 构筑解析 Stommel 西边界强化流函数 $\psi(x, z)$（`PSI_SCALE = 11.5`，耦合正压地形位涡 $f/H$ 约束 `topoPv ∈ [-0.055, 0.040]` 与拓宽副极地环流 `psiCurl` `0.69 / σ=0.18 / -0.78`），中心差分导出严格离散无散速度场，配合 `14` 步（`CUR_DT = 0.95`、`CUR_TAU = 5.5`、RK2 流速上限 `1.8`）半拉格朗日海表温度平流、5 点各向同性中尺度涡动扩散 `advectOceanDeltaTSmooth` 及 `elevSmoothPlanetary` 地形与陆面摩擦衰减（平缓平原保留 `0.15` 海岸衰减），替代全球正压涡度 PDE 迭代求解，保证 $O(1)$ 延迟（SPEC `P8`）。
6. **球面等面积极帽、Rossby 行星波与双季谐波 EBM–Smith–Barstad 轨线（Wave 2 / 0.10.0）**：以 `LAT_PERIOD = 16000`、`LAT_SPHERE_WEIGHT = 0.75` 与 $C^1$ Hermite 极帽映射（`LAT_CAP_L0 = 0.83`）对齐球面等面积物理纬度；耦合统一行星高斯场海陆热力对比与 Charney–Eliassen PV 地形背风槽构成的零直流 Rossby 行星波 `rossbyShift512`、24 节气 Legendre 谐波 EBM、700 hPa 高空水汽引导、Rodwell–Hoskins 非对称副高 `subHighAsym`、夏/冬双季至多 48 步闭合 Clausius–Clapeyron + Smith–Barstad (2004) 两阶段水汽→云水→降水平流沉降 ODE（`CC_CLOUD_FALL_RATE = 0.52`, 单步地形凝结湿绝热封顶 `0.72·q`, 单位积分严格质量守恒，消除 256 m 单格 δ 尖峰与非物理迎背风骤崖并自然形成平滑翻脊雨幕）及质量守恒冷却凝结（`pCool = 0.32`），替代逐日全球大气环流模式（GCM）时间步进（SPEC `P8`）。
7. **统一傅–布迪科水平衡、Exner 卸载与双尺度 LGM 冰通量（Wave 3B–3C）**：在 `MacroHydro`（512m 格网）与 `MountainFastScape`（Stage-1 `2048m/128m` + Stage-2 `512m/16m`）中以单遍 Fu–Budyko 产流、世界坐标自由蜿蜒/Exner 沉积卸载、`cirqueHeadsInTile`/`macroIceTerminusAt` 拓扑定址及大陆冰盖穹隆自抬升参数化（`Ponds` `+96` 格 ≈ `2.11 km` 等效更新世冰盖反馈）耦合峡湾/冰斗/山麓湖/冰原湖/冰川溪，替代三维全斯托克斯冰动力学迭代与多步瞬态耦合（SPEC `P8`）。
8. **自然泛滥平原潜水面 $H_{\text{wt}}$ 与 Stage 4.5 起伏前统刻蚀收敛（Wave 3C）**：`GreatMarshes` 采用 14m 阶梯 Barnes Priority-Flood 浅潜水面闭环替代全流域非恒定浅水波迭代，严格封顶冲积尺度微整形（`MAX_SLOUGH_CUT = 2.2`、`MAX_LEVEE_LIFT = 1.2`、`SPILL_MARGIN = 0.28`，禁止人工深坑与人工围堰）；并将 `Oxbows` / `SaltPlayas` / `GlacialCirques` / `PiedmontSprings` 统一前移至 `withRelief` 前已缓存 `baseFinal` 段及 `WaterMask` 单遍掩膜（SPEC `P8`、`D5` 局部坐标重锚）。
9. **地下各岩省连续圆石供给层（Wave 4A）**：受原版合成/冶炼与 `verifyProvinceRocks >= 25%` 生存边界约束，六大岩省地下均保留 `≥28–38%` 标准 `minecraft:stone` 供给，但取消 4×4×4 随机散点，统一以连续致密灰岩/粉砂岩/杂砂岩夹层、中性流席或克拉通变质围岩隔挡的形式成层/成带展布。
10. **无迭代解析 CERC 海岸动力学与浅水/海冰波能近似（Wave 4B）**：以单列 32m 缓存上的 3 射线×4 步距风区探针（含浅水大陆架逐段底摩耗累乘衰减与极地海冰覆盖阻尼）、双季 2D 风场整流波能、单步静态 CERC 沿岸输沙项 $Q_l \propto 2\max(0,\text{onshore})\cdot\text{alongshore}$ + 2D 无散洋流切向分量、Escoffier 潮棱柱/河口外泄口门、出海火山岛迎风海蚀-波浪绕射-背风黑砂沙嘴质量守恒参数化及 48m 湾口锚定 O'Brien 潮棱柱分汊潮沟树，替代多步瞬态波浪折射-岸线/潮沟演进 PDE 求解（SPEC `P8`）。
11. **闭合湖盆 P8 安全封顶与排干门槛记忆化下切（Wave 4D）**：废除阻碍真实山地/干旱内流盆地水量平衡求解的固定小格数截断（原 `LAKE_EXO_MAX=2 / LAKE_ENDO_MAX=4 / LAKE_RIFT_CAND_MAX=8 / LAKE_AREA_K`），改由统一 Fu–Budyko 水量平衡求解成湖、退缩咸水内流湖与干盆；仅保留 O(1) 内存与单列延迟安全上限 `LAKE_P8_SAFETY_CAP = 48`（512m 格，30×30 km 实测最大真实盆地 ≤ 24 格）与 64m 细网格包围盒守卫 `32_768` 节点（SPEC `P8`），并对排干/非湖洼地以纯地形顺序无关记忆化 `breachedUpstreamFloor` 顺沿下游门槛下切，防止悬空干河。
12. **单向前向大湖/超级大河局地微气候层（Wave 4E）**：在 Stage 3 `MacroHydro` 完成后的群系与局地微气候层（`MacroClimate.classifyInternal`）叠加大型湿湖（`≥ 2` 粗格）近岸 `0–400` 格热容调温（`Δamp ≤ -4.0°C`）、沿双季盛行风向 `150–840` 格的下风向湖泊效应水汽羽流/雪带（`ΔP ≤ +0.16`，含离岸 `~100` 格凝结滞后以保护紧岸卤水盐滩）及超级大河冲积廊道按河宽缩放的地下水增湿；该微气候层为单向前向反馈，不回灌 Stage 2 降水重算水文面积，以严格守住 `O(1)` 非迭代与无循环依赖预算（SPEC `P8`）。
13. **湖岸 16m 等势线泛洪、外晕微缝封口、湖口顺平出流与单侧基岩分水岭保护（Wave 4G / 0.9.0+）**：废除 Wave 4F 最高 +8 格的 `LakeShore` 湖岸人造堤坝，在河流/三角洲读取湖泊水位前以 `±2` 粗 64m 格（128m）岸带单遍惰性 16m Barnes Priority-Flood 校验真外泄隘口（上限 `262_144` 节点守卫，必要时先行下调 `eqLevel` 或排干假湖），并按需构建 `coveredCoarseKeys` 3×3 可见晕内的 P6 序无关 16m 连通湿掩膜（`FINE16_LEVEL_MIN = 0.04`）与 2-pass Chamfer 外延距离场（`distOut16`/`distOut64`），使湖岸紧贴真实 `bed == L` 等高线；对所有外流湿湖出湖河段（`Piece.inIsSpillLake`），将落入源湖湿域的横断面探针按湖面 `L` 托底、在离岸 24 格内平滑引入干岸下切余量并将降坡起点锚定到真实离湖岸线 `lakeExitT`（保持下游 `fallT` 瀑布物理位置不变），彻底消除出湖口未离湖先跌水的斜向水墙与南岸垫墙；在 `RiverCarver` 中以 `protectLakeDivideFromLowRiver` 禁止邻近低水位河谷宽谷坡横向削穿高位湖泊天然分水岭（沿 16m 外延距离场按 ~33° 岩坡平稳降向低河、严格退让低河主槽，并以反畸变中线距离 `sideW = 1 - sstep01((dLake - dLakeRiv) / max(2, 0.65·ww))` 严格限幅于临湖侧与垂直贴岸侧，杜绝背湖对岸凭空抬脊；同步在 `shoreLevel` 中阻止 `s < 0.999` 外晕越过 `preH >= L` 原始干分水岭），仅在 16m 岸环最外晕微缝（`s ∈ (0.005, 0.10)`）保留 `<= 1.0` 格防漏封口（让行河口）以守住方块级不漏水与单列 $O(1)$ 延迟（SPEC `P8`）。
14. **侵蚀地貌水平可读性下限、统一前向河流微气候与原版体验淡水鱼（Wave 4H / 0.7.0）**：在严格保持差异剥蚀全净负向（`<= 0`）与地质因果链的前提下，受 MC 方块网格与步行视角可读性边界约束（第 2 类有界折中），为孤立残丘/桌山石柱/喀斯特峰林/岛山子丘设定水平尺度可读性下限（`BUTTE_CELL = 176`、`rB = 22..42`、恶地残柱 `wl = 84`、`KARST_TOWER_WL = 92`、岛山 `sr >= 28`），避免窄柱在 1 格体素上碎裂为杂点；河流冲积廊道地下水增湿（`18..96` 格 × 低阶地高差门控 `h - riverLv <= 6..12`）与柔和热容缓冲（`Δamp <= -1.8°C`）归入只读前向 `MacroClimate.localClimateAt`（供群系/HUD/植被共用，严禁回流 Stage-2/3 水文，SPEC `P8`）；河湖水生生物采用原版 MC 体验（方案 B），在非咸水河湖/大泽按温度分带生成鲑鱼/鳕鱼/热带鱼/鱿鱼并放宽 `y > 63` 高海拔水深至 `>= 2` 格（海豚/河豚严限海洋，盐滩无鱼）。
15. **世界对齐格网混合插值、512m 气候对齐与 DH 分阶降采样（0.9.0 性能大重构）**：受单列 $O(1)$ 确定性性能预算约束（第 3 类有界折中，SPEC `P6`/`P8`），在火山 AABB 之外对 `MacroTerrain.height`/`heightMacro` 整数格采用世界对齐 4×4 双线性插值（火山锥/破火山口/海山内 100% 精确 1m 求解；外围 `heightMacro` 误差 `<= 0.0058` 格、`height` 内陆误差 `<= 0.034` 格）、对 `MacroClimate.topoAndSlopeInto` 采用 16m 世界格网缓存、将 `MountainFastScape` Stage-1 上游气候/冰通量采样对齐至原生 512m 格网（`8×8` 双线性填充至 256m），并为 Distant Horizons 远距 LOD（`detail 2..6` 走 Stage-1 128m，`detail >= 7` 走 O(1) 宏观高程）实行严格缓存隔离（严禁写入 `ChunkAnalyticsCache` 与 `MacroErosion.colsInt`）；全部采样严格世界坐标对齐，保持 100% P6 区块序无关与跨运行确定性。
16. **无迭代解析潜水面与深部干洞隔水层封顶（`MacroGroundwater`）**：采用 Haitjema & Mitchell-Bruker (2005) + Dupuit–Forchheimer 稳态解析潜水面场 `MacroGroundwater` 替代三维地下水渗流 PDE 迭代求解，严格分层保持无环 DAG 与 $O(1)$ 延迟（SPEC `P6`/`P8`）：Stage-1 纯宏观入口 `sampleMacroInto` / `macroBaseflowFraction` 仅消费宏观地形、地质渗透率与 Fu–Budyko 气候净补给，驱动 `ChannelNetwork` 河源基流份额；完整入口 `sampleInto` 叠加海平面、常流河与 16m 湿湖 Dirichlet 水头锚点输出潜水面标高 $H_{\text{wt}}$ 与埋深 `DTW = hSurf - H_wt`，统一驱动 `SWAMP` / `BOREAL_BOG` 湿地分带、`WegenerTreeEcology` 潜水绿洲及 `CavernFieldPlanner.evalAquifer` 封闭含水层水头上限。显式登记**深部干洞隔水层有界折中**（衔接第 ③ 项与 `AGENTS.md` 规则 2）：`MacroGroundwater` 仅将 `CavernFieldPlanner.evalAquifer` 封闭含水层腔体水位封顶在 `<= H_wt`（干旱高地潜水面深埋时自动抑制虚假浅水泡），完整保留 `ACT_SEAL` 隔水层包封与普通地下干洞探洞玩法，绝不提高地下含水层密度，也不淹没开放干洞。
17. **高山 Stage-2 耦合溪流追踪与 512m/16m 汇流网格衔接（`MountainFastScape` / `Creeks` / `HydroSolver`）**：在 `HydroSolver.flowPair` 中实施无海拔硬阈值的陆上地形凸度律（强辐射发散内陆凸峰 `inMask == 0 && hDn >= SEA && landNb >= 5` 且纯陆上邻域平均凸度 $\kappa_{\text{land}} = h - \bar{h}_{\text{nb,land}} \ge 26$ 格不直接起宽干流，平缓低地、海岸岬角陡岸、缓坡鞍部与宽平高原保留 512m 亚格起河能力）与现代冰川平衡线（ELA）液固相变质量守恒分流（积累区 `modBalMm > 0` 锁定为现代冰通量 `qIceMod` 下输，在净积累显著、固相占主导且无上游液态来水 `modBalMm >= 200 && qAccIce >= 0.5·qLocal && qIn <= qLocalLiq` 的冰川封盖区阻断液态起河，越过 ELA 后于消融带完整融出并构造冰舌拱门河源；`MacroHydro.Piece` 对无上游河段的山谷河源通过 `HydroSolver.maxUpstreamIceFlux` 继承上游凸峰/冰盖的更新世 LGM 冰通量，保持峡湾 U 谷不截断），取代硬海拔阈值或高源头截断补丁；由于 `MacroHydro` 为 512m 粗格水网而次级山谷由 Stage-2 16m `MountainFastScape` 雕琢，受单列 $O(1)$ 性能预算与 `5×5` 单元查询窗约束（第 ③ 类有界折中，SPEC `P8`），`Creeks.dirSurf` 经 `MountainFastScape.applyCreekGuideBase` 在平原低丘（`hMacro <= 160`）保持纯 Stage-1 零开销、高山（`hMacro >= 190`）100% 沿 Stage-2 16m 谷底追踪（`160–190` 间 $C^1$ 过渡），使分水岭峰坡产流沿真实 16m 山谷下汇至山谷干流河源。
18. **双尺度海岸分工、全域统一 `5×5` 小溪窗口、干河床纯物理重构、山谷水潭与海蚀崖河口统一（`HydroSolver` / `Creeks` / `Ponds` / `CoastalDynamics` / `MountainFastScape`）**：彻底废除五处非物理工程补丁（`isSuppressedMinorMouth` 1.15 km 欧氏距离互杀、`mouthRunoffScale` 局部产流归一补丁与 `isConvergingMultiBranchMouth` 启发式分支计数、`Creeks.keepProb` 随机哈希删溪、`P_MIN = 0.28` 硬截断悬崖及 `borealSurplus` 补丁、`aridWashZone` 硬切气候阶跃与 `Math.max(q, qFlash)` 基流混算），仅显式登记四条诚实的 `P8` 有界边界：① **512m / 24m 粗细尺度海岸分工**：`HydroSolver.flowPair` 单遍精确累积真实 D8 集水格数 `aCells`、最长地形径流链长 `chainLen` 与流域源头最高海拔 `headMaxH`，并将 `ridgePeak` 严格限定于无上游汇水的真发散山峰格（`inMask == 0 && h > SEA + 25`），消除低谷多格汇流河口误杀；`512 m` 宏观海岸河网严格承接 `mouthH >= 265` 海崖飞瀑、活跃常流河链 `upD >= 2 && qMouth >= SHORT_COAST_Q`（`≥ 1.54 km`）或真多格流域 `lenMouth >= 3 && aMouth >= 3 && qMouth >= 5.0`（且高起伏山地 `relief >= 100 m` 或 `aMouth >= 4 && qMouth >= SHORT_STUB_Q`），亚格近岸坡面（`len <= 2`, `≤ 724 m < 864 m`）无论降水量高低一律下放 `24 m` 细格小溪排海（消除海岛/山地无河真空带的同时杜绝多雨海岸短梳齿）；同步修正 `MeanderEngine` 干盐湖入口 `p2` 端幅收零防止平行干沟交叉；② **全域 `5×5` 小溪窗口、`3×3` 并流 DAG 与深谷/海崖无死角追踪**：平原与缓丘使用 `MAX_STEPS = 36`（`864 m`，`TRACE_BOUND = 996`），山地斜坡带在严守 `bound5x5 + SAFE_5X5_PAD = 127` 不越出 `5×5` 窗前提下使用 `MTN_MAX_STEPS = 42`（`1008 m`，`MTN_TRACE_BOUND = 1120`，与 `OUT_STEPS = 42` 同级安全内边距；`nearCreek`/`tribCum` 对齐 4-着色 `rank` 严格成立的 8 邻域 `3×3` DAG 避免跨格马步级联远端 FastScape 宏瓦片）；山地深切 V 谷改用 `16m` 对齐 `±16 m` 对称中心差分、按局地坡度削弱粗格 `cdir` 横向拉扯、将追踪期切深严格对齐 Stage-2 终验 `cutMax = cutLim = 12.0`（杜绝强穿山梁与僵尸溪连坐）、48/96/160m 三圈最低垭口溢流并阻断 `cdir` 盲爬高壁；起溪由连续无截断 Fu–Budyko 有效径流 `rawR` 的 $C^1$ Montgomery–Dietrich 曲线平滑驱动，入海门控由物理最小集水冲刷长度 `seaMinDist(R_eff, slope) ∈ [168, 432] m` 裁决；`MountainFastScape.guardedDissectedHeight` 以 $C^1$ 严格单调双曲渐近软底（`floorAsym = SEA + 0.5`, `anchor = min(preBaseH, SEA + 0.8)`，对 `>=63.8` 低地大泽零扰动且永不下溢归零）取代硬 `63.8` 截断铁板；`CoastalDynamics` 新增无环 `seaCliffRetreatInto` / `seaCliffEffectiveGround` / `seaCliffWaterfallGate` 并令 `erCrkMask` 在退蚀波切台（`dEff <= -2.0`）平滑归 `1.0`，统一大小河溪在活动海蚀崖处的瀑布（`>=70.5`）与平滑下切（`<70.5`）判据，根除海中悬空水渠（`W4ErosionGate` 门禁 ⑪ 4 种子 0 违例）；③ **山谷凹盆小水潭（`Ponds.GEN_VALLEY_POOL`）**：在 `Ponds` 新增第 7 类地质水文成因 `GEN_VALLEY_POOL(6)`（严格限定真丘陵/山地凹谷 `mtn >= 10`, `r ∈ [4.2, 14.0]`, `hc <= rimAvg + 0.05`；高海拔边界按古冰川物质平衡 `lgmGlacierMassBalance` 分流——冰川高山于 `185..230` 退让给冰斗湖，暖湿无冰川高山平滑放宽至 `~255` 且严守凹谷底校验），按 Budyko 水量平衡自然分异为湿润串珠潭（`pOut <= 0.90`，支持 `r >= 5.5` 汇入与 `r >= 7.0` 承溪）与半干旱终端渗流潭，配套鹅卵石/基岩/苔藓山谷潭岸；④ **干河床纯物理成因与暴洪行洪带 O(1) 形态近似**：干河床严格由 `!perennial && !peak && dir >= 0 && qFlash >= WASH_Q` 产生（零湿润假干床），在非湖/非大泽缓坡洪积扇与微谷解锁零随机偏移的真实地形低点吸附（`centerH - bestH > 0.6`）与 1D 谷底 DP（`lw < 0.992`），在起伏 `< 1 m` 的纯平盆底以 Leopold–Wolman 暴洪满岸行洪带宽度 `W_bf = 4.2 + 2.0√q` 驱动温和干谷摆动（振幅系数 `0.72`，蜿蜒度 `~1.12–1.25`，不生湿润 Ω 牛轭湖；`MeanderEngine.washPlanformWidth`/`planformLatScale` 唯一同源）。同步修复 `MicroReliefAndDunes.orientedDuneWave` 顺风向相位压缩（改横向脊弯 + `λ = 160` 格严守干石英沙 `32°–34°` 安息角）与 `GreatMarshes` 临更低排泄河道的 Dupuit–Forchheimer 潜水面降水头闭合（`carve`/`water` 同源保留天然河堤、零悬水漏口），并实施全链路零画质折中加载提速（`AlluvialDeposit` 线程局部缓存+无损包络预筛、`ChunkAnalytics.surfaceZoneMap` 跨阶段复用、`MacroClimate.shore` 缓存复用、`CoastalDynamics` 128m 深陆/深海早退、`Ponds.siteLevel` 地形前置重排、`GlacialPiedmontLakes` 纯宏观双遍预筛、`MountainFastScape` 零分配原语地层数组与 C2 步进拆解）。
19. **温带红杉林生态过渡带与纯运行时 24 节气四季系统（v1.0.1 / v1.1.0）**：① **温带红杉林三段式过渡带**：在 `WegenerTreeEcology` 中以同源 `MacroClimate.biomeClimateAt` 生物气候李比希最小因子适宜度与 8 点林内风蔽采样联合调制红杉巨木占比、树高、板根与冠幅，并在外缘无缝混交纯原版伴生乔木（云杉/橡/深色橡/白桦）与邻接森林外侧 `≤26` 格先锋年轻红杉，同步对齐 DH 远景冠高；② **纯运行时 24 节气四季系统（`core` 零同步注册表）**：建立在 `MacroClimate` EBM 振幅与双季降水场上，经 `WegenerSeasonMath` 解析导出南北半球反季、海陆热力相位滞后（`27.6°–55.9°`）与瞬时温湿；世界生成（`WorldGenRegion`）严格加锁保持 100% P6 静态永雪基线不变，运行期通过不同步区块附件 `last_climate_term` 按每 tick 48 列限额分帧双向同步薄雪与自然水体表层冰（永久冰川/永雪线/地热温泉/陆地装饰冰块与照明建筑豁免），客户端按半节气步进刷新物理分带草木色彩并辅以克制冬雾（柔化 DH 静态远景交界）与秋季飘叶微粒子，露天作物/树苗按耐寒/温带/喜热三组温和调速（绝不枯死、骨粉可用、透光玻璃顶 + 光照 `≥10` 等效 `+18°C` 温室）。

---

## 1. 原则（P1-P9）

| 编号 | 原则 | 判定方式 |
|------|------|---------|
| **P1** | 成因链与通量完备 | 每个地貌能写出"构造 → 地壳/流变 → 均衡/通量 → 高程 → 地表过程"，且无物理上反客为主的倍率越权 |
| **P2** | 参数登记制 | 所有常量在 PARAMETERS.md 登记，含来源类别 |
| **P3** | 单一地形真相 | 一列只有一个高程来源，无并行路径 |
| **P4** | 均匀压缩与有界折中 | 全局均匀压缩（12000 格极距）、MC 方块网格边界与 P8 之外不得扭曲相对地质尺度 |
| **P5** | 失败显式 | 未解析/超预算不补造，失败带级别 |
| **P6** | 身份可复现 | 种子 + 版本 + 参数进入身份串 |
| **P7** | 无装饰层与补偿补丁 | 禁止"为了看起来像"或掩盖上游动力学缺陷的补偿性高度场/倍率强拉 |
| **P8** | 无迭代 | 禁止"迭代到收敛"的求解 |
| **P9** | 平台行为验证 | Minecraft 行为假设必须有源码证据 |

### P2：参数登记制

每个影响地形的常量必须在 PARAMETERS.md 登记：`名称 | 含义 | 单位 | 取值范围 | 默认值 | 来源类别 | 验收项`

**来源类别**（四选一）：
- `原版对照`：Minecraft 原版数值（如海平面 63）
- `用户指定`：用户明确要求（如陆地占比 35-45%）
- `地理常识范围`：地理/地质量级区间（决定比例，不要求精确）
- `原型标定`：通过测试确定，**必须附标定日志路径**

### P6：跨运行身份一致

邻接参与归并、选路时，遍历顺序必须由已声明节点/区域编号决定；不得依赖JVM不可变集合的启动盐。节点和区域邻接按编号严格升序并保持只读。会改变既有地形输出的确定性修复必须更新源身份，防止缓存或存档审计混用不同实现。此确定性修复由用户于2026-10-11批准，公式、物理参数、预算及验收门槛保持原口径。

### P8：无迭代

**禁止**：`while (!converged)`、容差驱动的轮数、需要发布"未收敛"状态

**允许**：
- 拓扑序单遍传递（一遍即精确解）
- 单变量单调函数的固定步数求逆（二分查找，步数 = ⌈log₂(knots)⌉）
- 声明因果方向的单次前馈
- 固定完整几何的有限高程事件扫描：每段直接求仿射根，从干态选择最低稳定解（2026-10-10 用户批准）

**区别**：固定步数求逆和几何事件扫描由已声明图规模/knots 上界约束，不发布未收敛结果。固定 12 轮并不自动获得豁免：若依赖容差冻结更新，或要求收敛后才接受结果，仍属于禁止的反馈求解。守恒差额是账本审计，区别于收敛残差。

---

## 2. 尺度与坐标系

### 2.1 水平尺度

```
POLAR_SPAN_BLOCKS = 12000      // 南极到北极
完整纬度周期 = 24000            // 南 → 北 → 南
等效压缩 ≈ 1 格 ≈ 1.67 km
```

纬度温度：`T(z) = 1 - 2 * |cos(2π * z / 24000)|`（赤道 1，两极 -1）

### 2.2 垂直尺度

```
海平面 = 63（原版）
地形生成上限 = 380
建造上限 = 512（排他）
世界下限 = -64
世界顶 = 511              # 0066：维度类型 wegener:overworld_tall（min_y=-64 / height=576）
地形最低点 = -56          # 0066：-64 底 + 8 格基岩带余量
```

> **0066 垂直预算裁定**：地形只能落在世界可承载带内——越界部分不是"更高更深"而是不存在（低于世界底 = 整列水、无基岩；高于世界顶 = 被截平）。原实现用的是 384 高的香草维度，380/512 无法成立；现改为自定义维度类型 `wegener:overworld_tall`（height=576，建造上限 512 排他），**本表数值原样落实**，见[决策0066](decisions/0066-review-fix-round.md)。

**垂直相对水平是刻意夸张的**：横向压缩保证"12000 格走完一个地球"，纵向保持山脉可读、河流有落差。

---

## 3. 验收基准

### 3.1 全局指标

| 量 | 目标值 | 来源 |
|---|---|---|
| 海平面 | 63 | 原版对照 |
| 陆地占比 | **35-45%** | 用户指定 |
| 地形上限 | 380 | 用户指定 |

### 3.2 海洋地貌

| 地貌 | 目标 Y | 来源 |
|------|--------|------|
| 大陆架 | 56-62 | 原版对照 |
| 深海平原 | **-42..-36**（0066 `overworld_tall` 海洋垂向有界压缩） | 原版对照 / 有界折中① |
| 洋中脊 | +8..+16 | 地理常识 |
| 海沟 | -56..-32 | 地理常识 / 0066 世界底限余量 |

**要求**：深海平原占海洋面积大部分（原版海洋以平坦深海为主）

### 3.3 陆地地貌

| 地貌 | 目标 Y | 来源 |
|------|--------|------|
| 海滩 | 63-66 | 原版对照 |
| 平原/低地 | 66-80 | 用户指定 |
| 丘陵 | 80-100 | 用户指定 |
| 山地 | 100-200 | 用户指定 |
| 高峰 | 200-380 | 用户指定 |

**要求**：陆地高度分布以平原/低地为主，山地与高峰为少数

### 3.4 气候

```
纬度坐标 = 半波 8000 格（周期 16000），球面等面积 + C1 Hermite 极帽映射 geoLat01(LAT_SPHERE_WEIGHT=0.75, LAT_CAP_L0=0.83)
温度：24节气轨道辐射 EBM + Rossby 行星波调制 + 海陆热容季节幅 + 湿干递减率 + 高原显热 + 背风焚风（P3 单一温度真相）
雪线与冰川：夏/冬双季解析 PDD 物质平衡（降雪累积 − 正积温融化，统一现代与 LGM 冰川/峡湾/雪线）
风场与降水：地转–Ekman 气压风 + 700 hPa 高空水汽引导 + 准定常 Rossby 行星波（260 hPa 尺度）+ 大陆热力季风 + Rodwell–Hoskins 非对称副高 + Clausius–Clapeyron 水汽平流–凝结 ODE（含冷却凝结 pCool=0.32）+ Fu–Budyko 干燥度
洋流与海洋：统一行星高斯网格（`GAUSS1024_N=21` `landSmoothPlanetary`/`elevSmoothPlanetary`/`depthSmoothPlanetary`）无散 Stommel–Sverdrup–f/H 流函数 ψ(x,z)（`PSI_SCALE=11.5`, 12 步 `STOMMEL_OFFS`, `topoPv ∈ [-0.055, 0.040]`, 拓宽副极地环流 `psiCurl`）+ Ekman 离岸上升流 + `14` 步（`CUR_DT=0.95, CUR_TAU=5.5`）RK2 SST 平流 + 5 点涡动扩散 `advectOceanDeltaTSmooth`；深海沟群系 `ABYSSAL_TRENCH_OCEAN` 纯由俯冲权重与深海地形门控（`trenchW>=0.22 && h<-34.0`）
局部小气候、水文与定位器：`Relief.climateMesoAt` 剥离 λ=35 冰碛/λ=28,64 平原微波/沙丘/冻胀丘；坡向辐射按 ebmSabs 调制；大气双季降水与土壤水分解耦（glacierBalMm 仅读大气降水，土壤偏移按 smooth01(baseP/0.25) 缩放）；平地寒/极带仅由 glacierBalMm、tSummer、tWinter、Φ 与宏观坡度驱动；水文对齐（`Creeks.OUT_STEPS=42`/`lakeBaseQ()`、`Discharge.THALWEG_MULT=1.54`、`MacroHydro.STEEP_HIGHLAND_MOUTH_H=120.0`、`Ponds.nearWithin`、`WegenerBiomeLocator.locateAlpine`）
```

---

## 4. 地理规律（组织地形）

### 4.0 第一性声明

> **板块状态（运动、地壳、年龄与力学耦合）是第一性的；所有地貌都是它的函数，不许跳级，更不许用补偿性倍率替代动力学机制。**

地形链：`板块几何 → 边界运动学/流变学 → 物理地壳增厚（ΔT）/岩浆通量 → Airy 均衡高程 → 地表过程 → 最终列`

- **构造与海陆解耦**：归一化参数 `crust ∈ [0, 1]` 专职海陆掩膜与陆架几何，不再充当地壳物理厚度上限；无截断物理增厚 $\Delta T$ 经 Airy 均衡转化为山系脊峰与高原根基。
- **造山主导权与通量守恒**：临界楔碰撞与俯冲缩短主导大陆山系主体；弧火山与板内热点的触发频率、空间空区（如平板俯冲带禁火山区）及体型受汇聚/地幔柱通量与应力场约束，禁止以超高火山代替缺位的构造山脉。

### 4.1 板块几何

12000×12000 格窗口目标（≈地球表面积 78%）：

| 指标 | 目标值 | 依据 |
|------|--------|------|
| 板块总数 | **48**（40-55） | 地球约 52 块 |
| 大板块数 | **7** | 地球 7 大板块 |
| 大板块面积占比 | **88%**（85-92%） | 地球 7 大板块占绝大部分 |
| 最大板块 | 5400 格边长 | 类太平洋 |

**要求**：
- 幂律尺寸分布（少数大板块 + 多数小板块）
- 边走向无系统性格点方向
- 边界有宽度、不规则

### 4.2 地壳与年龄场

- 地壳类型、厚度、密度、年龄都是 **连续空间场**（不是板块标签）；同一古大陆主瓣与次瓣/半岛共享同一 `cratonId`，仅异源陆瓣拼合界面生成古缝合带。
- 地壳增厚/减薄与热浮力统一写入单列物理态 `(T_crust, rho_c, dB_therm)` 并通过海/陆分段阿基米德 Airy 均衡转化为高程（消除碰撞/安第斯双算、补齐大陆裂谷减薄、弧后扩张经真实减薄下沉而不砸穿 `-56`）。
- 洋壳年龄：由最近发散边界段距脊距离 / 半扩张速率 `O(1)` 连续求得（`OCEAN_AGE_MAX_MA = 180` Ma），驱动 Parsons–Sclater 热沉降、俯冲极性与 Benioff 脱水火山弧前沿；热点轨迹遇汇聚俯冲边界截断、大陆硅铝质热点呈全链破火山口/古流纹岩台地序列、LIP 维持地球尺度（~1200–2600 km）。
- 板块动力学群岛体系（Airy 均衡主导，无脱离动力学的补偿补丁）：
  - **洋内分段火山岛弧**：`ARC_CONV_LO/HI = 0.30/0.72`、`ARC_W = 560` 与距界门控 `arcEGate`（`e∈[1900, 2500]` 连续衰减，防止远端三板交界泄漏至纯洋盆高程与 `plateKind`）；采用坐标无关底辟分段噪声 `diapirN`、双固定中心弧带包络线性混合（消除 `aShift` 坐标折叠）、凹形 `u·(2−u)` 替代核（`uArc=1.35`）、中性弧壳增厚（`tArcBase=26.0..28.5` km、`tArcSeg=11.5..14.0` km、`ρ=2.83`）与地幔楔热浮力 `arcWedgeDb`；
  - **弧后花彩海峡与爱琴海型过渡地垒**：`baStraitThinW` 沿构造成分/走滑弱带切割弧后花彩岛链间海峡；`baRiftActive`（`baThinW∈[0.24, 0.50]`）仅在活跃张裂过渡区启用的差异减薄与地垒下盘留存（`baHorstLiftKm=3.8` km、上限封顶避免虚增未伸展大陆地壳）；
  - **M1 裂离陆块带与 M2 克制型西兰大陆微陆块**：M1 依减薄后基底 `cBaseThin` 槽位（`uM1=2.00`, `tM1=32.5+9.5` km）、M2 按 `RHO_MICRO_CONT = 2.82`（`uM2=1.25`, `tM2=29.5+9.8` km）经 `ocSlot` 进入统一 Airy 均衡；
  - **大洋热点热隆起与浅海褶皱/古缝合带残岛**：`hotspotSwellDbKm` 配合 `HS_SUBSIDE = 0.72`（`HS_SWELL_DECAY` 序列，洋岛延展至 `j<=3`）保留达尔文岛链–环礁–海山演化序列；`foldShelf(0.36..0.74)` 与 `paleoShelf(0.34..0.72)` 延续至浅海陆架形成淹没岩礁与近岸岛列；
  - **入海口多分支一致性**：`MacroHydro.isConvergingMultiBranchMouth` 仅计入不被 `isSecondaryShortMouthTributary` 抑制的真实活跃支流，确保群岛/曲折海岸的 1–2 格孤立短桩一致接受 `SHORT_STUB_Q` 清理。

### 4.3 构造边界类型

| 边界 | 生成地貌 | 高程效应 |
|------|---------|---------|
| **俯冲** | 海沟、弧前低地、火山弧、弧后盆地 | 下沉 + 隆起 |
| **碰撞** | 高原、褶皱带、山脉 | 强烈隆起 |
| **裂谷** | 地堑、大陆肩、洋中脊 | 沉降 + 边缘隆起 |
| **走滑** | 断层崖、拉分盆地 | 局部变化 |

**参见**：[design/geology/BOUNDARY_PROFILES.md](design/geology/BOUNDARY_PROFILES.md)

---

## 5. 水系与水体

### 5.1 水体判定

**最小单位**：1 个方块

**身份类型**：
- `OCEAN`：海洋（海平面以下）
- `RIVER`：河流（流动水体，宽度 ≥1 块）
- `LAKE`：湖泊（静止水体）
- `DRY_RIVER`：干河道（宽度 <1 块或流量过小）
- `DRY`：干燥

### 5.2 求解单位（W3 板域方案）

**一个求解单位** = 一个板块内、高于海平面的所有格点

**出口类型**：
- `OCEAN`：直接接触海洋
- `LAKE`：内陆湖泊
- `OVERFLOWING_LAKE`：溢流湖
- `CLOSED`：内流盆地
- `CROSS_PLATE`：跨板界河流

**参见**：[design/hydrology/BASIN_SOLVE.md](design/hydrology/BASIN_SOLVE.md)

### 5.3 生成顺序（解环）

```
① 板块几何与运动
② 地壳场（厚度/密度/年龄）
③ 抬升前均衡面
④ 构造抬升
⑤ 宏观地形（无下切）          ← 山系定型
   ├─ ⑥ 气候（在 ⑤ 上算）     ← 迎风/背风成立
   └─ ⑦ 排水定型（两遍）：
       ⑦a 在 ③ 上定初始水系   ← 继承水系（穿山河流）
       ⑦b 在 ⑤ 上复核         ← 切穿型 vs 被顶开型
⑧ 成河分级 + 湖网（一次求解）
⑨ 下切与沉积（不破坏湖盆）→ 最终地形
⑩ 下游传递复核 → 水面与方块
```

**关键**：气候在宏观地形上算（屏障已存在），排水定型在抬升前后各一遍（支持继承水系），湖网一次求解（无迭代）。

### 5.4 河网

| 项 | 设定 |
|----|------|
| 拓扑规则 | D8 最陡下降（对角 √2） |
| 格距（目标） | **16 格**（≈27 km） |
| 格距（当前） | **64 格**（≈107 km，只能给出干流） |
| 求解范围 | 按需、按区域，**不要求全世界可解** |

### 5.5 湖泊平衡

**给定完整几何的单次求解**（无收敛迭代）：
- 岸带湿分数使用同一面积—高程曲线；干陆产流、湿面降水、湖面和湖底损失分别结算。
- 河道损失沿实际 D8 路径扣除；外来水在真实接触点进入，即使该点本地径流为零。
- 湖池供水只能使用扣损后实际到达的水；河道蒸发/入渗在全局和池级账本各计一次，不再缩放整流域气候源。
- 湿格截流使总损失可能非单调。同一输入有多个守恒稳态时，**从干态填湖，选择最低稳定水位**；沿有限地形/岸带/声明速率事件直接求根。达到真实山口后只交付实际盈余，保留已达到的山口水头。
- 无稳定守恒解、范围不足或超预算时返回显式 UNRESOLVED，不公布部分湖面或输水账本。

最低稳定水位规则由用户于 2026-10-10 明确批准，登记于 PARAMETERS.md §8.6。它补足稳态选择，不改变现有“湿分数大于零即接收”的空间规则。

**参见**：[design/hydrology/LAKE_NETWORK_DESIGN.md](history/archive/LAKE_NETWORK_DESIGN.md)

### 5.6 气候与跨区供水

同一气候来源、实际河道扣损、湖网和跨区接收账本必须闭合。已认证外来水以真实 `toNode` 为空间输入，不得用“基线已有正河段”作接收资格，也不得用浮点微小径流补造入口。

正跨区回归必须证明真实交付恰好消费一次、输水段存在且湿河柱成立。本地完整吸收、真正入湖与干枯是显式物理结果；不得借 `pondingAllowed`、`NONE` 或 `OR true` 使要求正河段的夹具通过。物理上失效的正交付输入按 D5 用独立工具重推导并保留日志，禁止直接改期望值。

**参见**：[ROADMAP.md](history/ROADMAP.md) 任务 1.1。

---

## 6. Minecraft 接线

### 6.1 四阶段水柱修复

| 阶段 | 职责 | 原因 |
|------|------|------|
| **NOISE** | 首次落水 | 地形和水体同时生成 |
| **SURFACE** | 无需处理 | surface 规则自动读取水柱 |
| **CARVERS** | 修复雕刻破坏 | 洞穴可能挖穿河底 |
| **FEATURES** | 修复装饰破坏 | 树木可能占进河道 |

**实测**（seed 7，64×64 chunk）：
- CARVERS 破坏 78 次（0.14%）
- FEATURES 破坏 2,238 次（3.89%），占据 8,976 格
- SURFACE 破坏 0 次

**参见**：[design/pipeline/COLUMN_CONTRACT.md](design/pipeline/COLUMN_CONTRACT.md)

### 6.2 水面与宽度

**当前**：
- 水面：Math.rint 就近取格点（⚠️ 待改为双线性插值）
- 宽度：HydroSample.widthBlocks 字段存在但未集成（⚠️ P0 #2）

**目标**：
- 水面双线性插值（消除台阶）
- 横向轮廓循环（根据到中线距离展开列）

### 6.2.1 河带到方块柱的映射（D-W1，2026-10-11 用户批准）

连续名义河宽至少1格。整列(x,z)的水平范围以方块中心坐标为中心，取[x−0.5,x+0.5]×[z−0.5,z+0.5]。该方块柱与已解连续河带有**正面积相交**时，列进入河带候选；仅接触边界/单点不计入。最终湿列仍要求真实最终床低于已解水头，并服从已解湖/海本体及保护域。

连续名义宽度和离散湿列数分别记录；斜向/弯曲落块可能发生离散扩宽，不能通过提高最小河宽掩盖栅格断裂。这个规则只决定空间映射，不新增来水、不重复消费跨区交付、不批准新的连续P4床面或泥沙体积模型。

### 6.2.2 连续P4基底（D-W2-BASE，2026-10-11 用户批准）

有已解河段的区域使用完整、已解的侵蚀前后DEM节点连续重建列基底。双线性重建保留节点原值；所需数据缺失时明确报错，不补猜，不增加原采样预算。已解边界节点仍可提供精确节点结果，其周围整列的可服务范围必须单独声明。

下切上限相对同一连续重建的侵蚀前地形计算；不得用旧最近格阶跃作绝对上界。允许非格点列比旧最近格结果高，这是采样重建，不代表新增沉积。沿河段真床和水头分别插值，湖面与真实接收水头只作水头；P4真床不得用水面替代。

原湖/岸单元和溢出口保护优先，保护标志来自已解水体及真实出口。过渡平滑由原网格尺度定义，节点值不受额外重复下切；床面、水面或完整范围冲突时显式失败。相关P4/区域身份更新，R1–R3公式保持冻结。

空间细化属于明确登记的生成期近似，节点泥沙账本不能冒充连续河谷三维体积守恒；真实体积模型留给R5。MC消费同一次床面/水体查询，不得借nextDown修床通过水深验证。

### 6.2.3 连续P4核心水深与湿/干的格点验收（决策0005，2026-10-18 用户批准）

连续P4场下，核心水深（`H+J−Gb ≥` 原目标深度）与湿/干（精确水深 `> 0`）只在方块格点判定。格点即 §6.2.1 中整列 `(x,z)` 的中心——整数点 `(x,z)`。核心管内低于目标的格点为失败；湿连通、种子、外岸/端口与列足迹由格点湿集对照实际放置的方块柱认证。严格位于格点之间的数值仅作诊断（亚格水深下凹、片内弯曲岸线），不构成通过/失败。见 [决策0005](decisions/0005-grid-point-acceptance.md)。

### 6.2.4 岸堤沉积（决策0007，2026-10-19 用户批准）

湿区 E 外紧邻湿列的一圈格点若真床低于水头，生成器事先登记地把该圈床面抬到 `up64(H−G)`（宽度 1，H/J/E/湿列不变），填方取自邻近具名角色的切除并就地结算，只输送 `切除−填方`。硬保护内或材料不足即失败。见 [决策0007](decisions/0007-bank-fill.md)。

### 6.2.5 汇流水面与节点水池（决策0009/0010，2026-10-19 用户批准）

多路段节点的水头取“节点在其区间内（不在起点切线之后、不在终点切线之外）的活动路段自有 grade”的最小值（无则取全部活动路段最小值），单路段节点不变。下坡检查按最近点切线（决策0008）；接触汇流节点平水区的三角若只从上游降入或向下游降出水池，则作为水池通过。见 [0009](decisions/0009-junction-blend.md)、[0010](decisions/0010-node-pool-direction.md)。

### 6.2.6 端口与 owner 接缝上的岸堤（决策0012/0013/0014，2026-10-20 用户批准）

岸堤不跨已声明边界端口面填方；有 owner 接缝时，岸堤填方只取同一 owner 侧的切除，超过即失败。P4 端口接缝以共享顶点 H/J/fill/φ 逐位相等、同一 P4 绑定、跨缝方块面连通为证；两个 owner 各自生成后跨运行比对。见 [0012](decisions/0012-no-fill-on-port-faces.md)、[0013](decisions/0013-fill-same-owner-cut.md)、[0014](decisions/0014-p4-port-seam-proof.md)。

### 6.2.7 非线性真床一律按格点验收（决策0015，2026-10-20 用户批准）

0005 的格点验收适用于所有非线性真床（租借 P4 Gb、xz 非零的双线性床）：核心水深、湿/干、片边携水、外岸、供头、接触与种子都在整数格点判定；线性真床仍按连续口径。见 [0015](decisions/0015-grid-points-every-nonlinear-bed.md)。

### 6.2.8 孤立湖自供、接缝一级台阶、每区新 P4（决策0016–0018，2026-10-20 用户批准）

孤立湖（无路段连接、无路段支撑伸入）以 `stock_node` 指明原库存，岸堤填方从自身原库存取、记在 `lake:<id>` 账上，超出即 `FAIL_LEVEE_FILL_EXCEEDS_LAKE_STOCK`。固定 owner/区域接缝上，上游每个水方块在下游同层或低一级有水，不得有缺口、不得向上。真实区域一律以本区域输入新跑 P4，不复用封存人工租约。见 [0016](decisions/0016-isolated-lake-self-fill.md)、[0017](decisions/0017-seam-one-level-step.md)、[0018](decisions/0018-fresh-p4-per-region.md)。

### 6.2.9 真实区域：端口流量、多方格水体、入流截断、块格点真床（决策0019–0022，2026-10-20 用户批准）

跨导出 owner 的湖出口端口流量延续到下游直到水体（只加水）；多方格水体每方格一个锚，带同一 water_body，岸堤来源、孤立、接触与首接收按水体判定；测试窗口的边界入流河从第一个窗口内节点开始、不引入窗口外物料；真实地形真床在每个整数块格点取 RN64(B − (1 − w0)·Db)（B 为 macroHeightAt，Db 为本区域新 P4 的双线性重建），Cb 精确，为分段线性场。见 [0019](decisions/0019-cross-owner-port-flow.md)、[0020](decisions/0020-water-body-groups.md)、[0021](decisions/0021-window-inflow-truncation.md)、[0022](decisions/0022-block-lattice-true-bed.md)。

### 6.2.10 路段目标水深上限 4 格（决策0023，2026-10-20 用户批准）

路段目标水深 d = min(原生深度, 4 格)；更深的水只来自水头高于低地，从不额外下切；5 格总切深上限不变。见 [0023](decisions/0023-target-depth-cap.md)。

### 6.2.11 路段切方体积向下舍入一次（决策0024，2026-10-21 用户批准）

每个路段的精确积分切方体积进入物料输运前向下舍入一次到 binary64（永不造料），其后全部精确。见 [0024](decisions/0024-volume-round-down-once.md)。

### 6.3 性能目标

**历史基线描述**：~100 ms/chunk（不是本轮新版实测）  
**既有热路径目标**：2-5 ms/chunk（20-50× 加速；未证明新版达到，不能直接套作区域冷启动门槛）

**优化路径**：
- S5：每列只算一次（1.5-2× 加速）
- S1：廊道桶索引（100-200× 加速）
- S6：丢弃 delta=0 廊道

---

## 7. 身份串与缓存

### 7.1 身份串机制

**目的**：可复现性（相同种子 + 坐标 → 相同方块）

**组成**：`VERSION + ALGORITHM + PARAMETERS`

**示例**：
```
regional-p2-p4-assembly-v11-basin-aligned-solve
climate-wet-replacement-d8-spill-injection-v1
drainage-shaping-two-pass-antecedent-v1
```

### 7.2 缓存策略

**四级缓存**：
1. FractalPlateField（无缓存，实时计算）
2. PlateMosaic（软缓存，最近 N 个板块）
3. BasinSolveScope（LRU，最近 M 个流域）
4. RegionalSnapshot（永久，种子级）

**失效**：身份串改变 → 缓存全部失效 → 首次生成慢 10-100×

**参见**：[ARCHITECTURE.md](ARCHITECTURE.md) §五

---

## 8. 验收标准

### 8.1 R1：板块与地壳 ✅ 冻结

**身份**：`minecraft-scale-ridge-macro-20261001-r3-bc-collision-rift-transform-v1-final-half-edge-graph`

**门禁**：
- MacroEnvelopeCheck (863,470 断言) ✅
- 48 个板块，7 大板块占 88%
- 边走向无系统偏好

### 8.2 R2：宏观地形与气候 ✅ 冻结

**门禁**：
- HydrologyClimateCheck (325,052 断言) ✅
- 陆地占比 39.6%（目标 35-45%）
- 完整大陆均值 12.65M 格²

### 8.3 R3：边界地貌 ✅ 冻结

**门禁**：
- ContinentalProfileCheck (19,974 断言) ✅
- 俯冲海沟深度 -80 至 -200
- 碰撞山脉高度 +200 至 +380

### 8.4 R4：水系与水体 🟡 90% 完成

**门禁**（绿灯）：
- D8TopologyCheck (677,838 断言) ✅
- ChannelNetworkCheck (132,794 断言) ✅
- LakeNetworkBalanceCheck (38,255 断言) ✅
- FinalColumnContractCheck (13 断言) ✅

**待完成**：
- Section 8.8（无迭代字段）🔴 生产仍用 12 轮固定点
- Section 8.4（参数注册）🟡 197/273 未登记
- 显式宽度集成 ⚠️ P0 #2

### 8.5 R5-R7：待定

- **R5 侵蚀**：ChannelErosion.java 已实现但待整合
- **R6 接线**：已完成（WegenerChunkGenerator）
- **R7 验收**：部分完成（门禁绿，但覆盖率/性能待验）

---

## 9. 验收流程

### 9.1 门禁测试

**L1 快速**（<30 秒）：
- DrainageShapingCheck (15)
- BasinSolveScopeCheck (25)
- FinalColumnContractCheck (13)

**L2 标准**（<5 分钟）：
- D8TopologyCheck (677,838)
- ChannelNetworkCheck (132,794)
- LakeNetworkBalanceCheck (38,255)

**L3 完整**（<30 分钟）：
- MacroEnvelopeCheck (863,470)
- HydrologyClimateCheck (325,052)
- RegionalCoverageMatrixCheck（29+34 区域）

### 9.2 固定回归夹具

**种子矩阵**：
- 7 种子 × 3×3 粗节点（半径 8192）
- 29 COMPLETE_REGION + 34 MARINE_BOUNDARY + 0 UNRESOLVED

**互补分区**：
- seed 7/42/-1 各 2/2 目标列
- 验证跨区传输不依赖加载顺序

### 9.3 真实世界验证

**已验证**：
- seed 7 原点真实新世界（已保存）
- 目标列检查通过

**未验证**：
- 全世界任意坐标覆盖率
- 性能上界（吞吐/内存）
- 大陆面积长尾校准

---

## 10. 配套文件

| 文件 | 作用 |
|------|------|
| [PARAMETERS.md](PARAMETERS.md) | 参数登记表（P2 要求） |
| [ENGINEERING_DISCIPLINE.md](ENGINEERING_DISCIPLINE.md) | 工程纪律 10 条 |
| [IMPLEMENTATION.md](history/IMPLEMENTATION.md) | 实现状态与技术债 |
| [ROADMAP.md](history/ROADMAP.md) | 开发计划与优先级 |
| [ARCHITECTURE.md](ARCHITECTURE.md) | 架构与设计决策 |
| design/ | 专题设计库 |
| archive/ | 历史文档归档 |

---

## 11. 已知差异（规范 vs 实现）

| 项 | 规范期望 | 当前实现 | 文档 |
|----|----------|----------|------|
| **气候耦合** | 实际点供水、有限事件直接解 | 已接入保守单次求解；原 P4 前后两套 DEM 的求解架构保留 | IMPL §四.1 |
| **板域模式** | 默认启用 | 已实现但关闭 | IMPL §四.2 |
| **水面插值** | 双线性插值 | Math.rint 就近 | IMPL §四.2 |
| **路由格距** | 16 格 | 64 格 | IMPL §3.4 |
| **显式宽度** | 集成到列契约 | 字段存在但未用 | IMPL §四.1 |

---

## 12. 版本历史

| 版本 | 日期 | 主要变更 |
|------|------|---------|
| v4.5 | 2026-12-28 | **0.10.0 解析潜水面场、严格 4 邻域水体拓扑、双阶严寒冰瀑、DH/1×1 全链路与水系纯第一性重构**：① **O(1) 无环解析潜水面场（`MacroGroundwater`，登记有界折中⑯）**：以 Haitjema–Mitchell-Bruker + Dupuit–Forchheimer 渗流解锚定海平面、96m 常流湿河与 72m 16m 湿湖，提供 Stage-1 无环基流比 `macroBaseflowFraction ∈ [0.12, 0.40]` 闭合河源流量，并以 `DTW` 驱动 `SWAMP`（`<=1.4/1.8`）、`BOREAL_BOG`（`<=2.4`）、非盐滩潜水绿洲（`<=3.5`）及 `CavernFieldPlanner.evalAquifer` 封闭含水层水头上限（严守 `ACT_SEAL` 与深部干洞密度不变）；② **水体 4 邻域拓扑与水文-侵蚀闭环**：`MacroLakes`/`InlandBasins`/`GreatMarshes` 全面切换严格 `CARDINAL4` + 单连通精化剪枝；收紧 `glacialHead` 至高山冰川、恢复常规河源 Manning 连续 `headScale=0.85` 与 SPEC ⑦ `smFj` 平滑门控海岸出口峡湾 `+96` 冰穹反馈，修复 `Creeks` `toChannel`/`effSlow` 上坡拒止/`dirSurf` 去重/`foreignLowWeight` Yazoo 干栓与 `MeanderEngine` 干沟入湖跨格交叉；③ **双阶 `-5.0 °C` 冰瀑、微气候与群系分带修正**：实装 `-5.0 °C` 实心竖向肋条冰瀑帘与 `-5..0 °C` 敞开急流侧翼冰柱（真区块/`BiomeMixin`/DH 近景三方同源），消除结冰垫岸坝墙与 `BlueIcePlanner` 冰塔林伪水墙，统一 `BiomeMixin` 非河湖结冰与大湖微气候，修复 `ClimateZone` `tsEff` 符号、`MANGROVE_SWAMP` 纯潮间带、水下入湖三角洲 `GREAT_MARSH`、极地 `STONY_SHORE` 与 `MEADOW`/`SNOWY_SLOPES` 判据；④ **分块门控、1×1 表面/植被/雪缘与 DH 分阶水体全对齐**：修复高山冰川/盐滩/戈壁/蓝冰/冻海 16×16 过期分块早退与 2 参 `temperature(x,z)` 缺高程误判，`lakeShoreSurface` 强制 `nearestWetLakeInfo <= 24m` 与纯净湿岸带（`above <= 1.2`）并保护桦林不落沙砾；`WegenerBiomeLandforms`/`applyWeatheringProfile`/`WegenerFloraClusterer`/`WegenerAquaticFloraDecorator` 全面迁至 1×1 `SurfaceZoneMap`，放开 `REDWOOD_FOREST`（`<=165`）与 `TEMPERATE_STEPPE`（`<=220`）高程帽并平滑羽化 `aridErgFactor`；新增单一真相 `MacroClimate.hasFeatheredSeasonalGroundSnow` 统一 MC 与 DH 1×1 持久地表积雪羽化边界（与天空 `snowfallTemp` 解耦）；DH `coarseLodHeight`/`WaterFill.topCoarseForBed` 分阶纳入 `d2` 宽溪（`halfW >= 2.8/3.0`）与 `d2..d4` 冰川山麓湖（`skipCacheWrite=true`），补齐 `TEMPERATE_STEPPE`/淡水湖岸/兜底群系并修复 `SNOWY_TAIGA`/`GROVE` 反显与 `0.72` 过度露石；⑤ **双尺度河网、Smith–Barstad 云水地形雨、全域小溪窗口、干河床重构与地质手册图鉴 UI（有界折中⑥⑱）**：在 `MacroClimate.integrateSeasonParcel` 落地 Smith–Barstad (2004) 单位积分严格守恒两阶段水汽→云水→降水平流沉降 ODE（`CC_CLOUD_FALL_RATE = 0.52`, 单步封顶 `0.72·q`，消除单格 δ 尖峰与迎背风骤崖并守恒全球雨影）；彻底拆除 `isSuppressedMinorMouth`、`mouthRunoffScale`、`isConvergingMultiBranchMouth`、`Creeks.keepProb`、`P_MIN=0.28` 硬截断与 `aridWashZone`/`Math.max(q,qFlash)` 基流混算，`HydroSolver` 改以真实 D8 集水格数 `aCells`/链长 `chainLen`/流域起伏 `relief` 精确分尺并修正 `ridgePeak` 仅限无上游发散山峰与 `MeanderEngine` 干盐湖 `p2` 端幅收零；`Creeks` 改由无截断 Fu–Budyko 有效径流 `rawR` $C^1$ 起溪与物理入海最小集水长 `seaMinDist` 驱动，全域统一 `MAX_STEPS=36`（`864m`）且将 `nearCreek`/`tribCum` 对齐 8 邻域 `3×3` 4-着色 DAG；干河床改纯物理判据 `!perennial && qFlash >= WASH_Q` 并引入缓坡真实微谷吸附/1D DP 与 Leopold–Wolman 满岸行洪带标度摆动；升级 `GeologyHandbookScreen` 为 Alex's Mobs 风格双页精装野外地质图鉴 UI（`book_spread.png` + 7 枚丝带章签 + 3×3 合成网格 + 标本插槽 + 双语《银河系漫游指南》彩蛋边注），并静默发放新手手册（移除入世操作栏提示）；⑥ **活动海蚀崖河口统一、山地溪网复活、山谷水潭成因与无损区块加载提速**：`CoastalDynamics` 增补无环 `seaCliffRetreatInto`/`seaCliffEffectiveGround`/`seaCliffWaterfallGate` 与 `erCrkMask` 波切台归 `1.0`，统一大小河溪在退蚀海蚀崖处的瀑布（`>=70.5`）与下切（`<70.5`）判据并纳入 `W4ErosionGate` 门禁 ⑪（4 种子 0 悬空水渠）；`MountainFastScape.guardedDissectedHeight` 升级为 $C^1$ 双曲渐近软底（`63.5..63.8`），联合 `Creeks` 平谷续追/FastScape 鞍部单次逃逸/临海陆角 `cdir < 0` 下坡引导复活山地溪网；`Ponds` 新增第 7 类山谷水潭 `GEN_VALLEY_POOL(6)`（`mtn>=10`, `r∈[4.2,14.0]`, Budyko 串珠/终端双态与鹅卵石/苔藓潭岸）；落地 7 项零画质折中冷热加载优化（`AlluvialDeposit` 41×、`SurfaceZoneMap` 缓存复用、`MacroClimate.shore`、`CoastalDynamics` 128m 粗门控、`Ponds.siteLevel` 重排、`GlacialPiedmontLakes` 双遍预筛、`MountainFastScape` 原语地层+C2 拆解） |
| v4.4 | 2026-12-26 | **统一湖泊–河网水文契约重构、瀑布深潭 Veronese 冲刷升级与 6 种子全域筑墙扫除**：① **统一 `MacroLakes` 与 `InlandBasins` 湿湖契约**：为 `InlandBasins.InlandBasinMask` 增加 32m 惰性 Chamfer 外距场 `distOut`、`sampleWetS`/`sampleWetDist` 与 5×5 `wetInlandBasinsNear` 缓存，将 `nearestWetLakeAt`/`resolveTargetWetLake`/`foreignWetLakeDist`/`lakeBankFloorLift`/`lakeProtectFade`/`shoreFade`/`lakeWaterLevel`/`lakeFreezeInfo`/`hasLargeWetLakeNear` 统一覆盖高位湖、高溢流内陆湖与海下湖，并用真实岸距替代粗盒距护底；② **河湖接口对称收口、内流盆地支流/干沟入湖与幽灵河清零**：新增 P6 序无关 `isSubmergedForeignHead` 切断被邻湖淹没的粗格幽灵源头及下游接枝，升级 `snappedCenter` 避湖逃逸与 `MeanderEngine` 异湖走廊净距，禁止低湖向高湖上坡溢流；新增统一 `lakeEntryT` 入湖岸线定界 + 42m 湖内平滑渐隐 `lakeInteriorFadeAt` 与宽顶堰 $C^1$ `lakeExitT` 顺平出流，并在 `consider`/`pieceCrossMinSlopeAndMonoAt` 强制入湖河槽护底不低于湖面基准；扩展 `resolveTargetWetLake(st, ownerCx, ownerCz, outCx, outCz)` 与 `wash` 分支 `lakeInteriorFadeAt` 覆盖 `taper==5` 汇流支流、干沟及外环 1 步入湖（6 种子 26 个内流盆地 `DEEP_RIV_IN` 由 15/26 压至 7/26 且零刻蚀/垫岸）；③ **无崖分水岭、$C^1$ 禁堤、近岸湖床斜率阻尼与单调 Gilbert 三角洲**：`protectLakeDivideFromLowRiver` 覆盖两类高位湖并以 $C^\infty$ 平滑 `(smX, smZ)` 取代硬最近点 `(cpx, cpz)` 彻底消除 Voronoi 中轴竖直山体，叠加自适应 `sideSpan`/`clearSpan` 与 `0.85` 休止角上限；`RiverCarver` 改用统一 $C^1$ `embankLakeFade` 与随抬升高度自展宽的 `liftSpan` 消除湖内双堤与 14 格岸壁，`waterLevelInternal` 瀑布深潭 `cliffMargin` 取 `max(hPre, nwAll)` 保住入湖瀑布潭水；压缩 `MacroLakes.applyShoreBed` 近岸超额斜率系数（`kEff = 1 + 0.42·(kSh - 1)`，深湖底 `maxD` 完整保留）、展宽 `shoreIrregEnvelope` 水深包络至 `7.5` 格并降低高位湖 `cape` 至 `2.4`（6 种子 24 个 `MacroLakes` 近岸合成陡崖归零）；`AlluvialDeposit` 解除 `dn[0]==-1 -> 63.0` 硬编码（读取内陆湖真实水位、跳过干盆与海崖判定），并以 `softMin` 有界厚度 + 多口包络 `max` 严格保证 $\partial h/\partial h_3 \in [0, 1]$，同步在 `Creeks.carve` 增设 14m 湿湖岸堤保护；④ **瀑布第一性原理深潭冲刷、紧岸上游底托与峡谷侧壁平顺**：以 Veronese (1937) / Mason–Arumugam (1985) 水力射流公式 $d_{\text{scour}} \propto q_u^{0.54} H^{0.225} E(\text{rockHard})$ 与平滑双曲饱和（`10 → 16`）取代固定 `9.0` 封顶；新增 `Piece.levelAt(t)` 并在 `RiverCarver.riverBankFloorLift` 以紧岸 `ed ∈ [8, 32]` 格 $C^1$ 走廊按瀑布真实上游阶梯水位护底（消除 FastScape 削穿瀑布上游河岸导致的 `PAD=11`，同时严禁 184m 远坡台地投射）；`ChannelNetwork.consider` 按 `dLat` 下游不对称展宽瀑布侧壁 `hwEff` 并将干岸过渡 `fallDrySpan` 改为按 `|lvDry - lvMono| × 1.10`（上限 `48m`、`fallSteep / 0.35`）自适应展开；⑤ **高差双河紧岸护肩与宽干流汇流水面顺接**：移除 `RiverCarver.finalHeightUncached` 中 `bedHold` 冗余双重 `sstep` 衰减、收紧 `oClearSpur` 与自适应 `oSpan`，并在 `waterLevelInternal` 新增非瀑布支流进入宽干流（`w2 > max(18, 1.25·ww)`）前 20m 内水面平滑顺接，消除支流淹没干流河心洲及 4 格水面断崖 |
| v4.3 | 2026-12-24 | **0.9.0 性能、并发、P3 一致性、架构模块化与生存体验全面完善（Wave 1–4）**：① **Wave 1 零地形改动核心提速、8T 并发去锁与 DH 远距提速**：`ChunkDoubleCache` 升级为无锁原语开址双代环，全库 21 处裸 `Long` 键迁至 `HashKeys.of` / `BoundedGridCache`，`Relief.coastalDrownedKarstDelta` 增设内陆早退（喀斯特旅途提速 5.11×→最终 10.58×）；`MacroHydro`/`Creeks`/`MountainFastScape`/`GreatMarshes` 引入无死锁分层 `CompletableFuture` 单飞 DAG、16×16 区块 AABB 裁剪与 `MacroClimate.computeCell` 出锁（8T `ColdMountain64` 阻塞率 `53.1% -> 1.08%`、CPU 耗费 `-57%`、`Flight640` 8T 提速 3.10× 且 1T-vs-8T 零差异）；DH `detail 2..6` 改走 Stage-1 128m、`detail >= 7` 走 O(1) 并修复 `detail >= 4` 强制火山扫描与极地伪盐圈（`d6` 8.75×、`d10` 67×–111×）；优化 `Geology.subsurfaceRockIdCol`、深海洞穴快跳、远古城市 `STRUCTURE_STARTS` `getAllStarts().isEmpty()` 快跳、矿脉区块 16-bit 岩省预筛、`WegenerStructureRules` 保守预筛，清理 4 个废弃草本 JSON、70 条常驻屏蔽自定义群系条目与 `Creeks` 死沟壑引擎；统一 `GeologySurveyService`/`SurveyTextFormatter`/`OceanSeamountRegistry`/`HydroExclusionProbe`/`ClimateZone` 边界表/`WegenerWorldLifecycle.clearAllCaches()`；② **Wave 2 跨阶段缓存、Chunk+DH 统一地表材质与植被/树木合批**：新增纯 Java 无锁 `ChunkAnalyticsCache` 贯通 `BIOMES→NOISE→SURFACE→CARVERS→FEATURES`（热命中 `0.23 µs/ch`）；提取 `WaterFill:122-448` 与全部峭壁/高山雪岩/热力学盐滩/坏地层理/桌山/戈壁/珊瑚环礁/河心洲/64 群系地表至 P3 单真源 `SurfaceMaterialResolver` + `SurfaceBlockPredicates`，同步接入 `WegenerChunkGenerator` 与 `WegenerDhWorldGenerator`（DH 零伪盐圈、零坏地退化、零缓存污染）；非结构区块在 `fastFillFromNoise` 直接融合深部地下岩性并绕过 576 格原版 `NoiseChunk` 与 `super.buildSurface`，优化 `raiseBanks` 二次扫描；引入 `ChunkDecorationContext` + `ChunkAccessUtil`，将苔原灌木/北极泥炭沼/戈壁枯木合并进 `WegenerFloraClusterer`，并将环礁棕榈与苔原矮林统一至 `WegenerTreeFeatures` 修复 `LeavesBlock.PERSISTENT=true` 树叶不腐烂缺陷；③ **Wave 3 单文件模块化拆解与物理/极限提速升级**：四大单文件拆解为清晰门面 + 协作类（`MacroHydro` 16,796→1,368 LOC 拆为 8 类并合并 `LakeShore`；`Relief` 2,350→266 LOC 拆为 `GeologyGrid64`/`TectonicScarpsAndKarst`/`MicroReliefAndDunes`；`DeepCavernsPlanner` 4,022→202 LOC 拆为 `CavernFieldPlanner`/`KarstCavernPlanner`；`MacroErosion` 1,922→1,077 LOC 拆出 `AlluvialDeposit`/`VolcanicCraterLakes`，共享 `PolarBasinUtil`/`ChannelProfile`/`IntMinHeap`）；落地火山外 4×4 `MacroTerrain` 混合插值（山地 14.63×、火山内 0 误差）、16m `MacroClimate.topoAndSlopeInto` 缓存（`classify` 6.86×–11.27×）、`MountainFastScape` Stage-1 512m 气候对齐、三角洲 `deltaTidalFactor` 迁至 `CoastalDynamics` O'Brien 潮汐溪树（双种子 0/146 封口、陡墙为 0）与 `KarstTarns.Sinkhole` 前移至 Stage-4 `finalNoCrater`；④ **DH 对齐补齐与 Wave 4 生存/探索/视觉/兼容性完善（零地形变更）**：DH `d=7` 接入 `MacroHydro.coarseLakeLevelForUltraFar` 渲染内陆大湖并阻止陆下盆地误淹海（`d>=8` 走 0.59ms 只读窥视），结冰与 `BiomeMixin` 对齐、兜底群系补齐 7 类、近景 `d0–d1` 直接采样纯 Java `BiomeMicroLandforms`（5 类微地貌 100% 逐位一致且零缓存泄露）；新增 `WegenerOverworldEffects` 抬升固定云层至 `344`（Client 配置 `192..480`）、F3 接入 `localTemperature`/`localPrecipitation`、客户端节流纯 `MacroTerrain`/`Relief.geologyInto` 地热蒸汽粒子（联机远端客户端安全）与 `WegenerSpawn` 128m 有木软偏好；`GeologySurveyService` 补齐 6 处地貌并新增异步 `/wegener locate <landform|ore>`（66 目标）与地质锤潜行+右键 160m 八方位纯地质成矿梯度探矿，新增首次入世可选发放地质手册（Common 配置默认 `true`）；5 群系克制粒子/音效与破火山口山羊生态、6 种自定义植物堆肥与泽苇/香蒲造纸配方、浅层宿主岩矿石标签补齐（+4 类，不含 `tuff`）与 NeoForge 最低兼容放宽至 `[21.1.70,)`；全量门禁全绿（独占 `W5AcceptanceGate` `78.7–84.4 ms/chunk`，`determinismCheck` 40/40 仅 1 处经审 D5 陡溪坐标重锚 `(-1793,41284)→(-1569,41188)`） |
| v4.2 | 2026-12-24 | **0.8.1 河流动力学重构、流量耦合河岸、冲刷守恒河心洲、三角洲入海贯通与 3D-FastScape 陡崖/三类恶地修复**：① **河流适度拓宽与流量耦合河岸**：`Discharge` 适度拓宽河道约 +17%（`HW0=1.4, HWK=3.45`）并保持精确 Manning 连续性，同时在宏观流域蒸发/平面骨架中解耦 `planformHalfWidth` 保全局水平衡；修复常规河岸 2 格壁阶（恢复真低洼 `depGate` C1 门控、将 `ch.slopeInc` 严格限至纵坡陡段并将 `braid()` 拆分至 `braidSlopeInc`、移除水缘 `+0.85*sInc` 硬台阶、按流量 `qScale` 与凹凸岸 `shoal` 区分平齐凸岸滩与分级凹岸陡坎，柔化常规溪岸并豁免 `HEAD_KARST_CAVE` 涌泉洞顶）；② **沿河形态丰富化、流量守恒植被河心洲与三角洲入海贯通**：新增 Manning 守恒深潭–浅滩与岩性束窄–展宽（`rLoc∈[0.82,1.26]`）、低坡宽河 Parker 门控流线型植被河心洲（精确双汊 Manning 守恒 `1e-9` + 外岸冲刷展宽 `1.08*wIsl` + 肥沃草土芯与气候匹配河岸树，经共享 `MacroHydro.riverMicroContext` 对接 `WegenerChunkGenerator`/`WegenerFloraClusterer`/`WegenerSurfaceFeatures` 实现浅滩 Shield 漂砾与陡峭凹岸基岩露头）；修复 `MacroHydro.trimDoubleSeaMouthOnce` 开阔海大河口硬裁 `110` 格导致折线短于自身三角洲的问题（按三角洲前伸尺度 `1.25·fr + 56` 动态延拓），并在 `MacroErosion` 统一 `deltaChannelGeom`/`deltaMouthHalfWidth` 实现折线末端切向 C¹ 射流贯通与大河口喇叭展宽阻尼，根除河口半圆形水湾与弧形三角洲封堵；通过延迟 `computeBasinRimSill` Dijkstra 与 `CMemo` 优化使独占 `W5AcceptanceGate` 降至 `~91 ms/chunk`；③ **统一 3D-FastScape 恢复壮观崖壁/桌山/孤立 Butte/岛山与三类恶地分化**：解除 `MountainFastScape` 4 处过阻尼与 `warmHumidKarst` 对齐，引入板应力 ~60° 共轭节理 + 玄武岩盖层完整度场 `caprockIntegrity` 与 1 格亚网格岩性陡崖算子，在分水岭自然演化平顶桌山、孤立多边形 Butte、45°–65° 花岗岩岛山及 `eroded_badlands` 刀脊/盖层风蚀石柱，拆分 `overworld.json` 三类恶地地表并根除 `WegenerFloraClusterer` 恶地枯木地毯刷屏 |
| v4.1 | 2026-12-24 | **0.8.0（Wave 5）统一四大第一性原理引擎重构**：① **河槽-半地堑水文闭环**：`MacroHydro` 升级为侧向 2D 360° 围闭深槽 BFS 校验（仅真 360° 围闭口袋向岩壁回水，敞口半地堑/鞍口保持标准水力宽度 `ww`），并以无约束几何 `1:5` 下降包络 + C1 单调饱和上限 + 纯距离谷界/上游 `backDist` 平滑退场的天然河堤彻底消除开放凹槽悬空水与 1 格竖直 `raiseBanks` 阻水墙（区块与 DH LOD 同源）；② **喀斯特溶洞全链路标记**：`DeepCaverns` 在所有已雕喀斯特溶洞（涌泉洞/暗河/干溶洞）低于 `minSurf4x4 - 4` 的 4×4×4 群系网格覆写 `minecraft:dripstone_caves`（保护地表同时覆盖浅层 4–19m 洞厅与干旱灰岩干溶洞），打通 `DeepCavernsPlanner.detectKarstCaveLandform`、`/wegener info`、`GeologySurveyPayload`（网络协议 `"3"`）与地质锤 HUD 洞穴行；③ **统一三维地层 `MountainFastScape` 引擎（引擎 1）**：将恶地、桌山/方山与克拉通深风化剥蚀岛山统一并入同一套 3D 地层 `K(x,z,y)`（`Geology.strataHardness` + 盖层防穿隧）与 Hortonian 干旱暴雨径流 FastScape PDE，彻底退役 `Relief.java` 三套独立解析模板，在 `samplePlayerDetail` 统一 1 格微崖锐化并令外部 96m `talus` 随 `regimeWeight` 退让；④ **共轭节理化学溶蚀喀斯特引擎（引擎 2）**：以板块主应力 ~60° 共轭节理网 + 化学溶蚀成熟度 $M \in [0,1]$ 取代 28° 规则网格圆锥，连续演化出高原溶沟/落水洞 → 峰丛洼地 → 孤立峰林 → 海岸沉溺峰林全谱（并 C1 平滑 `coastalKarstSeaProx`） |
| v4.0 | 2026-12-23 | **0.7.0（Wave 4H）里程碑**：① 封闭构造断层深槽延展至 `ww + 116`（`TRENCH_MAX_EXTRA = 122`、3 点湾口桥接 `140`、逐槽懒缓存 + 5 点预筛 + `h1q/backPlane/monoReach/c.norm` C1 平滑淡出），根除宽深槽断水与边界假断层；② 第一性原理壮观差异剥蚀重构（全净负向 `<= 0`、消除多因子连乘塌缩、引入干旱台地 Hortonian 暴雨超渗剖析势能、登记第 2 类水平可读性下限，恶地/桌山/岛山/大断崖/喀斯特达地球比例与 27–50 格陡崖落差，同步加固干旱峡谷岩层台阶与 `KarstTarns` 落水洞缘高差上限）；③ 统一只读前向水体微气候接口 `MacroClimate.localClimateAt`（大河冲积廊道低阶地增湿 + 柔和调温，HUD/群系/植被同源）；④ 新增 `WegenerAquaticFloraDecorator` 统一全图浅淡水集群挺水芦苇荡与海草/海带/睡莲分布，并压制原版白噪声散铺、完成陆生散植集群化；⑤ 修复河湖鱼类与鱿鱼生成（方案 B 温度分带 + `add_wegener_river_spawns.json` + 高海拔 `>=2` 格水深 + `spawnOriginalMobs` 轻量淡水投放） |
| v3.9 | 2026-12-22 | Wave 4G (`0.6.4`) 水体真实等高线定界与废堤：惰性 16m 湖岸等势线泛洪与真外泄隘口自洽、彻底废除湖岸/深槽人造堤坝并保留 `<=1.0` 格微缝封口、封闭断层深槽法向贴壁回水与柔和冲积天然堤 |
| v3.8 | 2026-12-22 | Wave 4F (`0.6.3`) 水文地貌精修、极地蓝冰区重制与植被密度对齐（7 项）：封闭断层深槽回水与鞍口 `1:6.5` 封口根除断流；悬谷临谷去凸唇与 `~36°–40°` 基岩分水岭斜坡消除水渠垫岸；咸水退缩湖与盐滩严格热力学+地球化学门控（AI/T/PET）；纯 Java 确定性 `BlueIcePlanner`（蓝冰原/雪浪脊/浅裂隙/实心非对称分层冰塔林 + DH LOD/手册同步）重制 `ice_spikes` 并屏蔽原版冰锥；`LakeShore` 低鞍部宽域自然岸堤收口；贴泽河段微下切对齐大泽水面并将暖湿浅平冲积湖归类为湖泊型大泽；6 个自定义陆地群系草本植被密度回调至原版风格 |
| v3.7 | 2026-12-22 | Wave 4E 全链路精修（11 项）：三角洲非对称前伸单向门控；海洋降雨 `rhGate` 与半步蒸发混合消除海岸直尺突变；悬谷背崖护肩与压薄瀑布岩坎；收缩封闭内流湖盆内下坡路由 + 细谷底定锚 `breachedUpstreamFloor` 根治地上河；大湖 Bouchet–Morton 干旱平流蒸发与外流湖下切双向平衡；咸水湖坡度/淋滤门控纯天然矿物盐滩；大湖水深热惯性岸冰与碎冰缘 P3 统一；平缓河段接缝喇叭口 `backRise`；构造大断崖大河全宽采底与防悬空收槽；单向前向大湖/超级大河局地微气候层；彻底废除旧随机 `coastalShoreIndex` 统一由 `CoastalDynamics` 主导海岸沙滩/石岸 |
| v3.6 | 2026-12-21 | Wave 4C 成矿系统与 P1 收口：克拉通钻石重构为 256m 格网离散胡萝卜状竖直金伯利岩筒（含 `TUFF/BASALT/DEEPSLATE/BLACKSTONE` 暗色超基性角砾围岩与圆穹顶帽，支持地下“顺岩找钻”）；删除 `ore_coal_continental_bg` 并将铁/铜/红石/青金石/金陆壳背景矿压缩至 3%–8% 痕量防软锁；移除夕卡岩 `0.35` 假保底、限定泥炭煤为陆面浅埋 1–16m 沉积/湿润平地覆盖层、火山斑岩铜金与冷古 LIP 解耦、冲积砂金严限高地真物源（`hSrc >= surfY + 8`）；同步清理 `stone_ore_replaceables` 退役非基岩方块与火山群系 `minecraft:ore_infested` 蠹虫石 |
| v3.5 | 2026-12-21 | Wave 4B 海岸动力学第一性重构与精修：双季 2D 风场整流波能（含浅水底摩耗与极地海冰阻尼）、CERC 斜向沿岸输沙与 2D 无散洋流羽流（含切变浮力锋面卷曲）、真实河口 `sedFlux` 供沙、Escoffier 潮棱柱+河口外泄潮汐口、浅架 8 方向岸线回退、热带潮坪-红树林与 O'Brien 湾口锚定分汊注水潮沟树、出海火山岛迎风海蚀-绕射-背风黑砂沙嘴、全岩性/气候海岸沉积选材（区块与 DH LOD 同步）、岩性门控海蚀洞/拱及环礁浑水排斥/蓝洞真碳酸盐校验 |
| v3.4 | 2026-12-20 | Wave 4A 地下岩性/风化层/热液与洞穴重构：全 5 岩省 Heimsath 自上而下风化剖面（消除倒置土壤夹层）、删除沙漠/海滩批量砂岩厚帽、构造域扭曲连续地层与 `g[10]` 真实褶皱倾伏、去 4×4×4 杂斑、拆分 `g[VOLC]` 岩性与 `activeMagmaScore`/`hydrothermal`（剔除冷古缝合线与冷古 LIP）、修复 `isCarbCheese` 并登记 2 项 SPEC 有界妥协 |
| v3.3 | 2026-12-18 | Wave 3B–3C 第一性原理收口：Fu–Budyko 水平衡与去扭曲路由、统一 `Q_ice` / `cirqueHeads` 冰川链、`GreatMarshes` 浅潜水面 $H_{\text{wt}}$（Q5/Q6 方案 A）、`baseFinal` 统一前移 `withRelief` 前与 `WaterMask` 单遍掩膜 |
| v1.0 | 2026-09-23 | 初始版本（游戏性优先重写） |
| v2.0 | 2026-10-04 | 水体方案对齐 |
| v2.8 | 2026-10-08 | R1-R7 顺序推进口径 |
| **v3.1** | **2026-10-10** | **用户批准 B 与从干态选择最低稳定水位；实际湖河与跨区供水守恒** |
| **v3.0** | **2026-10-09** | **重构精简版（1,687 行 → 800 行）** |

**v3.0 变更**：
- 删除历史讨论段落
- 移动详细设计到 design/ 专题库
- 明确"规范期望 vs 当前实现"差异
- 增强与 IMPLEMENTATION/ROADMAP 链接

---

**维护规则**：
- 本文档只写"应该"（目标态），不写"当前"
- 实现状态写在 IMPLEMENTATION.md
- 计划与优先级写在 ROADMAP.md
- 详细设计写在 design/ 专题库
- 规范修订需用户批准

**阅读建议**：
- 新手：先读 §0-3（定位、原则、基准）
- 验收者：重点读 §8-9（验收标准、流程）
- 开发者：配合 IMPLEMENTATION.md 阅读 §5-6
