# 0016 孤立湖从自身原库存供岸堤料（D-M4-1）

- 状态：已批准（karien，2026-10-20，D-M4-1“孤立湖自供”），已实现。
- 背景：0007 的岸堤圈总要从一个具名路段的挖方取料。孤立湖（无路段以其为受体或来源，也无任何路段支撑 φ>0 伸入其 mask）在湖头高于 mask 边缘地面时，岸堤圈无料可取，构造 `FAIL_LEVEE_NO_MATERIAL_SOURCE`。真实 seed7 会出现这类湖（如内流湖）。
- 决定：孤立湖的岸堤填方取自该湖自身的原库存，记在它自己的账上（`lake:<湖 id>`），不与任何路段的挖方混记。
  - 湖以 `stock_node` 指明其原库存所在的物料节点；该节点的初始库存即湖的原库存（真实源中为 P4 各轮记入该湖终端的库存）。
  - 填方不得超过原库存，否则构造 `FAIL_LEVEE_FILL_EXCEEDS_LAKE_STOCK`；进入后期输运的该节点初始库存减去填方（剩余 = 原库存 − 填方）。
  - 未指明 `stock_node` 的孤立湖仍无料源，照旧 `FAIL_LEVEE_NO_MATERIAL_SOURCE`；有路段支撑伸入但未声明连接的湖（如未声明出口湖）不算孤立，照旧失败。
  - 孤立湖账不按 owner 侧切分（0013 的同侧限制只适用于路段挖方）。
- 实现：生成端 `spatial/levee.py`（LV3，`lv3-bank-fill-lake-stock-r1-20261020`），物料 `material/levee_balance.py` 的湖账 `lake_ledger`；生成版本 `streams-sc1-jh1-p4-continuous-source-r7-localcb-lv3-jb1-ps1-lk1-20261020`。复核器 `independent/check_generation.py` 独立判定孤立湖、湖账来源、填方 ≤ 原库存（`LEVEE_FILL_WITHIN_LAKE_STOCK`）、湖账记录（`LEVEE_LAKE_OWN_LEDGER`、`LEVEE_LAKE_LEDGER_DIRECTORY`），并按减去填方后的初始库存复核后期库存。
- 真实源（`run_source_candidate.py`）：P4 湖库存是源物料标量，尚未接入该绑定；出现孤立湖账时报 `UNRESOLVED_SOURCE_LAKE_LEDGER_NOT_BOUND`（UNKNOWN，不放行）。默认 seed7 区域按代理清点无孤立湖。
- 人工例 `capabilities-lake-stock`（由 `a3-bilinear-isolated-pond-rejected` 派生）：见下方结果。
- 结果：正例 `m4-0016-isolated-pond-own-stock`（原库存 6）PASS，湖账 `lake:pond` 填方 167/32、剩余 25/32；负控 `m4-0016-isolated-pond-stock-short-rejected`（原库存 5）材料阶段 `FAIL_LEVEE_FILL_EXCEEDS_LAKE_STOCK`。复核器负控 `audit/lake_ledger_tamper_check.py`（`logs/m4-0016-tamper/report.json`）：改湖账剩余 → `LEVEE_LAKE_OWN_LEDGER` FAIL；声明库存低于填方 → `LEVEE_FILL_WITHIN_LAKE_STOCK` 等 FAIL；把湖填方改记到路段 → `LEVEE_FILL_VOLUME_BY_SOURCE_EXACT` FAIL。原 `a3-bilinear-isolated-pond-rejected`（未指明 stock_node）照旧 `FAIL_LEVEE_NO_MATERIAL_SOURCE`。回归 `logs/m4-regress-01` 56/56，原 54 例逐例不变；完整域 m1-full-08 PASS，与 m1-full-07 逐项相同。
