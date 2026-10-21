# 0017 固定 owner/区域接缝允许一级下台阶（D-M4-2）

- 状态：已批准（karien，2026-10-20，D-M4-2“放宽为面连通、允许一级下台阶”），已实现（只改独立复核）。
- 背景：SC1 owner 接缝要求上游每个水方块在下游同层有面接收者。B2 在 x=4095/2（紧邻节点 n:32,32）处发现真实反例：z 2050..2055 上游水 61..64、下游水 61..63，水面跨缝下降一级。M4 的区界不能挪。
- 决定：跨固定 owner/区域接缝，上游每个水方块在下游同层或恰低一级有水（不得有缺口）；下游水顶不得高于上游水顶（不得向上）；至少一个上游方块有下游接收。
- 实现：`independent/port_contract.py`（`OWNER_INTERFACE_EVERY_UPSTREAM_WATER_BLOCK_HAS_FACE_RECEIVER` 改为同层或低一级，新增 `OWNER_INTERFACE_SEAM_NEVER_UPWARD`）与 `independent/seam_cross_check.py`（`independent-p4-seam-cross-run-v2-step1`，`SEAM_UPSTREAM_WATER_HAS_FACE_RECEIVER` 同上，新增 `SEAM_NEVER_UPWARD`）。生成器不变。
- 人工例：输入 `actual/source-attempt-06-m4-step`（同 attempt-05 数值，接缝改回 x=4095/2）。见下方结果。
- 结果：完整四路段域加 x=4095/2 接缝，两 owner 各自独立生成（`logs/m4-0017-full-01-owner-east`、`-west`，各约 3,550 s），均 PASS、0 失败、0 未定、水方块 43,002；跨运行接缝证明 PASS（106 个共享顶点、128 个跨缝面接收），组审计 PASS，可提交（未发布）。z 2050..2055 的 6 处一级下台阶被接受。负控 `audit/seam_step_check.py`（`logs/m4-0017-full-step-audit/report.json`）：两级台阶、缺口 → `SEAM_UPSTREAM_WATER_HAS_FACE_RECEIVER` FAIL；向上 → `SEAM_NEVER_UPWARD` FAIL。
- 注：只保留 32→31、33→32 两路段的切片（`logs/m4-0017-step-01`）接缝同样 PASS，但两 owner 各有 1 处 `COMPLETE_WET_ROLE_DIRECTION`（三角 2111:2046:1，33→32 上游端）；这是切片把汇流节点 n:33,32 变成源端所致，完整域无此失败（旧 m3-b2 x4095 切片亦同）。
