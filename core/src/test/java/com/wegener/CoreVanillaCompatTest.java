package com.wegener;

import com.wegener.api.WegenerContentBridge;
import com.wegener.worldgen.FeatureOrderGate;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 核心包（{@code :core / wegener}）纯原版客户端兼容性静态 + 字节码 + 运行期门禁（零 MC Bootstrap 依赖）。
 *
 * <p>在完全不包含 {@code :content} 类路径的独立环境下验证：
 * <ol>
 *   <li>类路径中不存在任何 {@code content} 模块类（{@code WegenerBlocks}、{@code WegenerContentMod} 等）；</li>
 *   <li>{@code core} 全部已编译 {@code .class} 字节码中零引用内容包类，且零调用同步方块/物品/创造栏/进度触发器注册表；</li>
 *   <li>{@link WegenerContentBridge} 默认纯原版提供器（{@code isContentLoaded() == false}、{@code arcticLichenState == null}、
 *       {@code placeWaterloggedEmergentReed == false}）契约成立；</li>
 *   <li>{@code core/src/main/resources} 中不含任何自定义方块/物品/进度/贴图/模型/堆肥数据映射，且数据包零引用自定义 ID；</li>
 *   <li>{@code core} 与 {@code content} 双语本地化各自 100% 对称、键集严格互斥，且 {@code core} 类路径自带英文指令回退表；</li>
 *   <li>三模块 {@code neoforge.mods.toml} 依赖拓扑契约正确（{@code content -> wegener}，{@code gameplay -> wegener + wegener_content}）。</li>
 * </ol></p>
 */
public final class CoreVanillaCompatTest {

    private static final Set<String> FORBIDDEN_CUSTOM_IDS = Set.of(
        "wegener:arctic_lichen",
        "wegener:reindeer_lichen",
        "wegener:feather_grass",
        "wegener:cottongrass",
        "wegener:cattail",
        "wegener:marsh_reed",
        "wegener:peat_block",
        "wegener:geologist_hammer",
        "wegener:geology_handbook",
        "wegener:geology_event"
    );

    private static final List<String> FORBIDDEN_CORE_BYTECODE_REFS = List.of(
        "com/wegener/content/",
        "com/wegener/block/WegenerBlocks",
        "com/wegener/item/GeologistHammerItem",
        "com/wegener/item/GeologyHandbookItem",
        "com/wegener/client/GeologyHandbookScreen",
        "com/wegener/client/GeologySurveyHud",
        "com/wegener/worldgen/WegenerPeatEvents",
        "com/wegener/advancement/WegenerTrigger",
        "com/wegener/advancement/WegenerAdvancementEvents",
        "createBlocks",
        "createItems",
        "CREATIVE_MODE_TAB",
        "TRIGGER_TYPE"
    );

    private static final Pattern WEGENER_RESOURCE_REF = Pattern.compile("wegener:[a-z0-9_./-]+");

    private CoreVanillaCompatTest() {}

    public static void main(String[] args) throws Exception {
        List<String> failures = new ArrayList<>();

        // 1. 类路径隔离：:core 运行期不得携带 :content 类
        for (String cls : List.of(
            "com.wegener.content.WegenerContentMod",
            "com.wegener.content.block.WegenerBlocks",
            "com.wegener.content.item.GeologistHammerItem",
            "com.wegener.content.item.GeologyHandbookItem",
            "com.wegener.content.client.GeologyHandbookScreen",
            "com.wegener.content.client.GeologySurveyHud",
            "com.wegener.content.advancement.WegenerTrigger",
            "com.wegener.content.worldgen.WegenerPeatEvents"
        )) {
            try {
                Class.forName(cls);
                failures.add(":core 类路径意外包含内容包类: " + cls);
            } catch (ClassNotFoundException expected) {
                // OK
            }
        }

        // 2. SPI 默认纯原版回退契约校验（不触发 MC Blocks 静态初始化，反射调用含 MC 签名的方法避免 testCompileClasspath 依赖）
        WegenerContentBridge.resetToVanilla();
        if (WegenerContentBridge.isContentLoaded()) {
            failures.add("纯 core 模式下 WegenerContentBridge.isContentLoaded() 必须为 false");
        }
        for (var m : WegenerContentBridge.class.getDeclaredMethods()) {
            switch (m.getName()) {
                case "arcticLichenState" -> {
                    if (m.invoke(null, new Object[]{null}) != null) {
                        failures.add("纯 core 模式下 arcticLichenState 必须返回 null（避免极地岩石夜间发光）");
                    }
                }
                case "placeWaterloggedEmergentReed" -> {
                    if (Boolean.TRUE.equals(m.invoke(null, null, null, 0, 64, 0, true))) {
                        failures.add("纯 core 模式下 placeWaterloggedEmergentReed 必须返回 false");
                    }
                }
                case "isPeatBlock", "isReindeerLichen", "isCustomSurfaceFlora", "isCustomLichen" -> {
                    if (Boolean.TRUE.equals(m.invoke(null, new Object[]{null}))) {
                        failures.add("纯 core 模式下自定义方块谓词 " + m.getName() + " 必须恒为 false");
                    }
                }
                default -> {}
            }
        }

        // 3. 扫描 core/build/classes/java/main 字节码常量池，确认零同步方块/物品/进度注册与零内容包引用
        Path coreClasses = Path.of("core/build/classes/java/main");
        if (!Files.isDirectory(coreClasses)) {
            failures.add("未找到 core/build/classes/java/main");
        } else {
            scanCoreBytecode(coreClasses, failures);
        }

        // 4. 资源隔离扫描：core/src/main/resources 严禁残留任何自定义方块/物品/进度/贴图/模型
        Path coreRes = Path.of("core/src/main/resources");
        Path contentRes = Path.of("content/src/main/resources");
        Path gameplayRes = Path.of("gameplay/src/main/resources");
        if (!Files.isDirectory(coreRes)) {
            failures.add("未找到 core/src/main/resources（请从仓库根目录运行）");
        } else {
            for (String forbiddenDir : List.of(
                "assets/wegener/blockstates",
                "assets/wegener/models",
                "assets/wegener/textures",
                "data/wegener/advancement",
                "data/wegener/loot_table",
                "data/neoforge/data_maps"
            )) {
                if (Files.exists(coreRes.resolve(forbiddenDir))) {
                    failures.add("core 资源目录不应包含内容包目录: " + forbiddenDir);
                }
            }
            checkDataFilesClean(coreRes.resolve("data"), failures);
            checkCoreLangClean(coreRes, contentRes, failures);
            checkModsTomlTopology(coreRes, contentRes, gameplayRes, failures);
            checkJpmsDisjointPackages(failures);
        }

        // 5. 校验核心类路径自带 /assets/wegener/lang/en_us.json 供服务端原版客户端指令回退读取
        try (InputStream in = CoreVanillaCompatTest.class.getResourceAsStream("/assets/wegener/lang/en_us.json")) {
            if (in == null) {
                failures.add("core 运行期类路径缺少 /assets/wegener/lang/en_us.json");
            } else {
                String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                @SuppressWarnings("unchecked")
                Map<String, Object> map = (Map<String, Object>) FeatureOrderGate.parseJsonString(json);
                for (String reqKey : List.of(
                    "command.wegener.info.line1",
                    "command.wegener.locate.found",
                    "wegener.tectonic.collision",
                    "wegener.rock.basement",
                    "wegener.ore.kimberlite",
                    "wegener.landform.ultra_peak"
                )) {
                    if (!map.containsKey(reqKey)) {
                        failures.add("core 类路径 en_us.json 缺失指令回退键: " + reqKey);
                    }
                }
            }
        }

        System.out.printf("核心纯原版兼容门禁  违例=%d %s%n",
            failures.size(), failures.isEmpty() ? "[PASS]" : "[FAIL]");
        if (!failures.isEmpty()) {
            for (String f : failures) System.err.println("  - " + f);
            System.exit(1);
        }
    }

    private static void scanCoreBytecode(Path classesRoot, List<String> failures) throws IOException {
        try (var stream = Files.walk(classesRoot)) {
            for (Path cls : stream.filter(p -> p.toString().endsWith(".class")).toList()) {
                String bytesAsLatin1 = new String(Files.readAllBytes(cls), StandardCharsets.ISO_8859_1);
                String rel = classesRoot.relativize(cls).toString().replace('\\', '/');
                for (String bad : FORBIDDEN_CORE_BYTECODE_REFS) {
                    if (bytesAsLatin1.contains(bad)) {
                        failures.add("core 字节码 " + rel + " 包含禁止引用: " + bad);
                    }
                }
            }
        }
    }

    private static void checkDataFilesClean(Path dataRoot, List<String> failures) throws IOException {
        if (!Files.isDirectory(dataRoot)) return;
        try (var stream = Files.walk(dataRoot)) {
            for (Path p : stream.filter(Files::isRegularFile).toList()) {
                if (!p.toString().endsWith(".json")) continue;
                String text = Files.readString(p, StandardCharsets.UTF_8);
                var m = WEGENER_RESOURCE_REF.matcher(text);
                while (m.find()) {
                    String ref = m.group();
                    if (FORBIDDEN_CUSTOM_IDS.contains(ref)) {
                        failures.add("core 数据包 JSON 引用了内容包自定义 ID (" + ref + "): " + dataRoot.relativize(p));
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void checkCoreLangClean(Path coreRes, Path contentRes, List<String> failures) throws IOException {
        Map<String, Object> coreEn = (Map<String, Object>) FeatureOrderGate.parseJsonString(
            Files.readString(coreRes.resolve("assets/wegener/lang/en_us.json"), StandardCharsets.UTF_8));
        Map<String, Object> coreZh = (Map<String, Object>) FeatureOrderGate.parseJsonString(
            Files.readString(coreRes.resolve("assets/wegener/lang/zh_cn.json"), StandardCharsets.UTF_8));
        if (!coreEn.keySet().equals(coreZh.keySet())) {
            failures.add("core en_us.json 与 zh_cn.json 键集不一致");
        }
        if (Files.isDirectory(contentRes)) {
            Map<String, Object> contentEn = (Map<String, Object>) FeatureOrderGate.parseJsonString(
                Files.readString(contentRes.resolve("assets/wegener/lang/en_us.json"), StandardCharsets.UTF_8));
            Map<String, Object> contentZh = (Map<String, Object>) FeatureOrderGate.parseJsonString(
                Files.readString(contentRes.resolve("assets/wegener/lang/zh_cn.json"), StandardCharsets.UTF_8));
            if (!contentEn.keySet().equals(contentZh.keySet())) {
                failures.add("content en_us.json 与 zh_cn.json 键集不一致");
            }
            for (String k : coreEn.keySet()) {
                if (contentEn.containsKey(k)) {
                    failures.add("core 与 content 语言文件存在重复键: " + k);
                }
            }
        }
    }

    private static void checkModsTomlTopology(Path coreRes, Path contentRes, Path gameplayRes,
                                              List<String> failures) throws IOException {
        String coreToml = Files.readString(coreRes.resolve("META-INF/neoforge.mods.toml"), StandardCharsets.UTF_8);
        if (!coreToml.contains("modId=\"wegener\"")) {
            failures.add("core neoforge.mods.toml 缺少 modId=\"wegener\"");
        }
        if (coreToml.contains("modId=\"wegener_content\"")) {
            failures.add("core neoforge.mods.toml 不得依赖 wegener_content");
        }
        if (Files.isDirectory(contentRes)) {
            String contentToml = Files.readString(contentRes.resolve("META-INF/neoforge.mods.toml"), StandardCharsets.UTF_8);
            if (!contentToml.contains("modId=\"wegener_content\"")
                    || !contentToml.contains("[[dependencies.wegener_content]]")
                    || !contentToml.contains("modId=\"wegener\"")
                    || !contentToml.contains("type=\"required\"")) {
                failures.add("content neoforge.mods.toml 必须声明 modId=\"wegener_content\" 且强依赖 wegener");
            }
        }
        if (Files.isDirectory(gameplayRes)) {
            String gpToml = Files.readString(gameplayRes.resolve("META-INF/neoforge.mods.toml"), StandardCharsets.UTF_8);
            if (!gpToml.contains("modId=\"wegener_gameplay\"")
                    || !gpToml.contains("[[dependencies.wegener_gameplay]]")
                    || !gpToml.contains("modId=\"wegener\"")
                    || !gpToml.contains("modId=\"wegener_content\"")) {
                failures.add("gameplay neoforge.mods.toml 必须声明 modId=\"wegener_gameplay\" 且强依赖 wegener 与 wegener_content");
            }
        }
    }

    /**
     * JPMS 跨模块无分包（Split-Package）门禁：NeoForge 1.21.1 将每个模组 Jar 作为独立 JPMS 模块加载，
     * 任两个模块若导出同名 Java 包将直接抛出 {@code java.lang.module.ResolutionException} 导致启动崩溃。
     */
    private static void checkJpmsDisjointPackages(List<String> failures) throws IOException {
        Map<String, Path> srcRoots = Map.of(
            "wegener (core)", Path.of("core/src/main/java"),
            "wegener_content (content)", Path.of("content/src/main/java"),
            "wegener_gameplay (gameplay)", Path.of("gameplay/src/main/java")
        );
        Map<String, String> pkgOwner = new java.util.TreeMap<>();
        for (var entry : srcRoots.entrySet()) {
            String mod = entry.getKey();
            Path root = entry.getValue();
            if (!Files.isDirectory(root)) continue;
            try (var stream = Files.walk(root)) {
                for (Path p : stream.filter(f -> f.toString().endsWith(".java")).toList()) {
                    Path parent = root.relativize(p).getParent();
                    String pkg = parent == null ? "" : parent.toString().replace('\\', '.').replace('/', '.');
                    String prev = pkgOwner.putIfAbsent(pkg, mod);
                    if (prev != null && !prev.equals(mod)) {
                        failures.add("JPMS 拆包冲突（Split Package）: 包 '" + pkg + "' 同时存在于 " + prev + " 与 " + mod);
                    }
                }
            }
        }
    }
}
