# 0020 多方格水体：每方格一个锚，按水体分组判定（D-M4-6）

- 状态：已批准（karien，2026-10-20，D-M4-6 选项 a），已实现（生成器与复核器，规格改动）。
- 背景：真实海与多节点湖由节点对偶方格并成，常非凸；生成器与复核器的 mask 只支持凸形，岸堤来源、接触、孤立判定按单个锚。
- 决定：每个节点方格一个矩形锚，带同一 `water_body`。同一水体的锚须同类型、同水头、同库存节点（否则 `FAIL_WATER_BODY_INCONSISTENT`）。岸堤来源：任一锚被某路段接收或作为来源，则该路段为水体所有锚供料；孤立判定与 0016 湖账按水体；接触与首接收按水体判定（路段穿过本水体其他方格不算未声明接触，首个湿接触的水体须是声明的接收水体）。
- 实现：生成器 `spatial/generator.py`（锚登记 `water_body`、一致性检查）、`spatial/levee.py`（LV4 `lv4-bank-fill-water-body-r1-20261020`）；生成版本 `streams-sc1-jh1-p4-continuous-source-r8-localcb-lv4-jb1-ps1-lk1-wb1-20261020`。复核器 `independent/check_generation.py`（`water_bodies`，岸堤来源/孤立/湖账按水体，`NO_UNDECLARED_WET_ANCHOR_CONTACT` 与 `ACTUAL_FIRST_WET_RECEIVER` 按水体，`WATER_BODY_CONSISTENT_KIND_HEAD_STOCK`）。
- 人工例 `capabilities-water-body`：正例 `m4-0020-l-shaped-sea-one-body`（两矩形组成 L 形海，一个水体）PASS；负控 `m4-0020-l-shaped-sea-ungrouped-rejected`（同两矩形不分组）`FAIL_LEVEE_NO_MATERIAL_SOURCE`；`m4-0020-water-body-head-mismatch-rejected`（同组水头不同）`FAIL_WATER_BODY_INCONSISTENT`。
