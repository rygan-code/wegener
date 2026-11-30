package com.wegener.erosion;

import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;

/**
 * 无状态纯 Java 合法崖壁审计工具：
 * <p>识别构造断崖、起伏地貌陡崖（桌山/恶地/喀斯特/岛山）、温暖干旱深切峡谷壁、瀑布跌水坎、
 * 火山口/破火山口壁、海蚀崖、冰斗后壁与喀斯特封闭溶潭，供全图非崖壁坡度回归门禁判定豁免范围。</p>
 */
public final class SlopeLimiter {
    private SlopeLimiter() {}

    /** 前置（火山口/后效雕刻前）崖壁豁免权重 ∈ [0, 1]。 */
    static double inNoCraterCliffMask(double x, double z, double h) {
        double c = Relief.landformCliffMask(x, z, h);
        if (c >= 0.999) return 1.0;
        c = Math.max(c, Relief.tectonicCliffMask(x, z, h));
        if (c >= 0.999) return 1.0;
        c = Math.max(c, MacroHydro.canyonOrWaterfallMask(x, z, h));
        if (c >= 0.999) return 1.0;
        c = Math.max(c, MacroHydro.fjordGlacialWallMask(x, z, h));
        if (c >= 0.999) return 1.0;
        return Math.max(c, MacroTerrain.volcanoCliffMask(x, z));
    }

    /** 全流程终稿地形（含后置海蚀崖、火山口、冰斗后壁、岩溶天坑）崖壁豁免权重 ∈ [0, 1]（供回归审计用）。 */
    public static double anyCliffMask(double x, double z, double h) {
        double c = inNoCraterCliffMask(x, z, h);
        if (c >= 0.999) return 1.0;
        if (h < 185.0) {
            double[] cd = CoastalDynamics.info(x, z);
            if (cd[0] > 0.12) {
                double dEff = cd[5] - cd[10];
                if (dEff >= -28.0 && dEff <= 76.0) {
                    c = Math.max(c, MacroErosion.sstep(0.12, 0.35, cd[0]));
                    if (c >= 0.999) return 1.0;
                }
            }
        }
        if (h >= 122.0) {
            double[] ci = GlacialCirques.infoAt(x, z);
            if (ci != null && ci[0] >= 0.30 && ci[0] <= 1.30) {
                return 1.0;
            }
        }
        if (MacroErosion.crater(x, z) != null) {
            return 1.0;
        }
        if (h >= 64.0 && (KarstTarns.anyWithin(x, z, 28.0) || KarstTarns.sinkholeInfo(x, z) != null)) {
            return 1.0;
        }
        return c;
    }
}
