package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 阶段 2B：风浪—陆缘—岩性—泥沙驱动的完整海岸动力学地貌系统（纯 Java 确定性，零 Minecraft 类依赖）。
 *
 * <p>以 32 格粗格缓存计算波浪入射风浪能（上风 Fetch × 盛行风向 {@link MacroClimate#windUpwindPublic}）、
 * 岸线凹凸度、活动/被动陆缘与基岩抗蚀度及河流供沙量，耦合输出连续地貌权重并施加无台阶 C1 地形塑形：</p>
 * <ul>
 *   <li><b>侵蚀海岸</b>（高波能岬角/活动硬岩岸，全球开阔海岸 ~20–30%）：12–28 格水下海蚀平台（{@code y ≈ 60.5–62.0}）与 10–20+ 格陡海蚀崖；</li>
 *   <li><b>离岸障壁岛—潮汐水道—潟湖</b>（被动陆缘低斜浅陆架）：距岸 35–90 格砂砾堤岛 + 18–35 格周期性潮汐口 + 浅水潟湖；</li>
 *   <li><b>沙嘴（Spit）</b>与<b>海滩肩 + 背岸前沙丘脊</b>（{@code +2..5} 格平行沙丘脊）；</li>
 *   <li><b>隐蔽潮坪与盐沼（Tidal Mudflat）</b>（低波能温带海湾）：近海平面潮坪与弯曲潮沟。</li>
 * </ul>
 * <p>对三角洲（{@code deltaU}）、大河河口、冰川峡湾、珊瑚环礁、内陆洼地（{@code inlandSea}）及活跃火山沉积侧平滑让位，并在内陆/深海零开销早退。</p>
 */
public final class CoastalDynamics {
    private CoastalDynamics() {}

    static final double SEA = 63.0;
    private static final int CELL = 32;
    private static final int CACHE_MAX = 64_000;
    private static final double PLUME_MAX_LEN = 480.0;
    private static final double[] NO_COAST = new double[12];

    private static final class State {
        final long seed;
        final ConcurrentHashMap<Long, double[]> cells = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, java.util.List<double[]>> plumes = new ConcurrentHashMap<>();
        State(long seed) { this.seed = seed; }
    }

    private static volatile State STATE = new State(0L);

    public static void bindSeed(long seed) {
        STATE = new State(seed);
    }

    public static void clearState() {
        STATE = new State(0L);
    }

    /**
     * 查询 {@code (x, z)} 处连续海岸动力学参数：{@code {erosionW, barrierW, spitW, beachDuneW, tidalFlatW,
     * signedCoastDist, seaNx, seaNz, waveEnergy, rockHard, cliffRetreat}}。内陆及深海返回全 0 数组。
     */
    public static double[] info(double x, double z) {
        return evalRawInfo(STATE, x, z, true);
    }

    /** 粗尺度 LOD 专用海岸动力学参数查询：跳过小溪/小湖/牛轭湖微缓存探针。 */
    public static double[] infoCoarse(double x, double z) {
        return evalRawInfo(STATE, x, z, true, false);
    }

    /** 0.5.0 障壁岛后浅水潟湖连续权重 ∈ [0, 1]，非潟湖返回 0。 */
    public static double lagoonWeight(double x, double z) {
        return lagoonWeightInternal(STATE, x, z, true);
    }

    /** 粗尺度 LOD 专用潟湖权重 ∈ [0, 1]。 */
    public static double lagoonWeightCoarse(double x, double z) {
        return lagoonWeightInternal(STATE, x, z, false);
    }

    private static double[] barrierParams(long s, double x, double z, double bar) {
        double dBar = -(38.0 + 42.0 * (0.5 + 0.5 * Relief.fbmPublic(s ^ 0xBA42L, x, z, 280.0, 2, 0.5)));
        double barHW = 6.5 + 6.0 * bar;
        double inletNoise = Relief.fbmPublic(s ^ 0x1A1E7L, x, z, 110.0, 2, 0.5);
        double inletOpen = sstep(0.46, 0.72, inletNoise);
        return new double[]{dBar, barHW, inletOpen};
    }

    private static double lagoonWeightInternal(State st, double x, double z, boolean includeFineHydro) {
        if (MacroTerrain.heightMacro(x, z) >= 70.0) return 0.0;
        double[] c = evalRawInfo(st, x, z, true, includeFineHydro);
        if (c == NO_COAST || c[1] <= 0.12) return 0.0;
        double d = c[5];
        if (d >= -0.5) return 0.0;
        double bar = c[1];
        double[] bp = barrierParams(st.seed, x, z, bar);
        double dBar = bp[0], barHW = bp[1], inletOpen = bp[2];
        return clamp01(bar * sstep(dBar - 2.0, dBar + barHW, d)
            * (1.0 - sstep(-10.0, -1.0, d)) * (1.0 - 0.85 * inletOpen));
    }

    /** 0.5.0 高产沙大河河口离岸浑浊泥沙羽流权重 ∈ [0, 1]（无羽流返回 0），用于压制近河口清水珊瑚与巨藻。 */
    public static double sedimentPlumeWeight(double x, double z) {
        if (MacroTerrain.heightMacro(x, z) >= 70.0) return 0.0;
        State st = STATE;
        int cx = Math.floorDiv((int) Math.floor(x), 512);
        int cz = Math.floorDiv((int) Math.floor(z), 512);
        java.util.List<double[]> near = plumesNear(st, cx, cz);
        if (near.isEmpty()) return 0.0;
        double best = 0.0;
        for (double[] p : near) {
            double dx = x - p[0], dz = z - p[1];
            double al = dx * p[2] + dz * p[3];
            double plumeR = p[4];
            if (al < -48.0 || al > plumeR) continue;
            double ac = -dx * p[3] + dz * p[2];
            double fwdW = sstep(-48.0, 12.0, al) * (1.0 - sstep(0.45 * plumeR, plumeR, al));
            double latHalf = plumeR * (0.20 + 0.30 * sstep(0.0, 0.55 * plumeR, al));
            double latW = 1.0 - sstep(0.35 * latHalf, latHalf, Math.abs(ac));
            double w = p[5] * fwdW * latW;
            if (w > best) best = w;
        }
        return best;
    }

    private static java.util.List<double[]> plumesNear(State st, int cx, int cz) {
        long k = HashKeys.of(cx, cz);
        java.util.List<double[]> cached = st.plumes.get(k);
        if (cached != null) return cached;
        double minX = cx * 512.0, maxX = minX + 512.0;
        double minZ = cz * 512.0, maxZ = minZ + 512.0;
        java.util.ArrayList<double[]> list = null;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int ax = cx + dx, az = cz + dz;
                double[] mo = MacroHydro.mouthAt(ax, az);
                if (mo == null || mo[4] < 4.0) continue;
                double sedFlux = mo.length > 5 ? mo[5] : MacroHydro.cellSedFlux(ax, az);
                if (sedFlux < 16.0) continue;
                double plumeR = Math.min(PLUME_MAX_LEN, 140.0 + 3.2 * sedFlux + 16.0 * Math.sqrt(mo[4]));
                double nx = Math.max(minX, Math.min(maxX, mo[0]));
                double nz = Math.max(minZ, Math.min(maxZ, mo[1]));
                double bx = nx - mo[0], bz = nz - mo[1];
                if (bx * bx + bz * bz >= (plumeR + 48.0) * (plumeR + 48.0)) continue;
                double[] uw = MacroClimate.windUpwindPublic(mo[1]);
                double px = 0.72 * mo[2] + 0.28 * (-uw[0]);
                double pz = 0.72 * mo[3] + 0.28 * (-uw[1]);
                double pl = Math.hypot(px, pz);
                if (pl > 1e-6) {
                    px /= pl; pz /= pl;
                } else {
                    px = mo[2]; pz = mo[3];
                }
                if (list == null) list = new java.util.ArrayList<>(2);
                list.add(new double[]{mo[0], mo[1], px, pz, plumeR, sstep(16.0, 75.0, sedFlux)});
            }
        }
        java.util.List<double[]> out = list == null ? java.util.Collections.emptyList() : list;
        if (st.plumes.size() > CACHE_MAX) st.plumes.clear();
        java.util.List<double[]> prev = st.plumes.putIfAbsent(k, out);
        return prev != null ? prev : out;
    }

    /** 在连续侵蚀面 {@code h} 上施加风浪海岸侵蚀与沉积地貌塑形。 */
    static double apply(double x, double z, double h) {
        return applyInternal(x, z, h, true);
    }

    /** 粗尺度 LOD 专用海岸动力学塑形：跳过小溪/小湖/牛轭湖微缓存探针，消除跨区块缓存抖动。 */
    static double applyCoarse(double x, double z, double h) {
        return applyInternal(x, z, h, false);
    }

    private static double applyInternal(double x, double z, double h, boolean includeFineHydro) {
        if (h <= 34.0 || h >= 220.0) return h;
        double hLow = sstep(34.0, 52.0, h);
        double erEnv = hLow * (1.0 - sstep(175.0, 215.0, h));
        double depoEnv = hLow * (1.0 - sstep(84.0, 110.0, h));
        if (erEnv <= 1e-4 && depoEnv <= 1e-4) return h;
        State st = STATE;
        double[] c = evalRawInfo(st, x, z, true, includeFineHydro);
        double er = c[0] * erEnv, bar = c[1] * depoEnv, spt = c[2] * depoEnv, bdn = c[3] * depoEnv, tfl = c[4] * depoEnv;
        if (er <= 1e-4 && bar <= 1e-4 && spt <= 1e-4 && bdn <= 1e-4 && tfl <= 1e-4) return h;

        double d = c[5], seaNx = c[6], seaNz = c[7], retreat = c[10];
        double dEff = d - retreat;
        long s = st.seed;
        double out = h;

        // 1. 侵蚀海岸（严格只削不垫，支持方案 A 向内后退切挖）：波浪从水下平台后退削入原生高坡并立起自然高崖
        if (er > 0.01) {
            double platW = 12.0 + 16.0 * er;
            double micro = 0.35 * Relief.fbmPublic(s ^ 0x91A7L, x, z, 20.0, 2, 0.5);
            double platH = 60.4 + 1.1 * sstep(-platW, 1.5 + retreat, d) + micro;
            double cliffTop = out;
            if (cliffTop > platH) {
                double cliffH = cliffTop - platH;
                double spanScale = 1.22 - 0.38 * c[9];
                double cliffSpan = (8.0 + 0.42 * Math.max(0.0, cliffH - 12.0)) * spanScale;
                double target = platH + cliffH * sstep(0.5, 0.5 + cliffSpan, dEff);
                double env = sstep(-platW - 14.0, -platW + 2.0, d)
                    * (1.0 - sstep(0.5 + cliffSpan + 2.0, 0.5 + cliffSpan + 22.0, dEff));
                if (target < out) {
                    double strength = sstep(0.04, 0.52, er) * env;
                    out = out + (target - out) * strength;
                }
            }
        }

        // 2. 离岸障壁岛 + 周期性潮汐口 + 浅水潟湖
        if (bar > 0.02) {
            double[] bp = barrierParams(s, x, z, bar);
            double dBar = bp[0], barHW = bp[1], inletOpen = bp[2];
            double seaMask = 1.0 - sstep(61.5, 63.0, h);
            double barEnv = (1.0 - sstep(0.35 * barHW, 1.35 * barHW, Math.abs(d - dBar)))
                * (1.0 - inletOpen) * (1.0 - sstep(-12.0, -3.0, d)) * seaMask;
            if (barEnv > 1e-4) {
                double barH = 64.4 + 2.6 * barEnv + 0.6 * Relief.fbmPublic(s ^ 0xBA43L, x, z, 22.0, 2, 0.5);
                if (barH > out) out += (barH - out) * (bar * barEnv);
            }
            if (inletOpen > 0.05 && d >= dBar - 2.2 * barHW && d <= dBar + 2.6 * barHW && seaMask > 1e-4) {
                double inletEnv = sstep(dBar - 2.2 * barHW, dBar - 0.4 * barHW, d)
                    * (1.0 - sstep(dBar + 0.6 * barHW, dBar + 2.6 * barHW, d)) * seaMask;
                if (inletEnv > 1e-4) {
                    double inletBed = 57.8 + 0.65 * (0.5 + 0.5 * Relief.fbmPublic(s ^ 0x1A1E9L, x, z, 28.0, 2, 0.5));
                    if (inletBed < out) out += (inletBed - out) * (bar * inletOpen * inletEnv * 0.85);
                }
            }
            if (d > dBar - 4.0 && d < -1.0 && seaMask > 1e-4) {
                double lagEnv = sstep(dBar - 4.0, dBar + barHW, d) * (1.0 - sstep(-10.0, -1.0, d))
                    * (1.0 - 0.85 * inletOpen) * seaMask;
                if (lagEnv > 1e-4) {
                    double lagH = 59.8 + 1.1 * (0.5 + 0.5 * Relief.fbmPublic(s ^ 0x1A60L, x, z, 36.0, 2, 0.5));
                    if (lagH > out) out += (lagH - out) * (bar * lagEnv * 0.85);
                }
            }
        }

        // 3. 海岸沙嘴（与上风向岬角根部锚定相连，顺沿岸漂沙方向向湾口/远端延伸并微弯成钩）
        if (spt > 0.02) {
            double prog = c.length > 11 ? c[11] : 0.5;
            double nSpit = 0.5 + 0.5 * Relief.fbmPublic(s ^ 0x59172L, x, z, 140.0, 2, 0.5);
            double sweep = (18.0 + 10.0 * nSpit) * sstep(0.0, 0.75, prog);
            double hook = 5.5 * sstep(0.72, 1.0, prog);
            double dSpit = 2.0 - sweep + hook;
            double spitHW = (5.0 + 4.2 * spt) * (1.0 - 0.35 * sstep(0.70, 1.0, prog));
            double tipFade = 1.0 - sstep(0.86, 1.0, prog);
            double seaMask = 1.0 - sstep(63.4, 65.2, h);
            double spitEnv = (1.0 - sstep(0.35 * spitHW, 1.35 * spitHW, Math.abs(d - dSpit)))
                * (1.0 - sstep(3.0, 9.0, d)) * seaMask * tipFade;
            if (spitEnv > 1e-4) {
                double spitH = 63.8 + 1.6 * spitEnv + 0.35 * Relief.fbmPublic(s ^ 0x59173L, x, z, 20.0, 2, 0.5);
                if (spitH > out) out += (spitH - out) * (spt * spitEnv);
            }
        }

        // 4. 加积海滩肩 + 岸后平行前沙丘脊
        if (bdn > 0.02) {
            if (d >= -4.0 && d <= 18.0 && h > 59.5 && h < 68.5) {
                double bermEnv = sstep(-4.0, 5.0, d) * (1.0 - sstep(10.0, 18.0, d))
                    * sstep(59.5, 61.5, h) * (1.0 - sstep(66.0, 68.5, h));
                if (bermEnv > 1e-4) {
                    double bermH = 63.6 + 0.9 * sstep(-2.0, 8.0, d) + 0.25 * Relief.fbmPublic(s ^ 0xBE4A1L, x, z, 18.0, 2, 0.5);
                    out += (bermH - out) * (0.55 * bdn * bermEnv);
                }
            }
            if (d >= 12.0 && d <= 38.0) {
                double duneEnv = sstep(12.0, 21.0, d) * (1.0 - sstep(24.0, 38.0, d));
                double ridgeNoise = 0.65 + 0.35 * (0.5 + 0.5 * Relief.fbmPublic(s ^ 0xD0AE1L, x, z, 26.0, 2, 0.5));
                double duneLift = (2.0 + 2.8 * bdn) * duneEnv * ridgeNoise * sstep(62.6, 63.8, out);
                out += duneLift;
            }
        }

        // 5. 低波能隐蔽潮坪与潮沟
        if (tfl > 0.02 && d >= -24.0 && d <= 20.0) {
            double flatEnv = sstep(-24.0, -14.0, d) * (1.0 - sstep(10.0, 20.0, d));
            if (flatEnv > 1e-4) {
                double rill = sstep(0.86, 0.97, 1.0 - Math.abs(Relief.fbmPublic(s ^ 0x71D41L, x, z, 24.0, 2, 0.5)));
                double flatH = 62.7 + 0.9 * sstep(-14.0, 10.0, d) - 0.85 * rill;
                out += (flatH - out) * (tfl * flatEnv);
            }
        }

        return out;
    }

    private static double[] evalRawInfo(State st, double x, double z, boolean withLocalMask) {
        return evalRawInfo(st, x, z, withLocalMask, true);
    }

    private static double[] evalRawInfo(State st, double x, double z, boolean withLocalMask, boolean includeFineHydro) {
        double fx = x / CELL, fz = z / CELL;
        int cx = (int) Math.floor(fx), cz = (int) Math.floor(fz);
        double[] c00 = cell(st, cx, cz);
        double[] c10 = cell(st, cx + 1, cz);
        double[] c01 = cell(st, cx, cz + 1);
        double[] c11 = cell(st, cx + 1, cz + 1);
        if (c00 == NO_COAST && c10 == NO_COAST && c01 == NO_COAST && c11 == NO_COAST) {
            return NO_COAST;
        }
        double tx = fx - cx, tz = fz - cz;
        double w00 = (1.0 - tx) * (1.0 - tz), w10 = tx * (1.0 - tz), w01 = (1.0 - tx) * tz, w11 = tx * tz;
        double e0 = c00[0] * w00 + c10[0] * w10 + c01[0] * w01 + c11[0] * w11;
        double e1 = c00[1] * w00 + c10[1] * w10 + c01[1] * w01 + c11[1] * w11;
        double e2 = c00[2] * w00 + c10[2] * w10 + c01[2] * w01 + c11[2] * w11;
        double e3 = c00[3] * w00 + c10[3] * w10 + c01[3] * w01 + c11[3] * w11;
        double e4 = c00[4] * w00 + c10[4] * w10 + c01[4] * w01 + c11[4] * w11;
        if (e0 <= 1e-4 && e1 <= 1e-4 && e2 <= 1e-4 && e3 <= 1e-4 && e4 <= 1e-4) {
            return NO_COAST;
        }
        double erLocalMask = 1.0;
        double depoLocalMask = 1.0;
        if (withLocalMask) {
            double af = CoralAtolls.atollFade(x, z);
            if (af <= 1e-4) return NO_COAST;
            double hTerrain = MacroTerrain.height(x, z);
            double lp = MacroHydro.lakeProtectFade(x, z, hTerrain, 4.0);
            if (lp <= 1e-4) return NO_COAST;
            double gmf = GreatMarshes.reliefFade(x, z);
            if (gmf <= 1e-4) return NO_COAST;
            double cf = WaterMask.calderaFloor(x, z, 0.0);
            if (cf <= 1e-4) return NO_COAST;
            double baseMask = af * lp * gmf * cf;
            double erPre = e0 > 1e-4 ? MacroHydro.riverChannelFade(x, z) : 0.0;
            double depoPre = 0.0;
            if (e1 + e2 + e3 + e4 > 1e-4) {
                double du = MacroErosion.deltaU(x, z);
                if (du > 1.05) {
                    double rrf = MacroHydro.riverReliefFade(x, z);
                    if (rrf > 1e-4) depoPre = sstep(1.05, 1.85, du) * rrf;
                }
            }
            if (erPre <= 1e-4 && depoPre <= 1e-4) return NO_COAST;
            double erCrkMask = 1.0;
            double depoCrkMask = 1.0;
            double oxFade = 1.0;
            double pf = 1.0;
            if (includeFineHydro) {
                oxFade = Oxbows.coastalFade(x, z);
                if (oxFade <= 1e-4) return NO_COAST;
                pf = Ponds.reliefFactor(x, z, 80.0, true);
                if (pf <= 1e-4) return NO_COAST;
                double crkD = Drainage.creekSignedEdgeDistance(x, z);
                erCrkMask = sstep(0.0, 4.0, crkD);
                depoCrkMask = sstep(4.0, 18.0, crkD);
            }
            erLocalMask = baseMask * erPre * erCrkMask * oxFade * pf;
            depoLocalMask = baseMask * depoPre * depoCrkMask * oxFade * pf;
            if (erLocalMask <= 1e-4 && depoLocalMask <= 1e-4) return NO_COAST;
        }
        double[] out = new double[12];
        out[0] = e0 * erLocalMask;
        out[1] = e1 * depoLocalMask;
        out[2] = e2 * depoLocalMask;
        out[3] = e3 * depoLocalMask;
        out[4] = e4 * depoLocalMask;
        out[8] = c00[8] * w00 + c10[8] * w10 + c01[8] * w01 + c11[8] * w11;
        out[9] = c00[9] * w00 + c10[9] * w10 + c01[9] * w01 + c11[9] * w11;

        double gSum = 0.0, dSum = 0.0, nxSum = 0.0, nzSum = 0.0, rSum = 0.0, pSum = 0.0;
        if (c00 != NO_COAST) { gSum += w00; dSum += c00[5] * w00; nxSum += c00[6] * w00; nzSum += c00[7] * w00; rSum += c00[10] * w00; pSum += c00[11] * w00; }
        if (c10 != NO_COAST) { gSum += w10; dSum += c10[5] * w10; nxSum += c10[6] * w10; nzSum += c10[7] * w10; rSum += c10[10] * w10; pSum += c10[11] * w10; }
        if (c01 != NO_COAST) { gSum += w01; dSum += c01[5] * w01; nxSum += c01[6] * w01; nzSum += c01[7] * w01; rSum += c01[10] * w01; pSum += c01[11] * w01; }
        if (c11 != NO_COAST) { gSum += w11; dSum += c11[5] * w11; nxSum += c11[6] * w11; nzSum += c11[7] * w11; rSum += c11[10] * w11; pSum += c11[11] * w11; }
        if (gSum > 1e-6) {
            out[5] = dSum / gSum;
            out[10] = rSum / gSum;
            out[11] = pSum / gSum;
            double nl = Math.hypot(nxSum, nzSum);
            if (nl > 1e-6) {
                out[6] = nxSum / nl;
                out[7] = nzSum / nl;
            }
        }

        if (withLocalMask) {
            double depFade = MacroTerrain.youngVolcanoFade(x, z, 0.55, 0.85, false);
            if (depFade < 1.0) {
                for (int i = 1; i < 5; i++) out[i] *= depFade;
            }
        }
        return out;
    }

    /**
     * 无环纯水文海口波浪入射能量 ∈ [0, 1]（仅供 MacroHydro / MacroErosion 查询入海口波能，不触发 deltaU）。
     */
    public static double mouthWaveEnergy(double x, double z, double seaNx, double seaNz) {
        double nl = Math.hypot(seaNx, seaNz);
        if (nl < 1e-6) return 0.0;
        double nx = seaNx / nl, nz = seaNz / nl;
        double[] uw = MacroClimate.windUpwindPublic(z);
        double onshoreWind = Math.max(0.0, nx * uw[0] + nz * uw[1]);
        double[] rayAngs = {0.0, 0.61, -0.61};
        double[] fetchSteps = {96.0, 224.0, 448.0, 896.0};
        double fetchSum = 0.0;
        for (double da : rayAngs) {
            double ca = Math.cos(da), sa = Math.sin(da);
            double rx = nx * ca - nz * sa;
            double rz = nx * sa + nz * ca;
            int open = 0;
            for (double dist : fetchSteps) {
                if (Relief.macroHeightApprox(x + rx * dist, z + rz * dist) >= 62.5) break;
                open++;
            }
            fetchSum += open * 0.25;
        }
        double fetchScore = fetchSum / 3.0;
        return clamp01(fetchScore * (0.45 + 0.55 * onshoreWind));
    }

    /**
     * 无环海蚀崖入海口权重 ∈ [0, 1]（仅供 MacroHydro / MacroErosion / Creeks 识别侵蚀崖岸，绝不触发 deltaU 或 MacroHydro.finalHeight）。
     */
    public static double seaCliffMouthWeight(double x, double z, double seaNx, double seaNz) {
        double nl = Math.hypot(seaNx, seaNz);
        if (nl < 1e-6) return 0.0;
        double nx = seaNx / nl, nz = seaNz / nl;
        double hInland = Math.max(
            Relief.macroHeightApprox(x - 24.0 * nx, z - 24.0 * nz),
            Math.max(
                Relief.macroHeightApprox(x - 48.0 * nx, z - 48.0 * nz),
                Relief.macroHeightApprox(x - 64.0 * nx, z - 64.0 * nz)));
        double highlandGate = sstep(69.5, 76.5, hInland);
        if (highlandGate <= 1e-4) return 0.0;
        double waveEnergy = mouthWaveEnergy(x, z, nx, nz);
        int seaPts = 0;
        for (int k = 0; k < 8; k++) {
            double a = k * (Math.PI * 0.25);
            if (Relief.macroHeightApprox(x + 64.0 * Math.cos(a), z + 64.0 * Math.sin(a)) < 62.6) seaPts++;
        }
        double convexity = clamp(-1.0, 1.0, (seaPts * 0.125 - 0.50) * 2.4);
        double[] rg = Relief.geology(x, z);
        double activeMargin = 1.0 - sstep(900.0, 2400.0, rg[9]);
        double rockHard = clamp01((1.0 - rg[13]) * 0.72 + rg[12] * 0.18 + rg[15] * 0.15);
        double erScore = 0.45 * waveEnergy + 0.30 * Math.max(0.0, convexity)
            + 0.25 * activeMargin + 0.18 * (rockHard - 0.45);
        return sstep(0.42, 0.70, erScore) * highlandGate;
    }

    private static double[] cell(State st, int cx, int cz) {
        long k = HashKeys.of(cx, cz);
        double[] cached = st.cells.get(k);
        if (cached != null) return cached;
        double[] res = evalCell(st, cx * (double) CELL, cz * (double) CELL);
        if (st.cells.size() > CACHE_MAX) st.cells.clear();
        double[] prev = st.cells.putIfAbsent(k, res);
        return prev != null ? prev : res;
    }

    private static double[] evalCell(State st, double gx, double gz) {
        double hm0 = MacroTerrain.heightMacro(gx, gz);
        if (hm0 < 20.0 || hm0 > 224.0) return NO_COAST;

        final double dDiag = 90.5;
        double hmE = MacroTerrain.heightMacro(gx + 128.0, gz);
        double hmW = MacroTerrain.heightMacro(gx - 128.0, gz);
        double hmS = MacroTerrain.heightMacro(gx, gz + 128.0);
        double hmN = MacroTerrain.heightMacro(gx, gz - 128.0);
        if (hm0 >= 72.0 && Math.min(Math.min(hmE, hmW), Math.min(hmS, hmN)) >= 68.0) {
            double hmNE = MacroTerrain.heightMacro(gx + dDiag, gz - dDiag);
            double hmNW = MacroTerrain.heightMacro(gx - dDiag, gz - dDiag);
            double hmSE = MacroTerrain.heightMacro(gx + dDiag, gz + dDiag);
            double hmSW = MacroTerrain.heightMacro(gx - dDiag, gz + dDiag);
            if (Math.min(Math.min(hmNE, hmNW), Math.min(hmSE, hmSW)) >= 68.0) return NO_COAST;
        }
        if (hm0 <= 51.0 && Math.max(Math.max(hmE, hmW), Math.max(hmS, hmN)) <= 54.0) {
            double hmNE = MacroTerrain.heightMacro(gx + dDiag, gz - dDiag);
            double hmNW = MacroTerrain.heightMacro(gx - dDiag, gz - dDiag);
            double hmSE = MacroTerrain.heightMacro(gx + dDiag, gz + dDiag);
            double hmSW = MacroTerrain.heightMacro(gx - dDiag, gz + dDiag);
            if (Math.max(Math.max(hmNE, hmNW), Math.max(hmSE, hmSW)) <= 54.0) return NO_COAST;
        }

        double h0 = Relief.macroHeightApprox(gx, gz);
        if (h0 < 24.0 || h0 > 220.0) return NO_COAST;

        double hE = Relief.macroHeightApprox(gx + 128.0, gz);
        double hW = Relief.macroHeightApprox(gx - 128.0, gz);
        double hS = Relief.macroHeightApprox(gx, gz + 128.0);
        double hN = Relief.macroHeightApprox(gx, gz - 128.0);
        if (h0 >= 70.0 && Math.min(Math.min(hE, hW), Math.min(hS, hN)) >= 66.0) {
            double hNE = Relief.macroHeightApprox(gx + dDiag, gz - dDiag);
            double hNW = Relief.macroHeightApprox(gx - dDiag, gz - dDiag);
            double hSE = Relief.macroHeightApprox(gx + dDiag, gz + dDiag);
            double hSW = Relief.macroHeightApprox(gx - dDiag, gz + dDiag);
            if (Math.min(Math.min(hNE, hNW), Math.min(hSE, hSW)) >= 66.0) return NO_COAST;
        }
        if (h0 <= 53.0 && Math.max(Math.max(hE, hW), Math.max(hS, hN)) <= 56.0) {
            double hNE = Relief.macroHeightApprox(gx + dDiag, gz - dDiag);
            double hNW = Relief.macroHeightApprox(gx - dDiag, gz - dDiag);
            double hSE = Relief.macroHeightApprox(gx + dDiag, gz + dDiag);
            double hSW = Relief.macroHeightApprox(gx - dDiag, gz + dDiag);
            if (Math.max(Math.max(hNE, hNW), Math.max(hSE, hSW)) <= 56.0) return NO_COAST;
        }

        double dxG = Relief.macroHeightApprox(gx + 48.0, gz) - Relief.macroHeightApprox(gx - 48.0, gz);
        double dzG = Relief.macroHeightApprox(gx, gz + 48.0) - Relief.macroHeightApprox(gx, gz - 48.0);
        double gl = Math.hypot(dxG, dzG);
        double seaNx, seaNz;
        if (gl > 0.25) {
            seaNx = -dxG / gl;
            seaNz = -dzG / gl;
        } else {
            double bestD = 0.0, bestNx = 1.0, bestNz = 0.0;
            for (int k = 0; k < 8; k++) {
                double a = k * (Math.PI * 0.25), c = Math.cos(a), s = Math.sin(a);
                double diff = h0 - Relief.macroHeightApprox(gx + 96.0 * c, gz + 96.0 * s);
                if (diff > bestD) { bestD = diff; bestNx = c; bestNz = s; }
            }
            seaNx = bestNx; seaNz = bestNz;
        }

        // 沿向外海法线从近处外推搜寻最近岸线零点，避免窄半岛对侧海面反向越界翻转
        double signedD;
        if (h0 >= SEA) {
            signedD = 160.0;
            double prevT = 0.0;
            for (int step = 16; step <= 160; step += 16) {
                double fh = Relief.macroHeightApprox(gx + step * seaNx, gz + step * seaNz) - SEA;
                if (fh <= 0.0) {
                    double lo = prevT, hi = step;
                    for (int it = 0; it < 4; it++) {
                        double mid = 0.5 * (lo + hi);
                        if (Relief.macroHeightApprox(gx + mid * seaNx, gz + mid * seaNz) - SEA > 0.0) lo = mid; else hi = mid;
                    }
                    signedD = 0.5 * (lo + hi);
                    break;
                }
                prevT = step;
            }
        } else {
            signedD = -160.0;
            double prevT = 0.0;
            for (int step = 16; step <= 160; step += 16) {
                double fh = Relief.macroHeightApprox(gx - step * seaNx, gz - step * seaNz) - SEA;
                if (fh >= 0.0) {
                    double lo = -step, hi = -prevT;
                    for (int it = 0; it < 4; it++) {
                        double mid = 0.5 * (lo + hi);
                        if (Relief.macroHeightApprox(gx + mid * seaNx, gz + mid * seaNz) - SEA >= 0.0) lo = mid; else hi = mid;
                    }
                    signedD = 0.5 * (lo + hi);
                    break;
                }
                prevT = step;
            }
        }

        double domainFade = sstep(-128.0, -96.0, signedD) * (1.0 - sstep(58.0, 88.0, signedD));
        if (domainFade <= 1e-4) {
            if (signedD <= -159.9 || signedD >= 115.0) return NO_COAST;
            return new double[]{0, 0, 0, 0, 0, signedD, seaNx, seaNz, 0, 0.5, 0.0, 0.0};
        }
        if (MacroHydro.inlandSea(gx, gz)) {
            return new double[]{0, 0, 0, 0, 0, signedD, seaNx, seaNz, 0, 0.5, 0.0, 0.0};
        }

        double sx = gx + seaNx * signedD, sz = gz + seaNz * signedD;

        // 上风 Fetch（3 射线 × 4 步距）× 盛行风迎风一致性 -> waveEnergy
        double waveEnergy = mouthWaveEnergy(sx, sz, seaNx, seaNz);
        double[] uw = MacroClimate.windUpwindPublic(sz);

        // 海岸凹凸度（+1 突岬角 .. -1 深凹海湾）
        int seaPts = 0;
        for (int k = 0; k < 8; k++) {
            double a = k * (Math.PI * 0.25);
            if (Relief.macroHeightApprox(sx + 64.0 * Math.cos(a), sz + 64.0 * Math.sin(a)) < 62.6) seaPts++;
        }
        double convexity = clamp(-1.0, 1.0, (seaPts * 0.125 - 0.50) * 2.4);

        // 沿岸漂沙方向（顺风沿岸切向）与上漂岬角锚定探测
        double tx0 = -seaNz, tz0 = seaNx;
        double driftDot = (-uw[0]) * tx0 + (-uw[1]) * tz0;
        double obliqueW = sstep(0.05, 0.25, Math.abs(driftDot));
        double dtx = driftDot >= 0.0 ? tx0 : -tx0;
        double dtz = driftDot >= 0.0 ? tz0 : -tz0;
        double rootDist = Double.NaN;
        for (int step = 24; step <= 120; step += 24) {
            double px = sx - step * dtx + 12.0 * seaNx;
            double pz = sz - step * dtz + 12.0 * seaNz;
            if (Relief.macroHeightApprox(px, pz) >= 62.5) {
                rootDist = step;
                break;
            }
        }
        double spitProg = 0.0;
        double anchorW = 0.0;
        if (!Double.isNaN(rootDist)) {
            spitProg = clamp01((rootDist - 12.0) / 116.0);
            anchorW = 1.0 - sstep(104.0, 132.0, rootDist);
        } else if (convexity >= -0.05 && convexity <= 0.42) {
            spitProg = 0.08 + 0.22 * sstep(-0.05, 0.35, convexity);
            anchorW = 0.65 * sstep(-0.05, 0.22, convexity);
        }

        double[] rg = Relief.geology(gx, gz);
        double[] g = Geology.at(gx, gz);
        double activeMargin = 1.0 - sstep(900.0, 2400.0, rg[9]);
        double rockHard = clamp01(0.45 + 0.35 * rg[12] + 0.20 * g[Geology.VOLC] + 0.15 * g[Geology.CARBONATE] - 0.35 * rg[2]);
        double hOff = Relief.macroHeightApprox(sx + 80.0 * seaNx, sz + 80.0 * seaNz);
        double gentleShelf = sstep(46.0, 56.0, hOff) * (1.0 - sstep(62.4, 63.5, hOff));
        double sedSupply = clamp01(0.38 * (1.0 - activeMargin) + 0.35 * (1.0 - rockHard)
            + 0.45 * (1.0 - sstep(1.0, 3.6, MacroErosion.deltaU(gx, gz))));
        double temp = MacroClimate.temperature(gx, gz);
        double precip = MacroClimate.precipitation(gx, gz);

        double hInland = Math.max(
            Relief.macroHeightApprox(sx - 24.0 * seaNx, sz - 24.0 * seaNz),
            Relief.macroHeightApprox(sx - 48.0 * seaNx, sz - 48.0 * seaNz));
        double highlandGate = sstep(69.5, 76.5, hInland);
        long s = st.seed;
        double erNoise = 0.12 * Relief.fbmPublic(s ^ 0xC0A571L, gx, gz, 420.0, 2, 0.5);
        double erScore = 0.45 * waveEnergy + 0.30 * Math.max(0.0, convexity)
            + 0.25 * activeMargin + 0.18 * (rockHard - 0.45) + erNoise;
        double erRaw = sstep(0.42, 0.70, erScore) * highlandGate;
        double cliffRetreat = 0.0;
        if (erRaw > 0.01) {
            double retNoise = 0.5 + 0.5 * Relief.fbmPublic(s ^ 0xC11FF7L, gx, gz, 260.0, 2, 0.5);
            double reliefBonus = 10.0 * sstep(74.0, 118.0, hInland);
            double targetCliffH = clamp(68.0, 96.0,
                68.5 + 9.0 * waveEnergy + 4.5 * (1.0 - rockHard) + 5.0 * (retNoise - 0.5) + reliefBonus);
            int maxScan = (int) Math.round(32.0 + 16.0 * waveEnergy + 8.0 * (1.0 - rockHard));
            double maxCap = 24.0 + 18.0 * waveEnergy + 8.0 * (1.0 - rockHard);
            double prevH = SEA;
            double bestH = SEA;
            double bestR = 4.0;
            double hitRetreat = Double.NaN;
            for (int r = 4; r <= maxScan; r += 4) {
                double rh = Relief.macroHeightApprox(sx - r * seaNx, sz - r * seaNz);
                if (rh > bestH) {
                    bestH = rh;
                    bestR = r;
                }
                if (rh >= targetCliffH) {
                    double rHit = (r - 4.0) + 4.0 * ((targetCliffH - prevH) / Math.max(0.1, rh - prevH));
                    hitRetreat = clamp(0.0, maxCap, rHit - 4.0);
                    break;
                }
                prevH = rh;
            }
            if (Double.isNaN(hitRetreat)) {
                double nearHitW = sstep(targetCliffH - 8.0, targetCliffH, bestH);
                hitRetreat = clamp(0.0, maxCap, bestR - 4.0) * nearHitW;
            }
            cliffRetreat = hitRetreat * sstep(0.15, 0.55, erRaw);
        }
        double erosionW = erRaw * domainFade;

        double depoRoom = (1.0 - sstep(0.15, 0.55, erRaw)) * domainFade;
        double barrierW = depoRoom * (1.0 - 0.65 * activeMargin) * gentleShelf
            * sstep(0.18, 0.52, waveEnergy) * sstep(0.18, 0.50, sedSupply)
            * sstep(0.05, 0.42, Relief.fbmPublic(s ^ 0xBA441L, gx, gz, 520.0, 2, 0.5) + 0.34);
        double spitW = depoRoom * (1.0 - barrierW) * obliqueW * anchorW
            * sstep(-0.48, 0.12, convexity) * (1.0 - sstep(0.38, 0.72, convexity))
            * gentleShelf * sstep(0.15, 0.50, sedSupply)
            * sstep(0.08, 0.44, Relief.fbmPublic(s ^ 0x59171L, gx, gz, 360.0, 2, 0.5) + 0.36);
        double tidalFlatW = depoRoom * (1.0 - Math.max(barrierW, spitW)) * sstep(0.54, 0.20, waveEnergy)
            * sstep(0.25, -0.25, convexity) * gentleShelf * sstep(-1.5, 2.0, temp)
            * (1.0 - sstep(20.0, 24.5, temp)) * sstep(0.16, 0.34, precip);
        double beachDuneW = depoRoom * (1.0 - 0.85 * tidalFlatW) * sstep(0.12, 0.48, sedSupply)
            * sstep(-3.0, 1.0, temp) * (1.0 - 0.55 * rockHard);

        return new double[]{erosionW, barrierW, spitW, beachDuneW, tidalFlatW, signedD, seaNx, seaNz, waveEnergy, rockHard, cliffRetreat, spitProg};
    }

    private static double sstep(double a, double b, double v) {
        double t = (v - a) / (b - a);
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        return t * t * (3.0 - 2.0 * t);
    }

    private static double clamp(double lo, double hi, double v) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static double clamp01(double v) {
        return v < 0.0 ? 0.0 : (v > 1.0 ? 1.0 : v);
    }
}
