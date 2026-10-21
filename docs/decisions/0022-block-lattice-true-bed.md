# 0022 真实地形的块格点真床（D-M4-8）

- 状态：已批准（karien，2026-10-20，D-M4-8 选项 a），已实现。
- 背景：m1 的连续 P4 真床是人工地形公式加精确 P4 切/沉项；真实 seed7 地形来自 WegenerHeights 噪声，没有这样的公式。
- 决定：在每个整数块格点 (x,z)：Gb = RN64( B − (1 − w0)·Db )，只舍入一次（就近、偶数优先）；Cb 为节点 Cb 的双线性精确值。B 为模组 `WegenerHeights(seed).macroHeightAt(x,z)`（导出在节点处采样的同一函数，节点处逐位一致）；Db/Cb 为本区域新 P4 的节点值在 64 间距节点网上的双线性重建（窗口外节点取 0）；w0 为原保护核（最近的受保护邻角节点，d2<1024 时 1 − 3d2/1024 + d2√d2/16384）。真床为生成网上的分段线性场（kind "pl"）；验收在格点（0005/0015）。
- 实现：`region/LatticeSampler.java`（B 采样）、`region/lattice.py`（生成侧，无理点用 isqrt 夹逼直到两端舍入一致）、`region/p4_window.py`（任意大小窗口的新 P4，沿用封存引擎）、`run_region.py`（区域运行器）、`runtime/source_material.py`（新区域 P4 的物料绑定）。复核器 `independent/lattice_bed.py`（不近似 √：以精确符号判定候选值是否落在就近舍入区间内）、`actual/check_source_material.py`（区域表绑定、0016 湖体库存按成员节点顺序抽取）、`independent/check_generation.py`（逐格点复核、PL 场顶点表缓存，仅性能）。
- 测试：`region/test_lattice.py`：人工 3×3 节点（16,641 点，2,991 个无理 √ 点）正例 PASS；负控：改一个值 1 ulp、无理点改为向下舍入（1,551 点）、Cb 偏 1/64、改变保护集，均 FAIL。真实 seed7 16×16 窗口（1,050,625 点）见结果。
