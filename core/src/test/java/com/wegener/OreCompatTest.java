package com.wegener;

import com.wegener.api.WegenerGeologyApi;
import com.wegener.api.WegenerOreCompatApi;
import com.wegener.api.WegenerOreCompatApi.ClimateGate;
import com.wegener.api.WegenerOreCompatApi.EvaluationResult;
import com.wegener.api.WegenerOreCompatApi.OreCompatRule;
import com.wegener.api.WegenerOreCompatApi.ProvinceMapping;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.worldgen.FeatureOrderGate;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 第三方模组矿物地质兼容与开放 API 离线回归门禁（零 MC Bootstrap 依赖）。
 *
 * <p>覆盖验证：
 * <ol>
 *   <li>全部内置 {@code data/wegener/wegener_ore_compat/*.json} 规则合法性、14 成矿省 ID 合法性与中英双语键存在性；</li>
 *   <li>特征 ID 通配匹配与 {@code minecraft}/{@code wegener} 命名空间隔离；</li>
 *   <li>三层优先级覆盖（{@code config} > Java API > {@code datapack}）与 {@code enabled=false} 禁用；</li>
 *   <li>{@link WegenerGeologyApi} 只读查询接口在真实种子上的数值一致性；</li>
 *   <li>真实种子（Seed 42）上的地质对比度（主矿省 > 10× 非目标陆壳痕量背景、{@code bgScale=0} 严格归零、
 *       荒瘠洋壳归零、铝土矿/岩盐气候门控、高山露头投射）；</li>
 *   <li>P6 静态确定性（清状态重绑定后逐区块 bit-exact 一致）。</li>
 * </ol></p>
 */
public final class OreCompatTest {
    private OreCompatTest() {}

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        List<String> failures = new ArrayList<>();

        Path compatDir = Path.of("core/src/main/resources/data/wegener/wegener_ore_compat");
        Path enLang = Path.of("core/src/main/resources/assets/wegener/lang/en_us.json");
        Path zhLang = Path.of("core/src/main/resources/assets/wegener/lang/zh_cn.json");

        Map<String, Object> enMap = (Map<String, Object>) FeatureOrderGate.parseJsonString(
            Files.readString(enLang, StandardCharsets.UTF_8));
        Map<String, Object> zhMap = (Map<String, Object>) FeatureOrderGate.parseJsonString(
            Files.readString(zhLang, StandardCharsets.UTF_8));

        // 1. 解析并校验全部内置 JSON 预设
        Map<String, OreCompatRule> builtinRules = new LinkedHashMap<>();
        if (!Files.isDirectory(compatDir)) {
            failures.add("缺少内置目录: " + compatDir);
        } else {
            try (var stream = Files.list(compatDir)) {
                List<Path> files = stream.filter(p -> p.toString().endsWith(".json")).sorted().toList();
                if (files.size() < 15) {
                    failures.add("内置矿物兼容规则数量过少: " + files.size());
                }
                for (Path f : files) {
                    String fname = f.getFileName().toString();
                    String fallbackId = fname.substring(0, fname.length() - 5);
                    String json = Files.readString(f, StandardCharsets.UTF_8);
                    OreCompatRule r = WegenerOreCompatApi.parseRuleJson(fallbackId, json);
                    builtinRules.put(r.id(), r);
                    if (!r.enabled()) {
                        failures.add("内置规则不应默认关闭: " + r.id());
                    }
                    if (r.targetFeatures().isEmpty() && r.targetBlockTags().isEmpty()) {
                        failures.add("内置规则缺少匹配目标: " + r.id());
                    }
                    if (r.provinces().isEmpty()) {
                        failures.add("内置规则缺少成矿省映射: " + r.id());
                    }
                    for (ProvinceMapping pm : r.provinces()) {
                        if (!WegenerGeologyApi.isValidProvince(pm.province())) {
                            failures.add("规则 " + r.id() + " 包含非法成矿省 ID: " + pm.province());
                        }
                        if (pm.multiplier() <= 1.0) {
                            failures.add("规则 " + r.id() + " 矿省倍率应 > 1.0: " + pm.province());
                        }
                    }
                    if (r.displayNameKey().isEmpty()
                            || !enMap.containsKey(r.displayNameKey())
                            || !zhMap.containsKey(r.displayNameKey())) {
                        failures.add("规则 " + r.id() + " 缺失中英双语键: " + r.displayNameKey());
                    }
                }
            }
        }

        // 2. 通配符匹配与命名空间隔离
        OreCompatRule zinc = builtinRules.get("zinc");
        OreCompatRule osmium = builtinRules.get("osmium");
        OreCompatRule bauxite = builtinRules.get("bauxite_aluminum");
        OreCompatRule salt = builtinRules.get("salt");
        OreCompatRule monazite = builtinRules.get("monazite");
        if (zinc == null || osmium == null || bauxite == null || salt == null || monazite == null) {
            failures.add("关键内置规则缺失（zinc/osmium/bauxite_aluminum/salt/monazite）");
        } else {
            if (!zinc.matchesFeatureId("create", "zinc_ore")) {
                failures.add("zinc 规则应匹配 create:zinc_ore");
            }
            if (zinc.matchesFeatureId("minecraft", "ore_zinc") || zinc.matchesFeatureId("wegener", "ore_zinc")) {
                failures.add("zinc 规则不应匹配 minecraft/wegener 命名空间");
            }
            if (!osmium.matchesFeatureId("mekanism", "ore_osmium_upper")) {
                failures.add("osmium 规则应匹配 mekanism:ore_osmium_upper");
            }
            if (!bauxite.matchesFeatureId("immersiveengineering", "ore_bauxite")) {
                failures.add("bauxite_aluminum 规则应匹配 immersiveengineering:ore_bauxite");
            }
            if (!monazite.matchesFeatureId("modern_industrialization", "ore_monazite")) {
                failures.add("monazite 规则应匹配 modern_industrialization:ore_monazite");
            }
        }

        // 3. 三层优先级覆盖：config > Java API > datapack，及 enabled=false 禁用
        WegenerOreCompatApi.updateLoadedLayers(builtinRules, Map.of());
        OreCompatRule apiOverride = OreCompatRule.builder("zinc")
            .priority(250)
            .displayName("Custom Zinc")
            .targetFeature("create:*zinc*")
            .province("craton", 0.30, 3.0, 120)
            .backgroundKeepChance(0.05)
            .build();
        WegenerOreCompatApi.registerRule(apiOverride);
        if (WegenerOreCompatApi.getRule("zinc").map(OreCompatRule::priority).orElse(-1) != 250) {
            failures.add("Java API registerRule 应覆写同 ID 的 datapack 规则");
        }

        OreCompatRule cfgDisable = WegenerOreCompatApi.parseRuleJson("zinc",
            "{ \"id\": \"zinc\", \"enabled\": false }");
        WegenerOreCompatApi.updateLoadedLayers(builtinRules, Map.of("zinc", cfgDisable));
        if (WegenerOreCompatApi.getRule("zinc").isPresent()) {
            failures.add("config 层 enabled=false 应禁用同 ID 的 API/datapack 规则");
        }

        // 恢复干净状态并测试 unregisterRule
        WegenerOreCompatApi.unregisterRule("zinc");
        WegenerOreCompatApi.updateLoadedLayers(builtinRules, Map.of());
        if (WegenerOreCompatApi.getRule("zinc").map(OreCompatRule::priority).orElse(-1) != 100) {
            failures.add("移除覆盖后应恢复内置 zinc 规则");
        }

        // 4. 气候门控物理单调性检验
        if (bauxite != null && salt != null) {
            ClimateGate bGate = bauxite.climateGate();
            double hotWet = bGate.factor(24.0, 0.72);
            double coldDry = bGate.factor(-4.0, 0.12);
            if (hotWet < 0.99 || Math.abs(coldDry - 0.18) > 0.02) {
                failures.add(String.format("铝土矿气候门控异常: hotWet=%.3f coldDry=%.3f", hotWet, coldDry));
            }
            ClimateGate sGate = salt.climateGate();
            double arid = sGate.factor(18.0, 0.18);
            double humid = sGate.factor(18.0, 0.78);
            if (arid < 0.99 || Math.abs(humid - 0.22) > 0.02) {
                failures.add(String.format("岩盐气候门控异常: arid=%.3f humid=%.3f", arid, humid));
            }
        }

        // 5. 真实种子（Seed 42）地质对比度、防软锁背景、洋壳归零、高山露头与公开 API 查询验证
        long seed = 42L;
        bindAll(seed);
        if (!WegenerGeologyApi.isWorldBound()) {
            failures.add("绑定种子后 WegenerGeologyApi.isWorldBound() 应为 true");
        }
        double surfY = WegenerGeologyApi.surfaceHeight(0, 0);
        double[] climOut = WegenerGeologyApi.localClimate(0, 0, Math.max(63.0, surfY));
        if (!Double.isFinite(climOut[0]) || !Double.isFinite(surfY)) {
            failures.add("WegenerGeologyApi 气候/地表高查询返回非有限值");
        }
        String domProv = WegenerGeologyApi.dominantProvince(0, (int) Math.floor(surfY), 0);
        String domRock = WegenerGeologyApi.dominantRockProvince(0, 0);
        String tecCode = WegenerGeologyApi.tectonicZoneCode(0, 0);
        if (domProv.isEmpty() || domRock.isEmpty() || tecCode.isEmpty()) {
            failures.add("WegenerGeologyApi 矿省/岩省/构造带查询返回空串");
        }

        // 抽样测试 Tin（造山/缝合/克拉通）与 Osmium（金伯利/克拉通/缝合）
        OreCompatRule tin = builtinRules.get("tin");
        if (tin != null) {
            long richSum = 0, richCnt = 0;
            long bgSum = 0, bgCnt = 0;
            long bgZeroViolations = 0;
            long oceanViolations = 0, oceanCnt = 0;
            long mtnExtraCnt = 0;

            for (int gx = -32; gx <= 32; gx++) {
                for (int gz = -32; gz <= 32; gz++) {
                    int cx = gx * 24;
                    int cz = gz * 24;
                    int wx = (cx << 4) + 8;
                    int wz = (cz << 4) + 8;
                    EvaluationResult r = WegenerOreCompatApi.evaluateChunk(tin, seed, cx, cz, 1.0);
                    double contBg = Geology.provinceScore("continental_bg", wx, wz);
                    if (r.enriched()) {
                        richSum += r.basePasses();
                        richCnt++;
                        if (r.mountainExtraPasses() > 0) mtnExtraCnt++;
                    } else if (contBg < 0.35) {
                        oceanCnt++;
                        if (r.basePasses() != 0) oceanViolations++;
                    } else {
                        bgSum += r.basePasses();
                        bgCnt++;
                        EvaluationResult rZero = WegenerOreCompatApi.evaluateChunk(tin, seed, cx, cz, 0.0);
                        if (rZero.basePasses() != 0) bgZeroViolations++;
                    }
                }
            }
            double richMean = richCnt > 0 ? (double) richSum / richCnt : 0.0;
            double bgMean = bgCnt > 0 ? (double) bgSum / bgCnt : 0.0;
            double ratio = bgMean > 1e-6 ? richMean / bgMean : Double.POSITIVE_INFINITY;
            System.out.printf("Seed 42 Tin 抽样: rich=%d(mean=%.2f, mtnExtra=%d) bg=%d(mean=%.3f) ratio=%.1fx ocean=%d(viol=%d)%n",
                richCnt, richMean, mtnExtraCnt, bgCnt, bgMean, ratio, oceanCnt, oceanViolations);

            if (richCnt < 50 || bgCnt < 50 || oceanCnt < 50) {
                failures.add("抽样覆盖不足: rich=" + richCnt + " bg=" + bgCnt + " ocean=" + oceanCnt);
            }
            if (ratio < 10.0) {
                failures.add(String.format("主矿省相对非目标陆壳富集对比度不足（期望 >=10x，实测 %.2fx）", ratio));
            }
            if (bgZeroViolations > 0) {
                failures.add("bgScale=0.0 时非目标陆壳仍出现泄漏生成: " + bgZeroViolations);
            }
            if (oceanViolations > 0) {
                failures.add("oceanic_barren=true 时荒瘠洋壳仍出现泄漏生成: " + oceanViolations);
            }
            if (mtnExtraCnt == 0) {
                failures.add("高山造山带矿省未触发任何 mountainExtraPasses");
            }

            // 6. P6 确定性检验（清状态重绑定前后 400 区块逐字段完全一致）
            List<EvaluationResult> snapA = new ArrayList<>(400);
            for (int i = -10; i < 10; i++) {
                for (int j = -10; j < 10; j++) {
                    snapA.add(WegenerOreCompatApi.evaluateChunk(tin, seed, i * 19, j * 19, 1.0));
                }
            }
            clearAll();
            bindAll(seed);
            int idx = 0;
            for (int i = -10; i < 10; i++) {
                for (int j = -10; j < 10; j++) {
                    EvaluationResult b = WegenerOreCompatApi.evaluateChunk(tin, seed, i * 19, j * 19, 1.0);
                    if (!b.equals(snapA.get(idx++))) {
                        failures.add("P6 确定性违例: chunk=(" + (i * 19) + "," + (j * 19) + ")");
                        break;
                    }
                }
            }
        }

        System.out.printf("第三方矿物兼容与 API 门禁  内置规则=%d  违例=%d %s%n",
            builtinRules.size(), failures.size(), failures.isEmpty() ? "[PASS]" : "[FAIL]");
        if (!failures.isEmpty()) {
            for (String f : failures) System.err.println("  - " + f);
            System.exit(1);
        }
    }

    private static void bindAll(long seed) {
        MacroTerrain.bindSeed(seed);
        MacroClimate.bindSeed(seed);
        MacroHydro.bindSeed(seed);
        MacroErosion.bindSeed(seed);
    }

    private static void clearAll() {
        Geology.clearState();
        MacroErosion.clearState();
        MacroHydro.clearState();
        MacroClimate.clearState();
        MacroTerrain.clearState();
    }
}
