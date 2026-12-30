package com.wegener.worldgen;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.wegener.Wegener;
import com.wegener.api.WegenerOreCompatApi;
import com.wegener.api.WegenerOreCompatApi.OreCompatRule;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.tags.TagKey;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.neoforged.fml.loading.FMLPaths;

/**
 * 第三方矿物兼容规则数据包 + 本地配置目录加载器，以及 O(1) 运行期 {@link PlacedFeature} 映射缓存。
 *
 * <p>同时加载：
 * <ul>
 *   <li>数据包目录 {@code data/<namespace>/wegener_ore_compat/*.json}；</li>
 *   <li>可选本地热覆写目录 {@code config/wegener/ore_compat/*.json}（最高优先级）；</li>
 *   <li>代码 API {@link WegenerOreCompatApi#registerRule}。</li>
 * </ul>
 * 在世界首次使用 {@code Registries.PLACED_FEATURE} 时，一次性解析通配特征 ID 与 {@code #c:ores/*} 方块标签，
 * 构筑指针身份查找表（{@code Reference2ObjectOpenHashMap}），区块装饰期每次查询开销约 5 ns。</p>
 */
public final class WegenerOreCompatLoader extends SimpleJsonResourceReloadListener {
    private static final Gson GSON = new GsonBuilder().create();
    public static final String DATAPACK_DIR = "wegener_ore_compat";

    /** 运行期命中的规则与确定性特征盐（防止同一矿种拆分多 Feature 时高山露头投射重合）。 */
    public record MatchedFeature(OreCompatRule rule, long featureSalt) {}

    private record ResolvedCache(
        Registry<PlacedFeature> registry,
        Reference2ObjectOpenHashMap<PlacedFeature, MatchedFeature> featureToRule,
        Map<String, List<ResourceLocation>> ruleMatchedFeatures,
        List<OreCompatRule> matchedSurveyRules
    ) {}

    private static volatile ResolvedCache resolvedCache;

    public WegenerOreCompatLoader() {
        super(GSON, DATAPACK_DIR);
    }

    static {
        WegenerOreCompatApi.setOnRulesChangedHook(WegenerOreCompatLoader::clearResolvedCache);
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> objects, ResourceManager manager, ProfilerFiller profiler) {
        Map<String, OreCompatRule> dpMap = new LinkedHashMap<>();
        for (Map.Entry<ResourceLocation, JsonElement> e : objects.entrySet()) {
            if (!e.getValue().isJsonObject()) continue;
            String fallbackId = e.getKey().getPath();
            int slash = fallbackId.lastIndexOf('/');
            if (slash >= 0) fallbackId = fallbackId.substring(slash + 1);
            try {
                OreCompatRule rule = WegenerOreCompatApi.parseRuleJsonObject(fallbackId, e.getValue().getAsJsonObject());
                dpMap.put(rule.id(), rule);
            } catch (Exception ex) {
                Wegener.LOGGER.warn("[Wegener] Invalid ore_compat datapack rule {}: {}", e.getKey(), ex.getMessage());
            }
        }

        Map<String, OreCompatRule> cfgMap = loadConfigDirOverrides();
        WegenerOreCompatApi.updateLoadedLayers(dpMap, cfgMap);
        Wegener.LOGGER.info("[Wegener] Loaded {} active ore compat rules ({} datapack, {} config overrides).",
            WegenerOreCompatApi.activeRules().size(), dpMap.size(), cfgMap.size());
    }

    private static Map<String, OreCompatRule> loadConfigDirOverrides() {
        Map<String, OreCompatRule> out = new LinkedHashMap<>();
        Path dir;
        try {
            dir = FMLPaths.CONFIGDIR.get().resolve("wegener").resolve("ore_compat");
        } catch (Throwable ignored) {
            return out;
        }
        if (!Files.isDirectory(dir)) return out;
        try (var stream = Files.list(dir)) {
            for (Path file : stream.filter(p -> p.toString().toLowerCase(Locale.ROOT).endsWith(".json")).toList()) {
                String fname = file.getFileName().toString();
                String fallbackId = fname.substring(0, fname.length() - 5);
                try {
                    String text = Files.readString(file, StandardCharsets.UTF_8);
                    JsonObject obj = GSON.fromJson(text, JsonObject.class);
                    if (obj != null) {
                        OreCompatRule rule = WegenerOreCompatApi.parseRuleJsonObject(fallbackId, obj);
                        out.put(rule.id(), rule);
                    }
                } catch (Exception ex) {
                    Wegener.LOGGER.warn("[Wegener] Invalid config ore_compat file {}: {}", file.getFileName(), ex.getMessage());
                }
            }
        } catch (IOException ex) {
            Wegener.LOGGER.warn("[Wegener] Failed to scan config/wegener/ore_compat: {}", ex.getMessage());
        }
        return out;
    }

    /** O(1) 运行期查询给定 {@link PlacedFeature} 命中的第三方成矿规则与确定性特征盐；未命中返回 null。 */
    public static MatchedFeature matchFeature(WorldGenLevel level, PlacedFeature pf) {
        Registry<PlacedFeature> reg = level.registryAccess().registryOrThrow(Registries.PLACED_FEATURE);
        ResolvedCache c = getOrBuild(reg);
        return c.featureToRule.get(pf);
    }

    /** 供 {@code /wegener compat ores} 返回当前世界实际匹配到第三方矿石的规则与目标 Feature 列表。 */
    public static Map<String, List<ResourceLocation>> matchedFeaturesReport(Registry<PlacedFeature> reg) {
        return getOrBuild(reg).ruleMatchedFeatures;
    }

    /**
     * 查询在当前世界实际已加载且归属 {@code provinceCode}（或伴生 {@code extraOreCodes}）的第三方模组矿物编码列表，
     * 供地质锤 HUD 与 {@code /wegener info} 展示（无三方矿模组时返回空串，零界面干扰）。
     */
    public static String matchedCompatOresForSurvey(Registry<PlacedFeature> reg, String provinceCode, String extraOreCodes) {
        if (reg == null || provinceCode == null) return "";
        ResolvedCache c = getOrBuild(reg);
        if (c.matchedSurveyRules.isEmpty()) return "";

        Set<String> activeProvinces = new LinkedHashSet<>();
        activeProvinces.add(provinceCode);
        if (extraOreCodes != null && !extraOreCodes.isEmpty()) {
            for (String ex : extraOreCodes.split(",")) {
                if (!ex.isEmpty()) activeProvinces.add(ex.trim());
            }
        }

        List<String> matched = new ArrayList<>(4);
        for (OreCompatRule r : c.matchedSurveyRules) {
            for (String p : activeProvinces) {
                if (r.mapsProvince(p)) {
                    // 优先传递规则翻译键（有则 "key:<langKey>"，否则直接传自定义显示名）
                    matched.add(!r.displayNameKey().isEmpty() ? ("key:" + r.displayNameKey()) : r.displayName());
                    break;
                }
            }
            if (matched.size() >= 6) break;
        }
        return String.join("|", matched);
    }

    public static synchronized void clearResolvedCache() {
        resolvedCache = null;
    }

    private static ResolvedCache getOrBuild(Registry<PlacedFeature> reg) {
        ResolvedCache c = resolvedCache;
        if (c != null && c.registry == reg) return c;
        return buildCache(reg);
    }

    private static synchronized ResolvedCache buildCache(Registry<PlacedFeature> reg) {
        ResolvedCache c = resolvedCache;
        if (c != null && c.registry == reg) return c;

        List<OreCompatRule> rules = WegenerOreCompatApi.activeRules();
        // 预解析每条规则的 Block TagKey，避免内层循环重复构造
        List<List<TagKey<Block>>> ruleTags = new ArrayList<>(rules.size());
        for (OreCompatRule r : rules) {
            List<TagKey<Block>> tags = new ArrayList<>(r.targetBlockTags().size());
            for (String raw : r.targetBlockTags()) {
                String clean = raw.startsWith("#") ? raw.substring(1) : raw;
                ResourceLocation rl = ResourceLocation.tryParse(clean);
                if (rl != null) tags.add(TagKey.create(Registries.BLOCK, rl));
            }
            ruleTags.add(tags);
        }

        Reference2ObjectOpenHashMap<PlacedFeature, MatchedFeature> map = new Reference2ObjectOpenHashMap<>();
        Map<String, List<ResourceLocation>> matchedByRule = new LinkedHashMap<>();
        Set<String> matchedRuleIds = new LinkedHashSet<>();

        for (var entry : reg.entrySet()) {
            ResourceLocation key = entry.getKey().location();
            PlacedFeature pf = entry.getValue();
            if (pf == null) continue;
            String ns = key.getNamespace();
            String path = key.getPath();

            List<Block> oreBlocks = extractOreBlocks(pf);
            for (int i = 0; i < rules.size(); i++) {
                OreCompatRule rule = rules.get(i);
                if (rule.excludeNamespaces().contains(ns)) continue;
                boolean hit = rule.matchesFeatureId(ns, path);
                if (!hit && !oreBlocks.isEmpty()) {
                    List<TagKey<Block>> tags = ruleTags.get(i);
                    for (int bi = 0; bi < oreBlocks.size() && !hit; bi++) {
                        var holder = oreBlocks.get(bi).builtInRegistryHolder();
                        for (int ti = 0; ti < tags.size(); ti++) {
                            if (holder.is(tags.get(ti))) {
                                hit = true;
                                break;
                            }
                        }
                    }
                }
                if (hit) {
                    long fSalt = (key.toString().hashCode() * 0x9E3779B97F4A7C15L) ^ 0x517CC1B727220A95L;
                    map.put(pf, new MatchedFeature(rule, fSalt));
                    matchedByRule.computeIfAbsent(rule.id(), k -> new ArrayList<>()).add(key);
                    matchedRuleIds.add(rule.id());
                    break;
                }
            }
        }

        List<OreCompatRule> surveyRules = new ArrayList<>();
        for (OreCompatRule r : rules) {
            if (r.showInSurvey() && matchedRuleIds.contains(r.id())) {
                surveyRules.add(r);
            }
        }

        if (!matchedByRule.isEmpty()) {
            Wegener.LOGGER.info("[Wegener] Bound {} third-party ore PlacedFeatures across {} geological compat rules.",
                map.size(), matchedByRule.size());
        }
        ResolvedCache built = new ResolvedCache(
            reg, map, Collections.unmodifiableMap(matchedByRule), Collections.unmodifiableList(surveyRules));
        resolvedCache = built;
        return built;
    }

    private static List<Block> extractOreBlocks(PlacedFeature pf) {
        try {
            var cfHolder = pf.feature();
            if (cfHolder == null || !cfHolder.isBound()) return List.of();
            var cfg = cfHolder.value().config();
            if (cfg instanceof OreConfiguration oc && !oc.targetStates.isEmpty()) {
                List<Block> out = new ArrayList<>(oc.targetStates.size());
                for (OreConfiguration.TargetBlockState tbs : oc.targetStates) {
                    Block b = tbs.state.getBlock();
                    if (!out.contains(b)) out.add(b);
                }
                return out;
            }
        } catch (Throwable ignored) {
            // 非标准配置安全跳过，仍由 target_features 匹配
        }
        return List.of();
    }
}
