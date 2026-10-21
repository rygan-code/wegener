# 决策 0025：魏格纳（Wegener）立项——立项与早期原型规范承接


> **2026-10-21 决策0026：本决策的假设 A1（继承成果改名继续）已被用户推翻**——魏格纳改为几乎从零重构，只继承文档。其余假设 A2–A4 未推翻。见 [0026](0026-from-scratch-rebuild.md)。

**日期**：2026-10-21
**项目**：魏格纳（本文件起为本项目决策链的延续；0001–0024 为 早期原型 历史决策，继续有效）
**状态**：已执行（身份改名与源码移植已完成并提交 Git）；四项方向假设按推荐默认执行，**用户保留推翻权，推翻时按新决策记录并回滚相应部分**

## 背景

用户指示：在 `<workspace>/wegener` 下依据早期原型既有文档开发新模组，并正式开工；开工前需与用户确认「文档对不对、目标是什么」。已向用户全文报告文档核对结论（四项张力点）并提交四项结构化确认；未收到逐项回答，按明示推荐默认继续。本决策如实记录该状态，不冒称逐项批准。

## 文档核对结论（2026-10-21，实测档）

1. 文档效力规则沿用 早期原型 README：**现状只看 `docs/STATUS.md`，冲突以它为准**（STATUS 更新至决策0024）。
2. ROADMAP（10-19）落后于 STATUS：M1–M3 完成后，性能改造获批落地、**M4 真实区域未运行**（外推 319 h 超 12 h 上限）、当前候选 **NO_GO 未接生产**。
3. SPEC 正文水文章节（§5.5 等）描述的精确水文模型已退役（决策0002 改 Streams 直接生成）；SPEC 的原则/尺度/验收口径继续有效，水文细节以 decisions 0001–0024 为准。
4. ENGINEERING_DISCIPLINE 首行旧链接已修复（指向现行 SPEC.md §1）。

## 四项方向假设（推荐默认，可推翻）

| 编号 | 假设 | 内容 |
| --- | --- | --- |
| A1 | 继承成果，改名继续 | 冻结的 R1–R3 Java 代码移植为起点（已完成）；水文按研究线继续（M4 真实区域 → M5 费用 → M6 移植 → M7 游戏内验收） |
| A2 | 最终目标＝完整链到游戏内可玩 | R1–R7 全链收口：真实种子河湖验收、跨区一致、费用有界、实际落块无干河床/孤立水块，可发布 |
| A3 | 文档全盘继承为起点 | STATUS 为现状权威；SPEC 的 P1–P9 与尺度、纪律 D1–D11、PARAMETERS 参数登记制、决策 0001–0024 继续有效；后续修订新开决策 |
| A4 | 技术基线不变 | MC 1.21.1 / NeoForge 21.1.x / Java 21，平台行为研究（D1 纪律的证据）继续可用 |

## 已执行的改名（行为中性，地形算法身份串未动）

- `gradle.properties`：`mod_id=wegener`、`mod_name=Wegener`、`mod_group_id=com.wegener`（mod_name 用 ASCII，避开发行工具链的 Unicode 风险；中文名「魏格纳」出现在 description 与文档）。
- `settings.gradle`：`rootProject.name = 'wegener'`。
- Java：包 `com.wegener`；核心类统一采用 `Wegener*` 命名（8 个类，含入口 `Wegener.java`，`MODID="wegener"`）。
- 资源与注册 ID：`wegener:*`（noise_settings、world_preset、dimension_type、biome_source、generator 等）。
- 算法身份串（如 `minecraft-scale-ridge-macro-…`）不含 早期原型 字样，保持原值，以延续冻结验收的谱系。

## 遗留的悬案（不随本决策自动解决）

- wegener ROADMAP 的 D2（代码/证据备份去向）、D3（重组阶段 4/5）、D4（实用基线水文）仍待用户拍板，对本项目同样适用。
- `neoforge.mods.toml` 的 issueTrackerURL 是占位符（`github.com/wegener/wegener`），发布前需定真仓库。
- `tools/`、`tests/`、根目录三个验证脚本仍是 早期原型 时代的路径与命名，作为参考资产保留；启用哪个再改哪个。

## 证据

- 移植与改名：本仓 Git 初始提交 `魏格纳初始化：搭建项目骨架与规范文档`。
- 复制完整性核对（docs 102/102、tools 94/94、tests 4/4、src 300/300、wegener_lab 无 logs 269/269）：见根 README「材料准备」记录及当时会话核对输出。
