# 早期原型 路线图（2026-10-19）
> 2026-10-21 决策0026：魏格纳从零重构，本文件是 早期原型 的状态/计划记录，移入 history/ 归档；魏格纳现行状态见 [../STATUS.md](../STATUS.md)。

现行状态见 [STATUS.md](STATUS.md)，验收口径见 [SPEC.md](../SPEC.md)。本页只列**接下来按顺序做什么、做到什么算完成、哪里要你拍板**。旧版（10-10 的两周 R4 计划及其后叠加的进度横幅）已移至 [ROADMAP-20261017.md](ROADMAP-20261017.md)。

## 已完成

- R1 板块与地壳、R2 宏观地形与气候、R3 边界地貌：已验收并冻结（[决策 0001](decisions/0001-r1-r3-frozen.md)）。
- 水文方向定为 Streams 风格有限对象直接生成（[决策 0002](decisions/0002-streams-first-hydrology.md)）；SC1（斜河连通）与 JH1（端口水面）在人工例上通过。
- 仓库重组阶段 0–3：文档归位、旧工具归档、当前候选提取到 `research/wegener_lab/` 并复现 36 例回归（[决策 0003](decisions/0003-repository-restructure.md)）。
- **M1 局部 Cb 上界**（D1 已批准）：[决策 0004](decisions/0004-local-cb-bound.md)；原端点达到目标深度且 `Cb+J≤5`，回归不退化。
- **M2 完整制造域**：m1-full-05 在原四曲线 4096 节点制造域上 **PASS，0 失败、0 未定**（几何、材料、接口、事务）。途中获批：[0005 格点验收](decisions/0005-grid-point-acceptance.md)、[0006 汇流端帽水头](decisions/0006-junction-endcap-head-bound.md)、[0007 岸堤沉积](decisions/0007-bank-fill.md)、[0008 最近点切线下坡](decisions/0008-nearest-tangent-direction.md)、[0009 汇流水面](decisions/0009-junction-blend.md)、[0010 节点水池](decisions/0010-node-pool-direction.md)。结果见 [m1-local-cb-bound/RESULT.md](../research/experiments/m1-local-cb-bound/RESULT.md)。该域非 seed7，未接生产。
- **M3 一般地形覆盖**：非线性真床湿界（[0015](decisions/0015-grid-points-every-nonlinear-bed.md)）、halo 下坡（[0011](decisions/0011-halo-own-water.md)）、端口与 owner 接缝上的岸堤（[0012](decisions/0012-no-fill-on-port-faces.md)、[0013](decisions/0013-fill-same-owner-cut.md)）、P4 端口接缝跨运行证明（[0014](decisions/0014-p4-port-seam-proof.md)）、组事务原子性；人工例与独立复核 54/54 通过，P4 切片（A2、B4、B2 两 owner）全部 PASS、0 未定，完整域 m1-full-07 PASS。见 [M3 计划与进度](../research/experiments/m3-general-terrain/PLAN.md)。

## 待你决定

| 编号 | 决定 | 影响 |
| --- | --- | --- |
| D2 | 代码备份推到哪里（建议私有 GitHub），20 GB 证据备份到哪个盘 | 目前只有本地分支 `restructure/base` |
| D3 | 是否执行重组阶段 4（`preview/` 冻结为只读证据库）与阶段 5（Java 拆为 `core`／`minecraft`，会移动冻结代码） | 各自单独批准 |
| D4 | 是否另设一条“实用基线”水文（分块 priority-flood＋汇流＋stream-power 侵蚀，按容差验收）作为发布默认 | 模型方向变更，不在重组范围内 |

## 里程碑（按顺序）

| 里程碑 | 内容 | 完成标准 |
| --- | --- | --- |
| ~~M1 局部 Cb 上界~~ | 已完成（见上） | — |
| ~~M2 完整制造域~~ | 已完成：m1-full-05 PASS（见上） | — |
| ~~M3 一般地形覆盖~~ | 已完成（见上） | — |
| **M4 真实区域** | seed7 真实湖河；seed 7／42 严格跨区；顺序、缓存、淘汰重放 | 真实区域结果完整、跨区一致、可复现 |
| **M5 费用与性能** | 同次完整冷启动统一计量时间、内存、覆盖；Python 与 Java 费用标定 | 有界、可复现的成本报告；不超已登记预算 |
| **M6 移植到模组** | 以 `research/` 输出生成 golden 夹具，Java 生成服务逐项复现后接入 | Java 与 golden 一致；`offlineCheck` 绿；替换旧 `legacy-coupled` 路径 |
| **M7 游戏内验收** | Minecraft 实际落块、跨 chunk 连续、无干河床／孤立水块；产品性能 | MC 验收矩阵通过后发布 |

R5（侵蚀与沉积）不再单列：其剩余项（岩性 K 进入下切、汇流泥沙不重复、湖盆／岸／溢出口保护）随 M2–M4 的材料与床面验收一起收口。

## 做事方式

- 代码只改 `research/wegener_lab/`（或模组 `src/`），实验在 `research/experiments/<id>/` 写配置与结论，不再复制整份代码到新的 `preview/` 目录。
- 每个获批的模型或规范变化写一条 `docs/decisions/` 记录，之后直接引用，不重复确认。
- 冻结的 R1–R3 输出、累计 5 格侵蚀上限、显式失败与身份规则保持不变。

## 风险

| 风险 | 缓解 |
| --- | --- |
| 研究模型与 Java 模组继续分叉 | M6 以 golden 夹具为移植合同，先比对再接入 |
| 精确证明式验收让每一步代价过高 | D4 的实用基线；分层测试（快速／回归／验收） |
| 证据只在本机 | D2 尽快确定备份位置 |
| 完整运行依赖 Windows 绝对路径 | M2 起把剩余数据移入 `research/fixtures/` 并改用仓库相对路径 |
