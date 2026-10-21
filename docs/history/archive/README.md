# 文档归档说明

本目录包含 早期原型 项目的历史文档，这些文档已被新的核心文档体系取代，但保留作为历史参考。

---

## 归档原因

2026-10-09 文档重构：
- 从 37 个分散文档 → 5 个核心文档 + 专题设计库
- 消除内容重叠（原重叠率 40%）
- 明确职责分离（规范 vs 实现 vs 计划）

---

## 文档状态

| 文档 | 归档原因 | 新文档替代 |
|------|---------|-----------|
| **TERRAIN_HYDROLOGY_PLAN.md** | 内容已整合到 ROADMAP.md | ROADMAP.md + IMPLEMENTATION.md |
| **SPEC_REVIEW_20260924.md** | 规范审查报告（历史快照） | SPEC.md（待重构） |
| **TERRAIN_SCALE_DESIGN.md** | 尺度设计已整合到 SPEC | SPEC.md + ARCHITECTURE.md |
| **DESIGN.md** | 旧设计文档（已过时） | ARCHITECTURE.md + design/ 专题库 |
| **PLAN.md** | 旧计划文档（已过时） | ROADMAP.md |
| **R3_BOUNDARY_LANDFORMS_PLAN.md** | R3 已冻结，转为设计参考 | design/geology/BOUNDARY_PROFILES.md |
| **R3_MARINE_CONNECTIVITY_PLAN.md** | R3 已冻结 | design/hydrology/MARINE_CONNECTIVITY.md |
| **R4_WATERSHED_PLAN.md** | R4 部分完成，转为历史记录 | design/hydrology/BASIN_SOLVE.md + ROADMAP.md |
| **HANDOFF_R1_PLATES.md** | R1 交接文档 | design/geology/PLATE_GEOMETRY.md |
| **HANDOFF_DSAE_PLATES.md** | 早期交接文档 | 同上 |
| **HANDOFF_R4_WATERSHED.md** | R4 交接文档 | design/hydrology/BASIN_SOLVE.md |
| **FRACTAL_PLATE_FIELD_DESIGN.md** | 提案文档（未实施） | 保留作为备选方案记录 |
| **HYDROLOGY_PLATE_DOMAIN_DESIGN.md** | 板域原始设计 | design/hydrology/BASIN_SOLVE.md §二.3 |
| **HYDROLOGY_REBASE_DESIGN.md** | 历史重构设计 | 已过时 |
| **HYDROLOGY_DISCUSSION.md** | 设计讨论记录 | ARCHITECTURE.md §四 |
| **UPPER_WATERSHED_DESIGN.md** | 上游流域设计 | design/hydrology/BASIN_SOLVE.md |
| **POTENTIAL_SUPPLY_DESIGN.md** | 供水设计 | 已整合到气候产流 |
| **CHANNEL_NETWORK_DESIGN.md** | 河网设计 | IMPLEMENTATION.md §2.1 |
| **CLIMATIC_HYDROLOGY_DESIGN.md** | 气候水文设计 | design/pipeline/SNAPSHOT_BUILDER.md §三.4 |
| **COASTAL_DOMAIN_DESIGN.md** | 海岸域设计 | 已过时（改用板域） |
| **DIVIDE_DOMAIN_DESIGN.md** | 分域设计 | 已过时（改用板域） |
| **MARINE_SUPPORT_DESIGN.md** | 海洋支持设计 | design/hydrology/MARINE_CONNECTIVITY.md |
| **OCEAN_REFERENCE_DESIGN.md** | 海洋参考设计 | 同上 |
| **PLANAR_SKELETON_PLATE_DESIGN.md** | 平面骨架设计 | design/geology/PLATE_GEOMETRY.md §二 |
| **TERRAIN_LAKE_GEOMETRY_DESIGN.md** | 湖泊几何设计 | design/hydrology/LAKE_NETWORK_DESIGN.md |
| **WORLD_MARINE_DESIGN.md** | 世界海洋设计 | design/hydrology/MARINE_CONNECTIVITY.md |

---

## 阅读指南

### 新用户应该读什么？

**不要从归档文档开始**。先读：
1. **IMPLEMENTATION.md**：当前状态（5 分钟）
2. **ROADMAP.md**：下一步计划（2 分钟）
3. **ARCHITECTURE.md**：架构理解（10 分钟）

### 什么情况需要读归档文档？

1. **研究历史设计决策**：为什么放弃方案 W1/W2？
   - 读 `TERRAIN_HYDROLOGY_PLAN.md`
   - 读 `HYDROLOGY_PLATE_DOMAIN_DESIGN.md`

2. **查看详细实施日志**：R4-A 到 R4-F 的每一步记录
   - 读 `R4_WATERSHED_PLAN.md`（501 行详细日志）

3. **理解规范审查过程**：2026-09-24 的平台行为验证
   - 读 `SPEC_REVIEW_20260924.md`

4. **探索未实施方案**：层级分形场替代板块镶嵌
   - 读 `FRACTAL_PLATE_FIELD_DESIGN.md`

---

## 维护规则

- **归档文档只读**：不再更新内容
- **保留完整性**：不删除（作为历史证据）
- **引用时明确**：说明"归档文档 X 的 Y 段"，避免混淆为当前设计

---

## 交叉引用更新

以下文档的交叉引用已更新：
- ✅ IMPLEMENTATION.md
- ✅ ROADMAP.md
- ✅ ARCHITECTURE.md
- ✅ design/geology/PLATE_GEOMETRY.md
- ✅ design/geology/BOUNDARY_PROFILES.md
- ✅ design/hydrology/BASIN_SOLVE.md
- ✅ design/pipeline/SNAPSHOT_BUILDER.md
- ✅ design/pipeline/COLUMN_CONTRACT.md

历史文档内部的交叉引用**未更新**（保持原样作为历史快照）。

---

**归档日期**：2026-10-09  
**归档执行者**：Claude Code  
**归档原因**：文档重构计划第二阶段
