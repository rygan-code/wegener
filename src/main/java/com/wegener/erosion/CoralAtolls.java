package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;

/**
 * 热带热点链达尔文珊瑚环礁（Atoll）：
 * 当海洋热点火山链随板块漂移下沉（{@code j >= 1} 且暖海 {@code T >= 19.5 °C}、中心沉降至 {@code y ∈ [22, 67.5]}）时，
 * 在外缘环带塑形为环状礁盘（含 1–3 个通海深水道与迎风侧出水白沙礁岛 Motu）并围出浅碧色中央潟湖。
 * 候选火山扫描与平顶海山热沉降分型已统一由 {@link OceanSeamountRegistry} 承接。
 */
public final class CoralAtolls {
    private CoralAtolls() {}

    static final class Atoll {
        final double vcx, vcz, baseR, rRing, wRing, lagoonY;
        final long vkey;
        final int j;
        final double[] chAng, chHalf;
        final double motuBiasAng;
        final boolean isBarrier;
        final double hCenter, rIsland;

        Atoll(double vcx, double vcz, double baseR, double rRing, double wRing, double lagoonY,
              long vkey, int j, double[] chAng, double[] chHalf, double motuBiasAng,
              boolean isBarrier, double hCenter, double rIsland) {
            this.vcx = vcx;
            this.vcz = vcz;
            this.baseR = baseR;
            this.rRing = rRing;
            this.wRing = wRing;
            this.lagoonY = lagoonY;
            this.vkey = vkey;
            this.j = j;
            this.chAng = chAng;
            this.chHalf = chHalf;
            this.motuBiasAng = motuBiasAng;
            this.isBarrier = isBarrier;
            this.hCenter = hCenter;
            this.rIsland = rIsland;
        }
    }

    static void bindSeed(long s) {
        OceanSeamountRegistry.bindSeedReset(s);
    }

    static void clearState() {
        OceanSeamountRegistry.clearState();
    }

    /** 在连续侵蚀面 {@code h} 上叠加热带下沉热点环礁/堡礁塑形（过渡宽度 ≥14 格，多环礁重叠时平滑混合，绝不造陡墙）。 */
    static double apply(double x, double z, double h) {
        if (h >= 92.0) return h;
        OceanSeamountRegistry.State st = OceanSeamountRegistry.state();
        OceanSeamountRegistry.Candidate[] cands = OceanSeamountRegistry.candidatesAt(st, x, z);
        if (cands.length == 0) return h;
        double wSum = 0.0, twSum = 0.0, oneMinus = 1.0;
        for (OceanSeamountRegistry.Candidate c : cands) {
            double dx = x - c.vcx, dz = z - c.vcz;
            if (dx * dx + dz * dz > c.atollReach * c.atollReach) continue;
            Atoll a = OceanSeamountRegistry.getOrEval(st, c).atoll;
            if (a == null) continue;
            Eval e = evaluateAt(a, st.seed, x, z);
            if (e == null || e.blend <= 0.0) continue;
            wSum += e.blend;
            twSum += e.blend * e.targetY;
            oneMinus *= (1.0 - e.blend);
        }
        if (wSum <= 0.0) return h;
        double hFade = 1.0 - sstep(78.0, 92.0, h);
        double totalBlend = (1.0 - oneMinus) * hFade;
        double targetY = twSum / wSum;
        return h + (targetY - h) * totalBlend;
    }

    /** 珊瑚环礁掩膜（所有重叠环礁内部与外缘 18 格以内平滑渐隐到 0，供海岸动力学让位）。 */
    static double atollFade(double x, double z) {
        OceanSeamountRegistry.State st = OceanSeamountRegistry.state();
        OceanSeamountRegistry.Candidate[] cands = OceanSeamountRegistry.candidatesAt(st, x, z);
        if (cands.length == 0) return 1.0;
        double fade = 1.0;
        for (OceanSeamountRegistry.Candidate c : cands) {
            double dx = x - c.vcx, dz = z - c.vcz;
            double d2 = dx * dx + dz * dz;
            if (d2 > c.atollFadeReach * c.atollFadeReach) continue;
            Atoll a = OceanSeamountRegistry.getOrEval(st, c).atoll;
            if (a == null) continue;
            double d = Math.sqrt(d2);
            double ang = Math.atan2(dz, dx);
            double shp = MacroTerrain.craterShape(a.vkey, a.j, ang);
            double rEff = d / shp;
            double rOuter = a.rRing + a.wRing + 22.0;
            fade *= sstep(rOuter - 6.0, rOuter + 18.0, rEff);
        }
        return fade;
    }

    /**
     * 查询 {@code (x, z)} 处环礁分带信息：
     * {@code {zoneKind (1=出水礁岛Motu, 2=水下珊瑚礁盘, 3=中央潟湖, 4=通海深水道), rimWeight, rNorm}}；非环礁返回 {@code null}。
     */
    public static double[] infoAt(double x, double z) {
        OceanSeamountRegistry.State st = OceanSeamountRegistry.state();
        OceanSeamountRegistry.Candidate[] cands = OceanSeamountRegistry.candidatesAt(st, x, z);
        if (cands.length == 0) return null;
        Eval best = null;
        for (OceanSeamountRegistry.Candidate c : cands) {
            double dx = x - c.vcx, dz = z - c.vcz;
            if (dx * dx + dz * dz > c.atollReach * c.atollReach) continue;
            Atoll a = OceanSeamountRegistry.getOrEval(st, c).atoll;
            if (a == null) continue;
            Eval e = evaluateAt(a, st.seed, x, z);
            if (e != null && e.zoneKind != 0 && (best == null || e.rNorm < best.rNorm)) {
                best = e;
            }
        }
        if (best == null) return null;
        return new double[] {best.zoneKind, best.rimWeight, best.rNorm};
    }

    static boolean hasActiveZoneAt(Atoll a, long seed, double x, double z) {
        Eval e = evaluateAt(a, seed, x, z);
        return e != null && e.zoneKind != 0;
    }

    private record Eval(int zoneKind, double rimWeight, double rNorm, double targetY, double blend) {}

    private static Eval evaluateAt(Atoll a, long seed, double x, double z) {
        double dx = x - a.vcx, dz = z - a.vcz;
        double d = Math.sqrt(dx * dx + dz * dz);
        double ang = Math.atan2(dz, dx);
        double shp = MacroTerrain.craterShape(a.vkey, a.j, ang);
        double rEff = d / shp;
        double rOuter = a.rRing + a.wRing + 22.0;
        if (rEff >= rOuter) return null;

        double wOuter = 1.0 - sstep(a.rRing + a.wRing, rOuter, rEff);
        double dRim = Math.abs(rEff - a.rRing);
        double rimProfile = 1.0 - sstep(0.20 * a.wRing, a.wRing + 6.0, dRim);

        double chCut = 0.0;
        for (int i = 0; i < a.chAng.length; i++) {
            double dTh = Math.abs(Math.atan2(Math.sin(ang - a.chAng[i]), Math.cos(ang - a.chAng[i])));
            double cw = 1.0 - sstep(0.50 * a.chHalf[i], 1.25 * a.chHalf[i], dTh);
            if (cw > chCut) chCut = cw;
        }

        double motuNoise = 0.5 + 0.5 * Relief.fbmPublic(seed ^ 0xA7011L, x, z, 42.0, 2, 0.5);
        double windBias = 0.5 + 0.5 * Math.cos(ang - a.motuBiasAng);
        double motuScore = 0.65 * motuNoise + 0.35 * windBias;
        double islandLift = (1.0 - chCut) * sstep(0.56, 0.80, motuScore) * sstep(0.55, 0.92, rimProfile);
        double reefRimY = 61.3 + 0.8 * (motuScore - 0.5) + 2.6 * islandLift;
        double channelY = 54.0 + 0.6 * motuNoise;
        double rimY = reefRimY + (channelY - reefRimY) * chCut;

        double lagoonEnd = a.rRing - 0.35 * a.wRing;
        double wLagoon = 1.0 - sstep(lagoonEnd - 12.0, a.rRing, rEff);
        double targetY;
        double blend;
        if (rEff <= a.rRing) {
            double mixRim = rimProfile * (1.0 - wLagoon * 0.85);
            targetY = a.lagoonY + (rimY - a.lagoonY) * mixRim;
            if (a.isBarrier) {
                double fadeEnd = Math.min(lagoonEnd - 2.0, a.rIsland + 18.0);
                double fadeStart = Math.min(fadeEnd - 6.0, a.rIsland * 0.80);
                blend = sstep(fadeStart, fadeEnd, rEff);
            } else {
                blend = 1.0;
            }
        } else {
            targetY = rimY;
            blend = wOuter * Math.max(rimProfile, 0.65 * (1.0 - sstep(a.rRing, a.rRing + a.wRing, rEff)));
        }

        int zoneKind = 0;
        double rNorm = rEff / a.rRing;
        if (a.isBarrier && rEff < a.rIsland * 1.02) {
            zoneKind = 0;   // 堡礁阶段保留中央火山岛原生表层
        } else if (rEff < a.rRing - 0.78 * a.wRing) {
            zoneKind = 3;   // 中央潟湖 / 堡礁潟湖
        } else if (dRim <= a.wRing + 2.0) {
            if (chCut >= 0.45) {
                zoneKind = 4;   // 通海水道
            } else if (islandLift >= 0.32 && targetY >= 62.9) {
                zoneKind = 1;   // 出水白沙礁岛 Motu
            } else {
                zoneKind = 2;   // 水下珊瑚礁盘
            }
        } else if (rEff < a.rRing + a.wRing + 10.0 && chCut < 0.45) {
            zoneKind = 2;
        }
        return new Eval(zoneKind, rimProfile, rNorm, targetY, Math.max(0.0, Math.min(1.0, blend)));
    }

    /** 供 {@link OceanSeamountRegistry} 统一调用的环礁/堡礁阶段校验（已预验 hCenter ∈ [22, 84] 与非活火山核心）。 */
    static Atoll validateAtoll(long seed, long vk, int j, double[] vo, double hCenter) {
        double vcx = vo[0], vcz = vo[1];
        double seaT = MacroClimate.temperatureAtHeight(vcx, vcz, 63.0);
        if (seaT < 19.5) return null;
        if (CoastalDynamics.sedimentPlumeWeight(vcx, vcz) >= 0.35) return null;

        double rRing = Math.max(46.0, Math.min(140.0, 0.32 * vo[2]));
        double wRing = Math.max(14.0, Math.min(26.0, 0.11 * vo[2]));
        boolean isBarrier = hCenter > 63.4;
        double rIsland = isBarrier ? rRing * Math.min(0.56, 0.26 + 0.30 * sstep(63.4, 80.0, hCenter)) : 0.0;
        int nCh = 1 + (int) Math.floor(3.0 * hash01(seed ^ vk, j, 1));
        double[] chAng = new double[nCh];
        double[] chHalf = new double[nCh];
        double baseAng = 2.0 * Math.PI * hash01(seed ^ vk, j, 2);
        for (int i = 0; i < nCh; i++) {
            chAng[i] = baseAng + (2.0 * Math.PI * i) / nCh + 0.45 * (hash01(seed ^ vk, j, 10 + i) - 0.5);
            chHalf[i] = 0.16 + 0.08 * hash01(seed ^ vk, j, 20 + i);
        }
        double[] uwS = MacroClimate.seasonalWindUpwind(vcx, vcz, true);
        double[] uwW = MacroClimate.seasonalWindUpwind(vcx, vcz, false);
        double wx = 0.5 * (uwS[0] + uwW[0]), wz = 0.5 * (uwS[1] + uwW[1]);
        if (wx * wx + wz * wz < 1e-8) {
            double[] wind = MacroClimate.windUpwindPublic(vcz);
            wx = wind[0]; wz = wind[1];
        }
        double motuBiasAng = Math.atan2(wz, wx);
        double lagoonY = 54.0 + 3.0 * hash01(seed ^ vk, j, 3);
        return new Atoll(vcx, vcz, vo[2], rRing, wRing, lagoonY, vk, j, chAng, chHalf, motuBiasAng,
            isBarrier, hCenter, rIsland);
    }

    private static double hash01(long s, int a, int b) {
        long h = s * 0x9E3779B97F4A7C15L ^ (a * 0xBF58476D1CE4E5B9L) ^ (b * 0x94D049BB133111EBL);
        h ^= h >>> 30;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    private static double sstep(double edge0, double edge1, double x) {
        double t = Math.max(0.0, Math.min(1.0, (x - edge0) / (edge1 - edge0)));
        return t * t * (3.0 - 2.0 * t);
    }
}
