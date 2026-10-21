# 0023 路段目标水深上限 4 格（D-M4-9）

- 状态：已批准（karien，2026-10-20，D-M4-9 选项 a“Cap at 4”），已实现。
- 背景：原 frame0 深度公式 minDepth + depthScale·√(Q·slope) 对真实 seed7 大河给出 3.9–25.2 格目标水深（Q 至 1.5e6），而模型总切深上限为 5 格（0004），新 P4 已用去部分；真实地形单路段切片因此 21,751 处 `COMPLETE_CORE_DEPTH` FAIL。m1 路段深约 2.4，未触发。
- 决定：每个路段的目标水深 d = min(原生深度, 4 格)。更深的水只来自水头高于低地（谷底、湖），从不额外下切。5 格总切深上限与 0004 不变。
- 实现：生成器 `spatial/generator.py`（`DEPTH_CAP=4`，路段 `depth`=有效深度，另记 `native_depth`）；生成版本 `streams-sc1-jh1-p4-continuous-source-r9-localcb-lv4-jb1-ps1-lk1-wb1-dc4-20261020`。复核器 `independent/check_generation.py`（`UNCHANGED_ROLE_SOURCE_FIELD` 的 depth 期望为 min(源深度,4)，新增 `ROLE_NATIVE_DEPTH_RECORDED`，核心深度用 min(源深度,4)）、`independent/sc1_contract.py`（SC1 基础系数用同一有效深度）。
- 人工例 `capabilities-depth-cap`（由 flat-river-sea 派生，PL 床 64、水头 63）：正例 `m4-0023-native-depth-9-capped-at-4`（原生深度 9，按 4 切 1+4=5）PASS；负控 `m4-0023-capped-depth-still-beyond-cut-cap-rejected`（床抬高 1 格，需切 6>5）FAIL。复核器负控 `audit/depth_cap_tamper_check.py`（`logs/m4-0023-tamper/report.json`）：生成结果声称目标深度 9 → `UNCHANGED_ROLE_SOURCE_FIELD` FAIL；一个顶点 J 超过上限 → `SHARED_NODE_CAP` 等 FAIL。
