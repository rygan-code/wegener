package com.wegener.worldgen;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 魏格纳表层与围岩方块分类谓词单一真相表：
 * 统一收拢原先分散于 {@code WegenerChunkGenerator}、{@code WegenerSurfaceFeatures}、
 * {@code WegenerFloraClusterer}、{@code CoastalCarver} 与 {@code BiomeMixin} 中的 9 组重复分类谓词。
 */
public final class SurfaceBlockPredicates {
    private SurfaceBlockPredicates() {}

    /** 判断方块是否属于 Wegener 地下构造围岩（供溶洞壁装饰、峭壁、矿化与表层融合判定共用）。 */
    public static boolean isHostRock(Block b) {
        return b == Blocks.STONE
            || b == Blocks.DEEPSLATE
            || b == Blocks.GRANITE
            || b == Blocks.DIORITE
            || b == Blocks.ANDESITE
            || b == Blocks.TUFF
            || b == Blocks.BASALT
            || b == Blocks.SMOOTH_BASALT
            || b == Blocks.BLACKSTONE
            || b == Blocks.CALCITE
            || b == Blocks.DRIPSTONE_BLOCK
            || b == Blocks.SANDSTONE
            || b == Blocks.RED_SANDSTONE
            || b == Blocks.TERRACOTTA
            || b == Blocks.LIGHT_GRAY_TERRACOTTA
            || b == Blocks.PACKED_MUD;
    }

    public static boolean isHostRock(BlockState st) {
        return isHostRock(st.getBlock());
    }

    /** 陡坡剥离/露岩可替换的松散表土（可选含雪块）。 */
    public static boolean isExposeSoil(Block b, boolean includeSnow) {
        if (b == Blocks.GRASS_BLOCK
            || b == Blocks.DIRT
            || b == Blocks.COARSE_DIRT
            || b == Blocks.PODZOL
            || b == Blocks.MYCELIUM
            || b == Blocks.MOSS_BLOCK
            || b == Blocks.SAND
            || b == Blocks.RED_SAND
            || b == Blocks.GRAVEL) {
            return true;
        }
        return includeSnow && b == Blocks.SNOW_BLOCK;
    }

    public static boolean isExposeSoil(BlockState st, boolean includeSnow) {
        return isExposeSoil(st.getBlock(), includeSnow);
    }

    /** 自然表层土壤/砂/砾/泥/黏土（供冲积扇、三角洲、源头及岸带地貌替换判定）。 */
    public static boolean isNaturalSoilOrSand(Block b) {
        return b == Blocks.GRASS_BLOCK
            || b == Blocks.DIRT
            || b == Blocks.COARSE_DIRT
            || b == Blocks.ROOTED_DIRT
            || b == Blocks.PODZOL
            || b == Blocks.SAND
            || b == Blocks.RED_SAND
            || b == Blocks.GRAVEL
            || b == Blocks.MUD
            || b == Blocks.CLAY
            || b == Blocks.MYCELIUM;
    }

    public static boolean isNaturalSoilOrSand(BlockState st) {
        return isNaturalSoilOrSand(st.getBlock());
    }

    /** 七色恶地条带陶瓦。 */
    public static boolean isBadlandsTerracotta(Block b) {
        return b == Blocks.TERRACOTTA
            || b == Blocks.ORANGE_TERRACOTTA
            || b == Blocks.YELLOW_TERRACOTTA
            || b == Blocks.BROWN_TERRACOTTA
            || b == Blocks.RED_TERRACOTTA
            || b == Blocks.WHITE_TERRACOTTA
            || b == Blocks.LIGHT_GRAY_TERRACOTTA;
    }

    public static boolean isBadlandsTerracotta(BlockState st) {
        return isBadlandsTerracotta(st.getBlock());
    }

    /** 恶地系表层块（红沙 + 七色陶瓦）。 */
    public static boolean isBadlandsBlock(Block b) {
        return b == Blocks.RED_SAND || isBadlandsTerracotta(b);
    }

    public static boolean isBadlandsBlock(BlockState st) {
        return isBadlandsBlock(st.getBlock());
    }

    /** 湖岸、终碛与山前泉可替换的表层基质。 */
    public static boolean isShoreReplaceable(Block b) {
        return isNaturalSoilOrSand(b) || isBadlandsBlock(b)
            || b == Blocks.STONE || b == Blocks.DEEPSLATE
            || b == Blocks.ANDESITE || b == Blocks.TUFF || b == Blocks.SANDSTONE;
    }

    public static boolean isShoreReplaceable(BlockState st) {
        return isShoreReplaceable(st.getBlock());
    }

    /** 桌山/方山/海蚀凹槽可替换表层与基岩（融合地下围岩后须覆盖全部 16 类宿主围岩）。 */
    public static boolean isTableReplaceable(Block b, boolean allowRock) {
        if (isExposeSoil(b, true)) return true;
        return allowRock && isHostRock(b);
    }

    public static boolean isTableReplaceable(BlockState st, boolean allowRock) {
        return isTableReplaceable(st.getBlock(), allowRock);
    }

    /** 高山冰雪覆盖层。 */
    public static boolean isAlpineSnowOrIce(Block b) {
        return b == Blocks.SNOW_BLOCK
            || b == Blocks.POWDER_SNOW
            || b == Blocks.PACKED_ICE
            || b == Blocks.ICE;
    }

    public static boolean isAlpineSnowOrIce(BlockState st) {
        return isAlpineSnowOrIce(st.getBlock());
    }

    /** 高山雪岩交错可重涂的顶面目标（冰雪 + 裸露山岩）。 */
    public static boolean isAlpineTopTarget(Block b) {
        return isAlpineSnowOrIce(b)
            || b == Blocks.STONE
            || b == Blocks.ANDESITE
            || b == Blocks.TUFF
            || b == Blocks.DEEPSLATE
            || b == Blocks.COBBLED_DEEPSLATE
            || b == Blocks.COBBLESTONE
            || b == Blocks.DIORITE
            || b == Blocks.CALCITE
            || b == Blocks.SMOOTH_BASALT
            || b == Blocks.BASALT
            || b == Blocks.BLACKSTONE;
    }

    public static boolean isAlpineTopTarget(BlockState st) {
        return isAlpineTopTarget(st.getBlock());
    }

    /** 高山/极地裸岩防二次铺雪拦截目标（供 {@code BiomeMixin} 与雪岩策略共用，覆盖 {@link SurfaceMaterialResolver#resolveCliffRock} 全部高山产出岩性）。 */
    public static boolean isAlpineExposedRock(Block b) {
        return b == Blocks.STONE
            || b == Blocks.ANDESITE
            || b == Blocks.TUFF
            || b == Blocks.DEEPSLATE
            || b == Blocks.COBBLED_DEEPSLATE
            || b == Blocks.COBBLESTONE
            || b == Blocks.DIORITE
            || b == Blocks.GRANITE
            || b == Blocks.SANDSTONE
            || b == Blocks.RED_SANDSTONE
            || b == Blocks.SMOOTH_BASALT
            || b == Blocks.BASALT
            || b == Blocks.BLACKSTONE
            || b == Blocks.CALCITE
            || b == Blocks.LIGHT_GRAY_TERRACOTTA;
    }

    public static boolean isAlpineExposedRock(BlockState st) {
        return isAlpineExposedRock(st.getBlock());
    }

    /** 荒漠/戈壁/恶地枯死灌木可附着地面。 */
    public static boolean isDeadBushGround(Block b) {
        return b == Blocks.SAND
            || b == Blocks.RED_SAND
            || b == Blocks.COARSE_DIRT
            || b == Blocks.DIRT
            || b == Blocks.PACKED_MUD
            || isBadlandsTerracotta(b);
    }

    public static boolean isDeadBushGround(BlockState st) {
        return isDeadBushGround(st.getBlock());
    }

    /** 海岸海蚀洞顶板易塌松散覆盖层（供 {@code CoastalCarver} 固结加固）。 */
    public static boolean isLooseCover(Block b) {
        return b == Blocks.SAND || b == Blocks.RED_SAND || b == Blocks.GRAVEL
            || b == Blocks.DIRT || b == Blocks.GRASS_BLOCK || b == Blocks.COARSE_DIRT;
    }

    public static boolean isLooseCover(BlockState st) {
        return isLooseCover(st.getBlock());
    }

    /** 风化剖面可解析的表土顶层（草/泥土/粗泥土/灰化土/缠根泥土）。 */
    public static boolean isSoilTop(Block b) {
        return b == Blocks.GRASS_BLOCK
            || b == Blocks.DIRT
            || b == Blocks.COARSE_DIRT
            || b == Blocks.PODZOL
            || b == Blocks.ROOTED_DIRT;
    }

    public static boolean isSoilTop(BlockState st) {
        return isSoilTop(st.getBlock());
    }
}
