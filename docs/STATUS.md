# 魏格纳项目状态

**更新日期**：2026-10-21
**性质**：本文件是魏格纳的现行状态统领文件（承 早期原型 决策0003 的「唯一现行状态」规则；早期原型 自身的历史状态记录在 [history/STATUS.md](history/STATUS.md)，与本项目状态无关）。文档冲突时以本文件与 [decisions/](decisions/) 最新决策为准。

## 项目定义（一句话）

按 [SPEC.md](SPEC.md) 从零重构的 Minecraft 1.21.1 世界生成模组：板块构造 → 地壳场 → 宏观地形+气候 → 边界地貌 → 有限河湖水系 → 侵蚀与材料 → 真实落块；全链到游戏内可玩可发布（决策 [0025](decisions/0025-wegener-fork.md) 假设 A2、[0026](decisions/0026-from-scratch-rebuild.md)）。

## 当前状态（2026-10-21）

| 项 | 状态 |
| --- | --- |
| 构建策略 | **香草底盘增量替换**（决策 [0027](decisions/0027-vanilla-chassis-incremental.md)）：W0 香草底盘 → W1 宏观地形 → W2 气候群系 → W3 水文 → W4 侵蚀材料 → W5 全链验收，每阶段游戏可运行、可 A/B 对比 |
| 设计立场 | **一切模型/规范决定从第一性原理重新论证**（决策 [0028](decisions/0028-first-principles-design.md)）；SPEC 原则与尺度、D1–D11、实测教训保留，0001–0024 仅作参考 |
| 源码 | **W0 香草底盘已实现**（2026-10-22）：`WegenerChunkGenerator` 零覆盖继承 `NoiseBasedChunkGenerator`，注册 `wegener:wegener_noise`；预设 `wegener:wegener`（主世界用我方生成器，下界/末地照香草）并入 normal 标签（创建界面可见） |
| 构建 | 最小 ModDevGradle 构建（MC 1.21.1 / NeoForge 21.1.250 / Java 21 / Gradle 8.9），`gradlew build --offline` 通过，产物 `wegener-0.1.0.jar` |
| W0 验证 | **实测**：离线编译通过；专用服务器 `level-type=wegener:wegener` 完整生成出生区域并干净停机（本地 `run/logs/latest.log`，无 level-type 回落警告）；level.dat 落盘 `wegener:wegener_noise`。**推断**：同种子输出与香草一致（零覆盖继承，反编译源证据：`NoiseBasedChunkGenerator` 无新增随机源）。**待用户**：客户端创建世界界面选魏格纳世界类型做 in-game 确认 |
| 调试工具 | `/wegener map [radius] [step] [interval] [cx] [cz]`（服务器命令，控制台/RCON 可用）：导出生物群系图 + 海拔等高线图（标注水体/海岸线）+ 图例到 `run/wegener-maps/`。实测：385² 样本（r768/st4）约 3.5 分钟，后台线程执行不阻塞 tick，进度每 10% 记日志 |
| 地形链 | **W1-S1 已接管地形基底（L0/L1）**：板块场（48 块幂律权重 Voronoi）+ 均衡/构造高程经 `wegener:macro_height` 替换 final_density；实测新世界生成无错、高程图呈板块结构（大块陆洋、边界山带+海沟）。剩余：板块统计门禁、陆地占比校准、W2 群系层（当前群系仍香草噪声，与地形不匹配——已登记限制）。**S2 首批标定数据（探针 tools/plate_stats.py，2026-10-22，seed 2115）**：全周期陆地 34.1%（目标 35–45，已近）；7 大板块合计 68.1%（目标 85–92，**待校准**：小板块权重需压小）；出生窗 ±2048 陆地 0%（原点恰在大洋板块，非 bug）。教训：外部图像分析结论不可作验收依据，数值探针为准（D10） |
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
