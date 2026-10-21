# 魏格纳（Wegener）

以早期原型既有文档为规范、**几乎从零重构**的 Minecraft 世界生成模组：板块构造 → 地壳/气候 → 宏观地形 → 边界地貌 → 有限河湖水系 → 侵蚀与材料 → 真实落块。游戏性优先、确定性（种子+版本+参数进身份）、有界成本、无装饰层。

**状态：从零重构已开始（2026-10-21，决策 [0026](docs/decisions/0026-from-scratch-rebuild.md)）。** 只继承 `docs/` 文档；早期原型 的代码、研究包、工具脚本一律不接手（原件在 `<workspace>/早期原型`，需要旧事实时回原仓查阅）。当前 `src/` 仅有最小骨架（入口 + mods.toml + pack.mcmeta），`gradlew build` 离线通过。

## 目录

| 路径 | 内容 |
| --- | --- |
| `src/` | **新代码**（从零重建；当前仅最小骨架） |
| `docs/` | 继承的规范与知识库：SPEC（P1–P9 原则与尺度）、ENGINEERING_DISCIPLINE（D1–D11）、PARAMETERS（参数登记口径）、design/、decisions/（0001–0024 为 早期原型 历史，0025 起为魏格纳） |
| 根目录构建文件 | 最小 Gradle 构建（ModDevGradle 1.0.24），`mod_id=wegener`；检查门禁随新代码逐步重建 |

## 文档使用规则（决策 0026）

- SPEC/纪律/PARAMETERS 作为**规范与教训库**继续有效；
- 但 docs 中对代码状态的描述（STATUS 的 M1–M3、冻结门禁数字等）描述的是 **早期原型 的代码**，对魏格纳一律视为未实现、需重新验收；
- 规范级结论（如 P8 禁迭代、格点验收口径、水深上限）在对应模块开发时逐条重申是否采用，不自动继承「已通过」。

## 技术基线

Minecraft 1.21.1 / NeoForge 21.1.250 / Java 21 / Gradle 8.9（wrapper 已含）；海平面 63。

## 构建

```powershell
Set-Location <workspace>/wegener
./gradlew.bat build
```

Git 仓库分支 `main`；删除的接手材料在 Git 历史（提交 `6abd5c1`）中留有记录。

## 下一步（待与用户确认）

从零重构的第一个模块与顺序：候选为按 R1 板块几何起步，或先搭新架构骨架与验收框架（分层测试：快速/回归/验收）。
