# 0013 岸堤填方只取同一 owner 侧的切除（M3-D6）

- 状态：已批准（karien，2026-10-20，M3-D6 选项 a）
- 决定：有 owner 接缝（`owner_interfaces`，线段几何，owners 带 side ±1，side 按接缝方向 `(dx,dz)` 的法向 `(dz,−dx)` 判定）时，每个岸堤顶点按其所在 owner 侧记账；某来源在某 owner 侧的填方体积不得超过该来源在同一侧的切除体积。切除按 max-J 分片多边形在接缝处精确裁剪积分（`material/levee_balance.py: cut_by_source_owner`）。超过即 `FAIL_LEVEE_FILL_EXCEEDS_SAME_OWNER_CUT`（材料阶段，确定失败）。符合接缝 “material_import 0 / named-boundary-no-reinjection” 合同：填方不跨 owner 回注。
- 复核器：独立按自身 patch 多边形裁剪积分得到每侧切除，检查 `LEVEE_FILL_WITHIN_SAME_OWNER_CUT`，并核对生成端的按侧填方 `LEVEE_FILL_VOLUME_BY_SOURCE_OWNER_EXACT`。
- 版本：同 0012（生成版本 `r5-localcb-lv2-jb1-20261020`）。无接缝对象不变。
- 人工例：`capabilities-owner-fill`：正例 `c1-owner-seam-fill-same-side`（owner 1:0 侧填 1 ≤ 该侧切除 30）PASS；负控 `c1-owner-seam-fill-exceeds-same-side-rejected`（owner 1:0 侧需填 40，虽小于总切除 92，但大于该侧 30）在材料阶段 FAIL。
