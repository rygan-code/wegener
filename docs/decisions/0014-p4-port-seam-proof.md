# 0014 P4 端口接缝的证明口径（M3-D4）

- 状态：已批准（karien，2026-10-20，M3-D4 选项 a；生成端接缝装配改动于同日批准“Change it now”），已实现。
- 决定：真床为租借 P4 Gb 的端口接缝，以下三项同时成立即证：(1) 接缝两侧共享顶点的 H、J、fill（0007）、φ 逐位相等；(2) 两侧使用同一 P4 绑定（同一 p4_root、同一封存数值输入）；(3) 跨接缝的实际方块面连通。不另要求跨接缝的连续真床证明。
- 实现：生成端 `assembly/ports.py` 对租借 P4 真床改为逐格点逐位记录接缝（`p4-seam-vertex-bitwise-v1`：接缝两侧两条格线上每个共享顶点的 H、fill、最大 J、各路段 φ 与 j，加 P4 绑定与其摘要），不再报 `UNRESOLVED_OWNER_SEAM_TRUE_FIELD` / `NONAFFINE_TRACE`；仿射/PL/双线性旧路径不变。生成版本 `streams-sc1-jh1-p4-continuous-source-r6-localcb-lv2-jb1-ps1-20261020`。
- 复核器：`independent/port_contract.py` 的 P4 分支独立重推同一顶点记录并要求逐位相等、同一绑定，其余列闭合、两 owner 回执、跨缝方块面交付照旧；`independent/seam_cross_check.py` 对两次独立生成的结果做跨运行证明（同一共享顶点集逐位相等、同一 P4/gross 绑定、上游每个水方块有同层下游面接收且至少一对）。
- 人工例：输入 `actual/source-attempt-05-m3b2`（路段 32→31 上 x=4049/2 的 owner 接缝）。owner-west 与 owner-east 各自独立生成同一关联组（`logs/m3-b2-owner-west-02`、`-east-02`），两者均 PASS、0 未定；跨运行证明 PASS（110 个共享顶点、109 个跨缝面对）。负控：把 B 侧一个共享顶点的 H 改动 2^-40 → `SEAM_VERTEX_BITWISE_H` FAIL；改 P4 绑定 → `SEAM_SAME_P4_BINDING` FAIL（`logs/m3-b2-cross/report.json`）。
- 注意：先试的 x=4095/2（紧邻节点 n:32,32）处，河带横向边缘有上游水方块没有同层下游面接收（SC1 接缝规则的真实方块级性质），不是本决定的问题，但在 M4 固定区界上可能出现，需留意。
