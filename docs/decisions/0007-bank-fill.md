# 0007 岸堤沉积（LV1 bank fill）

- 状态：已批准（karien，2026-10-19，决策卡“Bank fill (levee)”，即提案选项 A）。原“登记岸带”提案经实测在本域无法闭合，已撤回（见文末）。
- 决定：E 的闭岸规则（SPATIAL_RULES §3、§7 第5项）的一部分，**事先登记**，不是失败后的补丁。在 H（含 JH1）与 J 定案之后，生成器执行一次沉积：
  1. 岸堤圈 = 所有满足下列条件的网格顶点 `v`：`v ∉ E`；`v` 是某个湿顶点 `w ∈ E`（`H_w > G_w`）的四邻；且 `H_v > G_v`。其中 `G = Gb − J`（精确真床减切除）。
  2. 每个岸堤顶点取 `d_v = up64(H_v − G_v)`（不小于精确差值的最小 binary64），其他顶点 `d = 0`。最终床 `G' = Gb − J + D`，`D` 为固定网上以 `d` 为节点值的分片线性场。于是 `G'_v ≥ H_v`，岸堤格点为干（水深 ≤ 0）；超出精确 H 的部分小于一个 binary64 ulp，这与现有“系数为规范 binary64”的约定一致（精确代数差值不是有限系数）。
  3. 宽度恒为 1 圈：只填与湿列相邻的那一圈；H、J、φ、E 和湿列集合都不改变。
  4. 不能这样闭合即 **FAIL**：岸堤顶点在硬自然保护内（`FAIL_LEVEE_RING_PROTECTED`）；找不到具名材料来源（`FAIL_LEVEE_NO_MATERIAL_SOURCE`）；所需填方超过来源切除量（`FAIL_LEVEE_FILL_EXCEEDS_SOURCE_CUT`）。网格外的邻点不填，仍由外岸检查判定。
- 材料来源与结算：每个岸堤顶点的填方取自一个具名角色的切除——其湿邻点中 φ 最大的角色（相同按原 order/ID）；若湿邻点只因湖/海 mask 而湿，则取以该 mask 为接收（其次为来源）的角色。体积 `∫D` 在固定网上精确（每三角 `面积/3 × Σd`），按来源累计。该来源的切除就地沉积 `fill`，只把 `cut − fill` 送入原材料网络结算（`material/levee_balance.py`，`material.json` 的 `levee` 记录 cut、fill、net）。材料只结算一次；`Cb + J ≤ 5` 不受影响（填不是挖）；SPATIAL_RULES §7 第7项满足——这是生成器的沉积步骤，方块装配只读取生成器给出的 `fill`，写块时不补水、不改 H/G。
- 版本：生成版本标识改为 `streams-sc1-jh1-p4-continuous-source-r3-localcb-lv1-20261019`（`spatial/generator.py`、`assembly/ports.py`、`independent/port_contract.py`）；新模块 `spatial/levee.py`（`lv1-bank-fill-r1-20261019`）。
- 独立复核（不导入生成器）：独立重推岸堤圈；每个岸堤顶点 `d` 等于独立算出的 up64（`LEVEE_RING_FILL_EXACT_UP64`），其余为 0（`LEVEE_ZERO_OUTSIDE_RING`）；岸堤格点干（`LEVEE_RING_DRY_AT_GRID_POINT`）；不在硬保护内、有具名来源；按来源的填方体积精确相等（`LEVEE_FILL_VOLUME_BY_SOURCE_EXACT`）；填方不超过切除、材料记录一致、材料网络按 `cut − fill` 结算（`LEVEE_FILL_WITHIN_SOURCE_CUT`、`LEVEE_MATERIAL_FILL_RECORD`，原材料检查改用净量）；连续水深与列地面都计入 D。
- 人工例：`capabilities-levee/` 新增正例 `lv1-low-flank-bank-fill`（flat-river-sea 的 (4,±3) 外圈床降到 62.5；两顶点各填 1/2，体积 1，来源 n0 切除 92 → 送出 91，PASS）与负控 `lv1-protected-ring-rejected`（岸堤顶点在硬保护内，构造 `FAIL_LEVEE_RING_PROTECTED`）。原 36 例中只有 `negative-mask-leak` 真有水下外圈：仍为拒绝，但改由 LV1 判定（需填 48 > 来源切除 0，`FAIL_LEVEE_FILL_EXCEEDS_SOURCE_CUT`），原先是独立复核 44 个外岸失败。

## 撤回的岸带提案（记录）

原“登记岸带”（把湿区沿 `Gb < H` 连通区外扩，设宽度上限）在 m1-full-02 输出上实测：按局部水头外延，37,669 列、宽度上限 600 仍未闭合；需要宽度 > 64 的列 25,292 个；仅按海头 63 平铺即覆盖 x 1921–2168、z 1985–2111 并吞入 n:33,32（头 63.5）。原因是侵蚀谷底低于河面且谷坡极缓。任何合理上限都会在几乎全部边界失败，不设上限则河变成湖，故不采用。
