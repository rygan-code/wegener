# 早期原型 迁移文档

## 1. 目的
在 Minecraft 框架下做地形生成器，兼顾游戏性、地理合理性与可复现性。R1-R3 地形冻结在 R3 身份上，只动水文，按 R1-R7 顺序推到 R4-R7 落地。

## 2. 当前进度
分支 hydrology/reflow-redesign，基线 hydrology/reflow-r3-base。R1-R3 冻结，R4-R7 已落地 javac 直跑加部分 Gradle。

## 3. 三项改动
1. 显式宽度进 HydroSample，RIVER 最小 1 块，拼装点收窄保留回退。
2. 单遍切生产 4 处，baseline 探针同步切，跨区按 decision A 双轨。
3. 板域重推导翻转中，快照门已过，跨区上游卡在干汇交付。

## 4. 代码结构
pipeline: HydroSample 水样，FinalColumnContract 列契约，RegionalHydrology 区域适配，RegionalSnapshotBuilder 快照组装，WorldgenPipeline 落块。
hydrology/region: ClimaticHydrology 气候产流，SinglePassCoupling 单遍组装，CoupledClimaticHydrology 定点，DivideDomainPlanner 分域，ChannelTransport 输水，ChannelErosion 侵蚀，CrossRegionTransport 跨区消费。
hydrology/watershed: PlateBoundedDomain 板域，NaturalWatersheds 路由，OceanConnectivity 海洋判定。

## 5. 门禁现状
Gradle 本地盘在线绿：列契约 13、单遍 9、板域 1103、快照过、跨区 34352、分区 1666/4605、管线 186、侵蚀 15。R1-R3 冻结 863470/325052/19974。板域翻后跨区重推导中。

## 6. 下一步
继续重解跨区分区夹具，补湿位和 endpoint 映射，跑全 Gradle 门禁，spec 改 R4-R7 已落地。
