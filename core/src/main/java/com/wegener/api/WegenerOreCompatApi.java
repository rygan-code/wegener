package com.wegener.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wegener.climate.MacroClimate;
import com.wegener.terrain.Geology;
import com.wegener.util.GeoMath;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 魏格纳第三方模组矿物兼容开放接口与纯 Java 规则求值器（零 {@code net.minecraft.*} 依赖，离线可测）。
 *
 * <p>支持三种零冲突扩展途径（按优先级从低到高叠加，同 {@code id} 后者覆写前者）：
 * <ol>
 *   <li>内置与数据包 JSON：{@code data/<namespace>/wegener_ore_compat/<id>.json}（整合包/KubeJS 零代码扩展）；</li>
 *   <li>Java 代码 API：{@link #registerRule(OreCompatRule)}（第三方模组在 {@code FMLCommonSetupEvent} 注册）；</li>
 *   <li>本地配置热覆写：{@code config/wegener/ore_compat/<id>.json}（服主/整合包最高优先级微调或设 {@code "enabled": false}）。</li>
 * </ol></p>
 */
public final class WegenerOreCompatApi {
    private WegenerOreCompatApi() {}

    /** 单条成矿省映射：矿省 ID、准入门槛、富集倍率（1.0..4.0）与高山露头垂向延展上限（<=0 表示不追加高山露头）。 */
    public record ProvinceMapping(String province, double minScore, double multiplier, int mountainMaxY) {
        public ProvinceMapping {
            if (province == null || province.isEmpty()) {
                throw new IllegalArgumentException("province must not be empty");
            }
            minScore = GeoMath.clamp01(minScore);
            multiplier = Math.max(0.0, Math.min(4.0, multiplier));
        }
    }

    /** 可选气候门控（如热带红土铝土矿需暖湿风化、蒸发岩盐需干旱/半干旱盆地）。 */
    public record ClimateGate(double minTempC, double maxTempC, double minPrecip, double maxPrecip,
                              double outOfClimateScale) {
        public static final ClimateGate NONE = new ClimateGate(-100.0, 100.0, 0.0, 1.0, 1.0);

        public ClimateGate {
            outOfClimateScale = GeoMath.clamp01(outOfClimateScale);
        }

        public boolean isBounded() {
            return minTempC > -90.0 || maxTempC < 90.0 || minPrecip > 0.001 || maxPrecip < 0.999;
        }

        /** 按当地年均温与有效湿润度计算连续气候系数 ∈ [outOfClimateScale, 1.0]。 */
        public double factor(double tempC, double precipNorm) {
            if (!isBounded()) return 1.0;
            double wT = 1.0;
            if (minTempC > -90.0) {
                wT = Math.min(wT, GeoMath.sstep01((tempC - (minTempC - 4.0)) / 6.0));
            }
            if (maxTempC < 90.0) {
                wT = Math.min(wT, GeoMath.sstep01(((maxTempC + 4.0) - tempC) / 6.0));
            }
            double wP = 1.0;
            if (minPrecip > 0.001) {
                wP = Math.min(wP, GeoMath.sstep01((precipNorm - (minPrecip - 0.12)) / 0.16));
            }
            if (maxPrecip < 0.999) {
                wP = Math.min(wP, GeoMath.sstep01(((maxPrecip + 0.12) - precipNorm) / 0.16));
            }
            double fit = Math.min(wT, wP);
            return outOfClimateScale + (1.0 - outOfClimateScale) * fit;
        }
    }

    /** 一条完整的第三方矿物地质成矿重塑规则。 */
    public record OreCompatRule(
        String id,
        boolean enabled,
        int priority,
        String displayName,
        String displayNameKey,
        List<String> targetFeatures,
        List<String> targetBlockTags,
        List<String> excludeNamespaces,
        List<ProvinceMapping> provinces,
        double backgroundKeepChance,
        boolean oceanicBarren,
        ClimateGate climateGate,
        boolean showInSurvey
    ) {
        public OreCompatRule {
            id = (id == null || id.isBlank()) ? "unnamed" : id.trim().toLowerCase(Locale.ROOT);
            displayName = (displayName == null || displayName.isBlank()) ? id : displayName;
            displayNameKey = displayNameKey == null ? "" : displayNameKey.trim();
            targetFeatures = targetFeatures == null ? List.of() : List.copyOf(targetFeatures);
            targetBlockTags = targetBlockTags == null ? List.of() : List.copyOf(targetBlockTags);
            excludeNamespaces = excludeNamespaces == null ? List.of("minecraft", "wegener") : List.copyOf(excludeNamespaces);
            provinces = provinces == null ? List.of() : List.copyOf(provinces);
            backgroundKeepChance = GeoMath.clamp01(backgroundKeepChance);
            climateGate = climateGate == null ? ClimateGate.NONE : climateGate;
        }

        public static Builder builder(String id) {
            return new Builder(id);
        }

        /** 判定给定 {@code namespace:path} 特征 ID 是否命中本规则的 {@code targetFeatures}（支持 {@code *} 通配符）。 */
        public boolean matchesFeatureId(String namespace, String path) {
            if (excludeNamespaces.contains(namespace)) return false;
            String full = namespace + ":" + path;
            for (String pat : targetFeatures) {
                if (wildcardMatch(pat, full)) return true;
            }
            return false;
        }

        /** 判定本规则是否映射了指定成矿省（用于地质锤 HUD / {@code /wegener info} 伴生矿提示）。 */
        public boolean mapsProvince(String provinceCode) {
            if (provinceCode == null || provinceCode.isEmpty()) return false;
            for (ProvinceMapping pm : provinces) {
                if (pm.province().equals(provinceCode)) return true;
            }
            return false;
        }

        public static final class Builder {
            private final String id;
            private boolean enabled = true;
            private int priority = 100;
            private String displayName;
            private String displayNameKey = "";
            private final List<String> targetFeatures = new ArrayList<>();
            private final List<String> targetBlockTags = new ArrayList<>();
            private final List<String> excludeNamespaces = new ArrayList<>(List.of("minecraft", "wegener"));
            private final List<ProvinceMapping> provinces = new ArrayList<>();
            private double backgroundKeepChance = 0.10;
            private boolean oceanicBarren = true;
            private ClimateGate climateGate = ClimateGate.NONE;
            private boolean showInSurvey = true;

            private Builder(String id) {
                this.id = id;
                this.displayName = id;
            }

            public Builder enabled(boolean v) { this.enabled = v; return this; }
            public Builder priority(int v) { this.priority = v; return this; }
            public Builder displayName(String v) { this.displayName = v; return this; }
            public Builder displayNameKey(String v) { this.displayNameKey = v; return this; }
            public Builder targetFeature(String pattern) { this.targetFeatures.add(pattern); return this; }
            public Builder targetBlockTag(String tagId) { this.targetBlockTags.add(tagId); return this; }
            public Builder excludeNamespace(String ns) { this.excludeNamespaces.add(ns); return this; }
            public Builder clearExcludedNamespaces() { this.excludeNamespaces.clear(); return this; }
            public Builder province(String province, double minScore, double multiplier, int mountainMaxY) {
                this.provinces.add(new ProvinceMapping(province, minScore, multiplier, mountainMaxY));
                return this;
            }
            public Builder backgroundKeepChance(double v) { this.backgroundKeepChance = v; return this; }
            public Builder oceanicBarren(boolean v) { this.oceanicBarren = v; return this; }
            public Builder climateGate(ClimateGate gate) { this.climateGate = gate; return this; }
            public Builder showInSurvey(boolean v) { this.showInSurvey = v; return this; }

            public OreCompatRule build() {
                return new OreCompatRule(
                    id, enabled, priority, displayName, displayNameKey,
                    targetFeatures, targetBlockTags, excludeNamespaces, provinces,
                    backgroundKeepChance, oceanicBarren, climateGate, showInSurvey
                );
            }
        }
    }

    /** 区块级地质调制求值结果。 */
    public record EvaluationResult(
        int basePasses,
        int mountainExtraPasses,
        int mountainMaxY,
        double bestScore,
        String matchedProvince,
        boolean enriched
    ) {
        public static final EvaluationResult SKIP = new EvaluationResult(0, 0, 0, 0.0, "", false);
    }

    private static final ConcurrentHashMap<String, OreCompatRule> CODE_RULES = new ConcurrentHashMap<>();
    private static volatile Map<String, OreCompatRule> datapackRules = Map.of();
    private static volatile Map<String, OreCompatRule> configOverrideRules = Map.of();
    private static volatile List<OreCompatRule> mergedSortedRules = List.of();
    private static volatile Runnable onRulesChangedHook;

    /** 注册代码级规则（供第三方模组在启动初始化阶段调用，重载数据包后仍保持生效）。 */
    public static void registerRule(OreCompatRule rule) {
        if (rule == null) return;
        CODE_RULES.put(rule.id(), rule);
        rebuildMerged();
    }

    /** 移除代码级注册的规则。 */
    public static void unregisterRule(String ruleId) {
        if (ruleId == null) return;
        CODE_RULES.remove(ruleId.trim().toLowerCase(Locale.ROOT));
        rebuildMerged();
    }

    /** 仅供内部数据包/配置加载器更新来源层。 */
    public static void updateLoadedLayers(Map<String, OreCompatRule> datapackLayer,
                                          Map<String, OreCompatRule> configLayer) {
        datapackRules = datapackLayer == null ? Map.of() : Map.copyOf(datapackLayer);
        configOverrideRules = configLayer == null ? Map.of() : Map.copyOf(configLayer);
        rebuildMerged();
    }

    public static void setOnRulesChangedHook(Runnable hook) {
        onRulesChangedHook = hook;
    }

    /** 返回按优先级降序排列的全部启用规则。 */
    public static List<OreCompatRule> activeRules() {
        return mergedSortedRules;
    }

    public static Optional<OreCompatRule> getRule(String ruleId) {
        if (ruleId == null) return Optional.empty();
        String key = ruleId.trim().toLowerCase(Locale.ROOT);
        for (OreCompatRule r : mergedSortedRules) {
            if (r.id().equals(key)) return Optional.of(r);
        }
        return Optional.empty();
    }

    private static synchronized void rebuildMerged() {
        Map<String, OreCompatRule> merged = new LinkedHashMap<>();
        merged.putAll(datapackRules);
        merged.putAll(CODE_RULES);
        merged.putAll(configOverrideRules);
        List<OreCompatRule> list = new ArrayList<>(merged.size());
        for (OreCompatRule r : merged.values()) {
            if (r.enabled()) list.add(r);
        }
        list.sort(Comparator.comparingInt(OreCompatRule::priority).reversed().thenComparing(OreCompatRule::id));
        mergedSortedRules = Collections.unmodifiableList(list);
        Runnable hook = onRulesChangedHook;
        if (hook != null) hook.run();
    }

    /**
     * P6 确定性区块级成矿调制求值（仅依赖坐标、种子、14 类成矿省评分与静态年均气候，严禁依赖生成顺序或季节相位）。
     */
    public static EvaluationResult evaluateChunk(OreCompatRule rule, long seed, int cx, int cz, double bgScale) {
        if (rule == null || !rule.enabled()) return EvaluationResult.SKIP;
        int wx = (cx << 4) + 8;
        int wz = (cz << 4) + 8;
        long salt = (rule.id().hashCode() * 0x9E3779B97F4A7C15L) ^ 0x0AE0C04AL;
        double u = GeoMath.hash01(seed ^ salt, cx, cz);

        // 1. 寻找本区块得分最高且越过准入门槛的目标成矿省
        ProvinceMapping bestPm = null;
        double bestScore = 0.0;
        double bestEffective = 0.0;
        for (ProvinceMapping pm : rule.provinces()) {
            double sc = Geology.provinceScore(pm.province(), wx, wz);
            if (sc >= pm.minScore()) {
                double eff = sc * pm.multiplier();
                if (eff > bestEffective) {
                    bestEffective = eff;
                    bestScore = sc;
                    bestPm = pm;
                }
            }
        }

        // 2. 气候门控（如热带风化铝土矿、干旱蒸发岩盐）
        double climFactor = 1.0;
        if (rule.climateGate().isBounded() && MacroClimate.isBound()) {
            double[] lc = new double[5];
            MacroClimate.localClimateAt(wx, wz, Math.max(63.0, WegenerGeologyApi.surfaceHeight(wx, wz)), lc);
            climFactor = rule.climateGate().factor(lc[0], lc[1]);
        }

        if (bestPm != null) {
            double span = Math.max(0.08, 1.0 - bestPm.minScore());
            double norm = GeoMath.clamp01((bestScore - bestPm.minScore()) / span);
            double expected = (1.0 + (bestPm.multiplier() - 1.0) * (0.45 + 0.55 * norm)) * climFactor;
            int basePasses = (int) Math.floor(expected);
            double frac = expected - basePasses;
            if (u < frac) basePasses++;
            if (basePasses <= 0 && expected > 0.02 && u < expected) {
                basePasses = 1;
            }
            int mtnPasses = 0;
            if (basePasses > 0 && bestPm.mountainMaxY() > 84 && climFactor >= 0.35) {
                double mtnExpected = 0.55 + 0.95 * norm * Math.min(1.8, bestPm.multiplier() * 0.7);
                double u2 = GeoMath.hash01(seed ^ salt ^ 0x51A7L, cx, cz);
                mtnPasses = (int) Math.floor(mtnExpected) + (u2 < (mtnExpected - Math.floor(mtnExpected)) ? 1 : 0);
                mtnPasses = Math.min(2, mtnPasses);
            }
            return new EvaluationResult(basePasses, mtnPasses, bestPm.mountainMaxY(), bestScore, bestPm.province(), true);
        }

        // 3. 荒瘠洋壳拦截（非洋脊 VMS / 火山弧海域归零）
        double contBg = Geology.provinceScore("continental_bg", wx, wz);
        if (rule.oceanicBarren() && contBg < 0.35) {
            return EvaluationResult.SKIP;
        }

        // 4. 非目标陆壳痕量防软锁背景矿（支持全局 bgScale 与单规则 backgroundKeepChance 调至 0）
        double keep = GeoMath.clamp01(rule.backgroundKeepChance() * Math.max(0.0, bgScale) * Math.max(0.4, climFactor));
        if (keep <= 0.0 || u >= keep) {
            return EvaluationResult.SKIP;
        }
        return new EvaluationResult(1, 0, 0, contBg, "continental_bg", false);
    }

    /** 解析单个 JSON 规则文本（供数据包加载器、config 目录覆写与离线单测共用）。 */
    public static OreCompatRule parseRuleJson(String fallbackId, String jsonText) {
        JsonObject obj = JsonParser.parseString(jsonText).getAsJsonObject();
        return parseRuleJsonObject(fallbackId, obj);
    }

    public static OreCompatRule parseRuleJsonObject(String fallbackId, JsonObject obj) {
        String id = getString(obj, "id", fallbackId);
        boolean enabled = !obj.has("enabled") || obj.get("enabled").getAsBoolean();
        int priority = obj.has("priority") ? obj.get("priority").getAsInt() : 100;
        String displayName = getString(obj, "display_name", id);
        String displayNameKey = getString(obj, "display_name_key", "");
        List<String> features = readStringList(obj, "target_features");
        List<String> blockTags = readStringList(obj, "target_block_tags");
        List<String> excludeNs = obj.has("exclude_namespaces")
            ? readStringList(obj, "exclude_namespaces")
            : List.of("minecraft", "wegener");
        List<ProvinceMapping> provinces = new ArrayList<>();
        if (obj.has("provinces") && obj.get("provinces").isJsonArray()) {
            for (JsonElement el : obj.getAsJsonArray("provinces")) {
                if (!el.isJsonObject()) continue;
                JsonObject po = el.getAsJsonObject();
                String pName = getString(po, "province", "");
                if (pName.isEmpty()) continue;
                double minS = po.has("min_score") ? po.get("min_score").getAsDouble() : 0.30;
                double mult = po.has("multiplier") ? po.get("multiplier").getAsDouble() : 1.8;
                int mtnMaxY = po.has("mountain_max_y") ? po.get("mountain_max_y").getAsInt() : 0;
                provinces.add(new ProvinceMapping(pName, minS, mult, mtnMaxY));
            }
        }
        double bgKeep = obj.has("background_keep_chance") ? obj.get("background_keep_chance").getAsDouble() : 0.10;
        boolean oceanicBarren = !obj.has("oceanic_barren") || obj.get("oceanic_barren").getAsBoolean();
        boolean showInSurvey = !obj.has("show_in_survey") || obj.get("show_in_survey").getAsBoolean();

        ClimateGate gate = ClimateGate.NONE;
        if (obj.has("climate_gate") && obj.get("climate_gate").isJsonObject()) {
            JsonObject cg = obj.getAsJsonObject("climate_gate");
            double minT = cg.has("min_temp_c") ? cg.get("min_temp_c").getAsDouble() : -100.0;
            double maxT = cg.has("max_temp_c") ? cg.get("max_temp_c").getAsDouble() : 100.0;
            double minP = cg.has("min_precip") ? cg.get("min_precip").getAsDouble() : 0.0;
            double maxP = cg.has("max_precip") ? cg.get("max_precip").getAsDouble() : 1.0;
            double outScale = cg.has("out_of_climate_scale") ? cg.get("out_of_climate_scale").getAsDouble() : 0.15;
            gate = new ClimateGate(minT, maxT, minP, maxP, outScale);
        }

        return new OreCompatRule(
            id, enabled, priority, displayName, displayNameKey,
            features, blockTags, excludeNs, provinces,
            bgKeep, oceanicBarren, gate, showInSurvey
        );
    }

    /** 简单高效通配符匹配（仅支持 {@code *}，区分小写，O(N·M) 零正则分配）。 */
    public static boolean wildcardMatch(String pattern, String text) {
        if (pattern == null || text == null) return false;
        int p = 0, t = 0, starIdx = -1, matchIdx = 0;
        int pLen = pattern.length(), tLen = text.length();
        while (t < tLen) {
            if (p < pLen && pattern.charAt(p) == text.charAt(t)) {
                p++;
                t++;
            } else if (p < pLen && pattern.charAt(p) == '*') {
                starIdx = p++;
                matchIdx = t;
            } else if (starIdx != -1) {
                p = starIdx + 1;
                t = ++matchIdx;
            } else {
                return false;
            }
        }
        while (p < pLen && pattern.charAt(p) == '*') p++;
        return p == pLen;
    }

    private static String getString(JsonObject obj, String key, String def) {
        return (obj.has(key) && obj.get(key).isJsonPrimitive()) ? obj.get(key).getAsString() : def;
    }

    private static List<String> readStringList(JsonObject obj, String key) {
        if (!obj.has(key) || !obj.get(key).isJsonArray()) return List.of();
        JsonArray arr = obj.getAsJsonArray(key);
        List<String> out = new ArrayList<>(arr.size());
        for (JsonElement el : arr) {
            if (el.isJsonPrimitive()) {
                String s = el.getAsString().trim();
                if (!s.isEmpty()) out.add(s);
            }
        }
        return out;
    }
}
