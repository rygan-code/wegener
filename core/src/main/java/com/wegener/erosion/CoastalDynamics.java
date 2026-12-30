package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Geology;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.BoundedGridCache;
import com.wegener.util.HashKeys;

/**
 * 阶段 2B / Wave 4B：风浪—洋流—陆缘—岩性—河口泥沙驱动的第一性海岸动力学地貌系统（纯 Java 确定性，零 Minecraft 类依赖）。
 *
 * <p>以 32 格粗格缓存计算双季 2D 风场（{@link MacroClimate#seasonalWindUpwind}）驱动的波浪入射能（含风区、浅海大陆架底摩耗与极地海冰阻尼）、
 * CERC 斜向沿岸输沙与 2D 无散洋流（{@link MacroClimate#oceanCurrentVector}）共同决定的沿岸漂沙、真实河口输沙供给（{@code plumesNear}）、
 * 统一岩性抗蚀度与岸线凹凸度，耦合输出连续地貌权重并施加无台阶 C1 地形塑形：</p>
 * <ul>
 *   <li><b>侵蚀海岸</b>（高波能岬角/活动硬岩岸，全球开阔海岸 ~20–30%）：12–28 格水下海蚀平台（{@code y ≈ 60.5–62.0}）与 10–20+ 格陡海蚀崖；</li>
 *   <li><b>离岸障壁岛—潮汐水道—潟湖</b>（被动陆缘低斜浅陆架）：破浪深度定位砂砾堤岛 + 潮棱柱/河口外泄潮汐口 + 浅水潟湖；</li>
 *   <li><b>沙嘴（Spit）</b>（CERC 45° 斜向波浪与沿岸流驱动、锚定上漂岬角）与<b>海滩肩 + 背岸前沙丘脊</b>；</li>
 *   <li><b>隐蔽潮坪与红树/盐沼泥滩（Tidal Mudflat）</b>（温带与热带低波能隐蔽海湾及河口泥沙羽流边缘）：近海平面潮坪与弯曲潮沟。</li>
 * </ul>
 * <p>对三角洲（{@code deltaU}）、大河河口、冰川峡湾、珊瑚环礁、内陆洼地（{@code inlandSea}）及活跃火山沉积侧平滑让位，并在内陆/深海零开销早退。</p>
 */
public final class CoastalDynamics {
    private CoastalDynamics() {}

    static final double SEA = 63.0;
    static final double WET_SEA = 62.0;
    private static final int CELL = 32;
    private static final int CREEK_CELL = 48;
    private static final int CACHE_MAX = 64_000;
    private static final double PLUME_MAX_LEN = 480.0;
    private static final double[] NO_COAST = new double[15];
    private static final double[] COS8 = new double[8];
    private static final double[] SIN8 = new double[8];

    static {
        for (int k = 0; k < 8; k++) {
            double a = k * (Math.PI * 0.25);
            COS8[k] = Math.cos(a);
            SIN8[k] = Math.sin(a);
        }
    }

    private static final class Scratch {
        final double[] apply15 = new double[15];
        final double[] sub15 = new double[15];
        final double[] bp3 = new double[3];
        final double[] vs2 = new double[2];
        final double[] crk2 = new double[2];
    }

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private static final class VolcSpit {
        final double vcx, vcz, rLee, spitLen, baseHW, flux;
        final double lx, lz, px, pz, curBend;
        final double maxRad2;
        VolcSpit(double vcx, double vcz, double rLee, double spitLen, double baseHW, double flux,
                 double lx, double lz, double curBend) {
            this.vcx = vcx; this.vcz = vcz;
            this.rLee = rLee; this.spitLen = spitLen;
            this.baseHW = baseHW; this.flux = flux;
            this.lx = lx; this.lz = lz;
            this.px = -lz; this.pz = lx;
            this.curBend = curBend;
            double maxR = rLee + spitLen * 1.34 + baseHW * 2.3 + 28.0;
            this.maxRad2 = maxR * maxR;
        }
    }

    private static final class TidalCreekTree {
        final double minX, maxX, minZ, maxZ;
        // 每 8 个 double 表示一段潮沟: {ax, az, bx, bz, hwA, hwB, bedA, bedB}
        final double[] segs;
        TidalCreekTree(double minX, double maxX, double minZ, double maxZ, double[] segs) {
            this.minX = minX; this.maxX = maxX; this.minZ = minZ; this.maxZ = maxZ;
            this.segs = segs;
        }
    }

    private static final class State {
        final long seed;
        final BoundedGridCache<double[]> cells = new BoundedGridCache<>(CACHE_MAX);
        final BoundedGridCache<Double> hm128 = new BoundedGridCache<>(16_000);
        final BoundedGridCache<Boolean> coast128 = new BoundedGridCache<>(16_000);
        final BoundedGridCache<java.util.List<double[]>> plumes = new BoundedGridCache<>(CACHE_MAX);
        final BoundedGridCache<VolcSpit> volcSpits = new BoundedGridCache<>(16_000);
        final BoundedGridCache<TidalCreekTree> tidalCreeks = new BoundedGridCache<>(24_000);
        final BoundedGridCache<TidalCreekTree> deltaTidalCreeks = new BoundedGridCache<>(8_000);
        final BoundedGridCache<double[]> riverMouths = new BoundedGridCache<>(32_000);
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
     * signedCoastDist, seaNx, seaNz, waveEnergy, rockHard, cliffRetreat, spitProg, beachSuit, stonySuit, sedSupply}}。内陆及深海返回全 0 数组。
     */
    public static double[] info(double x, double z) {
        return evalRawInfo(STATE, x, z, true, true, null);
    }

    /** 零分配写入版 {@link #info(double, double)}：结果直接写入 {@code out15}（非海岸全清 0）并返回 {@code out15}。 */
    public static double[] infoInto(double x, double z, double[] out15) {
        double[] dst = (out15 != null && out15.length >= 15) ? out15 : new double[15];
        if (evalRawInfo(STATE, x, z, true, true, dst) == NO_COAST) {
            java.util.Arrays.fill(dst, 0, 15, 0.0);
        }
        return dst;
    }

    /** 粗尺度 LOD 专用海岸动力学参数查询：跳过小溪/小湖/牛轭湖微缓存探针。 */
    public static double[] infoCoarse(double x, double z) {
        return evalRawInfo(STATE, x, z, true, false, null);
    }

    /** 零分配写入版 {@link #infoCoarse(double, double)}。 */
    public static double[] infoCoarseInto(double x, double z, double[] out15) {
        double[] dst = (out15 != null && out15.length >= 15) ? out15 : new double[15];
        if (evalRawInfo(STATE, x, z, true, false, dst) == NO_COAST) {
            java.util.Arrays.fill(dst, 0, 15, 0.0);
        }
        return dst;
    }

    /** 0.5.0 障壁岛后浅水潟湖连续权重 ∈ [0, 1]，非潟湖返回 0。 */
    public static double lagoonWeight(double x, double z) {
        return lagoonWeightInternal(STATE, x, z, true);
    }

    /** 粗尺度 LOD 专用潟湖权重 ∈ [0, 1]。 */
    public static double lagoonWeightCoarse(double x, double z) {
        return lagoonWeightInternal(STATE, x, z, false);
    }

    private static double riverOutflowInlet(State st, double x, double z) {
        int cx = Math.floorDiv((int) Math.floor(x), 512);
        int cz = Math.floorDiv((int) Math.floor(z), 512);
        java.util.List<double[]> near = plumesNear(st, cx, cz);
        if (near.isEmpty()) return 0.0;
        double best = 0.0;
        for (double[] p : near) {
            double dx = x - p[0], dz = z - p[1];
            double dist = Math.sqrt(dx * dx + dz * dz);
            double rad = 44.0 + 38.0 * p[5];
            if (dist < rad) {
                double w = (1.0 - sstep(0.35 * rad, rad, dist)) * (0.65 + 0.35 * p[5]);
                if (w > best) best = w;
            }
        }
        return best;
    }

    private static void barrierParamsInto(State st, double x, double z, double bar, double waveE, double[] out3) {
        long s = st.seed;
        // 破浪带离岸距由入岸波能主导（强浪在外侧浅水先破碎形成更宽潟湖），辅以温和自然弯曲
        double dBar = -(36.0 + 26.0 * clamp01(waveE)
            + 16.0 * (0.5 + 0.5 * Relief.fbmPublic(s ^ 0xBA42L, x, z, 280.0, 2, 0.5)));
        double barHW = 6.5 + 6.0 * bar;
        // Escoffier 潮棱柱稳定性：潟湖越宽潮棱柱越大，潮汐口越易维持；同时沿岸河口外泄必然冲开障壁口门
        double prismW = sstep(40.0, 72.0, -dBar);
        double inletField = Relief.fbmPublic(s ^ 0x1A1E7L, x, z, 130.0, 2, 0.5);
        double prismOpen = sstep(0.56 - 0.16 * prismW, 0.78 - 0.12 * prismW, inletField);
        double inletOpen = Math.max(prismOpen, riverOutflowInlet(st, x, z));
        out3[0] = dBar;
        out3[1] = barHW;
        out3[2] = inletOpen;
    }

    private static double lagoonWeightInternal(State st, double x, double z, boolean includeFineHydro) {
        if (MacroTerrain.heightMacro(x, z) >= 70.0) return 0.0;
        Scratch sc = SCRATCH.get();
        double[] c = evalRawInfo(st, x, z, true, includeFineHydro, sc.sub15);
        if (c == NO_COAST) return 0.0;
        double d = c[5];
        double best = 0.0;
        if (c[1] > 0.12 && d < -0.5) {
            double bar = c[1];
            double[] bp = sc.bp3;
            barrierParamsInto(st, x, z, bar, c[8], bp);
            double dBar = bp[0], barHW = bp[1], inletOpen = bp[2];
            best = clamp01(bar * sstep(dBar - 2.0, dBar + barHW, d)
                * (1.0 - sstep(-10.0, -1.0, d)) * (1.0 - 0.85 * inletOpen));
        }
        // 沙嘴背海侧封闭/半封闭泻湖（与 apply() 中沙嘴脊线 dSpit 同源）
        if (c[2] > 0.22 && d < 14.0) {
            double spt = c[2], prog = c[11];
            if (prog > 0.20) {
                long s = st.seed;
                double nSpit = 0.5 + 0.5 * Relief.fbmPublic(s ^ 0x59172L, x, z, 140.0, 2, 0.5);
                double sweep = (18.0 + 10.0 * nSpit) * sstep(0.0, 0.75, prog);
                double hook = 11.0 * sstep(0.68, 1.0, prog);
                double dSpit = 2.0 - sweep + hook;
                double spitHW = (5.0 + 4.2 * spt) * (1.0 - 0.35 * sstep(0.70, 1.0, prog));
                if (d > dSpit + 0.4 * spitHW) {
                    double spitLag = clamp01(spt * sstep(0.20, 0.55, prog)
                        * sstep(dSpit + 0.4 * spitHW, dSpit + 1.6 * spitHW, d)
                        * (1.0 - sstep(2.0, 14.0, d)));
                    if (spitLag > best) best = spitLag;
                }
            }
        }
        return best;
    }

    /** 0.5.0 / Wave 4B 高产沙大河河口离岸浑浊泥沙羽流权重 ∈ [0, 1]（含切变浮力锋面卷曲），用于压制近河口清水珊瑚与巨藻。 */
    public static double sedimentPlumeWeight(double x, double z) {
        if (MacroTerrain.heightMacro(x, z) >= 70.0) return 0.0;
        State st = STATE;
        int cx = Math.floorDiv((int) Math.floor(x), 512);
        int cz = Math.floorDiv((int) Math.floor(z), 512);
        java.util.List<double[]> near = plumesNear(st, cx, cz);
        if (near.isEmpty()) return 0.0;
        long s = st.seed;
        double best = 0.0;
        for (double[] p : near) {
            double dx = x - p[0], dz = z - p[1];
            double al = dx * p[2] + dz * p[3];
            double plumeR = p[4];
            if (al < -48.0 || al > plumeR * 1.24) continue;
            double ac = -dx * p[3] + dz * p[2];
            // 浮力锋面切变卷曲：河口近场紧致稳定，外缘随离口距离增长产生真实涡旋锋面起伏
            double uAlong = clamp01(al / Math.max(1.0, plumeR));
            double eddyGrow = sstep(0.08, 0.72, uAlong);
            double latHalf = plumeR * (0.20 + 0.30 * sstep(0.0, 0.55 * plumeR, al));
            double latCurl = 0.0;
            double fwdCurl = 0.0;
            if (eddyGrow > 1e-4) {
                double e1 = Relief.fbmPublic(s ^ 0x9103E1L, x, z, 96.0, 2, 0.5);
                double e2 = Relief.fbmPublic(s ^ 0x9103E2L, x, z, 42.0, 2, 0.5);
                latCurl = (0.30 * e1 + 0.14 * e2) * eddyGrow * latHalf;
                fwdCurl = (0.18 * e1 - 0.09 * e2) * eddyGrow * plumeR;
            }
            double alEff = al + fwdCurl;
            double fwdW = sstep(-48.0, 12.0, alEff) * (1.0 - sstep(0.45 * plumeR, plumeR, alEff));
            double latW = 1.0 - sstep(0.35 * latHalf, latHalf, Math.abs(ac + latCurl));
            double w = p[5] * fwdW * latW;
            if (w > best) best = w;
        }
        return best;
    }

    /**
     * Wave 4B：海岛火山迎风海蚀剥蚀 → 波浪绕射搬运 → 背风波影汇聚而成的火山黑砂/砾石沙嘴权重 ∈ [0, 1]。
     * 严格遵守质量守恒：若迎风侧被海冰封冻或受遮蔽无波能剥蚀，则背风沙嘴恒为 0。
     */
    public static double volcanoLeeSpitWeight(double x, double z) {
        Scratch sc = SCRATCH.get();
        evalVolcanoLeeSpitInto(STATE, x, z, SEA, sc.vs2);
        return sc.vs2[0];
    }

    /** Wave 4B：潮坪 O'Brien 分汊潮沟航道掩膜 ∈ [0, 1]（用于清除主潮道内的红树根阻挡）。 */
    public static double tidalCreekMask(double x, double z) {
        return tidalCreekMask(x, z, 0.0);
    }

    /** Wave 4B / 0.9.0：带 {@code extraBuf} 格岸缘净空缓冲的潮坪 O'Brien 分汊潮沟掩膜 ∈ [0, 1]。 */
    public static double tidalCreekMask(double x, double z, double extraBuf) {
        State st = STATE;
        Scratch sc = SCRATCH.get();
        double[] c = evalRawInfo(st, x, z, false, false, sc.sub15);
        if (c == NO_COAST || c[4] <= 0.15) return 0.0;
        sampleTidalCreekInto(st, x, z, Math.max(0.0, extraBuf), sc.crk2);
        return sc.crk2[0];
    }

    /**
     * 0.9.0 无环三角洲平原 O'Brien 分汊潮沟强度 ∈ [0, 1]（供 {@code AlluvialDeposit.deltaTidalFactor} 与 {@code inDeltaWaterwayBuffer} 共用）。
     * <p>严禁调用 {@code evalCell}/{@code evalRawInfo}/{@code deltaU}/{@code fansNear}/{@code finalHeight}，严格保持 P8 无环与 P6 确定性；
     * 主干潮道锚定于三角洲向海前缘两侧翼（避开中央主河口走廊），保证主河口 100% 畅通、岸坡 C1 平顺（切变 ≪ 12）。</p>
     *
     * @param mo       三角洲河口记录 {@code {mx, mz, dx, dz, q, scale, estuaryW, endX, endZ, endTx, endTz, endHw}}
     * @param fr       扇半径 {@code fanRadius(mo[4], scale)}
     * @param u        扇面椭圆归一半径比 {@code fanU(mo, x, z)}
     * @param extraBuf 额外无根缓冲宽（格）：雕刻传 {@code 0.0}，红树林航道净空传 {@code buf}
     */
    public static double deltaTidalCreekStrength(double x, double z, double[] mo, double fr, double u, double extraBuf) {
        if (mo == null || mo.length < 5 || mo[4] < 12.0 || u <= 0.10 || u >= 1.04 || fr < 16.0) return 0.0;
        State st = STATE;
        double buf = Math.max(0.0, extraBuf);
        TidalCreekTree tr = getDeltaTidalCreekTree(st, mo, fr);
        if (tr == null) return 0.0;
        if (x < tr.minX - buf || x > tr.maxX + buf || z < tr.minZ - buf || z > tr.maxZ + buf) return 0.0;
        double bestStrength = sampleTreeStrengthOnly(tr, x, z, buf);
        if (bestStrength <= 0.0) return 0.0;
        // 在 u=1.04 前平顺退场，与外侧潮坪 tidalCreekMask (deltaU > 1.05) 零叠切
        double env = sstep(10.0, 18.0, mo[4]) * sstep(0.10, 0.26, u) * (1.0 - sstep(0.88, 1.04, u));
        return env * bestStrength;
    }

    /**
     * 0.9.0 共享 512m 河口索引记录（严格无环，按 {@code (ax, az)} 缓存一次供 {@code CoastalDynamics.plumesNear} 与 {@code AlluvialDeposit.fansNear} 复用）：
     * {@code {mx, mz, dx, dz, q, sedFlux, endX, endZ, endTx, endTz, endHw, waveE, seaCliffW}}；无有效入海河口（{@code q < 4.0}）返回 {@code null}。
     */
    public static double[] riverMouthRecord(int ax, int az) {
        return riverMouthRecord(STATE, ax, az);
    }

    private static double[] riverMouthRecord(State st, int ax, int az) {
        long k = HashKeys.of(ax, az);
        Object raw = st.riverMouths.getRawByKey(k, true);
        if (raw != null) {
            return BoundedGridCache.isNullSentinel(raw) ? null : (double[]) raw;
        }
        double[] mo = MacroHydro.mouthAt(ax, az);
        double[] rec = null;
        if (mo != null && mo[4] >= 4.0) {
            double mx = mo[0], mz = mo[1], dx = mo[2], dz = mo[3], q = mo[4];
            double sedFlux = mo.length > 5 ? mo[5] : MacroHydro.cellSedFlux(ax, az);
            double endX = mo.length > 10 ? mo[6] : mx;
            double endZ = mo.length > 10 ? mo[7] : mz;
            double endTx = mo.length > 10 ? mo[8] : dx;
            double endTz = mo.length > 10 ? mo[9] : dz;
            double endHw = mo.length > 10 ? mo[10] : com.wegener.hydro.Discharge.halfWidth(q);
            double waveE = mouthWaveEnergy(mx, mz, dx, dz);
            double seaCliffW = seaCliffMouthWeightWithWave(mx, mz, dx, dz, waveE);
            rec = new double[]{mx, mz, dx, dz, q, sedFlux, endX, endZ, endTx, endTz, endHw, waveE, seaCliffW};
        }
        return st.riverMouths.putIfAbsentAndGetByKey(k, rec);
    }

    private static VolcSpit getVolcSpit(State st, double[] vo) {
        long vk = MacroTerrain.volcanoKey(vo);
        Object raw = st.volcSpits.getRawByKey(vk, true);
        if (raw != null) {
            return BoundedGridCache.isNullSentinel(raw) ? null : (VolcSpit) raw;
        }
        VolcSpit sp = validateVolcSpit(st.seed, vo);
        return st.volcSpits.putIfAbsentAndGetByKey(vk, sp);
    }

    private static VolcSpit validateVolcSpit(long seed, double[] vo) {
        if (vo.length > 7 && vo[7] == 2) return null; // 破火山口跳过
        double vcx = vo[0], vcz = vo[1], rad = vo[2];
        if (rad < 90.0) return null;
        double hCenter = MacroTerrain.height(vcx, vcz);
        if (hCenter < 68.0) return null;
        if (MacroHydro.inlandSea(vcx, vcz)) return null;
        if (CoralAtolls.atollFade(vcx, vcz) < 0.85) return null;

        // 双季主导波浪入射上风单位向量 (wx, wz)：指向迎浪方向
        double[] uwS = MacroClimate.seasonalWindUpwind(vcx, vcz, true);
        double[] uwW = MacroClimate.seasonalWindUpwind(vcx, vcz, false);
        double wx = 0.5 * (uwS[0] + uwW[0]), wz = 0.5 * (uwS[1] + uwW[1]);
        double wl = Math.sqrt(wx * wx + wz * wz);
        if (wl < 0.15) {
            double[] wPub = MacroClimate.windUpwindPublic(vcz);
            wx = wPub[0]; wz = wPub[1];
        } else {
            wx /= wl; wz /= wl;
        }

        // 探测迎风岸与背风岸实际岸线半径，确认确实为出海火山岛（两侧均通开阔海面）
        double rWind = Double.NaN, rLee = Double.NaN;
        double rStart = Math.max(36.0, 0.25 * rad);
        double rEnd = rad * 1.18;
        for (double r = rStart; r <= rEnd; r += 8.0) {
            if (Double.isNaN(rWind) && Relief.macroHeightApprox(vcx + r * wx, vcz + r * wz) <= WET_SEA) {
                rWind = r;
            }
            if (Double.isNaN(rLee) && Relief.macroHeightApprox(vcx - r * wx, vcz - r * wz) <= WET_SEA) {
                rLee = r;
            }
            if (!Double.isNaN(rWind) && !Double.isNaN(rLee)) break;
        }
        if (Double.isNaN(rWind) || Double.isNaN(rLee)) return null;
        if (Relief.macroHeightApprox(vcx + (rWind + 64.0) * wx, vcz + (rWind + 64.0) * wz) >= 62.0) return null;
        if (Relief.macroHeightApprox(vcx - (rLee + 64.0) * wx, vcz - (rLee + 64.0) * wz) >= 62.0) return null;
        if (Relief.macroHeightApprox(vcx - (rLee + 128.0) * wx, vcz - (rLee + 128.0) * wz) >= 62.5) return null;

        // 迎风面真实波浪入射能量：海冰封冻或深湾遮蔽 -> 迎风无剥蚀 -> 背风无沙嘴（质量守恒）
        double windE = mouthWaveEnergy(vcx + rWind * wx, vcz + rWind * wz, wx, wz);
        if (windE < 0.25) return null;

        double ageJ = vo[4];
        // 年轻火山碎屑锥（如 Surtsey）松散凝灰岩易蚀高产沙，中老死火山持续剥蚀供沙
        double erod = ageJ <= 0.5 ? 1.00 : (ageJ <= 1.5 ? 0.86 : 0.70);
        double flux = clamp01((windE - 0.22) / 0.62) * erod * sstep(68.0, 92.0, hCenter);
        if (flux < 0.12) return null;

        // 背风汇聚轴 = 下风方向 (-wx, -wz) 叠加 2D 表层洋流轻微偏转
        double[] cur = MacroClimate.oceanCurrentVector(vcx - (rLee + 48.0) * wx, vcz - (rLee + 48.0) * wz);
        double curSpd = Math.sqrt(cur[0] * cur[0] + cur[1] * cur[1]);
        double curW = 0.22 * sstep(0.05, 0.50, curSpd);
        double lx = -wx, lz = -wz;
        double curCross = 0.0;
        if (curSpd > 1e-6) {
            double cux = cur[0] / curSpd, cuz = cur[1] / curSpd;
            curCross = cux * (-lz) + cuz * lx;
            lx = (1.0 - curW) * (-wx) + curW * cux;
            lz = (1.0 - curW) * (-wz) + curW * cuz;
            double ll = Math.sqrt(lx * lx + lz * lz);
            if (ll > 1e-6) { lx /= ll; lz /= ll; } else { lx = -wx; lz = -wz; }
        }

        double scale = clamp(0.75, 1.35, rLee / 190.0);
        double spitLen = (52.0 + 68.0 * flux) * scale;
        double baseHW = (34.0 + 26.0 * flux) * scale;
        double curBend = clamp(-1.0, 1.0, curCross) * (8.0 + 12.0 * flux) * scale;
        return new VolcSpit(vcx, vcz, rLee, spitLen, baseHW, flux, lx, lz, curBend);
    }

    /** 写出 {emergentWeight ∈ [0,1], blendedTargetHeight}（严格 C1 连续，从任意水深 h 平滑过渡至浅滩裙与沙嘴脊，零台阶断崖）。 */
    private static void evalVolcanoLeeSpitInto(State st, double x, double z, double curH, double[] best) {
        best[0] = 0.0;
        best[1] = curH;
        double[][] cands = MacroTerrain.volcanoCandidates(x, z);
        if (cands.length == 0) return;
        for (double[] vo : cands) {
            double dx = x - vo[0], dz = z - vo[1];
            double maxQuick = vo[2] * 3.0 + 380.0;
            if (dx * dx + dz * dz > maxQuick * maxQuick) continue;
            VolcSpit sp = getVolcSpit(st, vo);
            if (sp == null) continue;
            if (dx * dx + dz * dz > sp.maxRad2) continue;

            double s0 = sp.rLee - 22.0;
            double along = dx * sp.lx + dz * sp.lz;
            if (along < s0 - 18.0 || along > s0 + sp.spitLen * 1.32) continue;
            double u = (along - s0) / sp.spitLen;
            double uC = clamp01(u);
            double across = dx * sp.px + dz * sp.pz - sp.curBend * uC * uC;
            double absAc = Math.abs(across);

            // 凹弧三角尖嘴轮廓（波浪绕射双侧汇聚）：根部平顺外扩接岛岸，向远端收尖成角
            double hw = sp.baseHW * Math.pow(1.0 - uC, 1.38) + 4.5 * (1.0 - uC);
            double rootFade = sstep(-18.0, 6.0, along - s0);
            double tipFade = 1.0 - sstep(0.92, 1.05, u);
            double emEnv = rootFade * tipFade * (1.0 - sstep(0.35 * hw, 1.15 * hw, absAc));

            // 水下玄武岩碎屑浅滩裙（以 skirtEnv 从原地水深 curH 严格 C1 连续抬升，绝不产生台阶断崖）
            double skirtHW = Math.max(24.0, hw * 2.15 + 22.0 * (1.0 - uC));
            double skirtEnv = rootFade * (1.0 - sstep(0.82, 1.30, u))
                * (1.0 - sstep(0.20 * skirtHW, skirtHW, absAc));
            if (skirtEnv <= 1e-4 && emEnv <= 1e-4) continue;

            double apronTarget = curH + Math.max(0.0, 62.2 - curH) * skirtEnv;
            double targetH = apronTarget;
            if (emEnv > 1e-4) {
                double micro = 0.35 * Relief.fbmPublic(st.seed ^ 0x701C51L, x, z, 18.0, 2, 0.5);
                double crestH = 63.35 + (1.75 + 0.55 * sp.flux) * (1.0 - 0.35 * uC) + micro;
                targetH = apronTarget + Math.max(0.0, crestH - apronTarget) * emEnv;
            }
            if (emEnv > best[0]) best[0] = emEnv;
            if (targetH > best[1]) best[1] = targetH;
        }
    }

    private static TidalCreekTree getTidalCreekTree(State st, int gx, int gz) {
        long k = HashKeys.of(gx, gz);
        Object raw = st.tidalCreeks.getRawByKey(k, true);
        if (raw != null) {
            return BoundedGridCache.isNullSentinel(raw) ? null : (TidalCreekTree) raw;
        }
        TidalCreekTree tr = buildTidalCreekTree(st, gx, gz);
        return st.tidalCreeks.putIfAbsentAndGetByKey(k, tr);
    }

    private static TidalCreekTree getDeltaTidalCreekTree(State st, double[] mo, double fr) {
        int rx = (int) Math.round(mo[0]);
        int rz = (int) Math.round(mo[1]);
        long k = HashKeys.of(rx, rz);
        Object raw = st.deltaTidalCreeks.getRawByKey(k, true);
        if (raw != null) {
            return BoundedGridCache.isNullSentinel(raw) ? null : (TidalCreekTree) raw;
        }
        TidalCreekTree tr = buildDeltaTidalCreekTree(st.seed, rx, rz, mo, fr);
        return st.deltaTidalCreeks.putIfAbsentAndGetByKey(k, tr);
    }

    private static double deltaFanRadiusAtAng(double mx, double mz, double fr, double ang) {
        double lobe = 1.0 + 0.10 * Math.cos(3.0 * ang + mx * 0.01) + 0.05 * Math.cos(5.0 * ang + mz * 0.013);
        double ca = Math.cos(ang), sa = Math.sin(ang);
        double aSemi = ca >= 0.0 ? (1.25 * fr) : (0.42 * fr);
        double ua = ca / aSemi, uc = sa / (0.90 * fr);
        double denom = Math.sqrt(ua * ua + uc * uc);
        return denom > 1e-9 ? lobe / denom : fr;
    }

    private static double deltaFanLocalU(double mx, double mz, double fr, double al, double ac) {
        double ang = Math.atan2(ac, al);
        double lobe = 1.0 + 0.10 * Math.cos(3.0 * ang + mx * 0.01) + 0.05 * Math.cos(5.0 * ang + mz * 0.013);
        double aSemi = al >= 0.0 ? (1.25 * fr) : (0.42 * fr);
        double ua = al / aSemi, uc = ac / (0.90 * fr);
        return Math.sqrt(ua * ua + uc * uc) / lobe;
    }

    /**
     * 0.9.0：在三角洲向海扇缘两翼锚定 O'Brien 潮棱柱分汊潮沟树（中扇 2 主干 + 支沟，大扇 4 主干 + 支沟）。
     * 完全无环，仅依赖 {@code (seed, mo, fr)}，严格避让主河道口门走廊，保证 0 河口封堵与光滑 C1 潮沟岸坡。
     */
    private static TidalCreekTree buildDeltaTidalCreekTree(long s, int rx, int rz, double[] mo, double fr) {
        double mx = mo[0], mz = mo[1];
        double ux = mo[2], uz = mo[3];
        double uLen = Math.sqrt(ux * ux + uz * uz);
        if (uLen < 1e-6) return null;
        ux /= uLen; uz /= uLen;
        double px = -uz, pz = ux;
        double q = mo[4];

        // 估算主河道出扇方位（用于留出主河道安全走廊，不干扰主航道与中央拦门沙）
        double mainAng = 0.0;
        double mainClear = Math.max(18.0, (mo.length >= 12 ? mo[11] : 6.0) * 1.8 + 10.0);
        if (mo.length >= 12) {
            double ex = mo[7] - mx + 0.35 * fr * mo[9];
            double ez = mo[8] - mz + 0.35 * fr * mo[10];
            double eAl = ex * ux + ez * uz;
            double eAc = ex * px + ez * pz;
            if (eAl > 1.0) {
                mainAng = clamp(-0.50, 0.50, Math.atan2(eAc, eAl));
            }
        }
        double mainCos = Math.cos(mainAng), mainSin = Math.sin(mainAng);

        int trunksPerFlank = q >= 26.0 ? 2 : 1;
        int nTrunks = trunksPerFlank * 2;
        double segLen = clamp(9.0, 18.0, fr * 0.115);
        double bSegLen = segLen * 0.78;
        double qWidthBonus = 1.05 * sstep(16.0, 60.0, q);
        double prismRef = Math.max(64.0, fr * 0.72);

        double[] segBuf = new double[nTrunks * 24 * 8];
        int ptr = 0;
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;

        for (int ti = 0; ti < nTrunks; ti++) {
            double side = (ti & 1) == 0 ? 1.0 : -1.0;
            int rank = ti >>> 1; // 0 = 内侧翼主潮沟, 1 = 外侧翼主潮沟（大扇）
            double hAng = hash01(s, rx + ti * 13, rz - ti * 17, 0xDE1701L);
            double offsetAng;
            if (trunksPerFlank == 1) {
                offsetAng = 0.50 + 0.30 * hAng;
            } else {
                offsetAng = rank == 0 ? (0.40 + 0.20 * hAng) : (0.86 + 0.24 * hAng);
            }
            double anchorAng = clamp(-1.26, 1.26, mainAng + side * offsetAng);
            if (Math.abs(anchorAng - mainAng) < 0.34) continue;

            double rRim = deltaFanRadiusAtAng(mx, mz, fr, anchorAng);
            double ca = Math.cos(anchorAng), sa = Math.sin(anchorAng);
            // 起点从扇缘外侧 u=1.08 伸入海水，保证潮沟与外海天然畅通相连
            double startAl = 1.08 * rRim * ca, startAc = 1.08 * rRim * sa;
            double rimAl = 0.98 * rRim * ca, rimAc = 0.98 * rRim * sa;
            // 内伸目标：沿本翼略向内弧弯曲收敛至扇中内侧（u≈0.26），避免直冲主河口轴线
            double tgtAng = anchorAng * 0.88 + side * 0.08;
            double rTgt = deltaFanRadiusAtAng(mx, mz, fr, tgtAng);
            double tgtAl = 0.26 * rTgt * Math.cos(tgtAng);
            double tgtAc = 0.26 * rTgt * Math.sin(tgtAng);
            double baseInAng = Math.atan2(tgtAc - rimAc, tgtAl - rimAl);
            double ph = 2.0 * Math.PI * hash01(s, rx + ti * 29, rz + ti * 31, 0xDE1702L);
            int maxSteps = clampInt(5, 8, (int) Math.round((0.76 * rRim) / segLen));

            double[] tAl = new double[maxSteps + 2];
            double[] tAc = new double[maxSteps + 2];
            tAl[0] = startAl; tAc[0] = startAc;
            tAl[1] = rimAl; tAc[1] = rimAc;
            int nT = 2;
            double curAng = baseInAng;
            for (int step = 1; step <= maxSteps; step++) {
                double steer = 0.26 * Math.sin(step * 0.85 + ph);
                double ang = curAng + steer;
                double nAl = tAl[nT - 1] + segLen * Math.cos(ang);
                double nAc = tAc[nT - 1] + segLen * Math.sin(ang);
                if (nAl < 0.05 * fr) break;
                double uNow = deltaFanLocalU(mx, mz, fr, nAl, nAc);
                if (uNow < 0.20 || uNow > 1.06) break;
                double dMain = Math.abs(-nAl * mainSin + nAc * mainCos);
                if (dMain < mainClear) break;
                tAl[nT] = nAl; tAc[nT] = nAc;
                nT++;
                curAng = baseInAng + 0.45 * (ang - baseInAng);
            }
            if (nT < 4) continue;

            int[] brRoots = nT >= 7 ? new int[]{2, 4, 6} : (nT >= 5 ? new int[]{2, 3, 4} : new int[]{2, 3});
            double[][] brAl = new double[brRoots.length][6];
            double[][] brAc = new double[brRoots.length][6];
            int[] brN = new int[brRoots.length];
            double[] extraPrism = new double[nT];
            double bSign = hash01(s, rx + ti * 7, rz + ti * 11, 0xDE1703L) < 0.5 ? 1.0 : -1.0;

            for (int b = 0; b < brRoots.length; b++) {
                int ri = brRoots[b];
                if (ri >= nT - 1) continue;
                double tDir = Math.atan2(tAc[ri] - tAc[ri - 1], tAl[ri] - tAl[ri - 1]);
                double deltaAng = bSign * (0.58 + 0.16 * hash01(s, rx + ti * 19, rz + b * 23, 0xDE1710L));
                bSign = -bSign;
                brAl[b][0] = tAl[ri]; brAc[b][0] = tAc[ri];
                int bn = 1;
                int bSteps = 3 + (int) Math.floor(2.5 * hash01(s, rx + ti * 37, rz + b * 41, 0xDE1720L));
                for (int k = 1; k <= bSteps; k++) {
                    // 支沟根部沿主沟切向渐进偏转（k=1 仅偏 38%，k=2 偏 78%），配合两遍 Chaikin 彻底消除生硬 V 字折角
                    double turnF = k == 1 ? 0.38 : (k == 2 ? 0.78 : 1.0);
                    double a = tDir + deltaAng * turnF + 0.20 * Math.sin(k * 1.1 + ph + b);
                    double nAl = brAl[b][bn - 1] + bSegLen * Math.cos(a);
                    double nAc = brAc[b][bn - 1] + bSegLen * Math.sin(a);
                    if (nAl < 0.05 * fr) break;
                    double uB = deltaFanLocalU(mx, mz, fr, nAl, nAc);
                    if (uB < 0.20 || uB > 1.04) break;
                    double dMain = Math.abs(-nAl * mainSin + nAc * mainCos);
                    if (dMain < mainClear) break;
                    brAl[b][bn] = nAl; brAc[b][bn] = nAc;
                    bn++;
                }
                if (bn >= 2) {
                    brN[b] = bn;
                    double bLen = (bn - 1) * bSegLen;
                    for (int k = 0; k <= ri; k++) extraPrism[k] += bLen;
                }
            }

            double[] tHw = new double[nT];
            double[] tBed = new double[nT];
            for (int i = 0; i < nT; i++) {
                double remLen = (nT - 1 - i) * segLen + extraPrism[i];
                double prism = clamp01(remLen / prismRef);
                tHw[i] = 1.35 + (2.35 + qWidthBonus) * Math.pow(prism, 0.50);
                tBed[i] = 61.85 - 0.50 * Math.pow(prism, 0.38);
            }
            // 两遍 Chaikin 切角平滑，使潮沟沿势流弧线自然弯曲（彻底消除生硬直线折角网格）
            double[][] smT = smoothTidalPolyline(tAl, tAc, tHw, tBed, nT);
            int snT = smT[0].length;
            for (int i = 0; i < snT - 1; i++) {
                double ax = mx + smT[0][i] * ux + smT[1][i] * px;
                double az = mz + smT[0][i] * uz + smT[1][i] * pz;
                double bx = mx + smT[0][i + 1] * ux + smT[1][i + 1] * px;
                double bz = mz + smT[0][i + 1] * uz + smT[1][i + 1] * pz;
                double pad = Math.max(smT[2][i], smT[2][i + 1]) + 3.5;
                minX = Math.min(minX, Math.min(ax, bx) - pad);
                maxX = Math.max(maxX, Math.max(ax, bx) + pad);
                minZ = Math.min(minZ, Math.min(az, bz) - pad);
                maxZ = Math.max(maxZ, Math.max(az, bz) + pad);
                if (ptr + 8 > segBuf.length) segBuf = java.util.Arrays.copyOf(segBuf, segBuf.length * 2);
                segBuf[ptr++] = ax; segBuf[ptr++] = az; segBuf[ptr++] = bx; segBuf[ptr++] = bz;
                segBuf[ptr++] = smT[2][i]; segBuf[ptr++] = smT[2][i + 1]; segBuf[ptr++] = smT[3][i]; segBuf[ptr++] = smT[3][i + 1];
            }
            for (int b = 0; b < brRoots.length; b++) {
                int bn = brN[b];
                if (bn < 2) continue;
                double[] bHwArr = new double[bn];
                double[] bBedArr = new double[bn];
                for (int k = 0; k < bn; k++) {
                    double pK = clamp01(((bn - 1 - k) * bSegLen) / prismRef);
                    bHwArr[k] = 1.15 + (1.75 + 0.55 * qWidthBonus) * Math.pow(pK, 0.50);
                    bBedArr[k] = 61.95 - 0.45 * Math.pow(pK, 0.38);
                }
                double[][] smB = smoothTidalPolyline(brAl[b], brAc[b], bHwArr, bBedArr, bn);
                int sbn = smB[0].length;
                for (int k = 0; k < sbn - 1; k++) {
                    double ax = mx + smB[0][k] * ux + smB[1][k] * px;
                    double az = mz + smB[0][k] * uz + smB[1][k] * pz;
                    double bx = mx + smB[0][k + 1] * ux + smB[1][k + 1] * px;
                    double bz = mz + smB[0][k + 1] * uz + smB[1][k + 1] * pz;
                    double pad = Math.max(smB[2][k], smB[2][k + 1]) + 3.5;
                    minX = Math.min(minX, Math.min(ax, bx) - pad);
                    maxX = Math.max(maxX, Math.max(ax, bx) + pad);
                    minZ = Math.min(minZ, Math.min(az, bz) - pad);
                    maxZ = Math.max(maxZ, Math.max(az, bz) + pad);
                    if (ptr + 8 > segBuf.length) segBuf = java.util.Arrays.copyOf(segBuf, segBuf.length * 2);
                    segBuf[ptr++] = ax; segBuf[ptr++] = az; segBuf[ptr++] = bx; segBuf[ptr++] = bz;
                    segBuf[ptr++] = smB[2][k]; segBuf[ptr++] = smB[2][k + 1]; segBuf[ptr++] = smB[3][k]; segBuf[ptr++] = smB[3][k + 1];
                }
            }
        }
        if (ptr == 0) return null;
        return new TidalCreekTree(minX, maxX, minZ, maxZ, java.util.Arrays.copyOf(segBuf, ptr));
    }

    /** 2 遍 Chaikin 切角细分，消除三角洲潮沟折线尖角。 */
    private static double[][] smoothTidalPolyline(double[] al, double[] ac, double[] hw, double[] bed, int len) {
        double[] a = java.util.Arrays.copyOf(al, len);
        double[] b = java.util.Arrays.copyOf(ac, len);
        double[] w = java.util.Arrays.copyOf(hw, len);
        double[] d = java.util.Arrays.copyOf(bed, len);
        for (int pass = 0; pass < 2 && a.length >= 3; pass++) {
            int n = a.length;
            int m = (n - 1) * 2;
            double[] na = new double[m], nb = new double[m], nw = new double[m], nd = new double[m];
            na[0] = a[0]; nb[0] = b[0]; nw[0] = w[0]; nd[0] = d[0];
            int k = 1;
            for (int i = 0; i < n - 1; i++) {
                if (i > 0) {
                    na[k] = 0.75 * a[i] + 0.25 * a[i + 1];
                    nb[k] = 0.75 * b[i] + 0.25 * b[i + 1];
                    nw[k] = 0.75 * w[i] + 0.25 * w[i + 1];
                    nd[k] = 0.75 * d[i] + 0.25 * d[i + 1];
                    k++;
                }
                if (i < n - 2) {
                    na[k] = 0.25 * a[i] + 0.75 * a[i + 1];
                    nb[k] = 0.25 * b[i] + 0.75 * b[i + 1];
                    nw[k] = 0.25 * w[i] + 0.75 * w[i + 1];
                    nd[k] = 0.25 * d[i] + 0.75 * d[i + 1];
                    k++;
                }
            }
            na[k] = a[n - 1]; nb[k] = b[n - 1]; nw[k] = w[n - 1]; nd[k] = d[n - 1];
            k++;
            a = java.util.Arrays.copyOf(na, k);
            b = java.util.Arrays.copyOf(nb, k);
            w = java.util.Arrays.copyOf(nw, k);
            d = java.util.Arrays.copyOf(nd, k);
        }
        return new double[][]{a, b, w, d};
    }

    private static double sampleTreeStrengthOnly(TidalCreekTree tr, double x, double z, double extraBuf) {
        double bestStrength = 0.0;
        double[] segs = tr.segs;
        for (int i = 0; i < segs.length; i += 8) {
            double ax = segs[i], az = segs[i + 1], bx = segs[i + 2], bz = segs[i + 3];
            double abx = bx - ax, abz = bz - az;
            double ab2 = abx * abx + abz * abz;
            double t = ab2 > 1e-6 ? clamp01(((x - ax) * abx + (z - az) * abz) / ab2) : 0.0;
            double px = ax + abx * t, pz = az + abz * t;
            double dpx = x - px, dpz = z - pz;
            double hw = segs[i + 4] + (segs[i + 5] - segs[i + 4]) * t;
            double reach = hw + 2.4 + extraBuf;
            double dist2 = dpx * dpx + dpz * dpz;
            if (dist2 >= reach * reach) continue;
            double prof = 1.0 - sstep(0.15 * hw, reach, Math.sqrt(dist2));
            if (prof > bestStrength) bestStrength = prof;
        }
        return bestStrength;
    }

    private static int clampInt(int lo, int hi, int v) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static double hash01(long seed, int a, int b, long salt) {
        long h = seed * 0x9E3779B97F4A7C15L ^ (a * 0xBF58476D1CE4E5B9L) ^ (b * 0x94D049BB133111EBL) ^ salt;
        h ^= h >>> 30;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    /**
     * Wave 4B：在低波能隐蔽潮坪湾口锚定 O'Brien 潮棱柱分汊潮沟树（1 条主干潮道 + 2–3 条严格汇入主干的次级支沟）。
     * 仅调用已缓存 32m cell 与 macroHeightApprox，零递归、严格 O(1) 与 P6 确定性。
     */
    private static TidalCreekTree buildTidalCreekTree(State st, int gx, int gz) {
        double cx = (gx + 0.5) * CREEK_CELL;
        double cz = (gz + 0.5) * CREEK_CELL;
        double[] c0 = cell(st, Math.floorDiv((int) Math.floor(cx), CELL), Math.floorDiv((int) Math.floor(cz), CELL));
        if (c0 == NO_COAST || c0[4] < 0.28 || c0[0] > 0.18) return null;
        if (Math.abs(c0[5]) > 44.0) return null;

        long s = st.seed;
        double jx = (hash01(s, gx, gz, 0x71DC01L) - 0.5) * 32.0;
        double jz = (hash01(s, gx, gz, 0x71DC02L) - 0.5) * 32.0;
        double px0 = cx + jx, pz0 = cz + jz;
        double[] c = evalRawInfo(st, px0, pz0, false, false, SCRATCH.get().sub15);
        if (c == NO_COAST || c[4] < 0.34 || c[0] > 0.15 || c[8] > 0.48) return null;

        double seaNx = c[6], seaNz = c[7];
        if (Math.sqrt(seaNx * seaNx + seaNz * seaNz) < 0.5) return null;
        // 将起点精准锚定于海陆交界岸线（signedD = 0）
        double mx = px0 + seaNx * c[5];
        double mz = pz0 + seaNz * c[5];
        if (Relief.macroHeightApprox(mx + 14.0 * seaNx, mz + 14.0 * seaNz) >= 62.6) return null;
        if (Relief.macroHeightApprox(mx - 10.0 * seaNx, mz - 10.0 * seaNz) > 66.8) return null;
        if (MacroHydro.riverEdgeDistance(mx, mz) < 28.0) return null;

        double inX = -seaNx, inZ = -seaNz;
        double baseAng = Math.atan2(inZ, inX);
        double ph = 2.0 * Math.PI * hash01(s, gx, gz, 0x71DC03L);
        double segLen = 7.0;
        int maxSteps = 6 + (int) Math.floor(4.5 * c[4]); // 6..10 段（42..70m 向陆穿透）

        // 起点从岸线外海侧 10m 开口引入，保证湾口天然与海水畅通相连
        double[] tx = new double[maxSteps + 2];
        double[] tz = new double[maxSteps + 2];
        tx[0] = mx + 10.0 * seaNx;
        tz[0] = mz + 10.0 * seaNz;
        tx[1] = mx;
        tz[1] = mz;
        int nTrunk = 2;
        double curAng = baseAng;
        for (int i = 1; i <= maxSteps; i++) {
            double steer = 0.28 * Math.sin(i * 0.85 + ph);
            double ang = curAng + steer;
            double nx = tx[nTrunk - 1] + segLen * Math.cos(ang);
            double nz = tz[nTrunk - 1] + segLen * Math.sin(ang);
            if (Relief.macroHeightApprox(nx, nz) > 66.8) break;
            tx[nTrunk] = nx;
            tz[nTrunk] = nz;
            nTrunk++;
            curAng = baseAng + 0.45 * (ang - baseAng);
        }
        if (nTrunk < 4) return null;

        // 收集分支：在主干节点 2, 3, (5) 处按 ±(36°..46°) 物理分叉角派生次级潮沟
        int[] brRoots = nTrunk >= 7 ? new int[]{2, 4, 6} : (nTrunk >= 5 ? new int[]{2, 3, 4} : new int[]{2, 3});
        double[][] brX = new double[brRoots.length][6];
        double[][] brZ = new double[brRoots.length][6];
        int[] brN = new int[brRoots.length];
        double[] extraPrismAtNode = new double[nTrunk];
        double sideSign = hash01(s, gx, gz, 0x71DC04L) < 0.5 ? 1.0 : -1.0;

        for (int b = 0; b < brRoots.length; b++) {
            int ri = brRoots[b];
            if (ri >= nTrunk - 1) continue;
            double tAng = Math.atan2(tz[ri] - tz[ri - 1], tx[ri] - tx[ri - 1]);
            double forkAng = tAng + sideSign * (0.64 + 0.16 * hash01(s, gx, gz, 0x71DC10L + b));
            sideSign = -sideSign;
            brX[b][0] = tx[ri];
            brZ[b][0] = tz[ri];
            int bn = 1;
            int bSteps = 3 + (int) Math.floor(2.5 * hash01(s, gx, gz, 0x71DC20L + b));
            for (int k = 1; k <= bSteps; k++) {
                double a = forkAng + 0.22 * Math.sin(k * 1.1 + ph + b);
                double nx = brX[b][bn - 1] + 6.0 * Math.cos(a);
                double nz = brZ[b][bn - 1] + 6.0 * Math.sin(a);
                if (Relief.macroHeightApprox(nx, nz) > 66.8) break;
                brX[b][bn] = nx;
                brZ[b][bn] = nz;
                bn++;
            }
            if (bn >= 2) {
                brN[b] = bn;
                double bLen = (bn - 1) * 6.0;
                for (int k = 0; k <= ri; k++) extraPrismAtNode[k] += bLen;
            }
        }

        // O'Brien 潮棱柱幂律计算每节点上游汇潮长度 -> 半宽与底床高程
        int totalSegs = (nTrunk - 1);
        for (int b = 0; b < brRoots.length; b++) if (brN[b] >= 2) totalSegs += (brN[b] - 1);
        double[] segs = new double[totalSegs * 8];
        int ptr = 0;
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;

        double[] tHw = new double[nTrunk];
        double[] tBed = new double[nTrunk];
        for (int i = 0; i < nTrunk; i++) {
            double remLen = (nTrunk - 1 - i) * segLen + extraPrismAtNode[i];
            double prism = clamp01(remLen / 64.0);
            tHw[i] = 1.25 + 2.85 * Math.pow(prism, 0.50);
            tBed[i] = 62.25 - 2.05 * Math.pow(prism, 0.38);
        }
        for (int i = 0; i < nTrunk - 1; i++) {
            double ax = tx[i], az = tz[i], bx = tx[i + 1], bz = tz[i + 1];
            double pad = Math.max(tHw[i], tHw[i + 1]) + 3.5;
            minX = Math.min(minX, Math.min(ax, bx) - pad);
            maxX = Math.max(maxX, Math.max(ax, bx) + pad);
            minZ = Math.min(minZ, Math.min(az, bz) - pad);
            maxZ = Math.max(maxZ, Math.max(az, bz) + pad);
            segs[ptr++] = ax; segs[ptr++] = az; segs[ptr++] = bx; segs[ptr++] = bz;
            segs[ptr++] = tHw[i]; segs[ptr++] = tHw[i + 1]; segs[ptr++] = tBed[i]; segs[ptr++] = tBed[i + 1];
        }
        for (int b = 0; b < brRoots.length; b++) {
            int bn = brN[b];
            if (bn < 2) continue;
            for (int k = 0; k < bn - 1; k++) {
                double pA = clamp01(((bn - 1 - k) * 6.0) / 64.0);
                double pB = clamp01(((bn - 2 - k) * 6.0) / 64.0);
                double hwA = 1.15 + 2.15 * Math.pow(pA, 0.50);
                double hwB = 1.15 + 2.15 * Math.pow(pB, 0.50);
                double bedA = 62.30 - 1.65 * Math.pow(pA, 0.38);
                double bedB = 62.30 - 1.65 * Math.pow(pB, 0.38);
                double ax = brX[b][k], az = brZ[b][k], bx = brX[b][k + 1], bz = brZ[b][k + 1];
                double pad = Math.max(hwA, hwB) + 3.5;
                minX = Math.min(minX, Math.min(ax, bx) - pad);
                maxX = Math.max(maxX, Math.max(ax, bx) + pad);
                minZ = Math.min(minZ, Math.min(az, bz) - pad);
                maxZ = Math.max(maxZ, Math.max(az, bz) + pad);
                segs[ptr++] = ax; segs[ptr++] = az; segs[ptr++] = bx; segs[ptr++] = bz;
                segs[ptr++] = hwA; segs[ptr++] = hwB; segs[ptr++] = bedA; segs[ptr++] = bedB;
            }
        }
        return new TidalCreekTree(minX, maxX, minZ, maxZ, segs);
    }

    /** 写出 {creekStrength ∈ [0,1], targetBedY}。 */
    private static void sampleTidalCreekInto(State st, double x, double z, double[] out2) {
        sampleTidalCreekInto(st, x, z, 0.0, out2);
    }

    /** 写出 {creekStrength ∈ [0,1], targetBedY}（支持 {@code extraBuf} 格岸缘净空扩展）。 */
    private static void sampleTidalCreekInto(State st, double x, double z, double extraBuf, double[] out2) {
        int gx0 = Math.floorDiv((int) Math.floor(x), CREEK_CELL);
        int gz0 = Math.floorDiv((int) Math.floor(z), CREEK_CELL);
        double bestStrength = 0.0;
        double bestBed = Double.POSITIVE_INFINITY;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                TidalCreekTree tr = getTidalCreekTree(st, gx0 + dx, gz0 + dz);
                if (tr == null || x < tr.minX - extraBuf || x > tr.maxX + extraBuf
                    || z < tr.minZ - extraBuf || z > tr.maxZ + extraBuf) continue;
                double[] segs = tr.segs;
                for (int i = 0; i < segs.length; i += 8) {
                    double ax = segs[i], az = segs[i + 1], bx = segs[i + 2], bz = segs[i + 3];
                    double abx = bx - ax, abz = bz - az;
                    double ab2 = abx * abx + abz * abz;
                    double t = ab2 > 1e-6 ? clamp01(((x - ax) * abx + (z - az) * abz) / ab2) : 0.0;
                    double px = ax + abx * t, pz = az + abz * t;
                    double dpx = x - px, dpz = z - pz;
                    double hw = segs[i + 4] + (segs[i + 5] - segs[i + 4]) * t;
                    double reach = hw + 2.4 + extraBuf;
                    double dist2 = dpx * dpx + dpz * dpz;
                    if (dist2 >= reach * reach) continue;
                    double prof = 1.0 - sstep(0.15 * hw, reach, Math.sqrt(dist2));
                    double bed = segs[i + 6] + (segs[i + 7] - segs[i + 6]) * t;
                    if (prof > bestStrength) bestStrength = prof;
                    if (prof > 0.02) {
                        double candBed = bed + (63.2 - bed) * (1.0 - prof);
                        if (candBed < bestBed) bestBed = candBed;
                    }
                }
            }
        }
        out2[0] = bestStrength;
        out2[1] = bestBed;
    }

    private static java.util.List<double[]> plumesNear(State st, int cx, int cz) {
        long k = HashKeys.of(cx, cz);
        java.util.List<double[]> cached = st.plumes.getByKey(k);
        if (cached != null) return cached;
        double minX = cx * 512.0, maxX = minX + 512.0;
        double minZ = cz * 512.0, maxZ = minZ + 512.0;
        java.util.ArrayList<double[]> list = null;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int ax = cx + dx, az = cz + dz;
                double[] mo = riverMouthRecord(st, ax, az);
                if (mo == null || mo[4] < 4.0) continue;
                double sedFlux = mo[5];
                if (sedFlux < 16.0) continue;
                double plumeR = Math.min(PLUME_MAX_LEN, 140.0 + 3.2 * sedFlux + 16.0 * Math.sqrt(mo[4]));
                double nx = Math.max(minX, Math.min(maxX, mo[0]));
                double nz = Math.max(minZ, Math.min(maxZ, mo[1]));
                double bx = nx - mo[0], bz = nz - mo[1];
                if (bx * bx + bz * bz >= (plumeR + 48.0) * (plumeR + 48.0)) continue;
                // 河口泥沙羽流方向 = 河口射流动量 + 2D 无散表层洋流偏转（弱流区平滑回退至双季 2D 风漂流）
                double[] cur = MacroClimate.oceanCurrentVector(mo[0] + 128.0 * mo[2], mo[1] + 128.0 * mo[3]);
                double curSpd = Math.sqrt(cur[0] * cur[0] + cur[1] * cur[1]);
                double[] uwSum = MacroClimate.seasonalWindUpwind(mo[0], mo[1], true);
                double[] uwWin = MacroClimate.seasonalWindUpwind(mo[0], mo[1], false);
                double dwx = -0.5 * (uwSum[0] + uwWin[0]);
                double dwz = -0.5 * (uwSum[1] + uwWin[1]);
                double dwLen = Math.sqrt(dwx * dwx + dwz * dwz);
                if (dwLen > 1e-6) {
                    dwx /= dwLen; dwz /= dwLen;
                } else {
                    dwx = mo[2]; dwz = mo[3];
                }
                double curW = sstep(0.04, 0.42, curSpd);
                double advX = curW * (curSpd > 1e-6 ? cur[0] / curSpd : dwx) + (1.0 - curW) * dwx;
                double advZ = curW * (curSpd > 1e-6 ? cur[1] / curSpd : dwz) + (1.0 - curW) * dwz;
                double px = 0.58 * mo[2] + 0.42 * advX;
                double pz = 0.58 * mo[3] + 0.42 * advZ;
                double pl = Math.sqrt(px * px + pz * pz);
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
        return st.plumes.putIfAbsentAndGetByKey(k, out);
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
        if (h >= 220.0) return h;
        State st = STATE;
        Scratch sc = SCRATCH.get();
        double out = h;

        // 0. 海岛火山迎风剥蚀 → 绕射搬运 → 背风汇聚黑砂/砾石沙嘴（严格 C1 从水底平滑抬升碎屑裙并露出水面）
        if (h < 74.0) {
            double[] vs = sc.vs2;
            evalVolcanoLeeSpitInto(st, x, z, out, vs);
            if (vs[1] > out) {
                double riverSafe = MacroHydro.riverReliefFade(x, z);
                double atollSafe = CoralAtolls.atollFade(x, z);
                double mask = riverSafe * atollSafe * (1.0 - sstep(65.5, 72.0, h));
                if (mask > 1e-4) {
                    out += (vs[1] - out) * mask;
                }
            }
        }
        if (out <= 34.0) return out;

        double hLow = sstep(34.0, 52.0, out);
        double erEnv = hLow * (1.0 - sstep(175.0, 215.0, out));
        double depoEnv = hLow * (1.0 - sstep(84.0, 110.0, out));
        if (erEnv <= 1e-4 && depoEnv <= 1e-4) return out;
        double[] c = evalRawInfo(st, x, z, true, includeFineHydro, sc.apply15);
        if (c == NO_COAST) return out;
        double er = c[0] * erEnv, bar = c[1] * depoEnv, spt = c[2] * depoEnv, bdn = c[3] * depoEnv, tfl = c[4] * depoEnv;
        if (er <= 1e-4 && bar <= 1e-4 && spt <= 1e-4 && bdn <= 1e-4 && tfl <= 1e-4) return out;

        double d = c[5], seaNx = c[6], seaNz = c[7], retreat = c[10];
        double waveE = c[8], rockHard = c[9], spitProg = c[11];
        double dEff = d - retreat;
        long s = st.seed;

        // 1. 侵蚀海岸（严格只削不垫，支持方案 A 向内后退切挖）：波浪从水下平台后退削入原生高坡并立起自然高崖
        if (er > 0.01) {
            double platW = 12.0 + 16.0 * er;
            double micro = 0.35 * Relief.fbmPublic(s ^ 0x91A7L, x, z, 20.0, 2, 0.5);
            double platH = 60.4 + 1.1 * sstep(-platW, 1.5 + retreat, d) + micro;
            double cliffTop = out;
            if (cliffTop > platH) {
                double cliffH = cliffTop - platH;
                double spanScale = 1.22 - 0.38 * rockHard;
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

        // 2. 离岸障壁岛 + 潮棱柱/河口潮汐口 + 浅水潟湖
        if (bar > 0.02) {
            double[] bp = sc.bp3;
            barrierParamsInto(st, x, z, bar, waveE, bp);
            double dBar = bp[0], barHW = bp[1], inletOpen = bp[2];
            double seaMask = 1.0 - sstep(60.5, WET_SEA, h);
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
            double prog = spitProg;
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

        // 5. 低波能隐蔽潮坪与 O'Brien 潮棱柱湾口锚定分汊注水潮沟树（严格保护高地不切崖）
        if (tfl > 0.02 && d >= -28.0 && d <= 42.0) {
            double flatEnv = sstep(-28.0, -16.0, d) * (1.0 - sstep(24.0, 42.0, d));
            double uplandGuard = 1.0 - sstep(65.4, 67.2, h);
            double flatW = tfl * flatEnv * uplandGuard;
            if (flatW > 1e-4) {
                double microRill = sstep(0.86, 0.97, 1.0 - Math.abs(Relief.fbmPublic(s ^ 0x71D41L, x, z, 24.0, 2, 0.5)));
                double flatH = 62.65 + 0.95 * sstep(-16.0, 22.0, d) - 0.22 * microRill;
                out += (flatH - out) * flatW;
            }
            if (tfl > 0.08 && uplandGuard > 1e-4) {
                double[] crk = sc.crk2;
                sampleTidalCreekInto(st, x, z, crk);
                if (crk[0] > 0.02 && crk[1] < out) {
                    double cutW = sstep(0.10, 0.36, tfl) * uplandGuard * crk[0];
                    out += (crk[1] - out) * cutW;
                }
            }
        }

        return out;
    }

    private static double[] evalRawInfo(State st, double x, double z, boolean withLocalMask, boolean includeFineHydro, double[] outDst) {
        if (!maybeCoast128(st, x, z)) return NO_COAST;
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
        double e12 = c00[12] * w00 + c10[12] * w10 + c01[12] * w01 + c11[12] * w11;
        double e13 = c00[13] * w00 + c10[13] * w10 + c01[13] * w01 + c11[13] * w11;
        if (e0 <= 1e-4 && e1 <= 1e-4 && e2 <= 1e-4 && e3 <= 1e-4 && e4 <= 1e-4 && e12 <= 1e-4 && e13 <= 1e-4) {
            return NO_COAST;
        }
        double erLocalMask = 1.0;
        double depoLocalMask = 1.0;
        if (withLocalMask) {
            double gSumPre = 0.0, dSumPre = 0.0, rSumPre = 0.0;
            if (c00 != NO_COAST) { gSumPre += w00; dSumPre += c00[5] * w00; rSumPre += c00[10] * w00; }
            if (c10 != NO_COAST) { gSumPre += w10; dSumPre += c10[5] * w10; rSumPre += c10[10] * w10; }
            if (c01 != NO_COAST) { gSumPre += w01; dSumPre += c01[5] * w01; rSumPre += c01[10] * w01; }
            if (c11 != NO_COAST) { gSumPre += w11; dSumPre += c11[5] * w11; rSumPre += c11[10] * w11; }
            double dEffRaw = gSumPre > 1e-6 ? (dSumPre - rSumPre) / gSumPre : 0.0;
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
            double duMouth = MacroErosion.deltaU(x, z);
            // 大河口湾/三角洲内抑制海蚀崖退蚀切割，消除 Ria 大河口侧岸的红色垂直海蚀断崖（中小海蚀崖瀑布河口 deltaU=+∞ 不受影响）
            double erMouthFade = sstep(0.55, 1.35, duMouth);
            double erPre = (e0 > 1e-4 || e13 > 1e-4) ? (MacroHydro.riverChannelFade(x, z) * erMouthFade) : 0.0;
            double depoPre = 0.0;
            if (e1 + e2 + e3 + e4 + e12 > 1e-4) {
                if (duMouth > 1.05) {
                    double rrf = MacroHydro.riverReliefFade(x, z);
                    if (rrf > 1e-4) depoPre = sstep(1.05, 1.85, duMouth) * rrf;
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
                // 退蚀海崖向海一侧（dEffRaw <= -2）已属海下波切台，不再豁免小溪槽以免留下海中悬空土坝水渠
                double erCrkRaw = sstep(0.0, 4.0, crkD);
                double inlandCliffW = sstep(-2.0, 4.0, dEffRaw);
                erCrkMask = 1.0 - (1.0 - erCrkRaw) * inlandCliffW;
                depoCrkMask = sstep(4.0, 18.0, crkD);
            }
            erLocalMask = baseMask * erPre * erCrkMask * oxFade * pf;
            depoLocalMask = baseMask * depoPre * depoCrkMask * oxFade * pf;
            if (erLocalMask <= 1e-4 && depoLocalMask <= 1e-4) return NO_COAST;
        }
        double[] out = outDst != null ? outDst : new double[15];
        out[0] = e0 * erLocalMask;
        out[1] = e1 * depoLocalMask;
        out[2] = e2 * depoLocalMask;
        out[3] = e3 * depoLocalMask;
        out[4] = e4 * depoLocalMask;
        out[5] = 0.0;
        out[6] = 0.0;
        out[7] = 0.0;
        out[8] = c00[8] * w00 + c10[8] * w10 + c01[8] * w01 + c11[8] * w11;
        out[9] = c00[9] * w00 + c10[9] * w10 + c01[9] * w01 + c11[9] * w11;
        out[10] = 0.0;
        out[11] = 0.0;
        out[12] = e12 * depoLocalMask;
        out[13] = e13 * erLocalMask;
        out[14] = c00[14] * w00 + c10[14] * w10 + c01[14] * w01 + c11[14] * w11;

        double gSum = 0.0, dSum = 0.0, nxSum = 0.0, nzSum = 0.0, rSum = 0.0, pSum = 0.0;
        if (c00 != NO_COAST) { gSum += w00; dSum += c00[5] * w00; nxSum += c00[6] * w00; nzSum += c00[7] * w00; rSum += c00[10] * w00; pSum += c00[11] * w00; }
        if (c10 != NO_COAST) { gSum += w10; dSum += c10[5] * w10; nxSum += c10[6] * w10; nzSum += c10[7] * w10; rSum += c10[10] * w10; pSum += c10[11] * w10; }
        if (c01 != NO_COAST) { gSum += w01; dSum += c01[5] * w01; nxSum += c01[6] * w01; nzSum += c01[7] * w01; rSum += c01[10] * w01; pSum += c01[11] * w01; }
        if (c11 != NO_COAST) { gSum += w11; dSum += c11[5] * w11; nxSum += c11[6] * w11; nzSum += c11[7] * w11; rSum += c11[10] * w11; pSum += c11[11] * w11; }
        if (gSum > 1e-6) {
            out[5] = dSum / gSum;
            out[10] = rSum / gSum;
            out[11] = pSum / gSum;
            double nl = Math.sqrt(nxSum * nxSum + nzSum * nzSum);
            if (nl > 1e-6) {
                out[6] = nxSum / nl;
                out[7] = nzSum / nl;
            }
        }

        if (withLocalMask) {
            double depFade = MacroTerrain.youngVolcanoFade(x, z, 0.55, 0.85, false);
            if (depFade < 1.0) {
                for (int i = 1; i < 5; i++) out[i] *= depFade;
                out[12] *= depFade;
            }
        }
        return out;
    }

    /** 统一海岸岩性抗蚀度 ∈ [0, 1]（唯一数据源：结晶基底 > 火山玄武岩 > 灰岩/褶皱带 > 软质碎屑沉积）。 */
    private static double coastalRockHardness(double[] rg) {
        double base = rg[12];
        double soft = rg[13];
        double carb = rg[15];
        double volc = rg.length > 41 ? rg[41] : 0.0;
        return clamp01(0.08 + (1.0 - soft) * 0.64 + base * 0.16 + volc * 0.12 + carb * 0.16);
    }

    /** 邻近真实大河入海口对沿岸的供沙通量贡献 ∈ [0, 1]（优先顺洋流/羽流下漂侧）。 */
    private static double coastalRiverSedSupply(State st, double sx, double sz) {
        int cx = Math.floorDiv((int) Math.floor(sx), 512);
        int cz = Math.floorDiv((int) Math.floor(sz), 512);
        java.util.List<double[]> near = plumesNear(st, cx, cz);
        if (near.isEmpty()) return 0.0;
        double best = 0.0;
        for (double[] p : near) {
            double dx = sx - p[0], dz = sz - p[1];
            double dist = Math.sqrt(dx * dx + dz * dz);
            double reach = Math.max(280.0, p[4] * 1.45);
            if (dist >= reach) continue;
            double dirDot = dist > 1.0 ? (dx * p[2] + dz * p[3]) / dist : 1.0;
            double downdriftBias = 0.55 + 0.45 * sstep(-0.35, 0.50, dirDot);
            double w = p[5] * (1.0 - sstep(60.0, reach, dist)) * downdriftBias;
            if (w > best) best = w;
        }
        return best;
    }

    /**
     * 无环纯水文海口波浪入射能量 ∈ [0, 1]（仅供 MacroHydro / MacroErosion 查询入海口波能，不触发 deltaU）。
     * <p>Wave 4B：耦合双季 2D 风场 RMS 迎风破浪分量、浅水大陆架底摩耗衰减与极地海冰覆盖阻尼。</p>
     */
    public static double mouthWaveEnergy(double x, double z, double seaNx, double seaNz) {
        double nl = Math.sqrt(seaNx * seaNx + seaNz * seaNz);
        if (nl < 1e-6) return 0.0;
        double nx = seaNx / nl, nz = seaNz / nl;
        double tShore = MacroClimate.temperatureAtHeight(x, z, SEA);
        // 极地海冰阻尼：T <= -4.8°C 常年固定/厚浮冰近零破浪，[-4.8, -1.0]°C 季节性浮冰边缘平滑过渡
        double shoreIceW = 0.04 + 0.96 * sstep(-4.8, -1.0, tShore);
        if (shoreIceW <= 0.045) return 0.04 * 0.45;
        double[] uwSum = MacroClimate.seasonalWindUpwind(x, z, true);
        double[] uwWin = MacroClimate.seasonalWindUpwind(x, z, false);
        double onSum = Math.max(0.0, nx * uwSum[0] + nz * uwSum[1]);
        double onWin = Math.max(0.0, nx * uwWin[0] + nz * uwWin[1]);
        // 双季整流 RMS 迎风波浪分量（季风反相岸在迎风季仍受真实风暴/季风浪冲击，不相互抵消）
        double onshoreWind = Math.sqrt(0.5 * (onSum * onSum + onWin * onWin));
        double[] rayAngs = {0.0, 0.61, -0.61};
        double[] fetchSteps = {96.0, 224.0, 448.0, 896.0};
        double fetchSum = 0.0;
        for (double da : rayAngs) {
            double ca = Math.cos(da), sa = Math.sin(da);
            double rx = nx * ca - nz * sa;
            double rz = nx * sa + nz * ca;
            double rayFetch = 0.0;
            double iceCap = shoreIceW;
            double shelfTrans = 1.0;
            for (int si = 0; si < fetchSteps.length; si++) {
                double dist = fetchSteps[si];
                double px = x + rx * dist, pz = z + rz * dist;
                double hRay = Relief.macroHeightApprox(px, pz);
                if (hRay >= 62.5) break;
                // 宽浅大陆架波浪底摩耗累乘衰减：深水（>= 9 格）无损传播，持续浅水（< 9 格）逐段耗散
                double depth = SEA - hRay;
                double stepFriction = si == 0
                    ? (0.62 + 0.38 * sstep(0.8, 7.0, depth))
                    : (0.72 + 0.28 * sstep(1.5, 9.0, depth));
                shelfTrans *= stepFriction;
                if (si >= 2) {
                    double tRay = MacroClimate.temperatureAtHeight(px, pz, SEA);
                    double iceRay = 0.04 + 0.96 * sstep(-4.8, -1.0, tRay);
                    iceCap = Math.min(iceCap, iceRay);
                }
                rayFetch += 0.25 * shelfTrans * iceCap;
            }
            fetchSum += rayFetch;
        }
        double fetchScore = fetchSum / 3.0;
        return clamp01(fetchScore * (0.45 + 0.55 * onshoreWind));
    }

    /** 统一海岸 64m 8 向凹凸度（+1 突岬角 .. -1 深凹海湾）。 */
    private static double coastConvexity(double sx, double sz) {
        int seaPts = 0;
        for (int k = 0; k < 8; k++) {
            if (Relief.macroHeightApprox(sx + 64.0 * COS8[k], sz + 64.0 * SIN8[k]) < 62.6) seaPts++;
        }
        return clamp(-1.0, 1.0, (seaPts * 0.125 - 0.50) * 2.4);
    }

    /** 统一海蚀崖综合侵蚀评分（波能 + 岬角凸度 + 活动陆缘 + 岩性抗蚀），供 seaCliffMouthWeight 与 evalCell 共用。 */
    private static double evalCliffErosionScore(double waveEnergy, double convexity, double activeMargin, double rockHard) {
        return 0.45 * waveEnergy + 0.30 * Math.max(0.0, convexity)
            + 0.25 * activeMargin + 0.18 * (rockHard - 0.45);
    }

    /**
     * 无环海蚀崖退蚀带只读探针（不触发任何小溪/河道局部掩膜，专供 {@code Creeks} 与 {@code W4ErosionGate} 识别退蚀后真实海崖线）：
     * 写入 {@code out5 = {erRaw, dEff (= signedD - cliffRetreat), waveEnergy, seaNx, seaNz}} 并返回是否处于活动海蚀崖影响带。
     */
    public static boolean seaCliffRetreatInto(double x, double z, double[] out5) {
        State st = STATE;
        if (!maybeCoast128(st, x, z)) return false;
        Scratch sc = SCRATCH.get();
        double[] raw = evalRawInfo(st, x, z, false, false, sc.sub15);
        if (raw == NO_COAST || raw[0] <= 0.01) return false;
        out5[0] = raw[0];
        out5[1] = raw[5] - raw[10];
        out5[2] = raw[8];
        out5[3] = raw[6];
        out5[4] = raw[7];
        return true;
    }

    /**
     * 无环海蚀崖退蚀有效参考地面高程（与 {@code applyInternal} 侵蚀海崖剖面严格同源，专供 {@code Creeks.eff} 识别退蚀后的真实崖面与波切台）。
     */
    static double seaCliffEffectiveGround(double x, double z, double preCoastH) {
        if (preCoastH <= 34.0 || preCoastH >= 215.0) return preCoastH;
        State st = STATE;
        if (!maybeCoast128(st, x, z)) return preCoastH;
        Scratch sc = SCRATCH.get();
        double[] c = evalRawInfo(st, x, z, false, false, sc.sub15);
        if (c == NO_COAST || c[0] <= 0.01) return preCoastH;
        double erEnv = sstep(34.0, 52.0, preCoastH) * (1.0 - sstep(175.0, 215.0, preCoastH));
        double er = c[0] * erEnv;
        if (er <= 0.01) return preCoastH;
        double d = c[5], retreat = c[10], rockHard = c[9];
        double dEff = d - retreat;
        double platW = 12.0 + 16.0 * er;
        double platH = 60.4 + 1.1 * sstep(-platW, 1.5 + retreat, d);
        if (preCoastH <= platH) return preCoastH;
        double cliffH = preCoastH - platH;
        double spanScale = 1.22 - 0.38 * rockHard;
        double cliffSpan = (8.0 + 0.42 * Math.max(0.0, cliffH - 12.0)) * spanScale;
        double target = platH + cliffH * sstep(0.5, 0.5 + cliffSpan, dEff);
        double env = sstep(-platW - 14.0, -platW + 2.0, d)
            * (1.0 - sstep(0.5 + cliffSpan + 2.0, 0.5 + cliffSpan + 22.0, dEff));
        if (target < preCoastH) {
            double strength = sstep(0.04, 0.52, er) * env;
            return preCoastH + (target - preCoastH) * strength;
        }
        return preCoastH;
    }

    /**
     * 与 {@code MacroHydro} 严格同源的海蚀崖悬谷瀑布门控权重 ∈ [0, 1]：
     * 悬谷海蚀崖瀑布由中小水流（Q < qCutStart）叠加高位岸崖（l0 >= 70.5）共同支配；
     * 低矮海蚀崖（l0 < 70.5）或大流量水流则在退蚀岸线处平滑下切至海面入海。
     */
    public static double seaCliffWaterfallGate(double rawCliffW, double l0, double qEst) {
        if (rawCliffW <= 1e-4 || !Double.isFinite(l0)) return 0.0;
        double hangCliffW = sstep(66.0, 70.5, l0);
        double qCutStart = 20.0 + 25.0 * hangCliffW;
        double cliffQGate = 1.0 - sstep(qCutStart, qCutStart + 28.0, qEst);
        return rawCliffW * cliffQGate * hangCliffW;
    }

    /**
     * 无环海蚀崖入海口权重 ∈ [0, 1]（仅供 MacroHydro / MacroErosion / Creeks 识别侵蚀崖岸，绝不触发 deltaU 或 MacroHydro.finalHeight）。
     */
    public static double seaCliffMouthWeight(double x, double z, double seaNx, double seaNz) {
        return seaCliffMouthWeightWithWave(x, z, seaNx, seaNz, Double.NaN);
    }

    private static double seaCliffMouthWeightWithWave(double x, double z, double seaNx, double seaNz, double preWaveEnergy) {
        double nl = Math.sqrt(seaNx * seaNx + seaNz * seaNz);
        if (nl < 1e-6) return 0.0;
        double nx = seaNx / nl, nz = seaNz / nl;
        double hInland = Math.max(
            Relief.macroHeightApprox(x - 24.0 * nx, z - 24.0 * nz),
            Math.max(
                Relief.macroHeightApprox(x - 48.0 * nx, z - 48.0 * nz),
                Relief.macroHeightApprox(x - 64.0 * nx, z - 64.0 * nz)));
        double highlandGate = sstep(69.5, 76.5, hInland);
        if (highlandGate <= 1e-4) return 0.0;
        double waveEnergy = Double.isNaN(preWaveEnergy) ? mouthWaveEnergy(x, z, nx, nz) : preWaveEnergy;
        double convexity = coastConvexity(x, z);
        double[] rg = Relief.geology(x, z);
        double activeMargin = 1.0 - sstep(900.0, 2400.0, rg[9]);
        double rockHard = coastalRockHardness(rg);
        double erScore = evalCliffErosionScore(waveEnergy, convexity, activeMargin, rockHard);
        return sstep(0.42, 0.70, erScore) * highlandGate;
    }

    private static double hm128Node(State st, int vx, int vz) {
        long k = HashKeys.of(vx, vz);
        Double c = st.hm128.getByKey(k);
        if (c != null) return c;
        double h = MacroTerrain.heightMacro(vx * 128.0, vz * 128.0);
        return st.hm128.putIfAbsentAndGetByKey(k, h);
    }

    private static boolean maybeCoast128(State st, double x, double z) {
        int bx = Math.floorDiv((int) Math.floor(x), 128);
        int bz = Math.floorDiv((int) Math.floor(z), 128);
        long k = HashKeys.of(bx, bz);
        Boolean c = st.coast128.getByKey(k);
        if (c != null) return c;
        double minH = Double.POSITIVE_INFINITY, maxH = Double.NEGATIVE_INFINITY;
        for (int dz = -1; dz <= 2; dz++) {
            for (int dx = -1; dx <= 2; dx++) {
                double h = hm128Node(st, bx + dx, bz + dz);
                if (h < minH) minH = h;
                if (h > maxH) maxH = h;
            }
        }
        boolean near = !(minH >= 82.0 || maxH <= 40.0);
        return st.coast128.putIfAbsentAndGetByKey(k, near);
    }

    private static double[] cell(State st, int cx, int cz) {
        long k = HashKeys.of(cx, cz);
        double[] cached = st.cells.getByKey(k);
        if (cached != null) return cached;
        double[] res = evalCell(st, cx * (double) CELL, cz * (double) CELL);
        return st.cells.putIfAbsentAndGetByKey(k, res);
    }

    private static double[] evalCell(State st, double gx, double gz) {
        double hm0 = MacroTerrain.heightMacro(gx, gz);
        if (hm0 < 20.0 || hm0 > 224.0) return NO_COAST;

        final double dDiag = 92.0;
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

        // 陡岸/岬角保留 ±48m 锐利梯度以精准锚定沙嘴；缓坡浅架用 ±64m 平滑法线过滤微起伏
        double dxG = Relief.macroHeightApprox(gx + 48.0, gz) - Relief.macroHeightApprox(gx - 48.0, gz);
        double dzG = Relief.macroHeightApprox(gx, gz + 48.0) - Relief.macroHeightApprox(gx, gz - 48.0);
        double gl = Math.sqrt(dxG * dxG + dzG * dzG);
        if (h0 <= WET_SEA && gl <= 0.45) {
            double dxS = Relief.macroHeightApprox(gx + 64.0, gz) - Relief.macroHeightApprox(gx - 64.0, gz);
            double dzS = Relief.macroHeightApprox(gx, gz + 64.0) - Relief.macroHeightApprox(gx, gz - 64.0);
            double glS = Math.sqrt(dxS * dxS + dzS * dzS);
            if (glS > gl) { dxG = dxS; dzG = dzS; gl = glS; }
        }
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

        // 沿向外海法线从近处外推搜寻最近岸线零点（以 WET_SEA=62.0 为真水陆岸线），避免窄半岛对侧海面反向越界翻转
        double signedD;
        if (h0 > WET_SEA) {
            signedD = 160.0;
            double prevT = 0.0;
            for (int step = 16; step <= 160; step += 16) {
                double fh = Relief.macroHeightApprox(gx + step * seaNx, gz + step * seaNz) - WET_SEA;
                if (fh <= 0.0) {
                    double lo = prevT, hi = step;
                    for (int it = 0; it < 4; it++) {
                        double mid = 0.5 * (lo + hi);
                        if (Relief.macroHeightApprox(gx + mid * seaNx, gz + mid * seaNz) - WET_SEA > 0.0) lo = mid; else hi = mid;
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
                double fh = Relief.macroHeightApprox(gx - step * seaNx, gz - step * seaNz) - WET_SEA;
                if (fh > 0.0) {
                    double lo = -step, hi = -prevT;
                    for (int it = 0; it < 4; it++) {
                        double mid = 0.5 * (lo + hi);
                        if (Relief.macroHeightApprox(gx + mid * seaNx, gz + mid * seaNz) - WET_SEA > 0.0) lo = mid; else hi = mid;
                    }
                    signedD = 0.5 * (lo + hi);
                    break;
                }
                prevT = step;
            }
            // Wave 4B：平缓弯曲浅陆架若主法线寻岸漏过或过远，补做 8 方向最近陆岸方位回退，消除障壁岛假性碎片化
            if (signedD <= -104.0) {
                double bestHit = -signedD;
                double bestLx = 0.0, bestLz = 0.0;
                boolean foundShorter = false;
                for (int k = 0; k < 8; k++) {
                    double a = k * (Math.PI * 0.25), ca = Math.cos(a), sa = Math.sin(a);
                    for (int step = 16; step <= 128 && step < bestHit; step += 16) {
                        if (Relief.macroHeightApprox(gx + step * ca, gz + step * sa) > WET_SEA) {
                            double lo = step - 16.0, hi = step;
                            for (int it = 0; it < 4; it++) {
                                double mid = 0.5 * (lo + hi);
                                if (Relief.macroHeightApprox(gx + mid * ca, gz + mid * sa) > WET_SEA) hi = mid; else lo = mid;
                            }
                            double dist = 0.5 * (lo + hi);
                            if (dist < bestHit) {
                                bestHit = dist;
                                bestLx = ca; bestLz = sa;
                                foundShorter = true;
                            }
                            break;
                        }
                    }
                }
                if (foundShorter) {
                    signedD = -bestHit;
                    seaNx = -bestLx;
                    seaNz = -bestLz;
                }
            }
        }

        double domainFade = sstep(-128.0, -96.0, signedD) * (1.0 - sstep(58.0, 88.0, signedD));
        if (domainFade <= 1e-4) {
            if (signedD <= -159.9 || signedD >= 115.0) return NO_COAST;
            return new double[]{0, 0, 0, 0, 0, signedD, seaNx, seaNz, 0, 0.5, 0.0, 0.0, 0.0, 0.0, 0.0};
        }
        if (MacroHydro.inlandSea(gx, gz)) {
            return new double[]{0, 0, 0, 0, 0, signedD, seaNx, seaNz, 0, 0.5, 0.0, 0.0, 0.0, 0.0, 0.0};
        }

        double sx = gx + seaNx * signedD, sz = gz + seaNz * signedD;

        // 上风 Fetch（3 射线 × 4 步距，含浅滩摩耗与极地海冰阻尼）× 双季 2D 风浪 -> waveEnergy
        double waveEnergy = mouthWaveEnergy(sx, sz, seaNx, seaNz);

        // 海岸凹凸度（+1 突岬角 .. -1 深凹海湾）
        double convexity = coastConvexity(sx, sz);

        // CERC 沿岸输沙定律：Q_l ∝ E_w * sin(2α) = 2 * max(0, onshore) * alongshore（45° 斜向入射最大，0°/90° 归零）
        // 双季分别求带符号波浪沿岸输沙再年平均，并叠加近岸 2D 表层洋流切向输沙分量
        double tx0 = -seaNz, tz0 = seaNx;
        double[] uwSum = MacroClimate.seasonalWindUpwind(sx, sz, true);
        double[] uwWin = MacroClimate.seasonalWindUpwind(sx, sz, false);
        double onSum = Math.max(0.0, seaNx * uwSum[0] + seaNz * uwSum[1]);
        double onWin = Math.max(0.0, seaNx * uwWin[0] + seaNz * uwWin[1]);
        double alSum = (-uwSum[0]) * tx0 + (-uwSum[1]) * tz0;
        double alWin = (-uwWin[0]) * tx0 + (-uwWin[1]) * tz0;
        double cercWaveDrift = 0.5 * (2.0 * onSum * alSum + 2.0 * onWin * alWin);
        double[] cur = MacroClimate.oceanCurrentVector(sx + 64.0 * seaNx, sz + 64.0 * seaNz);
        double curTang = cur[0] * tx0 + cur[1] * tz0;
        double driftSigned = cercWaveDrift + 0.35 * clamp(-1.0, 1.0, curTang / 0.65);
        double obliqueW = sstep(0.05, 0.36, Math.abs(driftSigned));
        double dtx = driftSigned >= 0.0 ? tx0 : -tx0;
        double dtz = driftSigned >= 0.0 ? tz0 : -tz0;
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
        double activeMargin = 1.0 - sstep(900.0, 2400.0, rg[9]);
        double rockHard = coastalRockHardness(rg);
        double hOff = Relief.macroHeightApprox(sx + 80.0 * seaNx, sz + 80.0 * seaNz);
        double gentleShelf = sstep(46.0, 56.0, hOff) * (1.0 - sstep(62.4, 63.5, hOff));
        double riverSed = coastalRiverSedSupply(st, sx, sz);
        double localDeltaSed = 1.0 - sstep(1.0, 3.6, MacroErosion.deltaU(gx, gz));
        double sedSupply = clamp01(0.30 * (1.0 - activeMargin) + 0.30 * (1.0 - rockHard)
            + 0.42 * Math.max(localDeltaSed, 0.85 * riverSed) + 0.22 * riverSed);
        double temp = MacroClimate.temperature(gx, gz);
        double precip = MacroClimate.precipitation(gx, gz);

        double hInland = Math.max(
            Relief.macroHeightApprox(sx - 24.0 * seaNx, sz - 24.0 * seaNz),
            Relief.macroHeightApprox(sx - 48.0 * seaNx, sz - 48.0 * seaNz));
        double highlandGate = sstep(69.5, 76.5, hInland);
        long s = st.seed;
        double erNoise = 0.05 * Relief.fbmPublic(s ^ 0xC0A571L, gx, gz, 420.0, 2, 0.5);
        double erScore = evalCliffErosionScore(waveEnergy, convexity, activeMargin, rockHard) + erNoise;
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
        // 沙嘴：上漂岬角锚定 + CERC 斜向输沙主导（去除强随机开关，保留弱自然起伏）
        double spitMod = 0.70 + 0.30 * (0.5 + 0.5 * Relief.fbmPublic(s ^ 0x59171L, gx, gz, 360.0, 2, 0.5));
        double spitPre = depoRoom * obliqueW * anchorW
            * sstep(-0.48, 0.08, convexity) * (1.0 - sstep(0.42, 0.76, convexity))
            * gentleShelf * sstep(0.08, 0.32, waveEnergy) * sstep(0.14, 0.45, sedSupply) * spitMod;
        // 障壁岛：平直/微曲被动陆缘浅陆架 + 中高波能 + 充足供沙（强锚定沙嘴区自然让位）
        double straightShore = 1.0 - sstep(0.42, 0.78, Math.abs(convexity));
        double barMod = 0.65 + 0.35 * (0.5 + 0.5 * Relief.fbmPublic(s ^ 0xBA441L, gx, gz, 520.0, 2, 0.5));
        double barrierW = depoRoom * (1.0 - 0.68 * activeMargin) * straightShore * gentleShelf
            * sstep(0.20, 0.52, waveEnergy) * sstep(0.18, 0.50, sedSupply)
            * (1.0 - 0.75 * spitPre) * barMod;
        double spitW = spitPre * (1.0 - 0.65 * barrierW);
        // 隐蔽潮坪/泥滩：取消 24.5°C 热带截断，允许温带盐沼泥滩与热带红树林淤泥潮坪在低波能海湾和河口羽流侧发育
        double mudSource = Math.max(sstep(0.14, 0.34, precip), 0.85 * riverSed);
        double tidalFlatW = depoRoom * (1.0 - Math.max(barrierW, spitW)) * sstep(0.52, 0.16, waveEnergy)
            * sstep(0.25, -0.25, convexity) * gentleShelf * sstep(-1.5, 2.0, temp) * mudSource;
        double beachDuneW = depoRoom * (1.0 - 0.85 * tidalFlatW) * sstep(0.12, 0.48, sedSupply)
            * sstep(-3.0, 1.0, temp) * (1.0 - 0.55 * rockHard);
        // Wave 4E (Branch 11): 统一海岸动力学沙滩/石岸适宜度（全温带含极地海冰波能自然门控，彻底替代旧随机 coastalShoreIndex）
        double bayShelter = sstep(0.60, -0.35, convexity);
        double waveSort = sstep(0.06, 0.26, waveEnergy);
        double sedTerm = sstep(0.14, 0.50, sedSupply);
        double softTerm = 1.0 - 0.58 * rockHard;
        double microOrg = 0.04 * Relief.fbmPublic(s ^ 0xBEAC6L, gx, gz, 220.0, 2, 0.5);
        double sortedBeach = depoRoom * (1.0 - 0.88 * tidalFlatW) * waveSort * sedTerm
            * (0.35 + 0.65 * bayShelter) * softTerm;
        double beachSuit = clamp01(Math.max(Math.max(barrierW, spitW), Math.max(beachDuneW, sortedBeach)) + microOrg * depoRoom * waveSort);
        double stonyScore = 0.45 * waveEnergy + 0.35 * rockHard + 0.25 * Math.max(0.0, convexity)
            + 0.20 * activeMargin - 0.35 * sedSupply;
        double stonySuit = clamp01(Math.max(erosionW, domainFade * sstep(0.42, 0.72, stonyScore) * (1.0 - 0.70 * beachSuit)));

        return new double[]{erosionW, barrierW, spitW, beachDuneW, tidalFlatW, signedD, seaNx, seaNz, waveEnergy, rockHard, cliffRetreat, spitProg, beachSuit, stonySuit, sedSupply};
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
