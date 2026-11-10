package com.wegener.worldgen;

import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;

/**
 * 0080h：河湖灌水的水顶（游戏放方块与离线探针同源）。
 *
 * <p><b>方块口径</b>（与底盘一致）：最终密度 {@code wegener:macro_height} 不插值、逐方块求值，
 * 方块 (x,y,z) 实心 ⇔ {@code y < MacroErosion.finalHeight(x,z)}；本列首个空气格 = ⌈h⌉。
 * 灌水从水顶 ⌊水位⌋ 向下填空气直到实心（{@code WegenerChunkGenerator.buildSurface}）。</p>
 *
 * <p><b>不许悬空水</b>不在这里预测，而在装饰阶段按四邻区块的真实方块修（{@code WegenerChunkGenerator.raiseBanks}：
 * 托底、跌水坎、垫岸）。原因：水文粗格状态有记忆（湖泛洪会改写已定格），不同区块不同时刻算同一列的水顶可差 1–2 格，
 * 按本函数预测去垫邻区块的岸会垫低 → 溢流（实测 268→24 列后卡住，改读真实方块后 0）。</p>
 */
public final class WaterFill {
    private WaterFill() {}

    /** 无水。 */
    public static final int NONE = Integer.MIN_VALUE;
    static final int SEA = 63;

    /** 本列河湖水的水顶 y（含），无水 {@link #NONE}。海（&lt;63）由底盘默认流体填充，不在此列。 */
    public static int top(int x, int z) {
        // 0080k：与地形同取样点（方块角 (x,z)——密度函数用 blockX/blockZ）。原取块心 (x+0.5, z+0.5)：槽边的列地形按角点已刻到
        // 水面下、块心却落在槽外不给水 → 水边一圈"低于水面的干坑"，装饰阶段再把它填到水面高 → 岸边全是与水面齐平的干列
        int[] cf = MacroErosion.craterFluid(x, z);   // 0082 死火山火山口湖（岩浆湖见 lavaTop）
        if (cf != null) return cf[1] == 0 ? cf[0] : NONE;
        double wl = MacroHydro.waterLevel(x, z);
        if (Double.isNaN(wl)) wl = MacroErosion.pondWater(x, z);    // 0080p 小湖（湖内小溪并入湖面）
        if (Double.isNaN(wl)) wl = MacroErosion.creekWater(x, z);   // 0080j 小溪
        if (Double.isNaN(wl)) wl = MacroErosion.oxbowWater(x, z);   // 0106 牛轭湖
        // 0066：有限性守卫（NaN/±∞ 不灌水）
        if (!Double.isFinite(wl) || wl < SEA) return NONE;
        // 0080m：最高水块 = ⌈水位⌉ − 1（水面 wl 处于该块顶面或其下）。原取 ⌊水位⌋，水位恰为整数时高一格——
        // 入海段水位钳在 63.0，河水顶在 y=63、海水顶在 y=62 → 装饰阶段把海边一列填成坝，河口与海被一格土隔开
        int t = (int) Math.ceil(wl) - 1;
        if (t < SEA) return NONE;   // 水面就在海平面：海水本身（底盘默认流体）已经填满
        return t >= airFrom(x, z) ? t : NONE;
    }

    /** 0082 本列活火山火山口岩浆顶 y（含），无 {@link #NONE}。 */
    public static int lavaTop(int x, int z) {
        int[] cf = MacroErosion.craterFluid(x, z);
        return cf != null && cf[1] == 1 ? cf[0] : NONE;
    }

    /** 本列首个空气格的 y（= 实心顶 + 1）。 */
    public static int airFrom(int x, int z) {
        return (int) Math.ceil(MacroErosion.finalHeight(x, z));
    }
}
