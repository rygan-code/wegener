# 魏格纳项目状态

**更新日期**：2026-10-23
**性质**：本文件是魏格纳的现行状态统领文件（承 早期原型 决策0003 的「唯一现行状态」规则；早期原型 自身的历史状态记录在 [history/STATUS.md](history/STATUS.md)，与本项目状态无关）。文档冲突时以本文件与 [decisions/](decisions/) 最新决策为准。

## 项目定义（一句话）

按 [SPEC.md](SPEC.md) 从零重构的 Minecraft 1.21.1 世界生成模组：板块构造 → 地壳场 → 宏观地形+气候 → 边界地貌 → 有限河湖水系 → 侵蚀与材料 → 真实落块；全链到游戏内可玩可发布（决策 [0025](decisions/0025-wegener-fork.md) 假设 A2、[0026](decisions/0026-from-scratch-rebuild.md)）。

## 当前状态（2026-10-23）

| 项 | 状态 |
| --- | --- |
| 构建策略 | **香草底盘增量替换**（决策 [0027](decisions/0027-vanilla-chassis-incremental.md)）：W0 香草底盘 → W1 宏观地形 → W2 气候群系 → W3 水文 → W4 侵蚀材料 → W5 全链验收，每阶段游戏可运行、可 A/B 对比 |
| 设计立场 | **一切模型/规范决定从第一性原理重新论证**（决策 [0028](decisions/0028-first-principles-design.md)）；SPEC 原则与尺度、D1–D11、实测教训保留，0001–0024 仅作参考 |
| 源码 | **W0 香草底盘已实现**（2026-10-22）：`WegenerChunkGenerator` 零覆盖继承 `NoiseBasedChunkGenerator`，注册 `wegener:wegener_noise`；预设 `wegener:wegener`（主世界用我方生成器，下界/末地照香草）并入 normal 标签（创建界面可见） |
| 构建 | 最小 ModDevGradle 构建（MC 1.21.1 / NeoForge 21.1.250 / Java 21 / Gradle 8.9），`gradlew build --offline` 通过，产物 `wegener-0.1.0.jar` |
| W0 验证 | **实测**：离线编译通过；专用服务器 `level-type=wegener:wegener` 完整生成出生区域并干净停机（本地 `run/logs/latest.log`，无 level-type 回落警告）；level.dat 落盘 `wegener:wegener_noise`。**推断**：同种子输出与香草一致（零覆盖继承，反编译源证据：`NoiseBasedChunkGenerator` 无新增随机源）。**待用户**：客户端创建世界界面选魏格纳世界类型做 in-game 确认 |
| 调试工具 | `/wegener map [radius] [step] [interval] [cx] [cz]`（服务器命令，控制台/RCON 可用）：导出生物群系图 + 海拔等高线图（标注水体/海岸线）+ 图例到 `run/wegener-maps/`。实测：385² 样本（r768/st4）约 3.5 分钟，后台线程执行不阻塞 tick，进度每 10% 记日志 |
| 地形链 | **板块形状层已关闭（0045）**：递归断层分裂（分形+扰动）+ 断层粗糙度噪声 + 活动带碎裂 + ROOT=25600/50000² 口径。**0049 应力穿透 + 0050 线状山系与干净海洋（2026-10-23，用户第二轮行星地质批评）**：山系脊线在断层坐标系各向异性生成（平行断层=成带不成斑，视觉复检 2-4 条平行主脊+脊间谷地）；深海压平+远场陆上门控（云雾台地清零）；小板块山门控（同心圆清零）；碎屑岛六源逐个消灭（地壳高频/域扭曲高倍频/门控跨海面/陆表海起伏/撕裂域 λ90/断层粗糙度高倍频——地壳场只剩 λ≥1024 慢场，撕裂域整体退役，D6 单一板块域）；海平面死区 V 形起伏包络+贴面吸附（海岸平滑，无岛雾）。门禁全绿：44.0%/48/68.9%/0.044（CRUST_THRESHOLD 两度重标定 −0.075→−0.13，D5）。已知近似（D9）：海岸粗糙度与火山岛弧推迟 W4；80000² 下 ~3 周期；静态快照。**W1 收尾门禁 Gradle 化（0045）**：`./gradlew w1Check`（8 种子 × 5 指标 + P6 确定性）；`offlineCheck` = build + w1Check；首跑抓出高程越界（937>700）→ MAX_HEIGHT=680 钳制。**W1 关闭，下一步 W2 气候群系** |
| 地形链 R1–R7 | 其余层 L2–L4 未实现（W3 水文起）；早期原型 验收结论不描述本项目（0026/0028） |
| Git | 分支 `main`；决策0026 清场重构后为本仓干净起点 |

## 文档体系（现行 vs 归档）

| 文件 | 角色 | 状态 |
| --- | --- | --- |
| [SPEC.md](SPEC.md) | **规范统领**：目标、原则 P1–P9、尺度、验收标准（只写「应该」） | 继承有效；顶部已加魏格纳适用边界注记（§8 状态标记属 早期原型 谱系、退役水文章节仅作历史） |
| [ENGINEERING_DISCIPLINE.md](ENGINEERING_DISCIPLINE.md) | 过程统领：纪律 D1–D11 | 继承有效，链接已修 |
| [PARAMETERS.md](PARAMETERS.md) | 参数登记制（P2） | 登记口径有效；顶部已加边界注记（继承默认值逐模块重申，标定证据在 早期原型归档） |
| [ARCHITECTURE.md](ARCHITECTURE.md) | **架构基线**：现行定论的重写版（成因链、六层、板域、Streams、缓存/身份串、MC 接线） | 现行（2026-10-21 用户批准定稿）；早期原型架构快照退役至 history/ |
| [ROADMAP.md](ROADMAP.md) | **路线图**：W0–W5 阶段阶梯（香草底盘增量替换） | 现行（2026-10-21，决策0027） |
| [decisions/](decisions/) | 决策链：0001–0024 早期原型 历史参考（0028 降级，无约束力）；0025 起为魏格纳现行 | 现行 |
| [design/](design/) | 专题设计库 | 设计层知识继续有效 |
| [history/](history/) | 早期原型 状态/计划/交接归档（2026-10-21 起 STATUS/ROADMAP/IMPLEMENTATION/RESTRUCTURE_PLAN 也在其中） | 只读 |

**断链约定**：现行文档中的 `../preview/…`、`../research/…` 路径指 早期原型归档（`<workspace>/早期原型`）的对应位置，不在本仓内。

## 待用户决定

1. 仓库托管与 `issueTrackerURL` 占位符（发布前）。

## 工作方式

代码只进 `src/`；每个获批的模型/规范变化写一条 `decisions/` 记录；设计从第一性原理论证（0028），早期原型 决策仅作参考；平台行为假设必须有源码证据（D1）。
