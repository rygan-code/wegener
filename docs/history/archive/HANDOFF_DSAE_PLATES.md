# 交接：DSAE 板块构造（2026-09-27）

## 0. 一句话断点

已经放弃加权 Voronoi 和“全局曲线排列”主线，改用 **DSAE（Dual-Skeleton Area
Embedding）**。当前 48 面共享拓扑基线可运行、连续且边数合格，但最终区域合并/局部切分
仍会生成细长楔形，并把部分小板块省做成大板块内部的“纹理块”。当前结果不能接入运行时
`PlateMosaic`。

---

## 1. 目标与用户已确认的硬约束

目标仍是 `TERRAIN_GEOGRAPHY_SPEC.md` 的 R1 板块几何。用户明确要求：

1. 板块边界必须来自同一张连续共享网络，不能各自画边后拼色。
2. 大板块必须允许非凸、长弧、凹角和宽边界带，不能有凸多边形感。
3. 小板块可以成省，但必须位于两个或更多主板块的边界上；不能像完整包在一个大板块里的
   纹理块。
4. 小板块允许细长，但必须有明确宽度，不能出现近零宽楔形或贯穿式青色尖刺。
5. 边界类型应区分洋中脊、俯冲带、转换断层、碰撞带；目前尚未实现。
6. 总板块数可落在 40–55。地球标准分类为 7 大板块，拆开印度和澳大利亚为 8 大；
   完整含微板块目录通常约 50–60 块。当前 44 块合理，数量不是主问题。

参考地球特征：

- 小板块省确实存在，但多位于东太平洋、加勒比、斯科舍、地中海、东南亚等构造带；
- 小板块直接参与全球边界网络，不是隔离在大板块内部的补丁；
- 大板块可邻接 4–8 个板块，小板块通常 2–6 个；
- 每个板块必须连通，边数目标 2–9。

---

## 2. 当前代码资产

### 2.1 主拓扑内核

`src/main/java/com/wegener/terrain/geology/plates/RandomTorusTriangulation.java`

- 8×6 周期网格起底，随机对角线化；
- 固定 4000 次合法边翻转；
- 翻转时限制顶点度，避免退化；
- 输出 48 顶点、96 三角形、度 3–9 的周期拓扑；
- 不代表最终几何，只提供共享邻接拓扑。

### 2.2 DSAE 主类

`src/main/java/com/wegener/terrain/geology/plates/PlanarSkeletonPlateMosaic.java`

- 三角剖分对偶面；
- 共享曲线边界；
- `plates()`、`nearest()`、`boundaryDistance()`、`adjacency()`、`diffuse()`；
- 顶点面积嵌入已实现但当前禁用：`AREA_ROUNDS = 0`；
- 原因：连续顶点缩放会把平面嵌入推交叉，不能用于运行路径。

### 2.3 纯拓扑探针

`src/coreTest/java/com/wegener/terrain/geology/plates/PlanarSkeletonPlateProbe.java`

输出：`preview/p212-planar-skeleton/mosaic.png`

已验证基线：

- 48 面；
- 邻接度 3–9；
- 采样重叠约 1%，主要是周期边界采样误差；
- 边界非凸、曲线化；
- 面积仍接近平均，`majorShare ≈ 0.269`，不能作为最终结果。

### 2.4 区域合并/局部切分探针

`src/coreTest/java/com/wegener/terrain/geology/plates/PlanarSkeletonPartitionProbe.java`

当前参数：

```text
SMALL_PROVINCES = 6
SMALL_PLATES = 38
CUT_DIRECTIONS = 24
CUT_STEPS = 48
```

当前 seed 7 实测：

```text
smallProvinces=6
smallPlates=37
plates=44
majorShare=0.854
```

输出：`preview/p213-planar-partition/mosaic.png`

该探针仍然是“按最终板块给共享面染色 + 在小板块省内独立多边形递归切割”，没有真正做
最终半边区域提取，因此会出现下述问题。

### 2.5 已废弃对照

- `VoronoiPlateProbe`：极端权重会产生薄片，max degree 超限。
- `BoundarySkeletonPlateProbe`：全局曲线排列会产生偏凸区域，且小板块集中。
- 两者只保留为负结果，不应继续修补。

---

## 3. 当前图片问题

### 3.1 细长楔形

用户截图中出现：

- 青色长楔贯穿黄色区域；
- 蓝色、红色、紫色细尖刺；
- 局部边界突然变尖并形成零宽端。

这些不是有效板块，是几何/拓扑残片。

根因：

- 基础面本身可能是薄面；
- 最终大板块只是给多个面染同色，没有真正求并；
- 小板块省内部仍是独立直线切割，切割只检查局部 compactness，不能识别由多个面共同形成的
  长楔；
- 渲染时小板块多边形优先于基础面，重叠/尖刺会覆盖正常区域。

### 3.2 小板块像大板块内部纹理块

用户第二张截图中的黄色小板块省被青色主板块包围，视觉上像内部纹理。

根因：

- 省选择只要求接触至少两个“预分区组”，但没有要求最终主分组仍不同；
- 没有检查省边界与主边界的共享周长比例；
- 主板块合并后可能把原本不同的邻居再次合成同一主板块，省就变成内部孤岛；
- 局部省仍从单个基础面切割，没有沿全球共享边界向外延伸。

### 3.3 其他现存限制

- 只有颜色，没有边界类型和宽度；
- 边数、方位角、sagitta、弥散边界尚未由最终区域图重测；
- `PlanarSkeletonPartitionProbe` 渲染约 1 分钟，性能只适合探针。

---

## 4. 接手模型应做的第一步

不要再调颜色、噪声或小板块数量。直接实现 **最终半边区域图**。

### 4.1 数据结构

建议新增：

```text
FinalHalfEdgePlateGraph
  Vertex:
    x, z
    incident half-edges
  HalfEdge:
    origin vertex
    twin half-edge
    next half-edge
    finalRegionLeft
  BoundaryEdge:
    leftRegion
    rightRegion
    shared curve samples
```

基础拓扑直接来自 `RandomTorusTriangulation`，不要从多边形列表反推。

### 4.2 区域合并

1. 在基础三角剖分上先决定 7 个主板块和 6–8 个小板块省；
2. 小板块省必须在基础邻接图上与至少两个不同主板块接壤；
3. 合并主板块时只删除内部半边边，不移动共享顶点；
4. 合并后再次检查省的外部主邻居，若退化为单一邻居则迁移省；
5. 每个最终区域必须是半边图中的连通面。

### 4.3 小板块省局部细分

1. 只能在省内通过增加共享半边边细分；
2. 禁止用相互独立的多边形覆盖方式表示；
3. 每次切割后检查：
   - 两侧面积 > 最小值；
   - 最小宽度 `2A/longestEdge` 达标；
   - 不产生度为 1 的悬空端；
   - 不产生锐角小于阈值的楔形；
4. 切割失败时减少小板块数量，不得强行产生薄片。

### 4.4 边界连续性检查

生成后必须满足：

- 每条内部边恰好有两个不同最终区域；
- 不存在左右区域相同的内部边，或有边但无区域；
- 所有区域都有闭合边界环；
- 周期窗口上下左右边缘正确互连；
- 最终邻接度直接用 half-edge twin 关系计算。

---

## 5. 最终验收条件

### 几何

- 板块总数 40–55；
- 7 个主板块，面积份额 0.85–0.92；
- 每个板块连通，大小为真实面积；
- 最大/中位面积符合登记阈值；
- 邻接度 2–9；
- 无重叠、无缺口、无悬空边；
- 不存在最小宽度低于阈值的楔形；
- 小板块省至少接触两个不同主板块，外边界接触比例高于单主板块包围比例。

### 边界形态

- 边方位角无网格峰值；
- 长边 sagitta 达标；
- 弥散边界比例落在 0.05–0.40；
- 大板块边界有明显非凸段；
- 小板块边界接入全球共享边界，不是内部纹理。

### 运行方式

固定轮数、纯函数、seed 决定，不读取 chunk，不做收敛判定。

---

## 6. 建议移除/避免的路线

- 不再修 `PlanarSkeletonPartitionProbe` 的颜色或阈值后处理；
- 不再单独移动面顶点拟合面积；
- 不再让两个面各自生成近似边界；
- 不再从栅格邻接推断最终邻接度；
- 不再用“接触两个主板块”这种弱条件判断省位置，必须按共享周长比例；
- 不在最终半边图完成前接入 `PlateMosaic`。

---

## 7. 环境与命令

```bash
cd <workspace>/wegener

JAVA_HOME=$HOME/.jdks/jdk-21.0.12.1+1 \
./gradlew --offline --no-daemon --console=plain coreTestClasses

./gradlew --offline --no-daemon --console=plain planarSkeletonProbe
./gradlew --offline --no-daemon --console=plain planarPartitionProbe
```

当前关键图像：

- `preview/p212-planar-skeleton/mosaic.png`
- `preview/p213-planar-partition/mosaic.png`

设计说明：

- `PLANAR_SKELETON_PLATE_DESIGN.md`

运行时不修改 `PlateMosaic`；现有 `PlateMosaic` 仍是回滚基线。
