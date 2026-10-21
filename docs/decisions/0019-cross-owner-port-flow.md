# 0019 跨导出 owner 端口的流量向下游延续（D-M4-5）

- 状态：已批准（karien，2026-10-20，D-M4-5 选项 a），已实现（编译器）。
- 背景：seed7 潜势导出按 owner 局部计算。湖出口位于 owner 分界时记为 GENERATION_PORT，下游 owner 不加这股流（例：湖 (−726,−576) 出口 Q 1.53e6，下游节点 Q 仅 408，记 MODEL_BOUNDARY_EXPORT_NO_IMPORT）。
- 决定：区域跨越两个导出 owner 时，端口流量加到接收节点及其下游每个干节点，直到水体；只加水，不是物料输入。由该端口供水的河段以该湖水体为来源锚。
- 实现：`region/graph.py` 的 `reaccumulate` 模式（编译器默认），`region/compile_window.py` 把被端口供水的河段 source_anchor 设为湖锚并记录 `fed_by_cross_owner_port`；P4 表中湖节点仍为 LAKE 终端，下游边的 raw Q 含端口流量。
- 测试：`region/test_graph.py` 正例（重累计到海、无失水）与对照（owner 局部不加流），`logs/m4-region-tests-01` 11/11。
