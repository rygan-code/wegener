package com.wegener.worldgen;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 特征排序与数据包静态门禁：
 * <p>扫描运行期类路径中的香草与本模组 worldgen 数据包 JSON，模拟 NeoForge {@code biome_modifier} 注入后，
 * 校验 PlacedFeature 引用完整性、单群系无重复特征、无孤儿特征定义，并用 Tarjan SCC 检验
 * 分步顺序图及跨群系/跨步 {@code FeatureSorter} 总顺序图无环。</p>
 */
public final class FeatureOrderGate {

    private static final List<String> STEPS = List.of(
        "raw_generation",
        "lakes",
        "local_modifications",
        "underground_structures",
        "surface_structures",
        "strongholds",
        "underground_ores",
        "underground_decoration",
        "fluid_springs",
        "vegetal_decoration",
        "top_layer_modification"
    );

    private static final Pattern PLACED_PAT = Pattern.compile("^data/([^/]+)/worldgen/placed_feature/(.+)\\.json$");
    private static final Pattern BIOME_PAT = Pattern.compile("^data/([^/]+)/worldgen/biome/(.+)\\.json$");
    private static final Pattern TAG_PAT = Pattern.compile("^data/([^/]+)/tags/worldgen/biome/(.+)\\.json$");
    private static final Pattern MOD_PAT = Pattern.compile("^data/wegener/neoforge/biome_modifier/(.+)\\.json$");

    private FeatureOrderGate() {}

    public static void main(String[] args) throws Exception {
        Set<String> placedFeatures = new HashSet<>();
        Set<String> wegenerPlaced = new HashSet<>();
        Map<String, List<List<String>>> biomes = new TreeMap<>();
        Map<String, List<String>> biomeTags = new HashMap<>();
        Map<String, LinkedHashSet<String>> modTagFiles = new LinkedHashMap<>();
        Map<String, Map<String, Object>> modifiers = new TreeMap<>();
        Set<String> seenFiles = new HashSet<>();
        List<String> failures = new ArrayList<>();

        Set<Path> scannedJars = new HashSet<>();
        String cp = System.getProperty("java.class.path", "");
        for (String entry : cp.split(Pattern.quote(File.pathSeparator))) {
            if (entry.isBlank()) continue;
            Path p = Path.of(entry);
            if (!Files.exists(p)) continue;
            if (Files.isDirectory(p)) {
                scanDirectory(p, seenFiles, placedFeatures, wegenerPlaced, biomes, biomeTags, modTagFiles, modifiers, failures);
            } else if (entry.endsWith(".jar") || entry.endsWith(".zip")) {
                Path norm = p.toAbsolutePath().normalize();
                if (scannedJars.add(norm)) {
                    scanJar(norm, seenFiles, placedFeatures, wegenerPlaced, biomes, biomeTags, modifiers, failures);
                }
            }
        }
        for (Path extraDir : List.of(Path.of("build/moddev/artifacts"), Path.of("../build/moddev/artifacts"))) {
            if (!Files.isDirectory(extraDir)) continue;
            List<Path> extraJars;
            try (var stream = Files.list(extraDir)) {
                extraJars = stream.filter(Files::isRegularFile)
                    .filter(f -> {
                        String name = f.getFileName().toString();
                        return name.contains("client-extra") && name.endsWith(".jar");
                    })
                    .toList();
            }
            for (Path jar : extraJars) {
                Path norm = jar.toAbsolutePath().normalize();
                if (scannedJars.add(norm)) {
                    scanJar(norm, seenFiles, placedFeatures, wegenerPlaced, biomes, biomeTags, modifiers, failures);
                }
            }
        }

        if (biomes.isEmpty()) failures.add("类路径中未检出任何 biome JSON");
        if (biomes.size() <= 50) {
            failures.add("未检出香草群系 JSON（仅检出 " + biomes.size() + " 个），无法完成跨群系特征排序校验");
        }
        if (wegenerPlaced.isEmpty()) failures.add("未检出任何 wegener PlacedFeature JSON");

        Set<String> referencedWegenerPlaced = new HashSet<>();

        // 1) 校验 wegener 群系自身的特征存在性及非重复
        for (var e : biomes.entrySet()) {
            String biomeId = e.getKey();
            if (!biomeId.startsWith("wegener:")) continue;
            Set<String> perBiomeSeen = new HashSet<>();
            List<List<String>> steps = e.getValue();
            for (int s = 0; s < steps.size(); s++) {
                Set<String> perStepSeen = new HashSet<>();
                for (String f : steps.get(s)) {
                    if (f.startsWith("wegener:")) referencedWegenerPlaced.add(f);
                    if (!placedFeatures.contains(f)) {
                        failures.add("群系 " + biomeId + " step=" + s + " 引用了不存在的 PlacedFeature: " + f);
                    }
                    if (!perStepSeen.add(f) || !perBiomeSeen.add(f)) {
                        failures.add("群系 " + biomeId + " step=" + s + " 存在重复特征: " + f);
                    }
                }
            }
        }

        // 2) 应用 wegener biome_modifier
        for (var e : modifiers.entrySet()) {
            String modId = e.getKey();
            Map<String, Object> obj = e.getValue();
            String type = obj.get("type") instanceof String ts ? ts : "";
            if ("neoforge:add_spawns".equals(type)) {
                Set<String> targets = resolveBiomeSelector(obj.get("biomes"), biomeTags, biomes.keySet(), failures, modId);
                if (targets.isEmpty()) {
                    failures.add("biome_modifier " + modId + " 未匹配到任何已知群系");
                }
                Object spObj = obj.get("spawners");
                List<?> spList = spObj instanceof List<?> l ? l : (spObj instanceof Map<?, ?> ? List.of(spObj) : List.of());
                if (spList.isEmpty()) {
                    failures.add("biome_modifier " + modId + " spawners 为空");
                } else {
                    for (Object item : spList) {
                        if (!(item instanceof Map<?, ?> m) || !(m.get("type") instanceof String et) || et.isBlank()) {
                            failures.add("biome_modifier " + modId + " 包含无效 spawner 条目: " + item);
                        }
                    }
                }
                continue;
            }
            if (!"neoforge:add_features".equals(type)) {
                failures.add("biome_modifier " + modId + " 包含未支持的 type: " + type);
                continue;
            }
            List<String> feats = readStringOrArray(obj.get("features"));
            if (feats.isEmpty()) {
                failures.add("biome_modifier " + modId + " features 为空");
                continue;
            }
            for (String f : feats) {
                if (f.startsWith("wegener:")) referencedWegenerPlaced.add(f);
                if (!placedFeatures.contains(f)) {
                    failures.add("biome_modifier " + modId + " 引用了不存在的 PlacedFeature: " + f);
                }
            }

            String stepName = obj.get("step") instanceof String ss ? ss : "";
            int stepIdx = STEPS.indexOf(stepName);
            if (stepIdx < 0) {
                failures.add("biome_modifier " + modId + " step 无效: " + stepName);
                continue;
            }
            Set<String> targets = resolveBiomeSelector(obj.get("biomes"), biomeTags, biomes.keySet(), failures, modId);
            if (targets.isEmpty()) {
                failures.add("biome_modifier " + modId + " 未匹配到任何已知群系");
                continue;
            }
            for (String bId : targets) {
                List<List<String>> steps = biomes.get(bId);
                while (steps.size() <= stepIdx) steps.add(new ArrayList<>());
                List<String> stepList = steps.get(stepIdx);
                Set<String> inBiome = new HashSet<>();
                for (List<String> sl : steps) inBiome.addAll(sl);
                for (String f : feats) {
                    if (!inBiome.add(f)) {
                        failures.add("biome_modifier " + modId + " 向群系 " + bId + " 重复添加了特征: " + f);
                    } else {
                        stepList.add(f);
                    }
                }
            }
        }

        // 3) 校验零孤儿 wegener:placed_feature
        for (String wp : wegenerPlaced) {
            if (!referencedWegenerPlaced.contains(wp)) {
                failures.add("存在未被任何群系或 biome_modifier 引用的孤儿 PlacedFeature: " + wp);
            }
        }

        // 3b) 校验本模组贡献的全部群系标签（wegener:* 与 data/minecraft/tags/worldgen/biome/*）
        for (var e : modTagFiles.entrySet()) {
            String tagId = e.getKey();
            LinkedHashSet<String> vals = e.getValue();
            if (vals.isEmpty()) {
                failures.add("模组群系标签为空: #" + tagId);
                continue;
            }
            for (String val : vals) {
                if (val.startsWith("#")) {
                    String refTag = val.substring(1);
                    if (!biomeTags.containsKey(refTag)) {
                        failures.add("模组群系标签 #" + tagId + " 引用了不存在的标签: " + val);
                    }
                } else if (!biomes.containsKey(val)) {
                    failures.add("模组群系标签 #" + tagId + " 引用了不存在的群系: " + val);
                }
            }
        }

        // 4) Tarjan SCC 检查：分步图 + 全局 FeatureSorter 扁平顺序图
        int maxStep = 0;
        for (List<List<String>> steps : biomes.values()) maxStep = Math.max(maxStep, steps.size());

        for (int s = 0; s < maxStep; s++) {
            Map<String, LinkedHashSet<String>> stepGraph = new LinkedHashMap<>();
            for (List<List<String>> steps : biomes.values()) {
                if (s >= steps.size()) continue;
                List<String> fl = steps.get(s);
                for (int i = 0; i < fl.size(); i++) {
                    stepGraph.computeIfAbsent(fl.get(i), k -> new LinkedHashSet<>());
                    if (i + 1 < fl.size()) {
                        stepGraph.get(fl.get(i)).add(fl.get(i + 1));
                    }
                }
            }
            for (List<String> cyc : findCycles(stepGraph)) {
                failures.add("step=" + s + " 存在 PlacedFeature 顺序环: " + cyc);
            }
        }

        Set<String> overworldBiomes = new LinkedHashSet<>();
        resolveTag("wegener:all_overworld", biomeTags, biomes.keySet(), new HashSet<>(), overworldBiomes, failures, "FeatureOrderGate");

        Map<String, LinkedHashSet<String>> globalGraph = new LinkedHashMap<>();
        for (String bId : overworldBiomes) {
            List<List<String>> steps = biomes.get(bId);
            if (steps == null) continue;
            String prev = null;
            for (int s = 0; s < steps.size(); s++) {
                for (String f : steps.get(s)) {
                    String node = s + ":" + f;
                    globalGraph.computeIfAbsent(node, k -> new LinkedHashSet<>());
                    if (prev != null) {
                        globalGraph.get(prev).add(node);
                    }
                    prev = node;
                }
            }
        }
        for (List<String> cyc : findCycles(globalGraph)) {
            failures.add("FeatureSorter 跨群系总顺序存在循环依赖: " + cyc);
        }

        System.out.printf("特征检查  群系=%d(模组=%d) PlacedFeature=%d(模组=%d) 修饰器=%d 违例=%d %s%n",
            biomes.size(),
            (int) biomes.keySet().stream().filter(k -> k.startsWith("wegener:")).count(),
            placedFeatures.size(),
            wegenerPlaced.size(),
            modifiers.size(),
            failures.size(),
            failures.isEmpty() ? "[PASS]" : "[FAIL]");

        if (!failures.isEmpty()) {
            for (String f : failures) System.err.println("  - " + f);
            System.exit(1);
        }
    }

    private static void scanDirectory(Path root, Set<String> seenFiles, Set<String> placedFeatures,
                                      Set<String> wegenerPlaced, Map<String, List<List<String>>> biomes,
                                      Map<String, List<String>> biomeTags, Map<String, LinkedHashSet<String>> modTagFiles,
                                      Map<String, Map<String, Object>> modifiers, List<String> failures)
            throws IOException {
        Path dataRoot = root.resolve("data");
        if (!Files.isDirectory(dataRoot)) return;
        List<Path> files;
        try (var stream = Files.walk(dataRoot)) {
            files = stream.filter(Files::isRegularFile).toList();
        }
        for (Path f : files) {
            String rel = root.relativize(f).toString().replace('\\', '/');
            if (!rel.endsWith(".json") || !isRelevant(rel)) continue;
            try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                ingest(rel, r, true, seenFiles, placedFeatures, wegenerPlaced, biomes, biomeTags, modTagFiles, modifiers, failures);
            }
        }
    }

    private static void scanJar(Path jarPath, Set<String> seenFiles, Set<String> placedFeatures,
                                Set<String> wegenerPlaced, Map<String, List<List<String>>> biomes,
                                Map<String, List<String>> biomeTags, Map<String, Map<String, Object>> modifiers,
                                List<String> failures)
            throws IOException {
        try (JarFile jf = new JarFile(jarPath.toFile())) {
            Enumeration<JarEntry> entries = jf.entries();
            while (entries.hasMoreElements()) {
                JarEntry e = entries.nextElement();
                if (e.isDirectory()) continue;
                String rel = e.getName();
                if (!rel.startsWith("data/") || !rel.endsWith(".json") || !isRelevant(rel)) continue;
                try (Reader r = new InputStreamReader(jf.getInputStream(e), StandardCharsets.UTF_8)) {
                    ingest(rel, r, false, seenFiles, placedFeatures, wegenerPlaced, biomes, biomeTags, null, modifiers, failures);
                }
            }
        }
    }

    private static boolean isRelevant(String rel) {
        return PLACED_PAT.matcher(rel).matches()
            || BIOME_PAT.matcher(rel).matches()
            || TAG_PAT.matcher(rel).matches()
            || MOD_PAT.matcher(rel).matches();
    }

    @SuppressWarnings("unchecked")
    private static void ingest(String rel, Reader reader, boolean fromDir, Set<String> seenFiles,
                               Set<String> placedFeatures, Set<String> wegenerPlaced,
                               Map<String, List<List<String>>> biomes, Map<String, List<String>> biomeTags,
                               Map<String, LinkedHashSet<String>> modTagFiles,
                               Map<String, Map<String, Object>> modifiers, List<String> failures)
            throws IOException {
        Matcher mTag = TAG_PAT.matcher(rel);
        if (mTag.matches()) {
            Object el = parseJson(reader);
            if (!(el instanceof Map<?, ?> rawObj)) return;
            Map<String, Object> obj = (Map<String, Object>) rawObj;
            String tagId = mTag.group(1) + ":" + mTag.group(2);
            boolean replace = Boolean.TRUE.equals(obj.get("replace"));
            List<String> list = replace ? new ArrayList<>() : biomeTags.computeIfAbsent(tagId, k -> new ArrayList<>());
            if (replace) biomeTags.put(tagId, list);
            LinkedHashSet<String> modSet = fromDir && modTagFiles != null
                ? modTagFiles.computeIfAbsent(tagId, k -> new LinkedHashSet<>()) : null;
            if (modSet != null && replace) modSet.clear();
            if (obj.get("values") instanceof List<?> vals) {
                for (Object v : vals) {
                    String sv = v instanceof String s ? s : (v instanceof Map<?, ?> vo && vo.get("id") instanceof String sid ? sid : null);
                    if (sv != null) {
                        list.add(sv);
                        if (modSet != null) modSet.add(sv);
                    }
                }
            }
            return;
        }
        if (!seenFiles.add(rel)) return;

        Matcher mPlaced = PLACED_PAT.matcher(rel);
        if (mPlaced.matches()) {
            try {
                Object el = parseJson(reader);
                if (!(el instanceof Map<?, ?>)) {
                    failures.add("PlacedFeature JSON 根节点非对象: " + rel);
                    return;
                }
            } catch (RuntimeException ex) {
                failures.add("PlacedFeature JSON 解析失败 " + rel + ": " + ex.getMessage());
                return;
            }
            String id = mPlaced.group(1) + ":" + mPlaced.group(2);
            placedFeatures.add(id);
            if ("wegener".equals(mPlaced.group(1))) wegenerPlaced.add(id);
            return;
        }
        Matcher mBiome = BIOME_PAT.matcher(rel);
        if (mBiome.matches()) {
            Object el = parseJson(reader);
            if (!(el instanceof Map<?, ?> rawObj)) return;
            List<List<String>> steps = new ArrayList<>();
            if (rawObj.get("features") instanceof List<?> rawSteps) {
                for (Object stepEl : rawSteps) {
                    List<String> feats = new ArrayList<>();
                    if (stepEl instanceof List<?> stepArr) {
                        for (Object fEl : stepArr) {
                            if (fEl instanceof String fs) feats.add(fs);
                        }
                    }
                    steps.add(feats);
                }
            }
            biomes.put(mBiome.group(1) + ":" + mBiome.group(2), steps);
            return;
        }
        Matcher mMod = MOD_PAT.matcher(rel);
        if (mMod.matches()) {
            Object el = parseJson(reader);
            if (el instanceof Map<?, ?> rawObj) {
                modifiers.put("wegener:" + mMod.group(1), (Map<String, Object>) rawObj);
            }
        }
    }

    private static List<String> readStringOrArray(Object el) {
        List<String> out = new ArrayList<>();
        if (el instanceof String s) out.add(s);
        else if (el instanceof List<?> arr) {
            for (Object item : arr) {
                if (item instanceof String s) out.add(s);
            }
        }
        return out;
    }

    private static Set<String> resolveBiomeSelector(Object sel, Map<String, List<String>> biomeTags,
                                                    Set<String> allBiomes, List<String> failures, String modId) {
        Set<String> out = new LinkedHashSet<>();
        if (sel instanceof String s) {
            if (s.startsWith("#")) resolveTag(s.substring(1), biomeTags, allBiomes, new HashSet<>(), out, failures, modId);
            else if (allBiomes.contains(s)) out.add(s);
            else failures.add("biome_modifier " + modId + " 引用了未知群系: " + s);
        } else if (sel instanceof List<?> arr) {
            for (Object item : arr) {
                out.addAll(resolveBiomeSelector(item, biomeTags, allBiomes, failures, modId));
            }
        }
        return out;
    }

    private static void resolveTag(String tagId, Map<String, List<String>> biomeTags, Set<String> allBiomes,
                                   Set<String> visiting, Set<String> out, List<String> failures, String modId) {
        if (!visiting.add(tagId)) return;
        List<String> vals = biomeTags.get(tagId);
        if (vals == null) {
            failures.add("biome_modifier " + modId + " 引用了不存在的群系标签: #" + tagId);
            return;
        }
        for (String v : vals) {
            if (v.startsWith("#")) resolveTag(v.substring(1), biomeTags, allBiomes, visiting, out, failures, modId);
            else if (allBiomes.contains(v)) out.add(v);
        }
    }

    /** Tarjan 强连通分量检环：返回所有大小 > 1 或存在自环的节点集合。 */
    private static List<List<String>> findCycles(Map<String, LinkedHashSet<String>> graph) {
        List<List<String>> cycles = new ArrayList<>();
        Map<String, Integer> idx = new HashMap<>();
        Map<String, Integer> low = new HashMap<>();
        Set<String> onStack = new HashSet<>();
        Deque<String> stack = new ArrayDeque<>();
        int[] nextIdx = {0};
        for (String start : graph.keySet()) {
            if (idx.containsKey(start)) continue;
            tarjan(start, graph, idx, low, onStack, stack, nextIdx, cycles);
        }
        return cycles;
    }

    private static void tarjan(String u, Map<String, LinkedHashSet<String>> graph,
                               Map<String, Integer> idx, Map<String, Integer> low,
                               Set<String> onStack, Deque<String> stack, int[] nextIdx,
                               List<List<String>> cycles) {
        int curIdx = nextIdx[0]++;
        idx.put(u, curIdx);
        low.put(u, curIdx);
        stack.push(u);
        onStack.add(u);
        for (String v : graph.getOrDefault(u, new LinkedHashSet<>())) {
            if (!idx.containsKey(v)) {
                tarjan(v, graph, idx, low, onStack, stack, nextIdx, cycles);
                low.put(u, Math.min(low.get(u), low.get(v)));
            } else if (onStack.contains(v)) {
                low.put(u, Math.min(low.get(u), idx.get(v)));
            }
        }
        if (low.get(u).equals(idx.get(u))) {
            List<String> comp = new ArrayList<>();
            while (true) {
                String w = stack.pop();
                onStack.remove(w);
                comp.add(w);
                if (w.equals(u)) break;
            }
            if (comp.size() > 1 || graph.getOrDefault(u, new LinkedHashSet<>()).contains(u)) {
                cycles.add(comp);
            }
        }
    }

    public static Object parseJsonString(String json) {
        return new JsonCursor(json).parseValue();
    }

    private static Object parseJson(Reader reader) throws IOException {
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[4096];
        int n;
        while ((n = reader.read(buf)) != -1) sb.append(buf, 0, n);
        return new JsonCursor(sb.toString()).parseValue();
    }

    private static final class JsonCursor {
        private final String s;
        private int i;

        JsonCursor(String s) { this.s = s; }

        void skipWs() {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') i++;
                else break;
            }
        }

        Object parseValue() {
            skipWs();
            if (i >= s.length()) throw new IllegalStateException("Unexpected EOF");
            char c = s.charAt(i);
            return switch (c) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't' -> { expect("true"); yield Boolean.TRUE; }
                case 'f' -> { expect("false"); yield Boolean.FALSE; }
                case 'n' -> { expect("null"); yield null; }
                default -> parseNumber();
            };
        }

        Map<String, Object> parseObject() {
            i++;
            Map<String, Object> map = new LinkedHashMap<>();
            skipWs();
            if (peek('}')) { i++; return map; }
            while (true) {
                skipWs();
                String key = parseString();
                skipWs();
                if (!consume(':')) throw new IllegalStateException("Expected ':' at " + i);
                Object val = parseValue();
                map.put(key, val);
                skipWs();
                if (consume('}')) return map;
                if (!consume(',')) throw new IllegalStateException("Expected ',' or '}' at " + i);
            }
        }

        List<Object> parseArray() {
            i++;
            List<Object> list = new ArrayList<>();
            skipWs();
            if (peek(']')) { i++; return list; }
            while (true) {
                list.add(parseValue());
                skipWs();
                if (consume(']')) return list;
                if (!consume(',')) throw new IllegalStateException("Expected ',' or ']' at " + i);
            }
        }

        String parseString() {
            if (!consume('"')) throw new IllegalStateException("Expected '\"' at " + i);
            StringBuilder out = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') return out.toString();
                if (c == '\\') {
                    char esc = s.charAt(i++);
                    switch (esc) {
                        case '"', '\\', '/' -> out.append(esc);
                        case 'b' -> out.append('\b');
                        case 'f' -> out.append('\f');
                        case 'n' -> out.append('\n');
                        case 'r' -> out.append('\r');
                        case 't' -> out.append('\t');
                        case 'u' -> {
                            out.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            i += 4;
                        }
                        default -> throw new IllegalStateException("Bad escape: \\" + esc);
                    }
                } else {
                    out.append(c);
                }
            }
            throw new IllegalStateException("Unterminated string");
        }

        Double parseNumber() {
            int start = i;
            while (i < s.length()) {
                char c = s.charAt(i);
                if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') i++;
                else break;
            }
            return Double.valueOf(s.substring(start, i));
        }

        void expect(String lit) {
            if (!s.startsWith(lit, i)) throw new IllegalStateException("Expected " + lit + " at " + i);
            i += lit.length();
        }

        boolean peek(char c) { return i < s.length() && s.charAt(i) == c; }

        boolean consume(char c) {
            if (peek(c)) { i++; return true; }
            return false;
        }
    }
}
