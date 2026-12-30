package com.wegener.client;

import com.wegener.WegenerConfig;
import com.wegener.climate.MacroClimate;
import com.wegener.climate.WegenerSeasonColors;
import com.wegener.climate.WegenerSeasonMath;
import com.wegener.season.WegenerSeasonState;
import com.wegener.worldgen.WegenerClimateSync;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.FoliageColor;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FogType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Vector3f;

/**
 * 魏格纳四季客户端视觉模块（纯客户端加载，零自定义贴图/粒子注册，100% 兼容纯原版直连协议）：
 * <ul>
 *   <li>树叶方块季相着色（白桦金黄、橡/深色橡琥珀锈红、云杉/红杉常绿微调、金合欢旱雨季枯绿），仅半节气步进刷新区块色；</li>
 *   <li>冬季低温覆雪区克制寒雾（平滑 EMA 过渡、随日照亮度衰减不夜发光），柔化与静态 Distant Horizons 远景的视距交界；</li>
 *   <li>温带落叶林秋季降温段周身轻量飘叶微粒子（原版 {@link DustParticleOptions}，受盛行风轻吹）。</li>
 * </ul>
 */
public final class WegenerSeasonClient {
    private WegenerSeasonClient() {}

    private static final DustParticleOptions LEAF_GOLD = new DustParticleOptions(new Vector3f(0.92f, 0.74f, 0.19f), 0.75f);
    private static final DustParticleOptions LEAF_AMBER = new DustParticleOptions(new Vector3f(0.82f, 0.44f, 0.15f), 0.78f);
    private static final DustParticleOptions LEAF_RUST = new DustParticleOptions(new Vector3f(0.71f, 0.27f, 0.14f), 0.75f);

    private static volatile int lastRenderedHalfTerm = -1;
    private static volatile boolean lastTintEnabled = true;
    private static float smoothedWinterFog = 0.0f;
    private static int leafTickCounter = 0;

    private static final BlockPos.MutableBlockPos LEAF_POS = new BlockPos.MutableBlockPos();
    private static final double[] PHENO_SCRATCH = new double[5];
    private static final double[] INST_SCRATCH = new double[6];

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener(WegenerSeasonClient::onRegisterBlockColors);
        NeoForge.EVENT_BUS.addListener(WegenerSeasonClient::onClientTickPost);
        NeoForge.EVENT_BUS.addListener(WegenerSeasonClient::onRenderFog);
        NeoForge.EVENT_BUS.addListener(WegenerSeasonClient::onComputeFogColor);
        WegenerClimateSync.setClientSeasonRefreshHandler(WegenerSeasonClient::onSeasonSynced);
    }

    public static void resetClientVisuals() {
        lastRenderedHalfTerm = -1;
        smoothedWinterFog = 0.0f;
        leafTickCounter = 0;
    }

    private static boolean isTintActive() {
        return WegenerConfig.seasonalFoliageTint()
            && WegenerSeasonState.isClientActive()
            && WegenerClimateSync.isClientClimateReady();
    }

    private static void onRegisterBlockColors(RegisterColorHandlersEvent.Block event) {
        event.register((state, level, pos, tintIndex) -> {
            int base = FoliageColor.getBirchColor();
            if (pos == null || !isTintActive()) return base;
            return WegenerSeasonColors.tintBirchLeaves(
                base, pos.getX(), pos.getY(), pos.getZ(), WegenerSeasonState.clientNorthYearFrac());
        }, Blocks.BIRCH_LEAVES);

        event.register((state, level, pos, tintIndex) -> {
            int base = FoliageColor.getEvergreenColor();
            if (pos == null || !isTintActive()) return base;
            return WegenerSeasonColors.tintEvergreenLeaves(
                base, pos.getX(), pos.getY(), pos.getZ(), WegenerSeasonState.clientNorthYearFrac());
        }, Blocks.SPRUCE_LEAVES);

        event.register((state, level, pos, tintIndex) -> {
            int base = (level != null && pos != null)
                ? BiomeColors.getAverageFoliageColor(level, pos)
                : FoliageColor.getDefaultColor();
            if (pos == null || !isTintActive()) return base;
            return WegenerSeasonColors.tintDeciduousLeaves(
                base, pos.getX(), pos.getY(), pos.getZ(), WegenerSeasonState.clientNorthYearFrac(), false);
        }, Blocks.OAK_LEAVES);

        event.register((state, level, pos, tintIndex) -> {
            int base = (level != null && pos != null)
                ? BiomeColors.getAverageFoliageColor(level, pos)
                : FoliageColor.getDefaultColor();
            if (pos == null || !isTintActive()) return base;
            return WegenerSeasonColors.tintDeciduousLeaves(
                base, pos.getX(), pos.getY(), pos.getZ(), WegenerSeasonState.clientNorthYearFrac(), true);
        }, Blocks.DARK_OAK_LEAVES);

        event.register((state, level, pos, tintIndex) -> {
            int base = (level != null && pos != null)
                ? BiomeColors.getAverageFoliageColor(level, pos)
                : FoliageColor.getDefaultColor();
            if (pos == null || !isTintActive()) return base;
            return WegenerSeasonColors.tintSavannaLeaves(
                base, pos.getX(), pos.getY(), pos.getZ(), WegenerSeasonState.clientNorthYearFrac());
        }, Blocks.ACACIA_LEAVES);
    }

    private static void onSeasonSynced(boolean forceRefresh) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.levelRenderer == null) return;
        int curStep = WegenerSeasonState.isClientActive()
            ? WegenerSeasonMath.halfSolarTermStep(WegenerSeasonState.clientNorthYearFrac())
            : -2;
        if (forceRefresh || curStep != lastRenderedHalfTerm) {
            lastRenderedHalfTerm = curStep;
            mc.levelRenderer.allChanged();
        }
    }

    private static void onClientTickPost(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.isPaused() || mc.level == null || mc.player == null) return;
        boolean tintCfg = WegenerConfig.seasonalFoliageTint();
        if (tintCfg != lastTintEnabled) {
            lastTintEnabled = tintCfg;
            if (mc.levelRenderer != null) mc.levelRenderer.allChanged();
        }
        if (!WegenerSeasonState.isClientActive() || !WegenerClimateSync.isClientClimateReady()
                || !Level.OVERWORLD.equals(mc.level.dimension())) {
            smoothedWinterFog *= 0.90f;
            return;
        }

        // 平滑更新冬季寒雾权重（每 tick EMA，防止进出洞穴/爬坡时雾效突变）
        double px = mc.player.getX(), py = mc.player.getY(), pz = mc.player.getZ();
        double northFrac = WegenerSeasonState.clientNorthYearFrac();
        if (WegenerConfig.seasonalWinterFog()) {
            MacroClimate.instantClimateAt(px, pz, py + 1.0, northFrac, INST_SCRATCH);
            float target = (float) WegenerSeasonColors.winterFogTargetWeight(INST_SCRATCH[0], py);
            if (!mc.level.canSeeSky(mc.player.blockPosition().above())) {
                target *= 0.15f;
            }
            smoothedWinterFog += (target - smoothedWinterFog) * 0.04f;
        } else {
            smoothedWinterFog *= 0.85f;
        }

        // 温带落叶林秋季降温段轻量飘叶微粒子
        if (!WegenerConfig.seasonalLeafParticles() || (++leafTickCounter % 3) != 0) return;
        if (!WegenerSeasonColors.samplePhenologyAt(px, py + 2.0, pz, northFrac, PHENO_SCRATCH)) return;
        double autumnW = PHENO_SCRATCH[WegenerSeasonColors.IDX_AUTUMN];
        if (autumnW < 0.35) return;

        RandomSource rng = mc.level.random;
        double[] wind = MacroClimate.windUpwindPublic(pz);
        double wxVel = -wind[0] * 0.022;
        double wzVel = -wind[1] * 0.022;
        int baseX = mc.player.blockPosition().getX();
        int baseY = mc.player.blockPosition().getY();
        int baseZ = mc.player.blockPosition().getZ();
        int spawned = 0;
        for (int i = 0; i < 6 && spawned < 2; i++) {
            int sx = baseX + rng.nextInt(25) - 12;
            int sy = baseY + 1 + rng.nextInt(10);
            int sz = baseZ + rng.nextInt(25) - 12;
            LEAF_POS.set(sx, sy, sz);
            if (!mc.level.isLoaded(LEAF_POS)) continue;
            BlockState st = mc.level.getBlockState(LEAF_POS);
            DustParticleOptions opt;
            if (st.is(Blocks.BIRCH_LEAVES)) {
                opt = LEAF_GOLD;
            } else if (st.is(Blocks.OAK_LEAVES)) {
                opt = rng.nextBoolean() ? LEAF_AMBER : LEAF_GOLD;
            } else if (st.is(Blocks.DARK_OAK_LEAVES)) {
                opt = LEAF_RUST;
            } else {
                continue;
            }
            if (!mc.level.getBlockState(LEAF_POS.set(sx, sy - 1, sz)).isAir()) continue;
            if (rng.nextDouble() > 0.35 + 0.55 * autumnW) continue;
            mc.level.addParticle(
                opt,
                sx + rng.nextDouble(),
                sy - 0.05,
                sz + rng.nextDouble(),
                wxVel + (rng.nextDouble() - 0.5) * 0.015,
                -0.022 - rng.nextDouble() * 0.012,
                wzVel + (rng.nextDouble() - 0.5) * 0.015
            );
            spawned++;
        }
    }

    private static void onRenderFog(ViewportEvent.RenderFog event) {
        if (smoothedWinterFog <= 0.015f || !WegenerConfig.seasonalWinterFog()) return;
        if (event.getType() != FogType.NONE || event.getMode() != FogRenderer.FogMode.FOG_TERRAIN) return;
        float w = smoothedWinterFog;
        event.scaleFarPlaneDistance(1.0f - 0.22f * w);
        event.scaleNearPlaneDistance(1.0f - 0.16f * w);
        event.setCanceled(true);
    }

    private static void onComputeFogColor(ViewportEvent.ComputeFogColor event) {
        if (smoothedWinterFog <= 0.015f || !WegenerConfig.seasonalWinterFog()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !Level.OVERWORLD.equals(mc.level.dimension())) return;
        // 严格按昼夜日照亮度缩放寒雾色调，保证严冬黑夜不会发白
        float dayBright = Math.max(0.08f, 1.0f - mc.level.getSkyDarken() / 11.0f);
        float blend = 0.18f * smoothedWinterFog;
        float tr = 0.84f * dayBright;
        float tg = 0.89f * dayBright;
        float tb = 0.94f * dayBright;
        event.setRed(event.getRed() + (tr - event.getRed()) * blend);
        event.setGreen(event.getGreen() + (tg - event.getGreen()) * blend);
        event.setBlue(event.getBlue() + (tb - event.getBlue()) * blend);
    }
}
