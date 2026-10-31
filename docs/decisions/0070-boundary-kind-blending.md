# 决策 0070：边界类型（pairKind）必须可混合 —— 交接说明

**日期**：2026-10-30（定性根因/排除四条错路）→ 2026-10-31 实施
**状态**：**已实施**（2026-10-31；四大下游量已改混合，实测读数见 §八）
**实施提交**：本轮（提交信息 `0070 ...`）；只改 `src/main/java/com/wegener/terrain/macro/MacroTerrain.java`
**上一提交**：`f15a901`（三角洲浅水成洲）；实施前工作树干净

---

> **给后来者**：一~七节是**实施前**的交接快照，保留作为根因与四条错路的记录；
> 实施内容、两处对 4.2 方案的修正、全部前后读数与残留，见 §八。

## 一、当前状态（下个会话从这里开始）

| 项 | 状态 |
|---|---|
| W1 / W2 / W3 / W5 | **全绿** |
| W4 | 仅「峡湾」红（独立的功能缺陷，`channelAt()` 对 12/13 条寒带河段返回 null） |
| 性能 | 离线 9.6 ms/区块；游戏内冷生成 ≈10 ms/区块 |
| 地形观感 | **山前/海岸仍有陡坎**：标注地图红 6208 px，最陡 6.65 格/格 |

**遗留问题的唯一目标**：让「山系/海岸」与周围地形之间不再有 70 格级的台阶。

---

## 二、根因（已用内联追踪器确认）

`height()` 里有一个**离散分类**：

```java
int kind = pairKind(seed, hit);   // 按"离我最近的断层"判定
```

它在**两条断层距离相近处翻面**，而下游**每一项**都挂在 kind 上：

| 下游量 | 翻面时的跳变（实测 (848…864, 2672)） |
|---|---|
| `orogenicCrustBias` | +0.456 → 0 |
| `reliefEnv`（山体包络） | 37.9 → 0 |
| 谷地刻蚀（`kind==0||kind==1`） | −64 格 → 0 |
| 盆地门控 `basinMix` | 0.002 → 0.940 |
| **最终高度** | **60.4 → 133.6（73 格 / 8 格）** |

追踪器读数（`height()` 内联，非重算）：

```
x=856  crust=0.8823 land01=1.0 hBase=86.22 reliefEnv=37.85 basinMix=0.002 h=60.36
x=864  crust=0.4263 land01=1.0 hBase=86.21 reliefEnv=0.00  basinMix=0.940 h=133.57
```

**一句话**：只要 `pairKind` 是离散的，把它下游的每一项单独"连续化"都只是把台阶推到别处。

---

## 三、已排除的四条错路（**不要重复**）

| 尝试 | 结果 | 结论 |
|---|---|---|
| `landGate` 24→60 / 200，或直接关掉 | 剖面一字不变 | 门控不是元凶 |
| `orogenicCrustBias` 空间混合（5 点，R≤1200） | 剖面不变 | 偏置不是元凶（它只是症状之一） |
| 地壳低通 `crustSmooth`（R=300/600/900） | 该点剖面不变 | 地壳不是元凶 |
| 谷地开关按 `reliefEnv` 连续化 | 无效 | `reliefEnv` 上游就跳 |

（这些都已在 git 里回滚，不要重新引入。）

---

## 四、方案：让 kind 的**结果**可混合

### 4.1 原理

对每个点，取**最近的两条断层**，各算一套 kind 相关量，再按距离加权：

```
wB = clamp01(1 − (d2 − d1) / BAND)      // d1=最近距离, d2=次近距离, BAND≈400
wA = 1 − wB
结果 = wA·f(kindA) + wB·f(kindB)
```

- `d2 >> d1` → 完全是最近断层的行为（与现状一致）
- `d1 ≈ d2`（类型交界）→ 两侧各半 → **连续**

### 4.2 实现步骤

**第 1 步：`plateAt` 暴露第二近断层**

`MacroTerrain.plateAt` 现在只记录最近断层（`faultDist / faultParent / faultLevel / faultBit`）。
在递归里增加 runner-up 追踪：

```java
if (d < faultDist) { fault2Dist = faultDist; fault2Parent = faultParent; fault2Level = faultLevel;
                     faultDist = d; faultParent = ...; faultLevel = ...; }
else if (d < fault2Dist) { fault2Dist = d; fault2Parent = ...; fault2Level = ...; }
```

`PlateHit` 增加三个字段：`fault2Dist, fault2Parent, fault2Level`。

**第 2 步：给"第二断层"构造一个等价 hit**

抽出一个方法，把「给定 parent/level + 查询点」重新算成一套 pair 信息
（`pairKey / contA / contB / faultBit / tm / tn / tw / alongAxis / faultPoint`），
返回一个可传给 `pairKind` / `orogenicCrustBias` / `relief` 的 `PlateHit` 副本。

> 关键：`pairKind` 用到的 `contA/contB` 来自 `blobCrustNoThin`，那是**纯函数**，
> 用第二断层的 parent/level 重算即可，不需要重跑整个 `plateAt`。

**第 3 步：`height()` 里混合**

```java
double wB = clamp01(1.0 - (hit.fault2Dist - hit.faultDist) / KIND_BLEND_BAND);
double wA = 1.0 - wB;

// 1) 地壳偏置
double bias = wA * orogenicCrustBias(seed, hit) + wB * orogenicCrustBias(seed, hit2);

// 2) 山体（relief 返回 {body, env}，两者都混）
double[] rA = relief(seed, hit,  scaleFA, pwx, pwz, h);
double[] rB = relief(seed, hit2, scaleFB, pwx, pwz, h);
h += wA * rA[0] + wB * rB[0];
reliefEnv = wA * rA[1] + wB * rB[1];

// 3) 谷地刻蚀：用混合后的 reliefEnv 连续门控（原 kind==0||kind==1 去掉）
double valleyW = smoothstep(0.5, 8.0, reliefEnv);

// 4) 盆地门控：gateH 用混合后的 reliefEnv（已自动连续）
```

**第 4 步：常量**

```java
static final double KIND_BLEND_BAND = 400;   // 混合带宽（格）
```

---

## 五、验证方法（按顺序）

```powershell
# 1) 定点：墙是否摊开（当前 60.4 → 133.6）
java -cp build\classes\java\main build\_probe\CliffCheck.java

# 2) 全局最陡 + 陡坡点数（当前 89.4 格/32、5935 处 >0.8）
java -cp build\classes\java\main build\_probe\ShelfSweep.java
java -cp build\classes\java\main build\_probe\SlopeList.java

# 3) 内联追踪（确认每一项都不再跳）
java -cp build\classes\java\main build\_probe\HeightTrace.java

# 4) 标注地图（需先起服务器导出）
& .\gradlew.bat --offline --console=plain runServer   # 后台跑
python build\_probe\rc.py "wegener map 4096 16 16 0 0"
java -cp build\classes\java\main build\_probe\AnnotateMap.java "<导出的高度图>" "<输出目录>/annotated.png"

# 5) 全套门禁
& .\gradlew.bat --offline --console=plain build w1Check w2Check w3Check w4Check w5Check
```

**预期**：`CliffCheck` 在 x=856→864 变成缓坡；`ShelfSweep` 最陡从 89.4 明显下降；W1 陆地占比可能变化（需重标）。

---

## 六、风险与回滚

| 风险 | 说明 | 应对 |
|---|---|---|
| 陆地占比漂移 | 偏置混合后陆地会变（上次单改 CONT_PLATE_PROB 0.45→0.43 才拉回） | 重跑 W1，必要时调 `CONT_PLATE_PROB` |
| 雨影门禁空转 | 山体变缓后 `h≥200` 的剖面可能变少 | 按 D5 重推阈值，别硬撑 |
| 性能 | 每列多算一套 kind 相关量 | 先加列级缓存（参考 `CRUST_CACHE` 写法） |
| 地貌变"软" | 类型混合后边界不再锐利 | 用标注地图对比，必要时收窄 BAND |

回滚：`git checkout -- src/main/java/com/wegener/terrain/macro/MacroTerrain.java`（本决策未提交前）。

---

## 七、给下个会话的提醒（踩过的坑）

1. **两层 warp**：`height()` 里 `plateAt` 用 `pw`（板块域），`plateCrust` 用 `cwx/cwz`（地壳域）。写探针时别搞混——我因此连续误判过三次。
2. **探针用内联 TRACE，不要重算**：`height()` 里已有 `if (x == TRACE_X && z == TRACE_Z) TRACE_LOG.add(...)` 的钩子（在 `f15a901` 之后的本轮改动里加过又回滚，需要时重新加），命中才记录、零成本。
3. **夹具会被模型改动连带失效**（D5）：W1 陆地占比、W2 雨影阈值、W4 沉积指标都可能要重推，别改期望值迁就实现。
4. **先写决策记录再改模型**（项目规则）。

---

## 八、实施记录（2026-10-31）

### 8.1 改动（仅 `MacroTerrain.java`）

| 位置 | 内容 |
|---|---|
| 常量 | `KIND_BLEND_BAND = 350`（混合带宽，格；取 350 的理由见 8.4） |
| `FaultGeom`（新） | 一条断层的完整几何：层号 / 父 id / 父胞中心 / 单位法向 / 本侧位 / 沿轴坐标 / 距离；根层另存两个 Voronoi 站点 |
| `PlateHit` | 增加 `fault2Dist`、`fault2Geom` |
| `plateAt` | 根层多维护**第三近站点**，产出**两条**候选边界（最近站点×第二近、最近站点×第三近）；递归层插入式维护最近/次近；0067 的 pair 判定抽成 `fillPair(seed, hit, geom)` |
| `rootGeom`（新） | 由"最近站点 × 另一站点"构造根层候选边界（dist 沿用既有近似 `(dOther−dBest)/2`） |
| `kindBlendWeight`、`altHit`（新） | 权重；用次近断层几何重建等价 hit（pair 身份与断层距离换成次近的，构造幅度尺度/陆壳 payload/锚点仍取本叶板块） |
| `height()` | 造山偏置 / relief（山体+包络）/ `tw`（陆架）/ 谷地剖面按 `wA/wB` 混合；谷地门改 `smoothstep(0.5, 8, reliefEnv)`（去掉 `kind==0||kind==1`）；盆地门 `gateH` 吃混合后的 `reliefEnv`；`!hit.passive` 硬开关退役（被动/裂谷/走滑的 relief 恒 0，混合天然连续） |
| `crustValue()` | 同步混合式（D6：探针与 height 同式） |
| TRACE 钩子 | `TRACE_X / TRACE_Z / TRACE_LOG`（生产恒 NaN，命中才记录；零成本） |

### 8.2 与 §4.2 方案的两处偏差（实测必须改，否则无效）

1. **权重形状**：文档写的 `wB = 1−(d2−d1)/BAND` 在 `d1=d2` 处给 `wB=1`（整块取次近 kind）。但交界处
   "最近/次近"的**角色会互换**：对交点前 `R=f(次近)=f(B)`、对交点后 `R=f(次近)=f(A)` —— 仍是台阶。
   按文档正文"两侧各半"实现为 `wB = 0.5·(1−smoothstep(0, BAND, d2−d1))`：`d2−d1=0 → 0.5/0.5`（与标注无关 → 连续），
   `d2−d1 ≥ BAND → 纯最近断层`（退化回旧行为）。
2. **次近断层不止是"递归层的下一条"**：73 格墙处 `faultDist≈2168`，而递归层级近年断层在 8000 格开外；
   真正翻面的是**根层 Voronoi 对的身份**（第二近站点被第三近站点顶掉，`pairKey`/`contB` 同时变）。
   只按 4.2 记 runner-up 时实测 `wB=0.000`、剖面一字不变；根层记第三近站点后才命中（横断面 `d2−d1` 在 0~93 之间过零）。

### 8.3 读数（seed 2115）

**① 定点墙：`build/_probe/CliffCheck.java`（z=2672，x 步 8）**

| x | 800 | 816 | 832 | 848 | 856 | **864** | 872 | 888 | 896 |
|---|---|---|---|---|---|---|---|---|---|
| 改前 height | 56.4 | 59.0 | 58.2 | 58.3 | **60.4** | **133.6** | 133.7 | 134.1 | 134.2 |
| 改后 height | 91.6 | 96.8 | 99.3 | 98.1 | **97.3** | **95.2** | 94.0 | 92.2 | 91.9 |

`x=856→864`：**73.2 格 / 8 格（9.2 格/格）→ 2.1 格 / 8 格（0.26 格/格）**；全剖面最大相邻步长 73.2 → **2.7 格**。
ShelfSweep 的 32 格栅格上（z=2656，x=864→880）：**75.1 格/32 → 3.0 格/32**。

**② 内联 TRACE（同点，读实现自己算的中间量）**

| 项 | 改前 x=856 → x=864 | 改后 x=856 → x=864 |
|---|---|---|
| wB | —（无） | 0.500 → 0.500 |
| crust | 0.8823 → 0.4263 | 0.6546 → 0.6559 |
| reliefEnv | 37.85 → 0.00 | 18.94 → 19.51 |
| basinMix | 0.002 → 0.940 | 0.521 → 0.500 |
| **h** | **60.36 → 133.57** | **97.26 → 95.20** |

四项不再有任何一项"整块消失"。

**③ `ShelfSweep.java`**：陆地 **64.8% → 65.3%**；>50 格的相邻对 **328 → 273**（>70：45→46，>100：0→0）。
**最陡 89.4 格/32 未降** —— 它在 (4064,−352)，实测该处 `wB=0`（`d2−d1≈500`），是盆地板-海岸边、与 kind 混合无关（见 8.5）。
文档"应下降"的预期基于把那面墙当成 89.4 本体；实测 89.4 是另一处地形，墙本身在 32 格栅格上是 75.1 → 3.0。

**④ `SlopeList.java`**：`>0.8 格/格` **6173 → 6046 处**；最陡 **6.65 @(848,2672) → 6.52 @(2736,3984)**。
改前 top-8 全在 (848…912, 2608…2752) 同一面墙，改后该簇跌出 top-15。

**⑤ 门禁**（`./gradlew --offline --console=plain --continue build w1Check w2Check w3Check w4Check w5Check`，9m39s）

| 门禁 | 结果 |
|---|---|
| W1 | 全绿：陆地 **44.3% → 44.6%**（带 32-45）、板块 23、前7 79.5%、格点共振 0.012→0.011、高程 −56..359 |
| W2 | 全绿：雨影 39 剖 **100%**（阈值 200/220 **未动**，D5 不触发）、雪线/群系一致/大陆性/信风/调色板 36/P6 |
| W3 | 全绿：重力 0 上涌、湖面平 0 违例、密度 45.3%、内陆湖 114 |
| W4 | 仅**峡湾**红（寒带 2% vs 温带对照 26%，判据未动）；其余 6 项绿（谷深 96%/talus 75%/扇 11/河宽 84%/干河床 0 违例） |
| W5 | 全绿：12 种子陆地均值 **45.8%**（病态 0）、重放 182 格 0 差异、区块序 0、极端序 0、性能 **9.6 → 9.9~10.4 ms/chunk**（预算 35） |

**⑥ 混合带覆盖**（±25k 窗，步 250，40k 采样）：`wB>0` 占 **9.8%** 的列，`wB>0.25` 占 5.1%，均值 0.025 —— 第二套 kind 只算在类型交界带，性能代价即此。

### 8.4 BAND 取 350 的依据

| BAND | SlopeList 陡坡点 | SlopeList 最陡 | 备注 |
|---|---|---|---|
| 400（文档值） | 5972 | **7.20 @(2352,4048)** | 偏置混合把该处海岸外推约 15 格，盆地板边（142 格）随之入海，最陡**高于**改前 6.65 |
| **350（采用）** | 6046 | **6.52** | 交界仍充分混合（对交点权重 0.5 与 BAND 无关），且 320 以上的距离差不再进入混合带 |
| 250 | 6228 | 6.52 | 覆盖不足，陡坡点回升到基线以上 |

选 350：陡坡点与最陡**双降**（6173→6046、6.65→6.52），且 (848,2672) 那面墙仍被摊成缓坡。§六风险表允许"必要时收窄 BAND"。

### 8.5 残留（D9）

1. **盆地板-海岸陡边**（本次最大值来源，与 kind 无关）：盆地板（`BASIN_FLOOR_MIN`+倾斜+轴槽，可到 140+）可与海岸基面差 60~160 格，
   而平原门 `inland` 只在 `land01 0.55~0.82`（约 10~20 格）内关闭 → 该处坡 5~9 格/格。实测 (2352,4048)、(4064,−352) 两处，`wB=0`，
   本次未动（属 0063g 盆地面与海岸的耦合，优先级另立）。
2. **裂谷/残余海刻蚀**（`wk`）仍用**最近**断层的 kind；三叉点若一侧是 RIFT/REMNANT 而另一侧不是，窄带刻蚀仍可能跳（带宽 ≤700/900 格，影响面小）。
3. **ShelfSweep 最陡 89.4 未降**：见 8.3③，是 8.5.1 的同类地形，不在本决策作用域。
4. **BAND=350 仍是标定值**：依据是本夹具上的双指标 + 盆地板边实证，不是独立的第一性推导。
5. 混合让交界带地貌"变软"的代价已量化（8.3⑥）；若用户觉得山前过软，可再收窄 BAND，对交点权重不受影响。

回滚：`git revert <本提交>`（改动集中在 `MacroTerrain.java` 一个文件）。

---

## 八、后续：两处一行级修复（已验证有效，但需重标定后才可采纳）

在 0070 之后，把最大坡度源定位到**两处代码级不连续**，并各自试改（均已回滚，因为连带把门禁弄红）：

### 8.1 land01 在 crust 阈值处不连续（**真 bug**）

``java
double land01 = clamp01((crust - CRUST_THRESHOLD) / shelf * 0.5 + 0.5);
if (crust < CRUST_THRESHOLD) land01 = l * l * l;   // 阈值下方
``

阈值处 `l = 0.5`：上方给 **0.5**、下方给 **0.125** → **跳 0.375**（≈43 格）。
修法：`land01 = 4.0 * l * l * l`（`4×0.5³ = 0.5` 连续；深海仍压平：l=0.25 → 0.063）。

### 8.2 盆地面可能高于周围地形（**逻辑错误**）

``java
double floorH = BASIN_FLOOR_MIN + 倾斜面(55~100) + 轴槽 + 起伏;   // 66~166
h = lerp(h, floorH, 0.94 * plain);                              // 地形基面约 90
``

盆地板可比海岸高 60~160 格，门控在 10~20 格内关闭 → 5~9 格/格的墙（代表点 (2736,3984)）。
修法：`floorH = Math.min(floorH, h)` —— 盆地只能是地板，只会"挖"不会"堆"。

### 8.3 实测（两处一起改）

| 指标 | 改前 | 改后 |
|---|---|---|
| 定点 (2736,3984) 剖面 | 148 格 / 28 格（5.3 格/格） | 约 76 格摊开（4.2 格/格） |
| **全局最陡** | **6.52** | **3.69** |
| 陡坡点 (>0.8) | 6173 | 5426 |
| **W1 陆地占比** | 44.6% | **36.1%**（带内但偏移大） |
| **W3 河密度** | 45.3% | **52.7%（超 50 上限 → FAIL）** |

### 8.4 为什么必须重标定

4l³ > l³（阈值下方），把**洋侧**的 `land01` 抬高 → 海底变浅 → 河/陆分类整体偏移
（陆地 −8.5pp、河密度 +7.4pp）。这是**标定量**问题，不是实现错误。

### 8.5 下一轮该怎么做

1. 采纳 8.1 + 8.2 两行修复；
2. 重标 `CONT_PLATE_PROB` / `CRUST_THRESHOLD` 把陆地拉回 42–45%；
3. 重标 `STREAM_Q`（或 `ARID_RIVER_EXTRA`）把河密度压回 3–50 带内；
4. 重跑 w1–w5；W4 峡湾仍为已知红项。