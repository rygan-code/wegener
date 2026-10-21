# 0024 路段切方体积进入物料前向下舍入一次到 binary64（D-M4-10）

- 状态：已批准（karien，2026-10-21，D-M4-10 选项 a“Round down once”），已实现。
- 背景：每个路段的切方体积是约十万个最大 J 片的精确积分之和。真实地形上床值为 binary64、平面交点为任意有理数，分母不断增长；8×8 窗口中超过封存精确 π 物料引擎的 16,384 位上限（`EXACT_PI_COEFFICIENT_LIMIT`）。m1 已约 14,000 位。
- 决定：每个路段的精确积分切方体积在进入物料输运前向下（朝零，永不造料）舍入一次到 binary64：cut64 = 不大于精确值的最大 binary64。其后（岸堤填方扣除、输运、守恒）全部精确。
- 实现：`material/levee_balance.py`（`down64`，`cut_by_source` 记舍入后的值，`cut_rounding` 说明）；生成版本 `streams-sc1-jh1-p4-continuous-source-r10-localcb-lv4-jb1-ps1-lk1-wb1-dc4-vr1-20261021`。复核器 `independent/check_generation.py` 由自己的精确体积独立做同一舍入（`MATERIAL_CUT_ROUNDED_DOWN_ONCE_TO_BINARY64`），后续来源量、岸堤与守恒检查都基于它。
- 测试：回归 Y-junction-lake（精确切方 187/6、155/6、131/6，非 binary64）PASS。复核器负控 `audit/volume_rounding_tamper_check.py`（`logs/m4-0024-tamper/report.json`）：向上舍入、比正确值低一个 ulp、逐片舍入后再求和（第二次舍入），均 FAIL。
