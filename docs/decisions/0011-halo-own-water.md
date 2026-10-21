# 0011 模板 halo 的下坡判定只看本路段拥有的水

- 状态：已批准（karien，2026-10-19，A4 选项 b“Own water only”）
- 决定（只改独立复核）：SPATIAL_RULES §7 第3项对“新模板 halo owner”的下坡检查，只作用于该路段拥有的水。对一个湿片：
  1. 先判定在该片上适用（`湿 ∩ φ_r > 0` 面积为正）的路段；
  2. 若其中有路段的下坡检查在该片通过（控制向量点积均非正、0008 最近点切线通过，或 0010 节点水池），则这片水属于该路段，其他路段仅因模板 halo 覆盖而对它的检查跳过（`COMPLETE_WET_ROLE_DIRECTION_HALO_OWNED_ELSEWHERE`）；
  3. 没有适用路段认证的水（如湖/海 mask 内的水，或适用路段自身未通过）仍按 0008 的最近点切线对 halo 路段判定（`COMPLETE_WET_ROLE_DIRECTION_HALO`）。
- 同时（复核器收紧，已在批准范围内）：0008 的证书在单侧单调判不出时，改用**两候选距离比较**：一侧的距离平方 `D(t)=|γ(t)−p|²`（四次式）用精确 Bernstein 下界证明严格大于另一侧某个已达到的值，即确定最近点所在一侧；仍判不出才是 UNKNOWN。
- 不变：生成器、模型、阈值；0006、0008（其余）、0010。
- 人工例：`capabilities-halo/halo-hairpin-junction-sea`（发夹形 r00：起点切线 +x、终点切线 −x）PASS——其 halo 覆盖的 r01 水由 r01 认证而跳过，r00 自身带内 85 处“两个近等最近点”由两候选证书判定通过。负控 `halo-hairpin-shelf-rejected` 与 `jb1-pool-edge-above-node-rejected`：节点下游的湖架使 r01 自身水沿 r01 最近切线上升，`COMPLETE_WET_ROLE_DIRECTION` 失败（真实的本路段逆流，保留为负控）。
