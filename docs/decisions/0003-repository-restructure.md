# 0003 仓库重组：单一研究包、文档集中、证据库出 Git

- 状态：阶段 0–3 已批准（2026-10-18）；阶段 4（`preview/` 改名冻结）与阶段 5（Java 拆分、移动冻结代码）待单独批准
- 决定：
  1. 现行文档集中到 `docs/`，历史文档到 `docs/history/`；`docs/STATUS.md` 是唯一现行状态。
  2. 当前水文候选代码提取为 `research/` 下唯一一份 Python 包，固定输入进 `research/fixtures/`；新实验不再复制代码。
  3. `preview/` 作为实验证据库，不进 Git，另行备份。
- 依据：[docs/history/RESTRUCTURE_PLAN.md](../history/RESTRUCTURE_PLAN.md)。
