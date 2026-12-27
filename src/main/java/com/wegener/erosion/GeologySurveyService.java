package com.wegener.erosion;

import com.wegener.climate.ClimateZone;
import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Geothermal;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.worldgen.BlueIcePlanner;
import com.wegener.worldgen.CoastalCarverPlanner;
import com.wegener.worldgen.DeepCavernsPlanner;
import com.wegener.worldgen.VolcanicLavaFlows;
import com.wegener.worldgen.WegenerBiomeLocator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * 统一只读地质勘探与地貌探测服务（单一事实源，零 Minecraft 依赖）：
 * <p>供地质锤（{@link #geologySurvey}）、{@code /wegener info}（{@link #geologyInfoReport}）、
 * 成就判定（{@link #detectVisibleLandforms} / {@link #detectMacroBackground}）与离线探针统一复用，
 * 消除 2D/3D 金伯利岩成矿判定与地貌列表口径漂移。</p>
 */
public final class GeologySurveyService {
    private GeologySurveyService() {}

    private static final String[] ROCK_CODES = {
        "basement", "sedimentary", "carbonate", "foldbelt", "volcanic", "suture"
    };

    private static final String[] ORE_PRIORITY_CODES = {
        "kimberlite", "collision_suture", "ridge_vms", "volcanic", "carbonate_contact", "placer_gold",
        "craton", "orogenic_copper", "hydrothermal_active", "carbonate", "sedimentary", "peat_shallow"
    };

    private static final double DIAG = 0.7071067811865476;

    /** 8 罗盘方向单位向量（N, NE, E, SE, S, SW, W, NW；MC 坐标系 +X=东、+Z=南）。 */
    public static final double[] DIR8_X = {0.0, DIAG, 1.0, DIAG, 0.0, -DIAG, -1.0, -DIAG};
    public static final double[] DIR8_Z = {-1.0, -DIAG, 0.0, DIAG, 1.0, DIAG, 0.0, -DIAG};
    public static final String[] DIR8_CODES = {"n", "ne", "e", "se", "s", "sw", "w", "nw"};

    private static final ThreadLocal<double[]> TERRACE_SCRATCH = ThreadLocal.withInitial(() -> new double[12]);

    private static final String[] LANDFORM_LOCATE_CODES = {
        "active_volcano_core", "extinct_volcano", "volcanic_island", "caldera", "travertine_terrace", "lava_flow", "cenote",
        "salt_playa", "coral_atoll", "blue_hole", "seamount_guyot", "cold_seep",
        "glacial_cirque", "glacial_piedmont", "piedmont_spring", "oxbow_lake", "great_marsh",
        "kettle_lake", "roche_moutonnee", "kopje", "drowned_karst", "karst_tower",
        "karst_tarn", "karst_sinkhole", "karst_conduit", "karst_dry_cave", "karst_resurgence",
        "alluvial_fan", "lacustrine_delta", "river_delta", "river_island", "braided_river",
        "fjord", "barrier_island", "coastal_spit", "sea_cave_arch", "sea_cliff",
        "tidal_flat", "hydrothermal_ridge", "kelp_reef", "abyssal_trench", "blue_ice_serac",
        "pingo", "great_escarpment", "rift_graben", "tableland", "badlands",
        "sand_erg", "hamada", "ultra_peak"
    };

    private static final String[] MACRO_BG_LOCATE_CODES = {
        "lip", "icelandic_ridge", "oceanic_plateau", "accretionary_wedge", "backarc_basin", "microcontinent"
    };

    private static final Set<String> LANDFORM_SET;
    private static final Set<String> MACRO_BG_SET;
    private static final Set<String> ORE_SET;
    private static final List<String> ALL_LOCATE_TARGETS;

    static {
        Set<String> lfSet = new LinkedHashSet<>();
        Collections.addAll(lfSet, LANDFORM_LOCATE_CODES);
        LANDFORM_SET = Collections.unmodifiableSet(lfSet);

        Set<String> bgSet = new LinkedHashSet<>();
        Collections.addAll(bgSet, MACRO_BG_LOCATE_CODES);
        MACRO_BG_SET = Collections.unmodifiableSet(bgSet);

        Set<String> oreSet = new LinkedHashSet<>();
        Collections.addAll(oreSet, ORE_PRIORITY_CODES);
        ORE_SET = Collections.unmodifiableSet(oreSet);

        List<String> all = new ArrayList<>(LANDFORM_LOCATE_CODES.length + MACRO_BG_LOCATE_CODES.length + ORE_PRIORITY_CODES.length);
        Collections.addAll(all, LANDFORM_LOCATE_CODES);
        Collections.addAll(all, MACRO_BG_LOCATE_CODES);
        for (String ore : ORE_PRIORITY_CODES) {
            all.add("ore:" + ore);
        }
        ALL_LOCATE_TARGETS = Collections.unmodifiableList(all);
    }

    /** 地质锤潜行定向地质矿省勘探结果（纯区域矿省梯度，绝不透视单个矿石方块）。 */
    public record ProspectResult(
        String oreCode,
        double hereScore,
        double bestScore,
        int dirIndex,
        boolean atPeak,
        boolean weakBackground
    ) {}

    /** 地貌与矿省螺旋定位结果（纯 Java 离线可测，供 {@code /wegener locate} 与离线探针共用）。 */
    public record LocateResult(
        String target,
        int x,
        int y,
        int z,
        int distanceBlocks,
        boolean isOre
    ) {}

    private record SurveyBundle(
        MacroErosion.GeologySurvey survey,
        double hFinal,
        double[] tg,
        double[] g,
        List<String> activeOres,
        List<String> visLandforms,
        List<String> macroBg
    ) {}

    /**
     * 统一只读实体地貌探测引擎（单一事实源，零 Minecraft 依赖）：
     * 按显著度返回当前坐标全部可见实体地貌编码列表（地质锤取主+至多1次地貌，/wegener info 同源展示并附宏观构造背景与地下洞穴）。
     */
    public static List<String> detectVisibleLandforms(
            int x, int y, int z, double hFinal, double[] tg, double[] g, ClimateZone zone) {
        List<String> list = new ArrayList<>(4);
        long seed = MacroClimate.seed();
        if (MacroTerrain.inActiveVolcanoCore(x, z)) list.add("active_volcano_core");
        double[] caldera = MacroTerrain.calderaAt(x, z);
        if (caldera != null) list.add("caldera");
        if (hFinal >= 63.0) {
            boolean foundExtinct = false, foundVolcIsl = false;
            for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
                if (vo.length > 7 && vo[7] == 2) continue;
                double vdx = x - vo[0], vdz = z - vo[1];
                double q = Math.hypot(vdx, vdz) / vo[2];
                if (q >= 1.0) continue;
                int kind = MacroTerrain.volcanoKind((int) vo[4]);
                if (vo[5] > 0.5 && q < 0.85) foundVolcIsl = true;
                if (kind != MacroTerrain.VOLC_ACTIVE && q < (vo[5] > 0.5 ? 0.45 : 0.60) && hFinal >= 68.0) {
                    foundExtinct = true;
                }
            }
            if (foundExtinct) list.add("extinct_volcano");
            if (foundVolcIsl) list.add("volcanic_island");
        }
        if (Geothermal.evalTerraceColumn(seed, x, z, caldera, TERRACE_SCRATCH.get())) list.add("travertine_terrace");
        if (VolcanicLavaFlows.sample(seed, x, z) != null) list.add("lava_flow");
        String micro = BiomeMicroLandforms.detectMicroLandform(seed, x, z);
        if ("cenote".equals(micro)) list.add("cenote");
        if (MacroErosion.saltPlayaInfo(x, z) != null) list.add("salt_playa");
        if (MacroErosion.coralAtollInfo(x, z) != null) list.add("coral_atoll");
        if (MacroErosion.blueHoleInfo(x, z) != null) list.add("blue_hole");
        if (MacroErosion.guyotInfo(x, z) != null) list.add("seamount_guyot");
        if (MacroErosion.coldSeepInfo(x, z) != null) list.add("cold_seep");
        if (MacroErosion.glacialCirqueInfo(x, z) != null) list.add("glacial_cirque");
        if (MacroErosion.glacialPiedmontInfo(x, z) != null) list.add("glacial_piedmont");
        if (MacroErosion.piedmontSpringInfo(x, z) != null) list.add("piedmont_spring");
        if (MacroErosion.oxbowBiomeHint(x, z) != 0) list.add("oxbow_lake");
        if (MacroErosion.greatMarshInfo(x, z) != null) list.add("great_marsh");
        if ("kettle_lake".equals(micro)) list.add("kettle_lake");
        if ("roche_moutonnee".equals(micro)) list.add("roche_moutonnee");
        if ("kopje".equals(micro)) list.add("kopje");
        double[] ki = Relief.karstLandformInfo(x, z, hFinal);
        if (ki[1] >= 0.20) list.add("drowned_karst");
        else if (ki[0] >= 0.22) list.add("karst_tower");
        if (MacroErosion.hasKarstTarnWithin(x, z, 28.0)) list.add("karst_tarn");
        if (MacroErosion.karstSinkholeInfo(x, z) != null) list.add("karst_sinkhole");
        if (g[Geology.CARBONATE] >= 0.35 && !MacroHydro.karstConduitsNear(x - 18, z - 18, x + 18, z + 18).isEmpty()) {
            list.add("karst_conduit");
        }
        String karstCave = DeepCavernsPlanner.detectKarstCaveLandform(seed, x, y, z);
        if (!karstCave.isEmpty()) {
            if (y < (int) Math.floor(hFinal) - 3) list.add(0, karstCave);
            else list.add(karstCave);
        }
        if (MacroErosion.alluvialFanInfo(x, z) != null) list.add("alluvial_fan");
        if (MacroErosion.lacustrineDeltaInfo(x, z) != null) list.add("lacustrine_delta");
        else if (MacroErosion.deltaU(x, z) <= 1.05 && hFinal >= 58.0 && hFinal <= 70.0) list.add("river_delta");
        double[] rmc = MacroHydro.riverMicroContext(x, z);
        if (rmc != null && rmc.length >= 7 && rmc[6] > 0.0 && hFinal >= rmc[2] - 0.15) list.add("river_island");
        if (MacroHydro.braidWeightAt(x, z) >= 0.30) list.add("braided_river");
        if (MacroHydro.fjordWeight(x, z) >= 0.35) list.add("fjord");
        double[] cd = CoastalDynamics.info(x, z);
        if (cd[1] >= 0.22 || CoastalDynamics.lagoonWeight(x, z) >= 0.25) list.add("barrier_island");
        if (cd[2] >= 0.22 || CoastalDynamics.volcanoLeeSpitWeight(x, z) >= 0.25) list.add("coastal_spit");
        if (cd[0] >= 0.08 && !CoastalCarverPlanner.detectCoastalCarveLandform(seed, x, y, z).isEmpty()) {
            list.add("sea_cave_arch");
        }
        if (cd[0] >= 0.28 && Math.abs(cd[5]) <= 36.0) list.add("sea_cliff");
        if (cd[4] >= 0.28) list.add("tidal_flat");
        if ((int) Math.round(tg[8]) == 2 && tg[7] <= 180.0 && hFinal < 38.0) list.add("hydrothermal_ridge");
        else if (zone == ClimateZone.KELP_FOREST_OCEAN) list.add("kelp_reef");
        else if (zone == ClimateZone.ABYSSAL_TRENCH_OCEAN) list.add("abyssal_trench");
        if (isBlueIceSeracAt(seed, x, z, hFinal, zone)) list.add("blue_ice_serac");
        if (Relief.pingoCoreInfo(x, z) != null) list.add("pingo");
        if (hFinal > 80.0 && Relief.greatEscarpmentWeight(x, z) >= 0.35) list.add("great_escarpment");
        if (Relief.tablelandGate(x, z) >= 0.25 && hFinal > 72.0) list.add("tableland");
        if (Relief.badlands(x, z) >= 0.35 && hFinal > 72.0) list.add("badlands");
        if (isRiftGrabenAt(tg)) list.add("rift_graben");
        double erg = Relief.aridErgFactor(x, z);
        if (erg >= 0.5) list.add("sand_erg");
        else if (erg >= 0.0) list.add("hamada");
        if (hFinal >= 400.0) list.add("ultra_peak");
        return list;
    }

    private static boolean isBlueIceSeracAt(long seed, int x, int z, double hFinal, ClimateZone zone) {
        if (hFinal < 65.0 || hFinal > 270.0) return false;
        if (zone == ClimateZone.ICE_SPIKES) return true;
        if (MacroClimate.temperatureAtHeight(x, z, hFinal) > -13.5) return false;
        int solidTop = (int) Math.floor(hFinal);
        int[] bi = BlueIcePlanner.sampleColumnForLod(seed, x, z, solidTop, 0.0);
        return bi != null && bi[0] > solidTop;
    }

    private static boolean isRiftGrabenAt(double[] tg) {
        if (tg == null || tg.length <= 14) return false;
        return (tg[14] >= 8.0 && tg[6] >= 0.42)
            || ((int) Math.round(tg[8]) == 5 && tg[6] >= 0.45 && tg[7] <= 480.0);
    }

    public static List<String> detectMacroBackground(double[] tg) {
        List<String> bg = new ArrayList<>(3);
        if (tg.length > 31) {
            if (tg[28] > 0.35) bg.add("lip");
            if (tg[31] > 0.35) bg.add("icelandic_ridge");
            else if (tg[23] > 0.35) bg.add("oceanic_plateau");
            if (tg[20] > 0.35) bg.add("accretionary_wedge");
            if (tg[21] > 0.35) bg.add("backarc_basin");
            if (tg[24] > 0.35) bg.add("microcontinent");
        }
        return bg;
    }

    public static String detectCaveCode(int[] cave) {
        if (cave[2] >= -1) return "deep_dark";
        if (cave[0] == 1) return "lush_caves";
        if (cave[0] == 2) return "dripstone_caves";
        return "";
    }

    public static String landformLabelZh(String code) {
        return switch (code) {
            case "active_volcano_core" -> "活火山岩浆通道核心";
            case "extinct_volcano" -> "死火山锥";
            case "volcanic_island" -> "大洋火山岛";
            case "caldera" -> "破火山口地热系统";
            case "travertine_terrace" -> "地热钙华阶地";
            case "lava_flow" -> "火山玄武岩熔岩流";
            case "cenote" -> "热带喀斯特天然井(Cenote)";
            case "salt_playa" -> "干盐湖盐滩(Playa)";
            case "coral_atoll" -> "热带珊瑚环礁";
            case "blue_hole" -> "海洋蓝洞(Blue Hole)";
            case "seamount_guyot" -> "平顶海山(Guyot)";
            case "cold_seep" -> "深海冷泉盐池(Cold Seep)";
            case "glacial_cirque" -> "高山冰斗/终碛";
            case "glacial_piedmont" -> "冰川山麓湖/终碛";
            case "piedmont_spring" -> "山前泉眼绿洲/岩溶接触泉";
            case "oxbow_lake" -> "曲流牛轭湖";
            case "great_marsh" -> "大型冲积湿地(大泽)";
            case "kettle_lake" -> "冰蚀壶穴湖";
            case "roche_moutonnee" -> "冰川羊背石";
            case "kopje" -> "花岗岩岛山(Kopje)";
            case "drowned_karst" -> "海岸沉溺喀斯特峰林";
            case "karst_tower" -> "喀斯特锥状峰林";
            case "karst_tarn" -> "喀斯特岩溶溶潭";
            case "karst_sinkhole" -> "喀斯特落水洞(Doline)";
            case "karst_conduit" -> "喀斯特地下伏流暗河";
            case "karst_dry_cave" -> "喀斯特山坡溶洞";
            case "karst_resurgence" -> "喀斯特涌泉溶洞";
            case "alluvial_fan" -> "山前冲积扇";
            case "lacustrine_delta" -> "入湖三角洲";
            case "river_delta" -> "入海河口三角洲";
            case "river_island" -> "植被河心洲";
            case "braided_river" -> "山前/冰川辫状河";
            case "fjord" -> "冰川U型峡湾";
            case "barrier_island" -> "离岸障壁岛/潟湖";
            case "coastal_spit" -> "沿岸沙嘴";
            case "sea_cave_arch" -> "海蚀洞/海蚀拱";
            case "sea_cliff" -> "海蚀崖与海蚀平台";
            case "tidal_flat" -> "潮坪与分汊潮沟";
            case "hydrothermal_ridge" -> "洋中脊热液黑烟囱带";
            case "kelp_reef" -> "巨藻岩礁带";
            case "abyssal_trench" -> "俯冲深渊海沟";
            case "blue_ice_serac" -> "蓝冰风蚀原与冰塔林";
            case "pingo" -> "多年冻土冰核丘(Pingo)";
            case "great_escarpment" -> "被动陆缘大断崖";
            case "rift_graben" -> "大陆裂谷地堑";
            case "tableland" -> "桌山/方山台地";
            case "badlands" -> "干旱红层恶地";
            case "sand_erg" -> "风成沙海沙丘";
            case "hamada" -> "戈壁砾漠(Hamada)";
            case "ultra_peak" -> "板块造山极峰";
            case "lip" -> "大陆洪泛玄武岩(LIP)";
            case "icelandic_ridge" -> "洋脊火山台地(冰岛型)";
            case "oceanic_plateau" -> "大洋火成岩省(海台)";
            case "accretionary_wedge" -> "俯冲增生楔";
            case "backarc_basin" -> "弧后海盆";
            case "microcontinent" -> "微陆块/陆架台地";
            case "deep_dark" -> "地下:深暗之域";
            case "lush_caves" -> "地下:繁茂洞穴";
            case "dripstone_caves" -> "地下:溶洞";
            default -> code;
        };
    }

    private static String tectonicLabelZh(String tectonicCode) {
        return switch (tectonicCode) {
            case "collision" -> "陆陆碰撞造山带";
            case "subduction" -> "俯冲消减带";
            case "ridge" -> "洋中脊扩张带";
            case "transform" -> "转换走滑断层";
            case "remnant_orogen" -> "残余造山带";
            case "rift" -> "大陆裂谷带";
            case "passive_margin" -> "被动大陆边缘";
            case "island_arc" -> "岛弧带";
            default -> "板内稳定区";
        };
    }

    private static String oreLabelZh(String oreCode) {
        return switch (oreCode) {
            case "kimberlite" -> "金伯利岩筒钻石";
            case "craton" -> "克拉通深层钻石/金/条带铁";
            case "collision_suture" -> "缝合带绿宝石";
            case "volcanic" -> "火山斑岩铜/金矿";
            case "orogenic_copper" -> "造山带热液铜";
            case "ridge_vms" -> "洋脊/岛弧VMS铜金红石";
            case "hydrothermal_active" -> "活跃热液红石/紫水晶";
            case "carbonate_contact" -> "夕卡岩青金石";
            case "carbonate" -> "灰岩青金石";
            case "placer_gold" -> "冲积砂金";
            case "sedimentary" -> "沉积盆地煤/铁矿";
            case "peat_shallow" -> "浅埋泥炭煤";
            case "continental_bg" -> "陆壳微量痕量矿(无煤)";
            default -> oreCode;
        };
    }

    /** 构建地表列级结构化地质勘探数据（向下兼容二维入口，转发至三维采样版本）。 */
    public static MacroErosion.GeologySurvey geologySurvey(int x, int z) {
        return geologySurvey(x, (int) Math.floor(MacroErosion.finalHeight(x, z)), z);
    }

    /** 构建三维坐标结构化地质勘探数据（含采样深度围岩岩性、高优先级不掩蔽矿省排序与共存叠加矿省）。 */
    public static MacroErosion.GeologySurvey geologySurvey(int x, int y, int z) {
        return computeSurveyBundle(x, y, z, y).survey();
    }

    /**
     * 构建只读地质勘探与地貌简报（纯 Java 离线可测，与 {@link #geologySurvey} 共享统一 3D 成矿与地貌探测引擎，
     * 消除金伯利岩 2D/3D 口径漂移，供 {@code /wegener info} 与离线探针使用）。
     */
    public static String geologyInfoReport(int x, int z) {
        double hFinal = MacroErosion.finalHeight(x, z);
        int surfaceY = (int) Math.floor(hFinal);
        SurveyBundle bundle = computeSurveyBundle(x, surfaceY, z, surfaceY - 3);
        MacroErosion.GeologySurvey sv = bundle.survey();
        double[] tg = bundle.tg();
        double[] g = bundle.g();
        double[] wind = MacroClimate.windUpwindPublic(z);

        String boundary = tectonicLabelZh(sv.tectonicCode());
        String windDir = Math.abs(wind[0]) >= Math.abs(wind[1])
            ? (wind[0] > 0 ? "偏东风" : "偏西风")
            : (wind[1] > 0 ? "偏南风" : "偏北风");

        List<String> ores = new ArrayList<>(bundle.activeOres().size() + 1);
        for (String code : bundle.activeOres()) {
            ores.add(oreLabelZh(code));
        }
        if ("continental_bg".equals(sv.oreProvinceCode()) || Geology.provinceScore("continental_bg", x, z) >= 0.50) {
            ores.add(oreLabelZh("continental_bg"));
        }

        List<String> features = new ArrayList<>(bundle.visLandforms().size() + bundle.macroBg().size() + 1);
        for (String lf : bundle.visLandforms()) {
            features.add(landformLabelZh(lf));
        }
        for (String bg : bundle.macroBg()) {
            features.add(landformLabelZh(bg));
        }
        if (!sv.caveCode().isEmpty()) {
            features.add(landformLabelZh(sv.caveCode()));
        }

        return String.format(
            Locale.ROOT,
            "[Wegener 地质勘探 @ (%d, %d)] 高程=%.1f 深板岩顶=%.1f 群系=%s | 构造=%s(板界距=%.0f, 地壳=%.2f) | 气候=%.1f°C 降水=%.2f 主导=%s%n"
                + "岩性[基底=%.2f 沉积=%.2f 碳酸盐=%.2f 褶皱=%.2f 火山=%.2f 缝合=%.2f] | 成矿潜力=[%s] | 地貌=[%s]",
            x, z, bundle.hFinal(), Geology.deepslateTopY(x, z), sv.biomeId(), boundary,
            Math.min(99999.0, tg[7]), tg[6], sv.temperatureC(), sv.precipitation(), windDir,
            g[Geology.BASEMENT], g[Geology.SED],
            g[Geology.CARBONATE], g[Geology.FOLDBELT],
            g[Geology.VOLC], g[Geology.SUTURE],
            ores.isEmpty() ? "一般基岩背景" : String.join(" / ", ores),
            features.isEmpty() ? "常规地貌" : String.join(", ", features));
    }

    private static SurveyBundle computeSurveyBundle(int x, int y, int z, int placerSampleY) {
        double hFinal = MacroErosion.finalHeight(x, z);
        int surfaceY = (int) Math.floor(hFinal);
        double[] tg = MacroTerrain.geology(x, z);
        double[] g = Geology.atInto(x, z, new double[12]);
        double[] lc = new double[5];
        MacroClimate.localClimateAt(x, z, hFinal, lc);
        double temp = lc[0];
        double precip = lc[1];
        ClimateZone zone = MacroClimate.classify(x, z);

        String tectonicCode = switch ((int) Math.round(tg[8])) {
            case 0 -> "collision";
            case 1 -> "subduction";
            case 2 -> "ridge";
            case 3 -> "transform";
            case 4 -> "remnant_orogen";
            case 5 -> "rift";
            case 6 -> "passive_margin";
            case 7 -> "island_arc";
            default -> "intraplate";
        };

        double[] rockVals = {
            g[Geology.BASEMENT],
            g[Geology.SED],
            g[Geology.CARBONATE],
            g[Geology.FOLDBELT],
            g[Geology.VOLC],
            g[Geology.SUTURE]
        };
        int i1 = 0;
        for (int i = 1; i < rockVals.length; i++) {
            if (rockVals[i] > rockVals[i1]) i1 = i;
        }
        int i2 = -1;
        for (int i = 0; i < rockVals.length; i++) {
            if (i != i1 && (i2 < 0 || rockVals[i] > rockVals[i2])) i2 = i;
        }
        String primaryRock = rockVals[i1] > 0.0 ? ROCK_CODES[i1] : "basement";
        String secondaryRock = (i2 >= 0 && rockVals[i2] >= 0.18) ? ROCK_CODES[i2] : "";
        String depthRockCode = Geology.subsurfaceRockCode(
            Geology.subsurfaceRockId(MacroClimate.seed(), x, y, z, surfaceY));

        boolean actKim = Geology.provinceScore3D("kimberlite", x, Math.min(y, 16), z) >= 0.62;
        boolean actSut = Geology.provinceScore("collision_suture", x, z) >= 0.26;
        boolean actVms = Geology.provinceScore("ridge_vms", x, z) >= 0.32;
        boolean actVol = Geology.provinceScore("volcanic", x, z) >= 0.32;
        boolean actSkarn = Geology.provinceScore("carbonate_contact", x, z) >= 0.14;
        boolean actPlacer = Geology.provinceScore3D("placer_gold", x, placerSampleY, z) >= 0.28;
        boolean actCraton = Geology.provinceScore("craton", x, z) >= 0.42;
        boolean actOrogCu = Geology.provinceScore("orogenic_copper", x, z) >= 0.20;
        boolean actHydro = Geology.provinceScore("hydrothermal_active", x, z) >= 0.20;
        boolean actCarb = Geology.provinceScore("carbonate", x, z) >= 0.28;
        boolean actSed = Geology.provinceScore("sedimentary", x, z) >= 0.36;
        boolean actPeat = Geology.provinceScore("peat_shallow", x, z) >= 0.36;

        String oreCode;
        int oreTier;
        int oreRgb;
        if (actKim) {
            oreCode = "kimberlite"; oreTier = 2; oreRgb = 0x38D9F5;
        } else if (actSut) {
            oreCode = "collision_suture"; oreTier = 2; oreRgb = 0x22C55E;
        } else if (actVms) {
            oreCode = "ridge_vms"; oreTier = 2; oreRgb = 0xF59E0B;
        } else if (actVol) {
            oreCode = "volcanic"; oreTier = 2; oreRgb = 0xEA580C;
        } else if (actSkarn) {
            oreCode = "carbonate_contact"; oreTier = 2; oreRgb = 0x3B82F6;
        } else if (actPlacer) {
            oreCode = "placer_gold"; oreTier = 2; oreRgb = 0xFACC15;
        } else if (actCraton) {
            oreCode = "craton"; oreTier = 1; oreRgb = 0x60A5FA;
        } else if (actOrogCu) {
            oreCode = "orogenic_copper"; oreTier = 1; oreRgb = 0xD97706;
        } else if (actHydro) {
            oreCode = "hydrothermal_active"; oreTier = 1; oreRgb = 0xA855F7;
        } else if (actCarb) {
            oreCode = "carbonate"; oreTier = 1; oreRgb = 0x2563EB;
        } else if (actSed) {
            oreCode = "sedimentary"; oreTier = 1; oreRgb = 0x94A3B8;
        } else if (actPeat) {
            oreCode = "peat_shallow"; oreTier = 1; oreRgb = 0x78716C;
        } else if (Geology.provinceScore("continental_bg", x, z) >= 0.50) {
            oreCode = "continental_bg"; oreTier = 0; oreRgb = 0x9CA3AF;
        } else {
            oreCode = "background"; oreTier = 0; oreRgb = 0x9CA3AF;
        }

        boolean[] candActive = {
            actKim, actSut, actVms, actVol, actSkarn, actPlacer,
            actCraton && !actKim, actOrogCu, actHydro && !actVms, actCarb && !actSkarn, actSed, actPeat
        };
        List<String> activeOres = new ArrayList<>(4);
        StringBuilder extraSb = new StringBuilder();
        int extraCount = 0;
        for (int i = 0; i < ORE_PRIORITY_CODES.length; i++) {
            boolean active = i == 8 ? actHydro : candActive[i];
            if (candActive[i]) {
                activeOres.add(ORE_PRIORITY_CODES[i]);
            }
            if (active && !ORE_PRIORITY_CODES[i].equals(oreCode) && extraCount < 2) {
                if (extraCount > 0) extraSb.append(',');
                extraSb.append(ORE_PRIORITY_CODES[i]);
                extraCount++;
            }
        }

        List<String> visLandforms = detectVisibleLandforms(x, y, z, hFinal, tg, g, zone);
        String landform = visLandforms.isEmpty() ? "standard" : visLandforms.get(0);
        String secondaryLandform = visLandforms.size() >= 2 ? visLandforms.get(1) : "";
        List<String> macroBg = detectMacroBackground(tg);
        String macroContextCodes = macroBg.isEmpty() ? "" : String.join(",", macroBg);
        int[] cave = MacroClimate.caveSpecForHeight(x, z, hFinal);
        String caveCode = detectCaveCode(cave);
        if (caveCode.isEmpty() && (visLandforms.contains("karst_dry_cave")
                || visLandforms.contains("karst_resurgence")
                || visLandforms.contains("karst_conduit"))) {
            caveCode = "dripstone_caves";
        }

        MacroErosion.GeologySurvey survey = new MacroErosion.GeologySurvey(
            x, z, surfaceY, y, temp, precip,
            tectonicCode, primaryRock, secondaryRock, depthRockCode,
            oreCode, extraSb.toString(), oreTier, oreRgb,
            landform, secondaryLandform, macroContextCodes, caveCode,
            zone.biomeKey
        );
        return new SurveyBundle(survey, hFinal, tg, g, activeOres, visLandforms, macroBg);
    }

    // ===== 矿省辅助与潜行定向勘探 =====

    public static String directionCode(int dirIndex) {
        return (dirIndex >= 0 && dirIndex < DIR8_CODES.length) ? DIR8_CODES[dirIndex] : "n";
    }

    public static int oreAccentRgb(String oreCode) {
        if (oreCode == null) return 0x9CA3AF;
        return switch (oreCode) {
            case "kimberlite" -> 0x38D9F5;
            case "collision_suture" -> 0x22C55E;
            case "ridge_vms" -> 0xF59E0B;
            case "volcanic" -> 0xEA580C;
            case "carbonate_contact" -> 0x3B82F6;
            case "placer_gold" -> 0xFACC15;
            case "craton" -> 0x60A5FA;
            case "orogenic_copper" -> 0xD97706;
            case "hydrothermal_active" -> 0xA855F7;
            case "carbonate" -> 0x2563EB;
            case "sedimentary" -> 0x94A3B8;
            case "peat_shallow" -> 0x78716C;
            default -> 0x9CA3AF;
        };
    }

    private static boolean isTier2Ore(String oreCode) {
        return switch (oreCode) {
            case "kimberlite", "collision_suture", "ridge_vms", "volcanic", "carbonate_contact", "placer_gold" -> true;
            default -> false;
        };
    }

    private static double oreActiveThreshold(String oreCode) {
        return switch (oreCode) {
            case "kimberlite" -> 0.62;
            case "collision_suture" -> 0.26;
            case "ridge_vms" -> 0.32;
            case "volcanic" -> 0.32;
            case "carbonate_contact" -> 0.14;
            case "placer_gold" -> 0.28;
            case "craton" -> 0.42;
            case "orogenic_copper" -> 0.20;
            case "hydrothermal_active" -> 0.20;
            case "carbonate" -> 0.28;
            case "sedimentary" -> 0.36;
            case "peat_shallow" -> 0.36;
            default -> 0.50;
        };
    }

    private static double evaluateOreProvinceScore(String oreCode, int px, int py, int pz) {
        if ("kimberlite".equals(oreCode)) {
            return Geology.provinceScore("kimberlite", px, pz);
        }
        if ("placer_gold".equals(oreCode)) {
            if (Relief.macroHeightApprox(px, pz) < 60.0) return 0.0;
            double sh = MacroErosion.finalHeight(px, pz);
            if (sh < 63.0) return 0.0;
            return Geology.provinceScore3D("placer_gold", px, (int) Math.floor(sh) - 3, pz);
        }
        return Geology.provinceScore(oreCode, px, pz);
    }

    /**
     * 潜行定向区域矿省勘探（纯 Java 离线可测，零方块透视）：
     * 采样本点与 8 罗盘方向（半径 96 / 160 格）的 12 类区域成矿省潜力场，
     * 返回周围 160 格内最强成矿省信号的方向梯度或核心状态。
     */
    public static ProspectResult prospectDirection(int x, int y, int z) {
        final int[] radii = {96, 160};
        final int nOres = ORE_PRIORITY_CODES.length;
        double[] hereScores = new double[nOres];
        double[] maxNbrScore = new double[nOres];
        int[] bestDir = new int[nOres];
        double[] bestDirTie = new double[nOres];

        for (int i = 0; i < nOres; i++) {
            hereScores[i] = evaluateOreProvinceScore(ORE_PRIORITY_CODES[i], x, y, z);
            maxNbrScore[i] = -1.0;
            bestDir[i] = -1;
            bestDirTie[i] = -1.0;
        }

        for (int d = 0; d < 8; d++) {
            int sx96 = x + (int) Math.round(DIR8_X[d] * radii[0]);
            int sz96 = z + (int) Math.round(DIR8_Z[d] * radii[0]);
            int sx160 = x + (int) Math.round(DIR8_X[d] * radii[1]);
            int sz160 = z + (int) Math.round(DIR8_Z[d] * radii[1]);
            for (int i = 0; i < nOres; i++) {
                String ore = ORE_PRIORITY_CODES[i];
                double s96 = evaluateOreProvinceScore(ore, sx96, y, sz96);
                double s160 = evaluateOreProvinceScore(ore, sx160, y, sz160);
                double dirBest = Math.max(s96, s160);
                double tie = s96 + s160;
                if (dirBest > maxNbrScore[i] + 1e-4
                        || (Math.abs(dirBest - maxNbrScore[i]) <= 1e-4 && tie > bestDirTie[i] + 1e-4)) {
                    maxNbrScore[i] = dirBest;
                    bestDir[i] = d;
                    bestDirTie[i] = tie;
                }
            }
        }

        int winIdx = -1;
        double winRank = -1.0;
        double winBest = 0.0;
        for (int i = 0; i < nOres; i++) {
            double best = Math.max(hereScores[i], maxNbrScore[i]);
            if (best < 0.24) continue;
            double rank = best + (isTier2Ore(ORE_PRIORITY_CODES[i]) ? 0.10 : 0.0);
            if (rank > winRank + 1e-6 || (Math.abs(rank - winRank) <= 1e-6 && best > winBest)) {
                winIdx = i;
                winRank = rank;
                winBest = best;
            }
        }

        if (winIdx < 0) {
            double rawBest = 0.0;
            for (int i = 0; i < nOres; i++) {
                rawBest = Math.max(rawBest, Math.max(hereScores[i], maxNbrScore[i]));
            }
            return new ProspectResult("background", 0.0, rawBest, -1, false, true);
        }

        String oreCode = ORE_PRIORITY_CODES[winIdx];
        double here = hereScores[winIdx];
        double nbrMax = maxNbrScore[winIdx];
        double best = Math.max(here, nbrMax);
        boolean atPeak = (here >= best - 0.04 && here >= 0.28) || nbrMax <= here + 1e-6;
        if (atPeak) {
            return new ProspectResult(oreCode, here, best, -1, true, false);
        }
        return new ProspectResult(oreCode, here, best, bestDir[winIdx], false, false);
    }

    // ===== 地貌与矿省确定性螺旋定位引擎 =====

    /** 返回全部支持 {@code /wegener locate} 定位的地貌、宏观构造背景与 {@code ore:*} 矿省编码列表。 */
    public static List<String> locatableTargets() {
        return ALL_LOCATE_TARGETS;
    }

    /** 归一化定位目标编码（支持标准地貌/背景编码、{@code ore:*} 前缀及无前缀矿省名）；无效返回 {@code null}。 */
    public static String normalizeLocateTarget(String rawTarget) {
        if (rawTarget == null) return null;
        String norm = rawTarget.trim().toLowerCase(Locale.ROOT);
        if (norm.isEmpty()) return null;
        if (LANDFORM_SET.contains(norm) || MACRO_BG_SET.contains(norm)) {
            return norm;
        }
        if (norm.startsWith("ore:")) {
            String ore = norm.substring(4);
            return ORE_SET.contains(ore) ? norm : null;
        }
        if (ORE_SET.contains(norm)) {
            return "ore:" + norm;
        }
        return null;
    }

    public static boolean isMacroBackgroundTarget(String target) {
        return target != null && MACRO_BG_SET.contains(target);
    }

    /** 离线与指令共用：在最大半径 {@code maxRadius}（超时 10 秒）内螺旋定位指定地貌或矿省。 */
    public static LocateResult locateFeature(String target, int startX, int startZ, int maxRadius) {
        return locateFeature(target, startX, startZ, maxRadius, 10_000L, null);
    }

    /** 支持自定义超时与中止检测的地貌/矿省螺旋定位入口（零 Minecraft 依赖）。 */
    public static LocateResult locateFeature(String target, int startX, int startZ, int maxRadius,
                                             long timeoutMs, BooleanSupplier abortCheck) {
        String norm = normalizeLocateTarget(target);
        if (norm == null || maxRadius < 0) return null;
        long deadlineNs = System.nanoTime() + Math.max(500L, timeoutMs) * 1_000_000L;
        int effRadius = Math.min(24_000, Math.max(64, maxRadius));

        if (norm.startsWith("ore:")) {
            return locateOreProvince(norm.substring(4), startX, startZ, effRadius, deadlineNs, abortCheck);
        }
        if (MACRO_BG_SET.contains(norm)) {
            return locateMacroBackground(norm, startX, startZ, effRadius, deadlineNs, abortCheck);
        }
        return locateLandform(norm, startX, startZ, effRadius, deadlineNs, abortCheck);
    }

    private interface CellProbe {
        LocateResult test(int x, int z);
    }

    private static LocateResult spiralSearch(int startX, int startZ, int step, int maxRadius, int maxSamples,
                                             long deadlineNs, BooleanSupplier abortCheck, CellProbe probe) {
        int maxRing = Math.max(0, maxRadius / step);
        int samples = 0;
        LocateResult hit = probe.test(startX, startZ);
        if (hit != null) return hit;
        samples++;

        for (int ring = 1; ring <= maxRing; ring++) {
            for (int side = 0; side < 4; side++) {
                for (int k = -ring; k < ring; k++) {
                    if ((samples & 63) == 0) {
                        if (System.nanoTime() >= deadlineNs) return null;
                        if (abortCheck != null && abortCheck.getAsBoolean()) return null;
                    }
                    if (++samples > maxSamples) return null;
                    int dx, dz;
                    switch (side) {
                        case 0 -> { dx = k; dz = -ring; }
                        case 1 -> { dx = ring; dz = k; }
                        case 2 -> { dx = -k; dz = ring; }
                        default -> { dx = -ring; dz = -k; }
                    }
                    int px = startX + dx * step;
                    int pz = startZ + dz * step;
                    hit = probe.test(px, pz);
                    if (hit != null) return hit;
                }
            }
        }
        return null;
    }

    private static LocateResult spiralCellGrid(int startX, int startZ, int cellSize, int maxRadius, int maxCells,
                                               long deadlineNs, BooleanSupplier abortCheck, CellProbe cellIndexProbe) {
        int gx0 = Math.floorDiv(startX, cellSize);
        int gz0 = Math.floorDiv(startZ, cellSize);
        int maxRing = Math.max(1, (maxRadius + cellSize - 1) / cellSize);
        int visited = 0;

        LocateResult hit = cellIndexProbe.test(gx0, gz0);
        if (hit != null) return hit;
        visited++;

        for (int ring = 1; ring <= maxRing; ring++) {
            for (int side = 0; side < 4; side++) {
                for (int k = -ring; k < ring; k++) {
                    if ((visited & 31) == 0) {
                        if (System.nanoTime() >= deadlineNs) return null;
                        if (abortCheck != null && abortCheck.getAsBoolean()) return null;
                    }
                    if (++visited > maxCells) return null;
                    int dx, dz;
                    switch (side) {
                        case 0 -> { dx = k; dz = -ring; }
                        case 1 -> { dx = ring; dz = k; }
                        case 2 -> { dx = -k; dz = ring; }
                        default -> { dx = -ring; dz = -k; }
                    }
                    hit = cellIndexProbe.test(gx0 + dx, gz0 + dz);
                    if (hit != null) return hit;
                }
            }
        }
        return null;
    }

    private static LocateResult makeLocateResult(String target, int x, int y, int z, int startX, int startZ, boolean isOre) {
        int dist = (int) Math.round(Math.hypot(x - startX, z - startZ));
        return new LocateResult(target, x, y, z, dist, isOre);
    }

    private static LocateResult confirmVisibleLandform(String code, int x, int z, int startX, int startZ) {
        double hFinal = MacroErosion.finalHeight(x, z);
        int surfaceY = (int) Math.floor(hFinal);
        int safeY = Math.max(surfaceY + 1, 64);
        double[] tg = MacroTerrain.geology(x, z);
        double[] g = Geology.atInto(x, z, new double[12]);
        ClimateZone zone = MacroClimate.classify(x, z, hFinal);
        List<String> vis = detectVisibleLandforms(x, safeY, z, hFinal, tg, g, zone);
        if (vis.contains(code)) {
            return makeLocateResult(code, x, safeY, z, startX, startZ, false);
        }
        return null;
    }

    private static LocateResult locateOreProvince(String oreCode, int startX, int startZ, int maxRadius,
                                                  long deadlineNs, BooleanSupplier abortCheck) {
        String fullTarget = "ore:" + oreCode;
        double thresh = oreActiveThreshold(oreCode);

        if ("kimberlite".equals(oreCode)) {
            return spiralCellGrid(startX, startZ, 256, maxRadius, 24_000, deadlineNs, abortCheck, (gx, gz) -> {
                int cx = gx * 256 + 128, cz = gz * 256 + 128;
                double[] rg = Relief.geology(cx, cz);
                if (rg[1] <= 0.25 || rg[8] <= 0.60) return null;
                for (int iz = 0; iz < 6; iz++) {
                    int pz = gz * 256 + 48 + iz * 32;
                    for (int ix = 0; ix < 6; ix++) {
                        int px = gx * 256 + 48 + ix * 32;
                        if (Geology.provinceScore("kimberlite", px, pz) >= thresh) {
                            int bestX = px, bestZ = pz;
                            double bestS = Geology.provinceScore("kimberlite", px, pz);
                            for (int dz = -16; dz <= 16; dz += 4) {
                                for (int dx = -16; dx <= 16; dx += 4) {
                                    double s = Geology.provinceScore("kimberlite", px + dx, pz + dz);
                                    if (s > bestS) {
                                        bestS = s;
                                        bestX = px + dx;
                                        bestZ = pz + dz;
                                    }
                                }
                            }
                            int surfY = (int) Math.floor(MacroErosion.finalHeight(bestX, bestZ));
                            int safeY = Math.max(surfY + 1, 64);
                            if (Geology.provinceScore3D("kimberlite", bestX, Math.min(safeY, 16), bestZ) >= thresh) {
                                return makeLocateResult(fullTarget, bestX, safeY, bestZ, startX, startZ, true);
                            }
                        }
                    }
                }
                return null;
            });
        }

        if ("placer_gold".equals(oreCode)) {
            return spiralSearch(startX, startZ, 128, maxRadius, 40_000, deadlineNs, abortCheck, (px, pz) -> {
                if (Relief.macroHeightApprox(px, pz) < 62.5) return null;
                if (MacroErosion.alluvialFanInfo(px, pz) == null && MacroHydro.valleyNorm(px, pz) >= 1.25) return null;
                double sh = MacroErosion.finalHeight(px, pz);
                if (sh < 63.0) return null;
                int surfY = (int) Math.floor(sh);
                if (Geology.provinceScore3D("placer_gold", px, surfY - 3, pz) >= thresh) {
                    return makeLocateResult(fullTarget, px, Math.max(surfY + 1, 64), pz, startX, startZ, true);
                }
                return null;
            });
        }

        int step = "carbonate_contact".equals(oreCode) ? 128 : 192;
        return spiralSearch(startX, startZ, step, maxRadius, 60_000, deadlineNs, abortCheck, (px, pz) -> {
            if (Geology.provinceScore(oreCode, px, pz) >= thresh) {
                int surfY = (int) Math.floor(MacroErosion.finalHeight(px, pz));
                return makeLocateResult(fullTarget, px, Math.max(surfY + 1, 64), pz, startX, startZ, true);
            }
            return null;
        });
    }

    private static LocateResult locateMacroBackground(String bgCode, int startX, int startZ, int maxRadius,
                                                      long deadlineNs, BooleanSupplier abortCheck) {
        return spiralSearch(startX, startZ, 256, maxRadius, 40_000, deadlineNs, abortCheck, (px, pz) -> {
            double[] tg = MacroTerrain.geologyMacro(px, pz);
            if (!detectMacroBackground(tg).contains(bgCode)) return null;
            int surfY = (int) Math.floor(MacroErosion.finalHeight(px, pz));
            return makeLocateResult(bgCode, px, Math.max(surfY + 1, 64), pz, startX, startZ, false);
        });
    }

    private static LocateResult locateLandform(String code, int startX, int startZ, int maxRadius,
                                               long deadlineNs, BooleanSupplier abortCheck) {
        long seed = MacroClimate.seed();
        return switch (code) {
            case "coral_atoll", "seamount_guyot" -> locateOceanSeamount(code, startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "blue_hole" -> locateBlueHole(seed, startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "cold_seep" -> locateColdSeep(seed, startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "travertine_terrace" -> locateTravertineTerrace(seed, startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "sea_cave_arch" -> locateSeaCaveArch(seed, startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "river_island" -> locateRiverIsland(startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "blue_ice_serac" -> locateViaZone(code, ClimateZone.ICE_SPIKES, startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "kelp_reef" -> locateViaZone(code, ClimateZone.KELP_FOREST_OCEAN, startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "abyssal_trench" -> locateViaZone(code, ClimateZone.ABYSSAL_TRENCH_OCEAN, startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "great_escarpment" -> spiralSearch(startX, startZ, 128, maxRadius, 60_000, deadlineNs, abortCheck, (px, pz) -> {
                if (Relief.macroHeightApprox(px, pz) <= 74.0) return null;
                if (Relief.greatEscarpmentWeight(px, pz) < 0.35) return null;
                return confirmVisibleLandform(code, px, pz, startX, startZ);
            });
            case "rift_graben" -> spiralSearch(startX, startZ, 256, maxRadius, 40_000, deadlineNs, abortCheck, (px, pz) -> {
                double[] tg = MacroTerrain.geologyMacro(px, pz);
                if (!isRiftGrabenAt(tg)) return null;
                return confirmVisibleLandform(code, px, pz, startX, startZ);
            });
            case "active_volcano_core" -> locateVolcanoFeature(seed, code, startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "extinct_volcano", "volcanic_island" -> locateVolcanoFeature(seed, code, startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "caldera" -> locateVolcanoFeature(seed, code, startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "lava_flow" -> locateVolcanoFeature(seed, code, startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "cenote", "kettle_lake", "roche_moutonnee", "kopje" ->
                locateMicroLandform(seed, code, startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "karst_dry_cave", "karst_resurgence", "karst_conduit", "karst_tarn", "karst_sinkhole" ->
                locateKarstSubLandform(seed, code, startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "barrier_island", "coastal_spit", "sea_cliff", "tidal_flat" ->
                locateCoastalDynamicsLandform(code, startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "salt_playa" -> locateSaltPlaya(startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "great_marsh" -> locateGreatMarsh(startX, startZ, maxRadius, deadlineNs, abortCheck);
            case "ultra_peak" -> spiralSearch(startX, startZ, 192, maxRadius, 50_000, deadlineNs, abortCheck, (px, pz) -> {
                if (MacroTerrain.heightMacro(px, pz) < 235.0) return null;
                double bestH = MacroTerrain.height(px, pz);
                int bestX = px, bestZ = pz;
                for (int dz = -96; dz <= 96; dz += 32) {
                    for (int dx = -96; dx <= 96; dx += 32) {
                        double h = MacroTerrain.height(px + dx, pz + dz);
                        if (h > bestH) {
                            bestH = h;
                            bestX = px + dx;
                            bestZ = pz + dz;
                        }
                    }
                }
                if (bestH < 365.0) return null;
                for (int stride = 16; stride >= 4; stride >>= 1) {
                    int rx = bestX, rz = bestZ;
                    for (int dz = -stride * 2; dz <= stride * 2; dz += stride) {
                        for (int dx = -stride * 2; dx <= stride * 2; dx += stride) {
                            double h = MacroTerrain.height(rx + dx, rz + dz);
                            if (h > bestH) {
                                bestH = h;
                                bestX = rx + dx;
                                bestZ = rz + dz;
                            }
                        }
                    }
                }
                if (bestH < 395.0) return null;
                double hFinal = MacroErosion.finalHeight(bestX, bestZ);
                if (hFinal >= 400.0) {
                    return confirmVisibleLandform(code, bestX, bestZ, startX, startZ);
                }
                int fx = bestX, fz = bestZ;
                double bestF = hFinal;
                for (int dz = -16; dz <= 16; dz += 4) {
                    for (int dx = -16; dx <= 16; dx += 4) {
                        double hf = MacroErosion.finalHeight(bestX + dx, bestZ + dz);
                        if (hf > bestF) {
                            bestF = hf;
                            fx = bestX + dx;
                            fz = bestZ + dz;
                        }
                    }
                }
                return bestF >= 400.0 ? confirmVisibleLandform(code, fx, fz, startX, startZ) : null;
            });
            default -> locateGenericLandform(code, startX, startZ, maxRadius, deadlineNs, abortCheck);
        };
    }

    private static LocateResult locateVolcanoFeature(long seed, String code, int startX, int startZ, int maxRadius,
                                                     long deadlineNs, BooleanSupplier abortCheck) {
        if ("caldera".equals(code)) {
            return locateCalderaFromChains(startX, startZ, maxRadius, deadlineNs, abortCheck);
        }
        return spiralCellGrid(startX, startZ, 1000, maxRadius, 4_000, deadlineNs, abortCheck, (gx, gz) -> {
            double cx = gx * 1000.0 + 500.0, cz = gz * 1000.0 + 500.0;
            for (double[] vo : MacroTerrain.volcanoCandidates(cx, cz)) {
                int vx = (int) Math.round(vo[0]), vz = (int) Math.round(vo[1]);
                if (Math.hypot(vx - startX, vz - startZ) > maxRadius + 512.0) continue;
                if ("active_volcano_core".equals(code)) {
                    if (vo[4] >= 0.5) continue;
                    if (MacroTerrain.inActiveVolcanoCore(vx, vz)) {
                        LocateResult r = confirmVisibleLandform(code, vx, vz, startX, startZ);
                        if (r != null) return r;
                    }
                } else if ("extinct_volcano".equals(code)) {
                    if (vo.length > 7 && vo[7] == 2) continue;
                    if (MacroTerrain.volcanoKind((int) vo[4]) == MacroTerrain.VOLC_ACTIVE) continue;
                    LocateResult r = confirmVisibleLandform(code, vx, vz, startX, startZ);
                    if (r != null) return r;
                } else if ("volcanic_island".equals(code)) {
                    if ((vo.length > 7 && vo[7] == 2) || vo[5] <= 0.5) continue;
                    LocateResult r = confirmVisibleLandform(code, vx, vz, startX, startZ);
                    if (r != null) return r;
                    int fx = (int) Math.round(vo[0] + vo[2] * 0.25);
                    LocateResult rf = confirmVisibleLandform(code, fx, vz, startX, startZ);
                    if (rf != null) return rf;
                } else {
                    if (vo[4] >= 0.5) continue;
                    double maxR = vo[2] * 0.72;
                    for (double r = 24.0; r <= maxR; r += 20.0) {
                        for (int k = 0; k < 16; k++) {
                            double ang = k * (Math.PI * 0.125);
                            int lx = (int) Math.round(vo[0] + r * Math.cos(ang));
                            int lz = (int) Math.round(vo[1] + r * Math.sin(ang));
                            if (VolcanicLavaFlows.sample(seed, lx, lz) != null) {
                                LocateResult hit = confirmVisibleLandform(code, lx, lz, startX, startZ);
                                if (hit != null) return hit;
                            }
                        }
                    }
                }
            }
            return null;
        });
    }

    private static LocateResult locateCalderaFromChains(int startX, int startZ, int maxRadius,
                                                        long deadlineNs, BooleanSupplier abortCheck) {
        int hsGrid = (int) MacroTerrain.HS_GRID;
        int gx0 = Math.floorDiv(startX, hsGrid);
        int gz0 = Math.floorDiv(startZ, hsGrid);
        int span = Math.max(2, (maxRadius + hsGrid + 6000) / hsGrid);
        List<double[]> hits = new ArrayList<>();
        for (int dz = -span; dz <= span; dz++) {
            for (int dx = -span; dx <= span; dx++) {
                if (System.nanoTime() >= deadlineNs || (abortCheck != null && abortCheck.getAsBoolean())) {
                    return null;
                }
                for (double[] vo : MacroTerrain.volcanoChain(gx0 + dx, gz0 + dz)) {
                    if (vo.length < 8 || vo[7] != 2 || vo[4] > 0.5) continue;
                    double dist = Math.hypot(vo[0] - startX, vo[1] - startZ);
                    if (dist <= maxRadius + 512.0) {
                        hits.add(new double[]{vo[0], vo[1], dist});
                    }
                }
            }
        }
        hits.sort((a, b) -> Double.compare(a[2], b[2]));
        for (double[] h : hits) {
            LocateResult r = confirmVisibleLandform("caldera", (int) Math.round(h[0]), (int) Math.round(h[1]), startX, startZ);
            if (r != null) return r;
        }
        return null;
    }

    private static LocateResult locateSaltPlaya(int startX, int startZ, int maxRadius,
                                                long deadlineNs, BooleanSupplier abortCheck) {
        return spiralCellGrid(startX, startZ, 320, maxRadius, 16_000, deadlineNs, abortCheck, (gx, gz) -> {
            int cx = gx * 320 + 160, cz = gz * 320 + 160;
            if (MacroTerrain.heightMacro(cx, cz) < 62.5) return null;
            if (MacroClimate.precipitation(cx, cz) > 0.26) return null;
            int[][] pts = {{cx, cz}, {cx - 96, cz - 96}, {cx + 96, cz - 96}, {cx - 96, cz + 96}, {cx + 96, cz + 96}};
            for (int[] p : pts) {
                if (MacroErosion.saltPlayaInfo(p[0], p[1]) != null) {
                    LocateResult hit = confirmVisibleLandform("salt_playa", p[0], p[1], startX, startZ);
                    if (hit != null) return hit;
                }
            }
            return null;
        });
    }

    private static LocateResult locateGreatMarsh(int startX, int startZ, int maxRadius,
                                                 long deadlineNs, BooleanSupplier abortCheck) {
        return spiralCellGrid(startX, startZ, 512, maxRadius, 6_000, deadlineNs, abortCheck, (cx, cz) -> {
            double midX = cx * 512.0 + 256.0, midZ = cz * 512.0 + 256.0;
            double hm = MacroTerrain.heightMacro(midX, midZ);
            if (hm < 58.0 || hm > 220.0) return null;
            if (MacroHydro.marshCellAt(cx, cz) == null) return null;
            double[] sum = MacroErosion.greatMarshCellSummary(cx, cz);
            if (sum != null && sum.length >= 2) {
                int mx = (int) Math.round(sum[0]), mz = (int) Math.round(sum[1]);
                LocateResult hit = confirmVisibleLandform("great_marsh", mx, mz, startX, startZ);
                if (hit != null) return hit;
            }
            int x0 = cx * 512, z0 = cz * 512;
            for (int dz = 32; dz < 512; dz += 64) {
                for (int dx = 32; dx < 512; dx += 64) {
                    if (MacroErosion.greatMarshInfo(x0 + dx, z0 + dz) != null) {
                        LocateResult hit = confirmVisibleLandform("great_marsh", x0 + dx, z0 + dz, startX, startZ);
                        if (hit != null) return hit;
                    }
                }
            }
            return null;
        });
    }

    private static LocateResult locateViaZone(String code, ClimateZone zone, int startX, int startZ, int maxRadius,
                                              long deadlineNs, BooleanSupplier abortCheck) {
        int[] hit = WegenerBiomeLocator.findClosestSurfaceZone(startX, startZ, maxRadius, EnumSet.of(zone));
        if (hit != null) {
            LocateResult r = confirmVisibleLandform(code, hit[0], hit[2], startX, startZ);
            if (r != null) return r;
            for (int dz = -24; dz <= 24; dz += 8) {
                for (int dx = -24; dx <= 24; dx += 8) {
                    r = confirmVisibleLandform(code, hit[0] + dx, hit[2] + dz, startX, startZ);
                    if (r != null) return r;
                }
            }
        }
        return spiralSearch(startX, startZ, 192, maxRadius, 40_000, deadlineNs, abortCheck, (px, pz) -> {
            if (MacroClimate.classify(px, pz) != zone) return null;
            return confirmVisibleLandform(code, px, pz, startX, startZ);
        });
    }

    private static LocateResult locateOceanSeamount(String code, int startX, int startZ, int maxRadius,
                                                    long deadlineNs, BooleanSupplier abortCheck) {
        boolean wantAtoll = "coral_atoll".equals(code);
        int hsGrid = (int) MacroTerrain.HS_GRID;
        int gx0 = Math.floorDiv(startX, hsGrid);
        int gz0 = Math.floorDiv(startZ, hsGrid);
        int span = Math.max(2, (maxRadius + hsGrid + 6000) / hsGrid);
        List<double[]> cands = new ArrayList<>();
        for (int dz = -span; dz <= span; dz++) {
            for (int dx = -span; dx <= span; dx++) {
                if (System.nanoTime() >= deadlineNs || (abortCheck != null && abortCheck.getAsBoolean())) {
                    return null;
                }
                for (double[] vo : MacroTerrain.volcanoChain(gx0 + dx, gz0 + dz)) {
                    if (vo[5] <= 0.5 || (vo.length > 7 && vo[7] != 0.0) || vo[4] < 1.0) continue;
                    double dist = Math.hypot(vo[0] - startX, vo[1] - startZ);
                    if (dist <= maxRadius + 512.0) {
                        cands.add(new double[]{vo[0], vo[1], vo[2], dist});
                    }
                }
            }
        }
        cands.sort((a, b) -> Double.compare(a[3], b[3]));
        for (double[] c : cands) {
            if (System.nanoTime() >= deadlineNs || (abortCheck != null && abortCheck.getAsBoolean())) {
                return null;
            }
            double vx = c[0], vz = c[1];
            if (wantAtoll) {
                double rRing = Math.max(46.0, Math.min(140.0, 0.32 * c[2]));
                int[][] pts = {
                    {(int) Math.round(vx + rRing), (int) Math.round(vz)},
                    {(int) Math.round(vx - rRing), (int) Math.round(vz)},
                    {(int) Math.round(vx), (int) Math.round(vz + rRing)},
                    {(int) Math.round(vx), (int) Math.round(vz)}
                };
                for (int[] p : pts) {
                    if (MacroErosion.coralAtollInfo(p[0], p[1]) == null) continue;
                    LocateResult r = confirmVisibleLandform(code, p[0], p[1], startX, startZ);
                    if (r != null) return r;
                }
            } else {
                if (MacroErosion.guyotInfo(vx, vz) == null) continue;
                LocateResult r = confirmVisibleLandform(code, (int) Math.round(vx), (int) Math.round(vz), startX, startZ);
                if (r != null) return r;
            }
        }
        return null;
    }

    private static LocateResult locateBlueHole(long seed, int startX, int startZ, int maxRadius,
                                               long deadlineNs, BooleanSupplier abortCheck) {
        return spiralCellGrid(startX, startZ, 384, maxRadius, 16_000, deadlineNs, abortCheck, (gx, gz) -> {
            if (oceanSiteHash01(seed, gx, gz, 0xB10E40L) >= 0.38) return null;
            double cx = (gx + 0.22 + 0.56 * oceanSiteHash01(seed, gx, gz, 0xB10E01L)) * 384.0;
            double cz = (gz + 0.22 + 0.56 * oceanSiteHash01(seed, gx, gz, 0xB10E02L)) * 384.0;
            double hm = MacroTerrain.heightMacro(cx, cz);
            if (hm < 32.0 || hm > 62.0) return null;
            if (MacroClimate.temperatureAtHeight(cx, cz, 63.0) < 10.5) return null;
            if (MacroErosion.blueHoleInfo(cx, cz) == null) return null;
            return confirmVisibleLandform("blue_hole", (int) Math.round(cx), (int) Math.round(cz), startX, startZ);
        });
    }

    private static LocateResult locateColdSeep(long seed, int startX, int startZ, int maxRadius,
                                               long deadlineNs, BooleanSupplier abortCheck) {
        return spiralCellGrid(startX, startZ, 320, maxRadius, 20_000, deadlineNs, abortCheck, (gx, gz) -> {
            if (oceanSiteHash01(seed, gx, gz, 0xC01D5EL) >= 0.28) return null;
            double cx = (gx + 0.22 + 0.56 * oceanSiteHash01(seed, gx, gz, 0xC01D01L)) * 320.0;
            double cz = (gz + 0.22 + 0.56 * oceanSiteHash01(seed, gx, gz, 0xC01D02L)) * 320.0;
            double hm = MacroTerrain.heightMacro(cx, cz);
            if (hm < -52.0 || hm > -10.0) return null;
            if (MacroErosion.coldSeepInfo(cx, cz) == null) return null;
            return confirmVisibleLandform("cold_seep", (int) Math.round(cx), (int) Math.round(cz), startX, startZ);
        });
    }

    private static LocateResult locateTravertineTerrace(long seed, int startX, int startZ, int maxRadius,
                                                        long deadlineNs, BooleanSupplier abortCheck) {
        return spiralSearch(startX, startZ, 256, maxRadius, 40_000, deadlineNs, abortCheck, (px, pz) -> {
            double[] ca = MacroTerrain.calderaAt(px, pz);
            if (ca != null && (int) ca[5] == MacroTerrain.CAL_YELLOWSTONE) {
                Geothermal.TerracePath[] tps = Geothermal.calderaTerraces(seed, ca[2], ca[3], ca[4]);
                LocateResult hit = matchTerracePaths(tps, startX, startZ);
                if (hit != null) return hit;
            }
            double[] rg = Relief.geology(px, pz);
            if (rg[7] >= 1.5 && rg[8] >= 0.48) {
                List<Geothermal.TerracePath> riftPaths = Geothermal.riftTerracesNear(
                    seed, px - 256.0, pz - 256.0, px + 256.0, pz + 256.0);
                for (Geothermal.TerracePath tp : riftPaths) {
                    LocateResult hit = matchSingleTerracePath(tp, startX, startZ);
                    if (hit != null) return hit;
                }
            }
            return null;
        });
    }

    private static LocateResult matchTerracePaths(Geothermal.TerracePath[] tps, int startX, int startZ) {
        if (tps == null) return null;
        for (Geothermal.TerracePath tp : tps) {
            LocateResult hit = matchSingleTerracePath(tp, startX, startZ);
            if (hit != null) return hit;
        }
        return null;
    }

    private static LocateResult matchSingleTerracePath(Geothermal.TerracePath tp, int startX, int startZ) {
        if (tp == null || tp.xs().length == 0) return null;
        int n = tp.xs().length;
        int mid = n / 2;
        int[] order = {mid, 0, Math.min(n - 1, mid + 1), Math.max(0, mid - 1), n - 1};
        for (int idx : order) {
            int tx = (int) Math.round(tp.xs()[idx]);
            int tz = (int) Math.round(tp.zs()[idx]);
            LocateResult hit = confirmVisibleLandform("travertine_terrace", tx, tz, startX, startZ);
            if (hit != null) return hit;
        }
        return null;
    }

    private static LocateResult locateSeaCaveArch(long seed, int startX, int startZ, int maxRadius,
                                                  long deadlineNs, BooleanSupplier abortCheck) {
        return spiralSearch(startX, startZ, 160, maxRadius, 48_000, deadlineNs, abortCheck, (px, pz) -> {
            double hm = MacroTerrain.heightMacro(px, pz);
            if (hm < 40.0 || hm > 115.0) return null;
            double[] cd = CoastalDynamics.infoCoarse(px, pz);
            if (cd[0] < 0.16) return null;
            int anchorX = (int) Math.round(px - cd[5] * cd[6]);
            int anchorZ = (int) Math.round(pz - cd[5] * cd[7]);
            int gx0 = Math.floorDiv(anchorX - 96, 48), gx1 = Math.floorDiv(anchorX + 96, 48);
            int gz0 = Math.floorDiv(anchorZ - 96, 48), gz1 = Math.floorDiv(anchorZ + 96, 48);
            for (int gz = gz0; gz <= gz1; gz++) {
                for (int gx = gx0; gx <= gx1; gx++) {
                    int[] pt = CoastalCarverPlanner.activeCoastalSitePoint(seed, gx, gz);
                    if (pt == null) continue;
                    LocateResult hit = confirmVisibleLandform("sea_cave_arch", pt[0], pt[1], startX, startZ);
                    if (hit != null) return hit;
                }
            }
            if (cd[0] >= 0.40) {
                return confirmVisibleLandform("sea_cave_arch", anchorX, anchorZ, startX, startZ);
            }
            return null;
        });
    }

    private static LocateResult locateRiverIsland(int startX, int startZ, int maxRadius,
                                                  long deadlineNs, BooleanSupplier abortCheck) {
        return spiralCellGrid(startX, startZ, 512, maxRadius, 6_000, deadlineNs, abortCheck, (cx, cz) -> {
            double midX = cx * 512.0 + 256.0, midZ = cz * 512.0 + 256.0;
            double hm = MacroTerrain.heightMacro(midX, midZ);
            if (hm < 62.5 || hm > 175.0) return null;
            if (MacroClimate.temperature(midX, midZ) < 2.5 || MacroClimate.precipitation(midX, midZ) < 0.20) return null;
            if (MacroHydro.cellQ(cx, cz) < 6.0) return null;
            double[] rs = MacroHydro.riverSampleInCell(cx, cz);
            if (rs == null) return null;
            double[] rmc0 = MacroHydro.riverMicroContext(rs[0], rs[1]);
            if (rmc0 == null || rmc0.length < 7) return null;
            if (rmc0[6] > 0.0) {
                LocateResult hit = confirmVisibleLandform("river_island", (int) Math.round(rs[0]), (int) Math.round(rs[1]), startX, startZ);
                if (hit != null) return hit;
            }
            if (rmc0[1] < 8.0) return null;
            int x0 = cx * 512, z0 = cz * 512;
            for (int dz = 32; dz < 512; dz += 64) {
                for (int dx = 32; dx < 512; dx += 64) {
                    int px = x0 + dx, pz = z0 + dz;
                    double[] rmc = MacroHydro.riverMicroContext(px, pz);
                    if (rmc == null || rmc.length < 7) continue;
                    if (rmc[6] > 0.0) {
                        LocateResult hit = confirmVisibleLandform("river_island", px, pz, startX, startZ);
                        if (hit != null) return hit;
                    }
                    if (rmc[1] >= 10.5) {
                        for (int oz = -24; oz <= 24; oz += 6) {
                            for (int ox = -24; ox <= 24; ox += 6) {
                                int ix = px + ox, iz = pz + oz;
                                double[] sub = MacroHydro.riverMicroContext(ix, iz);
                                if (sub != null && sub.length >= 7 && sub[6] > 0.0) {
                                    LocateResult hit = confirmVisibleLandform("river_island", ix, iz, startX, startZ);
                                    if (hit != null) return hit;
                                }
                            }
                        }
                    }
                }
            }
            return null;
        });
    }

    private static LocateResult locateMicroLandform(long seed, String code, int startX, int startZ, int maxRadius,
                                                    long deadlineNs, BooleanSupplier abortCheck) {
        return spiralSearch(startX, startZ, 128, maxRadius, 40_000, deadlineNs, abortCheck, (px, pz) -> {
            double hm = MacroTerrain.heightMacro(px, pz);
            if (hm < 63.0 || hm > 160.0) return null;
            double tSea = MacroClimate.temperatureAtHeight(px, pz, 63.0);
            double p = MacroClimate.precipitation(px, pz);
            List<BiomeMicroLandforms.Site> sites;
            switch (code) {
                case "cenote" -> {
                    if (tSea < 17.5 || p < 0.42 || Geology.at(px, pz)[Geology.CARBONATE] < 0.35) return null;
                    sites = BiomeMicroLandforms.findEligibleSites(
                        seed, BiomeMicroLandforms.CENOTE_CELL, 0xCE907EL, px, pz, 64.0, 0.30, false,
                        BiomeMicroLandforms.cenoteSiteFactory(seed));
                }
                case "kettle_lake" -> {
                    if (tSea < -5.0 || tSea > 19.0 || p < 0.22) return null;
                    sites = BiomeMicroLandforms.findEligibleSites(
                        seed, BiomeMicroLandforms.KETTLE_CELL, 0x9E771EL, px, pz, 64.0, 0.24, false,
                        BiomeMicroLandforms.kettleSiteFactory(seed));
                }
                case "roche_moutonnee" -> {
                    if (tSea < -5.0 || tSea > 19.0 || Geology.at(px, pz)[Geology.BASEMENT] < 0.30) return null;
                    sites = BiomeMicroLandforms.findEligibleSites(
                        seed, BiomeMicroLandforms.ROCHE_CELL, 0x40C4E1L, px, pz, 64.0, 0.22, false,
                        BiomeMicroLandforms.rocheSiteFactory(seed));
                }
                default -> {
                    if (p > 0.64 || tSea < 3.5 || Geology.at(px, pz)[Geology.BASEMENT] < 0.40) return null;
                    sites = BiomeMicroLandforms.findEligibleSites(
                        seed, BiomeMicroLandforms.KOPJE_CELL, 0x4097E1L, px, pz, 64.0, 0.24, false,
                        BiomeMicroLandforms.kopjeSiteFactory(seed));
                }
            }
            if (sites != null) {
                for (BiomeMicroLandforms.Site s : sites) {
                    LocateResult hit = confirmVisibleLandform(code, (int) Math.round(s.cx()), (int) Math.round(s.cz()), startX, startZ);
                    if (hit != null) return hit;
                }
            }
            return null;
        });
    }

    private static LocateResult locateKarstSubLandform(long seed, String code, int startX, int startZ, int maxRadius,
                                                       long deadlineNs, BooleanSupplier abortCheck) {
        if ("karst_dry_cave".equals(code)) {
            return spiralCellGrid(startX, startZ, 320, maxRadius, 12_000, deadlineNs, abortCheck, (gx, gz) -> {
                int x0 = gx * 320, z0 = gz * 320;
                double hm = Relief.macroHeightApprox(x0 + 160, z0 + 160);
                if (hm < 68.0 || hm > 190.0) return null;
                double[] g = Geology.at(x0 + 160, z0 + 160);
                if (g[Geology.CARBONATE] < 0.32 || g[Geology.VOLC] >= 0.27) return null;
                double[] rg = Relief.geology(x0 + 160, z0 + 160);
                if (rg[7] >= 2.2 || rg[8] < 0.60) return null;
                double[] dc = DeepCavernsPlanner.findDryKarstCaveNear(seed, x0, z0, x0 + 319, z0 + 319, -64);
                if (dc == null || dc.length < 3) return null;
                return confirmVisibleLandform(code, (int) Math.round(dc[0]), (int) Math.round(dc[2]), startX, startZ);
            });
        }
        if ("karst_resurgence".equals(code)) {
            return spiralCellGrid(startX, startZ, 512, maxRadius, 6_000, deadlineNs, abortCheck, (cx, cz) -> {
                int x0 = cx * 512, z0 = cz * 512;
                if (Relief.macroHeightApprox(x0 + 256, z0 + 256) <= 63.0) return null;
                if (Geology.at(x0 + 256, z0 + 256)[Geology.CARBONATE] < 0.08
                        && Geology.at(x0 + 64, z0 + 64)[Geology.CARBONATE] < 0.15
                        && Geology.at(x0 + 448, z0 + 448)[Geology.CARBONATE] < 0.15) {
                    return null;
                }
                List<double[]> creekHws = Drainage.karstHeadwatersNear(x0, z0, x0 + 512, z0 + 512, 0.0);
                for (double[] hw : creekHws) {
                    if ((int) Math.round(hw[5]) != Drainage.HEAD_KARST_CAVE) continue;
                    LocateResult hit = confirmVisibleLandform(code, (int) Math.round(hw[0]), (int) Math.round(hw[1]), startX, startZ);
                    if (hit != null) return hit;
                }
                List<double[]> riverHws = MacroHydro.karstRiverHeadwatersNear(x0, z0, x0 + 512, z0 + 512, 0.0);
                for (double[] hw : riverHws) {
                    LocateResult hit = confirmVisibleLandform(code, (int) Math.round(hw[0]), (int) Math.round(hw[1]), startX, startZ);
                    if (hit != null) return hit;
                }
                return null;
            });
        }
        if ("karst_conduit".equals(code)) {
            return spiralCellGrid(startX, startZ, 512, maxRadius, 6_000, deadlineNs, abortCheck, (cx, cz) -> {
                int x0 = cx * 512, z0 = cz * 512;
                if (Relief.macroHeightApprox(x0 + 256, z0 + 256) <= 64.0) return null;
                if (Geology.at(x0 + 256, z0 + 256)[Geology.CARBONATE] < 0.22) return null;
                List<MacroHydro.KarstConduit> kc = MacroHydro.karstConduitsNear(x0, z0, x0 + 512, z0 + 512);
                if (kc.isEmpty()) return null;
                MacroHydro.KarstConduit first = kc.get(0);
                int mid = first.xs().length / 2;
                return confirmVisibleLandform(code, (int) Math.round(first.xs()[mid]), (int) Math.round(first.zs()[mid]), startX, startZ);
            });
        }
        return spiralSearch(startX, startZ, 64, maxRadius, 60_000, deadlineNs, abortCheck, (px, pz) -> {
            if (Relief.macroHeightApprox(px, pz) <= 64.0) return null;
            if (Geology.at(px, pz)[Geology.CARBONATE] < 0.22) return null;
            if ("karst_tarn".equals(code) && !MacroErosion.hasKarstTarnWithin(px, pz, 28.0)) return null;
            if ("karst_sinkhole".equals(code) && MacroErosion.karstSinkholeInfo(px, pz) == null) return null;
            return confirmVisibleLandform(code, px, pz, startX, startZ);
        });
    }

    private static LocateResult locateCoastalDynamicsLandform(String code, int startX, int startZ, int maxRadius,
                                                              long deadlineNs, BooleanSupplier abortCheck) {
        return spiralSearch(startX, startZ, 128, maxRadius, 60_000, deadlineNs, abortCheck, (px, pz) -> {
            double hm = MacroTerrain.heightMacro(px, pz);
            if (hm < 36.0 || hm > 105.0) return null;
            double[] cd = CoastalDynamics.info(px, pz);
            boolean hit = switch (code) {
                case "barrier_island" -> cd[1] >= 0.22 || CoastalDynamics.lagoonWeight(px, pz) >= 0.25;
                case "coastal_spit" -> cd[2] >= 0.22 || CoastalDynamics.volcanoLeeSpitWeight(px, pz) >= 0.25;
                case "sea_cliff" -> cd[0] >= 0.28 && Math.abs(cd[5]) <= 36.0;
                case "tidal_flat" -> cd[4] >= 0.28;
                default -> false;
            };
            if (hit) {
                LocateResult r = confirmVisibleLandform(code, px, pz, startX, startZ);
                if (r != null) return r;
            }
            if ("sea_cliff".equals(code) && cd[0] >= 0.28 && Math.abs(cd[5]) > 36.0 && Math.abs(cd[5]) < 140.0) {
                int cx = (int) Math.round(px - cd[5] * cd[6]);
                int cz = (int) Math.round(pz - cd[5] * cd[7]);
                return confirmVisibleLandform(code, cx, cz, startX, startZ);
            }
            return null;
        });
    }

    private static LocateResult locateGenericLandform(String code, int startX, int startZ, int maxRadius,
                                                      long deadlineNs, BooleanSupplier abortCheck) {
        int step = switch (code) {
            case "salt_playa", "great_marsh", "fjord", "river_delta", "hydrothermal_ridge",
                 "sand_erg", "hamada", "badlands", "tableland" -> 192;
            case "glacial_cirque", "glacial_piedmont", "alluvial_fan", "braided_river",
                 "karst_tower", "drowned_karst" -> 128;
            default -> 64;
        };
        return spiralSearch(startX, startZ, step, maxRadius, 60_000, deadlineNs, abortCheck, (px, pz) -> {
            boolean cand = switch (code) {
                case "salt_playa" -> MacroErosion.saltPlayaInfo(px, pz) != null;
                case "glacial_cirque" -> MacroTerrain.heightMacro(px, pz) > 100.0 && MacroErosion.glacialCirqueInfo(px, pz) != null;
                case "glacial_piedmont" -> MacroTerrain.heightMacro(px, pz) > 63.0 && MacroErosion.glacialPiedmontInfo(px, pz) != null;
                case "piedmont_spring" -> MacroTerrain.heightMacro(px, pz) > 63.0 && MacroErosion.piedmontSpringInfo(px, pz) != null;
                case "oxbow_lake" -> MacroTerrain.heightMacro(px, pz) > 62.0 && MacroErosion.oxbowBiomeHint(px, pz) != 0;
                case "great_marsh" -> MacroTerrain.heightMacro(px, pz) > 60.0 && MacroErosion.greatMarshInfo(px, pz) != null;
                case "drowned_karst" -> {
                    double hm = MacroTerrain.heightMacro(px, pz);
                    yield hm > 54.0 && hm < 110.0 && Relief.karstLandformInfo(px, pz, hm)[1] >= 0.20;
                }
                case "karst_tower" -> {
                    double hm = MacroTerrain.heightMacro(px, pz);
                    yield hm > 66.0 && hm < 150.0 && Relief.karstLandformInfo(px, pz, hm)[0] >= 0.22;
                }
                case "alluvial_fan" -> MacroTerrain.heightMacro(px, pz) > 63.0 && MacroErosion.alluvialFanInfo(px, pz) != null;
                case "lacustrine_delta" -> MacroTerrain.heightMacro(px, pz) > 63.0 && MacroErosion.lacustrineDeltaInfo(px, pz) != null;
                case "river_delta" -> {
                    double hm = MacroTerrain.heightMacro(px, pz);
                    yield hm >= 52.0 && hm <= 76.0 && MacroErosion.deltaU(px, pz) <= 1.05;
                }
                case "braided_river" -> MacroTerrain.heightMacro(px, pz) > 68.0 && MacroHydro.braidWeightAt(px, pz) >= 0.30;
                case "fjord" -> MacroHydro.fjordWeight(px, pz) >= 0.35;
                case "hydrothermal_ridge" -> {
                    double[] tg = MacroTerrain.geologyMacro(px, pz);
                    yield (int) Math.round(tg[8]) == 2 && tg[7] <= 180.0 && MacroTerrain.heightMacro(px, pz) < 42.0;
                }
                case "pingo" -> {
                    double hm = MacroTerrain.heightMacro(px, pz);
                    yield hm > 63.0 && hm < 135.0 && MacroClimate.temperatureAtHeight(px, pz, hm) < -2.0
                        && Relief.pingoCoreInfo(px, pz) != null;
                }
                case "tableland" -> Relief.macroHeightApprox(px, pz) > 68.0 && Relief.tablelandGate(px, pz) >= 0.25;
                case "badlands" -> Relief.macroHeightApprox(px, pz) > 68.0 && Relief.badlands(px, pz) >= 0.35;
                case "sand_erg" -> Relief.aridErgFactor(px, pz) >= 0.5;
                case "hamada" -> {
                    double e = Relief.aridErgFactor(px, pz);
                    yield e >= 0.0 && e < 0.5;
                }
                default -> false;
            };
            return cand ? confirmVisibleLandform(code, px, pz, startX, startZ) : null;
        });
    }

    private static double oceanSiteHash01(long seed, int a, int b, long salt) {
        long h = (seed ^ salt) * 0x9E3779B97F4A7C15L ^ (a * 0xBF58476D1CE4E5B9L) ^ (b * 0x94D049BB133111EBL);
        h ^= h >>> 30;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }
}
