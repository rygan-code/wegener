package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 热带热点链达尔文珊瑚环礁（Atoll）：
 * 当海洋热点火山链随板块漂移下沉（{@code j >= 1} 且暖海 {@code T >= 19.5 °C}、中心沉降至 {@code y ∈ [22, 67.5]}）时，
 * 在外缘环带塑形为环状礁盘（含 1–3 个通海深水道与迎风侧出水白沙礁岛 Motu）并围出浅碧色中央潟湖。
 */
public final class CoralAtolls {
    private CoralAtolls() {}

    private static final int CACHE_MAX = 24_000;
    private static final Object REJECT = new Object();

    private static final class State {
        final long seed;
        final ConcurrentHashMap<Long, Object> atolls = new ConcurrentHashMap<>();
        State(long seed) { this.seed = seed; }
    }

    private static volatile State STATE = new State(0L);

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
        STATE = new State(s);
    }

    static void clearState() {
        STATE = new State(0L);
    }

    /** 在连续侵蚀面 {@code h} 上叠加热带下沉热点环礁/堡礁塑形（过渡宽度 ≥14 格，多环礁重叠时平滑混合，绝不造陡墙）。 */
    static double apply(double x, double z, double h) {
        if (h >= 92.0) return h;
        State st = STATE;
        double wSum = 0.0, twSum = 0.0, oneMinus = 1.0;
        for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
            if (vo[5] <= 0.5 || (vo.length > 7 && vo[7] != 0.0) || vo[4] < 1.0) continue;
            double d = Math.hypot(x - vo[0], z - vo[1]);
            double rRing = Math.max(46.0, Math.min(140.0, 0.32 * vo[2]));
            double wRing = Math.max(14.0, Math.min(26.0, 0.11 * vo[2]));
            double maxReach = (rRing + wRing + 24.0) * 1.40;
            if (d > maxReach) continue;
            Atoll a = getOrEval(st, vo);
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
        State st = STATE;
        double fade = 1.0;
        for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
            if (vo[5] <= 0.5 || (vo.length > 7 && vo[7] != 0.0) || vo[4] < 1.0) continue;
            double d = Math.hypot(x - vo[0], z - vo[1]);
            double rRing = Math.max(46.0, Math.min(140.0, 0.32 * vo[2]));
            double wRing = Math.max(14.0, Math.min(26.0, 0.11 * vo[2]));
            double maxReach = (rRing + wRing + 42.0) * 1.40;
            if (d > maxReach) continue;
            Atoll a = getOrEval(st, vo);
            if (a == null) continue;
            double dx = x - a.vcx, dz = z - a.vcz;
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
        State st = STATE;
        Eval best = null;
        for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
            if (vo[5] <= 0.5 || (vo.length > 7 && vo[7] != 0.0) || vo[4] < 1.0) continue;
            double d = Math.hypot(x - vo[0], z - vo[1]);
            double rRing = Math.max(46.0, Math.min(140.0, 0.32 * vo[2]));
            double wRing = Math.max(14.0, Math.min(26.0, 0.11 * vo[2]));
            double maxReach = (rRing + wRing + 24.0) * 1.40;
            if (d > maxReach) continue;
            Atoll a = getOrEval(st, vo);
            if (a == null) continue;
            Eval e = evaluateAt(a, st.seed, x, z);
            if (e != null && e.zoneKind != 0 && (best == null || e.rNorm < best.rNorm)) {
                best = e;
            }
        }
        if (best == null) return null;
        return new double[] {best.zoneKind, best.rimWeight, best.rNorm};
    }

    private record Eval(int zoneKind, double rimWeight, double rNorm, double targetY, double blend) {}

    private static Eval evaluateAt(Atoll a, long seed, double x, double z) {
        double dx = x - a.vcx, dz = z - a.vcz;
        double d = Math.hypot(dx, dz);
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

    private static Atoll getOrEval(State st, double[] vo) {
        long vk = MacroTerrain.volcanoKey(vo);
        int j = (int) vo[4];
        long key = HashKeys.of((int) (vk ^ (vk >>> 32)), j * 131 + (int) Math.round(vo[0]));
        Object cached = st.atolls.get(key);
        if (cached == null) {
            Atoll a = validate(st.seed, vk, j, vo);
            cached = a == null ? REJECT : a;
            if (st.atolls.size() > CACHE_MAX) st.atolls.clear();
            Object prev = st.atolls.putIfAbsent(key, cached);
            if (prev != null) cached = prev;
        }
        return cached == REJECT ? null : (Atoll) cached;
    }

    private static Atoll validate(long seed, long vk, int j, double[] vo) {
        double vcx = vo[0], vcz = vo[1];
        double seaT = MacroClimate.temperatureAtHeight(vcx, vcz, 63.0);
        if (seaT < 19.5) return null;
        double hCenter = MacroTerrain.height(vcx, vcz);
        if (hCenter < 22.0 || hCenter > 84.0) return null;
        // 避免活火山覆盖环礁/堡礁，并排除高浑浊大河泥沙羽流窒息区
        if (MacroTerrain.inActiveVolcanoCore(vcx, vcz, 80.0)) return null;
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
        if (Math.hypot(wx, wz) < 1e-4) {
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
