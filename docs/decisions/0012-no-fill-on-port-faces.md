# 0012 岸堤不填已声明端口面（M3-D2）

- 状态：已批准（karien，2026-10-20，M3-D2 选项 a）
- 决定：0007 岸堤圈的候选列不跨“已声明端口面”取得：湿顶点 `w` 与 E 外邻点 `v` 之间的面，若其中点落在 `acceptance.allowed_boundary_ports` 所列、几何为线段的 port 锚上（闭线段），则该面是允许的出口，不因此把 `v` 列入岸堤圈（`v` 若还有其他非端口湿邻面，仍照常判定）。格点外岸检查（0005）原已允许端口面。
- 生成器：`spatial/levee.py` 版本 `lv2-bank-fill-port-owner-r2-20261020`，记录 `skipped_port_faces`；生成版本 `streams-sc1-jh1-p4-continuous-source-r5-localcb-lv2-jb1-20261020`（`spatial/generator.py`、`assembly/ports.py`、`independent/port_contract.py`）。
- 复核器：独立重推时同样跳过端口面；端口面外的列若被填方即 `LEVEE_ZERO_OUTSIDE_RING` 失败。
- 不变：0007 其余规则、外岸判定、阈值。无端口的对象（含 m1 完整域）结果不变。
- 人工例：`actual/source-attempt-04-m3b4`（在有限海东边加一段已声明边界端口 x=4033/2，z 2001–2010）上的 P4 切片为正例；在端口面外列人为填方为负控（见 M3 PLAN 进度）。
