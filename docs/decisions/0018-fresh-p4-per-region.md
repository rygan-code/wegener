# 0018 每个真实区域运行自己的新 P4（D-M4-4）

- 状态：已批准（karien，2026-10-20，D-M4-4“每区新跑 P4”），已实现（策略检查与驱动拒绝）。
- 决定：真实区域一律以该区域自己编译的数值输入新跑 P4；封存的人工 P4 租约（m1 域及其切片，`p4_root e08f9380…`）不得复用于真实区域。
- 实现：独立模块 `independent/region_p4_policy.py`（`independent-region-fresh-p4-v1`）检查：区域清单声明 `fresh-p4-per-region` 与区域 id；绑定的 P4 产物 identity 等于绑定的 p4_root；绑定的数值输入就是本区域数值输入（SHA-256 相同）；p4_root、数值输入、产物目录都不是封存租约；P4 结果状态为已解决。多 owner 驱动 `run_multi_owner.py` 带 `--region-manifest` 时先做此检查，不通过即拒绝生成（退出码 3，`summary.json` 记 `refused`）。
- 人工例（策略单元级，不跑 P4）：`audit/region_p4_policy_check.py` → `logs/m4-0018-policy/report.json` 4 例全部符合预期：正例（合成的本区域产物，明标非 P4 运行）PASS；封存 m1 租约复用 FAIL（`REGION_P4_NOT_SEALED_LEASE_ROOT` 等）；绑定他区数值输入 FAIL（`REGION_P4_CONSUMED_OWN_NUMERICAL_INPUT`）；未声明新跑策略 FAIL。驱动实测：以 m1 租约的 attempt-05 作区域输入，`logs/m4-0018-refuse-02` 拒绝、退出码 3。
