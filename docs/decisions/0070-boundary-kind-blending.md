# 决策 0070：边界类型（pairKind）必须可混合 —— 交接说明

**日期**：2026-10-30
**状态**：**未实施**（本轮已定性根因、排除四条错路，方案待做）
**上一提交**：`f15a901`（三角洲浅水成洲）；工作树干净

---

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
