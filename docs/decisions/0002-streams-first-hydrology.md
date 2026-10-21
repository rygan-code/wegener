# 0002 水文采用 Streams 风格有限对象直接生成

- 状态：已选定（2026-10-17）
- 决定：R4 水系按有限河路／湖泊对象直接生成；不再把全域共同水头 QP／LP／精确 KKT 求解作为前置步骤。
- 后果：旧 A–F 批次的通过结论不自动继承；全域求解路线停止投入，其证据保留在 `preview/`。
- 依据：`preview/streams-first-generation-plan-20261017/PLAN.md`、`preview/streams-rule-package-20261017/MODEL.md`。
