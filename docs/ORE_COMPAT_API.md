# 魏格纳（Wegener）第三方模组矿物兼容与开放地质 API 指南

> 适用于 **Minecraft 1.21.1 / NeoForge 21.1.70+**，完全内置于核心包 `wegener`（`:core`），**零硬依赖第三方模组，100% 保持原版无模组客户端可直连**。

---

## 1. 工作原理（第一性成矿重塑）

魏格纳在区块地物装饰阶段（`PlacedFeature.placeWithBiomeCheck`，**仅在 `WegenerChunkGenerator` 主世界内生效**，不影响下界、末地或非魏格纳世界）对命中的第三方模组矿石地物按 **14 大 3D 地质成矿省** 执行确定性空间重塑：

1. **主成矿省富集 + 高山露头延展**：
   - 在目标成矿省评分越过 `min_score` 的区块，完整放行并按评分连续倍增生成轮次（`1.0× ~ multiplier`，典型 `1.6× ~ 2.5×`）；
   - 当当地地表高于 `Y = 104` 且该矿省配置了 `mountain_max_y > 84` 时，直接复用该模组自带的 `ConfiguredFeature`（无需硬编码方块 ID）向 `Y = 76 .. min(surfY - 4, mountain_max_y)` 追加造山带/火山/夕卡岩高山露头矿脉。
2. **非目标普通陆壳防软锁痕量背景**：
   - 在目标矿省外的普通大陆地壳，按 `background_keep_chance × modOreCompatBackgroundScale` 保留低频痕量背景矿（默认约 `6%–10%` 区块），保证整合包任意出生点都不会因缺少某类工业基础矿而软锁，同时保持主成矿省 **>10×** 的明确找矿价值；
   - 服主或整合包作者可在 `wegener-common.toml` 中将 `modOreCompatBackgroundScale` 设为 `0.0`，切换为**严格仅主矿省生成**。
3. **荒瘠洋壳拦截**：
   - `oceanic_barren = true` 时，远离洋中脊/岛弧的深海玄武岩洋壳（`continental_bg < 0.35`）归零拦截，杜绝洋底莫名出现沉积岩盐或红土铝土矿。
4. **物理气候门控（可选）**：
   - 如铝土矿（热带/亚热带暖湿化学风化）与岩盐（干旱/半干旱蒸发盆地）支持连续气候权重，在对应气候带内满额富集，气候带外自然衰减为低频古风化/古蒸发残留矿。
5. **无侵入勘探联动**：
   - 仅当当前世界实际检测到对应第三方模组矿石地物时，地质锤右上角勘探卡片 HUD 与 `/wegener info` 才会追加一行「模组伴生矿」提示；未安装第三方矿物模组时零界面干扰。

---

## 2. 内置主流模组覆盖表（16 项成矿规则）

所有内置规则同时采用 **`target_features` 通配匹配** 与 **NeoForge 通用 `#c:ores/*` 方块标签自动识别**。因此不仅开箱即用支持 **Create、Mekanism、Immersive Engineering、Modern Industrialization、AllTheOres、Thermal**，任意遵循 NeoForge 1.21.1 `#c:ores/<metal>` 标签规范的其他模组矿物也会自动接入。

| 规则 ID | 矿物 | 匹配标签 / 主流模组 | 主导地质成矿省 | 气候门控 / 备注 |
|---|---|---|---|---|
| `zinc` | 锌矿 | `#c:ores/zinc`（Create, AllTheOres 等） | `ridge_vms`, `carbonate_contact`, `volcanic`, `orogenic_copper` | VMS / 夕卡岩 / 浅成热液 |
| `tin` | 锡矿 | `#c:ores/tin`（Mekanism, MI, AllTheOres 等） | `collision_suture`, `orogenic_copper`, `craton` | 碰撞造山 S 型花岗岩锡矿带 |
| `osmium` | 锇矿 | `#c:ores/osmium`（Mekanism, AllTheOres） | `kimberlite`, `craton`, `collision_suture` | 铂族超基性岩 / 克拉通 / 蛇绿岩缝合带 |
| `lead` | 铅矿 | `#c:ores/lead`（Mekanism, IE, MI, AllTheOres） | `carbonate_contact`, `carbonate`, `ridge_vms` | 夕卡岩 / MVT 碳酸盐岩 / VMS |
| `silver` | 银矿 | `#c:ores/silver`（IE, MI, AllTheOres） | `volcanic`, `carbonate_contact`, `ridge_vms`, `orogenic_copper` | 火山浅成热液 / 夕卡岩多金属 |
| `nickel` | 镍矿 | `#c:ores/nickel`（IE, MI, AllTheOres） | `craton`, `volcanic`, `ridge_vms` | 克拉通岩浆硫化物 / 玄武岩通道 |
| `uranium` | 铀矿 | `#c:ores/uranium`（Mekanism, IE, MI, AllTheOres） | `craton`, `sedimentary` | 克拉通不整合面 / 砂岩卷状铀矿 |
| `bauxite_aluminum` | 铝土矿 | `#c:ores/aluminum`, `#c:ores/bauxite`（IE, MI, AllTheOres） | `sedimentary`, `peat_shallow`, `volcanic` | 暖湿红土风化（`T ≥ 14°C, P ≥ 0.40`） |
| `fluorite` | 萤石 | `#c:ores/fluorite`（Mekanism, AllTheOres） | `hydrothermal_active`, `carbonate_contact`, `carbonate` | 地热活跃热液 / 夕卡岩 / 灰岩 |
| `salt` | 岩盐 | `#c:ores/salt`（MI, AllTheOres） | `sedimentary`, `carbonate` | 干旱蒸发盆地（`P ≤ 0.42`） |
| `sulfur` | 硫磺 | `#c:ores/sulfur`（MI, AllTheOres, Thermal） | `hydrothermal_active`, `volcanic`, `ridge_vms` | 火山喷气孔 / 地热硫质喷气 / VMS |
| `platinum_iridium` | 铂/铱矿 | `#c:ores/platinum`, `#c:ores/iridium`（MI, AllTheOres） | `kimberlite`, `craton`, `collision_suture` | 地幔岩筒 / 克拉通超基性层状岩体 |
| `tungsten_titanium` | 钨/钛/锑矿 | `#c:ores/tungsten`, `#c:ores/titanium`, `#c:ores/antimony` | `collision_suture`, `carbonate_contact`, `craton` | 造山带黑钨矿 / 夕卡岩白钨矿 / 克拉通钛铁矿 |
| `gems_corundum` | 红蓝宝石/橄榄石 | `#c:ores/ruby`, `#c:ores/sapphire`, `#c:ores/peridot` | `collision_suture`, `kimberlite`, `carbonate_contact` | 高级变质缝合带 / 地幔捕虏体 / 夕卡岩 |
| `lignite` | 褐煤 | `#c:ores/lignite_coal`（MI） | `peat_shallow`, `sedimentary` | 浅层泥炭沼泽 / 沉积盆地 |
| `monazite` | 独居石 | `#c:ores/monazite`（MI） | `placer_gold`, `craton`, `collision_suture` | 河谷重砂冲积矿 / 克拉通伟晶岩 |

---

## 3. 自定义接口（三种零冲突途径）

三种扩展来源按优先级从低到高叠加，**相同 `id` 后者覆写前者**：
1. **数据包 JSON**（`data/<namespace>/wegener_ore_compat/<id>.json`）
2. **Java 公开 API**（`WegenerOreCompatApi.registerRule(...)`）
3. **本地配置热覆写目录**（`config/wegener/ore_compat/<id>.json`，最高优先级，支持 `/reload` 热重载）

### 3.1 途径一：数据包 / 本地配置 JSON（整合包与服主推荐）

将 JSON 放入数据包 `data/<your_pack>/wegener_ore_compat/my_cobalt.json` 或服务器目录 `config/wegener/ore_compat/my_cobalt.json`：

```json
{
  "id": "cobalt",
  "enabled": true,
  "priority": 120,
  "display_name": "Cobalt",
  "display_name_key": "item.mymod.cobalt_ore",
  "target_features": [
    "mymod:*cobalt*"
  ],
  "target_block_tags": [
    "c:ores/cobalt"
  ],
  "exclude_namespaces": ["minecraft", "wegener"],
  "provinces": [
    { "province": "craton", "min_score": 0.32, "multiplier": 2.2, "mountain_max_y": 160 },
    { "province": "volcanic", "min_score": 0.34, "multiplier": 1.8, "mountain_max_y": 240 }
  ],
  "climate_gate": {
    "min_temp_c": -100.0,
    "max_temp_c": 100.0,
    "min_precip": 0.0,
    "max_precip": 1.0,
    "out_of_climate_scale": 1.0
  },
  "background_keep_chance": 0.08,
  "oceanic_barren": true,
  "show_in_survey": true
}
```

#### 关闭某条内置规则示例

在 `config/wegener/ore_compat/zinc.json` 中写入以下三行即可禁用内置锌矿重塑（恢复原模组默认生成）：

```json
{
  "id": "zinc",
  "enabled": false
}
```

### 3.2 途径二：Java 公开 API（第三方模组开发者）

无需反射，直接软依赖调用（两个 API 类均位于 `com.wegener.api` 且不绑定客户端类）：

```java
import com.wegener.api.WegenerGeologyApi;
import com.wegener.api.WegenerOreCompatApi;
import com.wegener.api.WegenerOreCompatApi.ClimateGate;
import com.wegener.api.WegenerOreCompatApi.OreCompatRule;

// 1. 在 FMLCommonSetupEvent 中注册自定义矿物成矿规则（自动跨 /reload 保持生效）
WegenerOreCompatApi.registerRule(
    OreCompatRule.builder("mymod_mithril")
        .priority(150)
        .displayName("Mithril")
        .displayNameKey("mymod.ore.mithril")
        .targetFeature("mymod:*mithril*")
        .targetBlockTag("c:ores/mithril")
        .province("collision_suture", 0.34, 2.3, 300)
        .province("craton", 0.38, 1.7, 150)
        .backgroundKeepChance(0.05)
        .oceanicBarren(true)
        .build()
);

// 2. 任意服务端逻辑只读查询魏格纳 14 成矿省、岩省、构造带、气候与四季状态
if (WegenerGeologyApi.isWorldBound()) {
    double cratonScore = WegenerGeologyApi.provinceScore3D("craton", x, y, z);
    String dominant = WegenerGeologyApi.dominantProvince(x, y, z);
    String tectonic = WegenerGeologyApi.tectonicZoneCode(x, z);
    double[] climate = WegenerGeologyApi.localClimate(x, z, y); // [0]=年均温°C, [1]=降水0..1
}
```

### 3.3 途径三：原生 `wegener:geology_filter` 放置修饰器

若数据包作者直接为魏格纳编写专属 `PlacedFeature` JSON，可直接在 `placement` 数组中使用魏格纳内置的 `wegener:geology_filter`：

```json
{
  "type": "wegener:geology_filter",
  "province": "carbonate_contact",
  "min_score": 0.30,
  "max_score": 1.0,
  "use_3d": true,
  "probability_weight": true
}
```

---

## 4. 全部 14 类成矿省 ID 速查表

| 成矿省 ID | 地质含义 | 典型代表与空间特征 |
|---|---|---|
| `kimberlite` | 金伯利岩筒 | 克拉通深部孤立直立岩筒（深部钻石/超基性铂族） |
| `collision_suture` | 陆陆碰撞缝合带 | 超高造山带与蛇绿岩缝合带（绿宝石/锡/钨/刚玉） |
| `orogenic_copper` | 造山热液铜矿带 | 褶皱造山带与俯冲增生带（铜/锡/多金属脉） |
| `volcanic` | 火山斑岩与浅成热液带 | 活/死火山锥及火山弧（斑岩铜金/银/硫/镍） |
| `ridge_vms` | 洋中脊与岛弧 VMS 带 | 海底热液黑烟囱与弧后扩张带（铜/锌/铅/金/硫） |
| `hydrothermal_active` | 活跃地热热液带 | 破火山口热泉正下方与地热蚀变带（红石/紫晶/萤石/硫） |
| `hydrothermal_deep` | 深部构造热液带 | 深层断层热液通道 |
| `carbonate_contact` | 碳酸盐-岩浆接触夕卡岩带 | 灰岩与侵入岩接触变质带（高品位青金石/铅/锌/银/钨/萤石） |
| `carbonate` | 碳酸盐岩台地 | 广布灰岩与喀斯特地层（青金石/MVT 铅/萤石/岩盐） |
| `craton` | 古陆克拉通结晶基底 | 稳定太古宙/元古宙地盾（深部钻金铁/锇/铂/镍/铀） |
| `sedimentary` | 沉积盆地地层 | 广布陆相/海相沉积盆地（煤炭/铁/砂岩铀/岩盐/红土铝土矿） |
| `peat_shallow` | 浅层泥炭沼泽带 | 酸沼/大泽浅埋泥炭区（浅层煤/褐煤） |
| `placer_gold` | 河谷与三角洲重砂冲积带 | 河谷冲积扇与河口三角洲（冲积砂金/独居石重砂） |
| `continental_bg` | 普通大陆地壳背景 | 常规陆壳判定指标（洋壳趋近 0，陆壳趋近 1） |

---

## 5. 调试指令与配置项

- **`/wegener compat ores`**（权限等级 2）：列出当前世界已启用的兼容规则总数、全局背景倍率，以及**实际匹配到的第三方模组 `PlacedFeature` 清单**（按规则分组）。
- **`/wegener info [x] [z]`**：若当前矿省命中已安装的第三方模组矿物，自动追加一行 `Mod Ores / 模组伴生矿` 提示。
- **`wegener-common.toml` → `[ore_compat]`**：
  - `enableModOreCompat`（默认 `true`）：总开关；关闭后所有第三方矿物恢复原模组默认生成。
  - `modOreCompatBackgroundScale`（默认 `1.0`，范围 `0.0 .. 2.0`）：全局缩放非目标陆壳防软锁背景矿概率；设为 `0.0` 即严格仅主成矿省生成。
