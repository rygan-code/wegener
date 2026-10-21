# 0015 所有非线性真床都按格点验收（M3-D1）

- 状态：已批准（karien，2026-10-20，M3-D1 选项 a“Grid points everywhere”）
- 决定（只改独立复核）：决策 0005 的格点验收推广到所有非线性真床——租借 P4 Gb，以及 xz 系数非零的双线性真床。对这类对象，核心水深、湿/干片、片边携水、外岸（逐列四邻）、源头水头上界、多角色接触、湿连通种子都在整数格点 `(x,z)` 精确判定；格点之间只作诊断。原 `BILINEAR_WET_BOUNDARY_UNRESOLVED`、非 P4 双线性核心的 `CONSERVATIVE_CORE_BOUND_ONLY` 因此不再出现。线性（仿射/PL）真床仍按连续口径判定（其水深沿网边线性，格点判定与连续判定一致）。
- 判定以对象的真床整体为准（不逐三角混用两种口径，避免两种判定在交界处矛盾）。
- 不变：生成器、模型、阈值、目标；0005–0014。
- 人工例 `capabilities-grid-bilinear`（真床 `131/2 − x/4 − z/4 + xz/32`，海/湖岸线为穿过单位三角的双曲线；双线性真床在矩形上的最小值落在边界，故湿水体的 mask 边缘总由 0007 岸堤封闭）：
  - A1 正例 `a1-bilinear-shoreline-sea` PASS；负控 `a1-bilinear-shoreline-protected-bank-rejected`：需填方的岸堤顶点在硬保护内，构造 `FAIL_LEVEE_RING_PROTECTED`。
  - A3 正例 `a3-bilinear-lake-terminal-bank-fill` PASS；负控 `a3-bilinear-isolated-pond-rejected`：无路段相连的孤立池塘无法取料，构造 `FAIL_LEVEE_NO_MATERIAL_SOURCE`。
  - B1 正例 `b1-bilinear-owner-seam` PASS（接缝沿坐标轴，双线性在其上为仿射）；负控 `b1-bilinear-owner-seam-narrow-P-rejected`：`OWNER_INTERFACE_P_ENCLOSES_ALL_ACTUAL_WET_SECTION` FAIL。
  - B3 正例 `b3-bilinear-lake-outlet`（湿源湖经出口路段入海）PASS；负控 `b3-bilinear-undeclared-outlet-rejected`：同一湿湖未声明为路段来源，其岸堤无具名供料路段，构造 `FAIL_LEVEE_NO_MATERIAL_SOURCE`。
