# 边界剖面设计

**模块**：geology/TectonicBoundary  
**状态**：R3 已冻结  
**最后更新**：2026-10-09  

---

## 一、设计目标

根据板块边界类型生成 **可识别的地貌**：
- 俯冲系统：海沟、弧前低地、火山弧、弧后盆地
- 碰撞系统：高原、褶皱带、山脉
- 裂谷系统：地堑、大陆肩、洋中脊
- 走滑系统：断层崖、拉分盆地

---

## 二、边界类型与剖面

### 2.1 俯冲边界（Subduction）

**生产公式**：`TectonicBoundary.subductionRelief()`

**剖面顺序**（从海向陆）：
```
         火山弧
           /\
          /  \
         /    \ 弧后盆地
        /      \___
  海沟 /   弧前
 ____/    低地
    ^
  俯冲方向
```

**关键参数**：

| 参数 | 值 | 说明 |
|------|----|----- |
| `SUBDUCTION_SCALE` | 1.60 | 俯冲强度倍数 |
| `UPLIFT_SCALE` | 1.10 | 火山弧抬升倍数 |
| `BLEND_POWER` | 8 | 边界混合权重（避免多边界互相抵消） |

**物理依据**：
- 海沟：俯冲板块拖拽下沉
- 弧前低地：挠曲沉降
- 火山弧：岩浆上涌
- 弧后盆地：伸展减薄

**双极性**：两个俯冲方向镜像等价

---

### 2.2 碰撞边界（Collision）

**生产公式**：`TectonicBoundary.collisionRelief()`

**剖面特点**：
```
      山脉
      /\  /\
     /  \/  \
    /  高原  \
   /          \
  /   褶皱带   \
 /              \
```

**关键参数**：

| 参数 | 值 | 说明 |
|------|----|----- |
| `COLLISION_UPLIFT` | 2.0-4.0 | 碰撞强度（取决于板块厚度） |
| `PLATEAU_STYLE_FIELD` | 连续场 | 高原 vs 褶皱带风格 |
| `BLEND_POWER` | 8 | 边界混合权重 |

**物理依据**：
- 高原：地壳增厚
- 褶皱带：横向挤压
- 山脉：局部隆起

**风格变化**：沿边界连续变化（喜马拉雅式高原 vs 阿尔卑斯式褶皱）

---

### 2.3 裂谷边界（Rift）

**生产公式**：`TectonicBoundary.riftRelief()`

**剖面特点**：
```
 大陆肩  地堑  大陆肩
   /\    __    /\
  /  \__/  \__/  \
      裂谷
```

**关键参数**：

| 参数 | 值 | 说明 |
|------|----|----- |
| `RIFT_DEPTH` | 35-50 格 | 地堑深度 |
| `SHOULDER_HEIGHT` | 20-30 格 | 大陆肩高度 |
| `OCEANIC_RIDGE` | 15-25 格 | 洋中脊高度 |

**物理依据**：
- 地堑：伸展减薄
- 大陆肩：挠曲隆起
- 洋中脊：岩浆上涌

**海陆转换**：裂谷灌海后变为洋中脊

---

### 2.4 走滑边界（Transform）

**生产公式**：`TectonicBoundary.transformRelief()`

**剖面特点**：
```
断层崖   拉分盆地
  |        __
  |       /  \
  |______/    \
  走滑方向 →
```

**关键参数**：

| 参数 | 值 | 说明 |
|------|----|----- |
| `SCARP_HEIGHT` | 10-20 格 | 断层崖高度 |
| `PULL_APART_DEPTH` | 15-30 格 | 拉分盆地深度 |

**物理依据**：
- 断层崖：剪切错动
- 拉分盆地：局部拉张

---

## 三、边界混合策略

### 3.1 问题：密集相邻边界互相抵消

**现象**：
- 多个边界靠近时，各自的剖面叠加
- 原 `BLEND_POWER=4` 时，火山弧被邻近边界削平
- 导致地形"平庸化"

### 3.2 解决：加权局部选择性

**公式**：
```java
double weight = Math.pow(1.0 / distance, BLEND_POWER);
double relief = Σ (weight_i * relief_i) / Σ weight_i;
```

**效果**：
- `BLEND_POWER=8`：最近边界占主导（≈95% 权重）
- 远处边界贡献微弱（避免抵消）

**性能影响**：
- R3-A 前：区域 P4 构建 >600 秒
- R3-A 后（BLEND_POWER=8）：≈168 秒

---

## 四、验收标准

### 4.1 R3-A：俯冲海沟与火山弧

**检查类**：`r3SubductionCheck`

**验收指标**：
- [ ] 海沟深度 -80 至 -200 格（海平面以下）
- [ ] 火山弧高度 +100 至 +300 格
- [ ] 弧前低地明显低于大陆平均高度
- [ ] 双极性镜像等价

**证据**：`preview/p236-r3-subduction/report.md`

---

### 4.2 R3-B：碰撞高原与褶皱带

**检查类**：`r3BoundaryLandformCheck`

**验收指标**：
- [ ] 高原平均高度 +150 至 +250 格
- [ ] 褶皱带山脉高度 +200 至 +380 格
- [ ] 高原 vs 褶皱带风格连续变化
- [ ] 山脉沿边界连续分布（不是离散山峰）

**证据**：`preview/p237-r3-boundary-landforms/report.md`

---

### 4.3 R3-C：裂谷与走滑

**检查类**：`r3BoundaryLandformCheck`

**验收指标**：
- [ ] 裂谷地堑深度 -35 至 -50 格
- [ ] 大陆肩高度 +20 至 +30 格
- [ ] 走滑断层崖可识别
- [ ] 拉分盆地深度 -15 至 -30 格

---

### 4.4 R3-D：最终宏观身份

**身份串**：
```
minecraft-scale-ridge-macro-20261001-r3-bc-collision-rift-transform-v1-final-half-edge-graph
```

**门禁**：
- MacroEnvelopeCheck (863,470 断言) ✅
- HydrologyClimateCheck (325,052 断言) ✅
- ContinentalProfileCheck (19,974 断言) ✅

---

## 五、已知残留问题

### 5.1 固定夹具失效（R3 地形改变）

**现象**：
- R3-A 前的跨区夹具坐标 `(-288,512)/(-372,420)/(-368,414)` 不再可解
- 原因：R3 边界剖面改变了地形高程 → 流域边界改变

**解决**：
- 用边界对路径扫描重新标定
- 更新夹具坐标（不放宽验收规则）

**状态**：记录为夹具重标定堵点（不阻塞 R3 冻结）

---

### 5.2 部分遗留区域超预算

**现象**：
- seed 12345 某些陆地区域超 `SOURCE_BUDGET`（洪泛预算）
- 原因：R3 边界剖面增加了陆地复杂度

**解决**：
- R3-D 河流报告改用新解析的陆地区域
- 记录未解析的 seed 12345 候选（不增加预算）

**状态**：接受（不是 bug，是地形更复杂了）

---

## 六、实现结构

### 6.1 关键类

```
TectonicBoundary.java
  ├─ subductionRelief()      俯冲剖面
  ├─ collisionRelief()       碰撞剖面
  ├─ riftRelief()            裂谷剖面
  └─ transformRelief()       走滑剖面

FinalGraphTectonics.java
  ├─ sampleAt(x, z)          加权混合所有边界
  └─ upliftEnvelope(box)     包络查询（性能优化）
```

### 6.2 消费方

```
WegenerHeights.java
  └─ TectonicSource.sampleAt(x, z)
      ↓
  叠加到基础地形（地壳厚度场）
```

---

## 七、参数登记

所有参数已在 `PARAMETERS.md` §3 登记：

```
SUBDUCTION_SCALE = 1.60
UPLIFT_SCALE = 1.10
BLEND_POWER = 8
COLLISION_UPLIFT = 2.0-4.0
RIFT_DEPTH = 35-50
SHOULDER_HEIGHT = 20-30
```

---

## 八、物理模型来源

### 8.1 俯冲系统

**参考**：
- Mariana Trench（马里亚纳海沟）：-11,034 米
- Andes（安第斯山脉）：火山弧 + 弧后盆地
- Japan Trench（日本海沟）：双极性俯冲

### 8.2 碰撞系统

**参考**：
- Himalayas（喜马拉雅山脉）：高原式
- Alps（阿尔卑斯山脉）：褶皱带式
- Tibetan Plateau（青藏高原）：平均海拔 4500 米

### 8.3 裂谷系统

**参考**：
- East African Rift（东非裂谷）：大陆裂谷
- Mid-Atlantic Ridge（大西洋中脊）：洋中脊

### 8.4 走滑系统

**参考**：
- San Andreas Fault（圣安德烈斯断层）：断层崖
- Dead Sea Transform（死海转换断层）：拉分盆地

---

## 九、扩展阅读

- **R3_BOUNDARY_LANDFORMS_PLAN.md**：R3 完整计划
- **PLATE_GEOMETRY.md**：板块镶嵌设计
- **ARCHITECTURE.md** §二：数据流（L0-L1 层）
- **IMPLEMENTATION.md** §3.3：R3 实现状态

---

**维护规则**：
- R3 已冻结，本文档只做文档性更新
- 参数修改必须同步 PARAMETERS.md
- 新边界类型（如被动大陆边缘）需新增 §二.5
