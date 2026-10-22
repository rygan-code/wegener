# 魏格纳（Wegener）

以早期原型既有文档为规范、**几乎从零重构**的 Minecraft 世界生成模组：板块构造 → 地壳/气候 → 宏观地形 → 边界地貌 → 有限河湖水系 → 侵蚀与材料 → 真实落块。游戏性优先、确定性（种子+版本+参数进身份）、有界成本、无装饰层。

**当前状态只看 [docs/STATUS.md](docs/STATUS.md)。**

## 目录

| 路径 | 内容 |
| --- | --- |
| `src/` | **新代码**（从零重建；当前仅最小骨架） |
| `docs/` | 现行文档：[STATUS](docs/STATUS.md)（状态统领）、[SPEC](docs/SPEC.md)（规范统领：P1–P9 原则与尺度）、[ARCHITECTURE](docs/ARCHITECTURE.md)（架构基线：现行定论重写版）、[ROADMAP](docs/ROADMAP.md)（W0–W5 路线图）、[ENGINEERING_DISCIPLINE](docs/ENGINEERING_DISCIPLINE.md)（D1–D11）、[PARAMETERS](docs/PARAMETERS.md)（参数登记口径）、design/、decisions/（0001–0024 为 早期原型 历史参考、无约束力，0025 起为魏格纳现行） |
| `docs/history/` | 早期原型 的状态/计划/交接记录归档（STATUS、ROADMAP、IMPLEMENTATION、RESTRUCTURE_PLAN 均在此），只读 |
| 根目录构建文件 | 最小 Gradle 构建（ModDevGradle 1.0.24），`mod_id=wegener` |

**与 早期原型 的关系**：两个项目完全独立。早期原型（`<workspace>/早期原型`）的代码、研究包、工具一概不接手；本仓现行文档中的 `../preview/…`、`../research/…` 链接指 早期原型归档的对应位置（断链约定）。决策 [0025](docs/decisions/0025-wegener-fork.md)（立项）→ [0026](docs/decisions/0026-from-scratch-rebuild.md)（推翻继承、从零重构）。

## 技术基线

Minecraft 1.21.1 / NeoForge 21.1.250 / Java 21 / Gradle 8.9（wrapper 已含）；海平面 63。

## 构建

```powershell
Set-Location <workspace>/wegener
./gradlew.bat build
```
