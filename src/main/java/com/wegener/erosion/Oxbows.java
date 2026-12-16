package com.wegener.erosion;

import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Relief;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 牛轭湖（三阶段截弯取直演替 + 复合多代遗迹弧）：宽阔冲积平原缓弯主河段凸岸侧翼的顺流切向新月/U 形废弃河曲故道。
 *
 * <ul>
 *   <li><b>尺度与选址</b>（384 格网格，由 {@link MacroHydro#oxbowBendAt} 驱动）：仅出现在泛滥平原大中河流旁（半宽 ≥ 6 格，避开汇流口），
 *       沿真实上游/下游 {@code Poly} 锚点以 C1 双三次贝塞尔构型切向平滑甩出（弧角 145°–195°），径向幅宽 24–68 格。</li>
 *   <li><b>三阶段与复合遗迹</b>：① ~25% 下游单口顺流同水位微连故道；② ~55% 典型两端泥沙栓封闭新月/U 形湖；
 *       ③ ~20% 老年半淤积牛轭沼泽；在超宽泛滥平原外侧叠加更老一代同心淤塞沼泽古河道弧（{@code outerPx/outerPz}）。</li>
 *   <li><b>断面与迹线</b>：外侧（原凹岸）水深坡陡、内侧（原凸岸点坝）缓斜变浅；
 *       封闭角端沿切向弯曲二次贝塞尔迹线平顺回归母河岸缘（无 90° 垂直盲支）。</li>
 * </ul>
 */
final class Oxbows {
    private Oxbows() {}

    static final int GRID = 384;
    static final int NP = 28;
    static final int SCAR_NP = 6;
    static final int OUTER_NP = 15;
    static final double LEVEE_W = 8.0;                         // 外缘平滑防溢低堤宽度
    static final double SLOPE_RATE = 0.36;                     // 高台外坡向水面平滑过渡斜率

    static final int STAGE_CONNECTED = 0, STAGE_MATURE = 1, STAGE_MARSH = 2;

    /** 一个牛轭湖站点：含主故道中心折线、切向弯曲淤塞迹线及可选外侧老代沼泽弧。 */
    static final class Site {
        final int stage;
        final double[] px, pz, ps;       // 故道折线顶点及参数 s ∈ [-1, 1]（0..NP）
        final double[] wArr;             // 各顶点基准半宽
        final double[] scarAx, scarAz;   // 上游弯曲淤塞古河道迹线（无则 null）
        final double[] scarBx, scarBz;   // 下游弯曲淤塞古河道迹线（无则 null）
        final double[] outerPx, outerPz; // 外侧老代淤塞沼泽弧（无则 null）
        final double outerHW;
        final double orient;             // +1 / -1，将线段叉积统一映射为“外侧凹岸为正”
        final double hw0, chw, maxDepth, scarHW;
        final double minX, maxX, minZ, maxZ;
        volatile double level = Double.NaN;
        volatile int effectiveStage;
        volatile boolean outerValid;

        Site(int stage, double[] px, double[] pz, double[] ps, double[] wArr,
             double[] scarAx, double[] scarAz, double[] scarBx, double[] scarBz,
             double[] outerPx, double[] outerPz, double outerHW,
             double orient, double hw0, double chw, double maxDepth) {
            this.stage = stage;
            this.effectiveStage = stage;
            this.px = px;
            this.pz = pz;
            this.ps = ps;
            this.wArr = wArr;
            this.scarAx = scarAx;
            this.scarAz = scarAz;
            this.scarBx = scarBx;
            this.scarBz = scarBz;
            this.outerPx = outerPx;
            this.outerPz = outerPz;
            this.outerHW = outerHW;
            this.orient = orient;
            this.hw0 = hw0;
            this.chw = chw;
            this.maxDepth = maxDepth;
            this.scarHW = Math.max(2.2, 0.42 * hw0);
            double x0 = Double.POSITIVE_INFINITY, x1 = Double.NEGATIVE_INFINITY;
            double z0 = Double.POSITIVE_INFINITY, z1 = Double.NEGATIVE_INFINITY;
            for (int k = 0; k < px.length; k++) {
                x0 = Math.min(x0, px[k]); x1 = Math.max(x1, px[k]);
                z0 = Math.min(z0, pz[k]); z1 = Math.max(z1, pz[k]);
            }
            if (scarAx != null) {
                for (int k = 0; k < scarAx.length; k++) {
                    x0 = Math.min(x0, scarAx[k]); x1 = Math.max(x1, scarAx[k]);
                    z0 = Math.min(z0, scarAz[k]); z1 = Math.max(z1, scarAz[k]);
                }
            }
            if (scarBx != null) {
                for (int k = 0; k < scarBx.length; k++) {
                    x0 = Math.min(x0, scarBx[k]); x1 = Math.max(x1, scarBx[k]);
                    z0 = Math.min(z0, scarBz[k]); z1 = Math.max(z1, scarBz[k]);
                }
            }
            if (outerPx != null) {
                for (int k = 0; k < outerPx.length; k++) {
                    x0 = Math.min(x0, outerPx[k]); x1 = Math.max(x1, outerPx[k]);
                    z0 = Math.min(z0, outerPz[k]); z1 = Math.max(z1, outerPz[k]);
                }
            }
            double pad = Math.max(1.15 * hw0, outerHW) + 20.0;
            this.minX = x0 - pad; this.maxX = x1 + pad;
            this.minZ = z0 - pad; this.maxZ = z1 + pad;
        }

        double level() {
            double l = level;
            if (Double.isNaN(l)) {
                l = validate(this);
                level = l;
            }
            return l;
        }

        boolean inBox(double x, double z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }
    }

    private static final class State {
        final long seed;
        final int[] rank;
        final ConcurrentHashMap<Long, Site> sites = new ConcurrentHashMap<>();
        State(long seed) {
            this.seed = seed;
            this.rank = rankPerm(seed);
        }
    }

    private static final Site NONE = new Site(1, new double[NP + 1], new double[NP + 1], new double[NP + 1],
        new double[NP + 1], null, null, null, null, null, null, 0, 1.0, 0, 0, 0);
    private static volatile State STATE = new State(0L);

    static void bindSeed(long s) {
        STATE = new State(s);
    }

    static void clearState() {
        STATE = new State(0L);
    }

    private static int rank(State st, int gx, int gz) {
        return st.rank[(gx & 1) | ((gz & 1) << 1)];
    }

    private static int[] rankPerm(long s) {
        int[] r = {0, 1, 2, 3};
        long h = s ^ 0x0B0B313L;
        for (int i = 3; i > 0; i--) {
            h += 0x9E3779B97F4A7C15L;
            long z = h;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            z ^= z >>> 31;
            int j = (int) Long.remainderUnsigned(z, i + 1);
            int tmp = r[i]; r[i] = r[j]; r[j] = tmp;
        }
        return r;
    }

    /** 叠加牛轭湖后的地面（h = 叠加前的最终面）。 */
    static double carve(double x, double z, double h) {
        double vn = MacroHydro.valleyNorm(x, z);
        if (vn >= 0.985) return h;
        State st = STATE;
        double out = h;
        double vnFade = 1.0 - sstep(0.90, 0.985, vn);
        int gx = Math.floorDiv((int) Math.floor(x), GRID), gz = Math.floorDiv((int) Math.floor(z), GRID);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                Site s = site(st, gx + dx, gz + dz);
                if (s == NONE || !s.inBox(x, z)) continue;
                double[] q = nearestOnLoop(s, x, z);
                double d = q[0], sp = q[1], wHalf = q[2], sideVal = q[3];
                double sideF = sstep(-0.25 * wHalf, 0.25 * wHalf, sideVal);
                double wLat = wHalf * (1.15 - 0.25 * sideF);
                double e = d - wLat;
                boolean nearScar = e > 0 && scarDist(s, x, z) <= s.scarHW + 7.0;
                double od = s.outerPx != null ? polyDist(s.outerPx, s.outerPz, x, z) : Double.POSITIVE_INFINITY;
                boolean nearOuterRaw = od <= s.outerHW + 6.5;
                if (e > 20.0 && !nearScar && !nearOuterRaw) continue;
                double lv = s.level();
                if (lv == Double.NEGATIVE_INFINITY) continue;
                int stage = s.effectiveStage;
                double cand = out;
                if (e <= 20.0) {
                    if (e < 0) {
                        double qCut = Math.max(-1.0, Math.min(1.0, (2.0 * sideF - 1.0) * d / Math.max(0.5, wLat)));
                        double thalweg = 0.35;
                        double prof = qCut >= thalweg
                            ? 1.0 - Math.pow((qCut - thalweg) / (1.0 - thalweg), 2.2)
                            : 1.0 - Math.pow((thalweg - qCut) / (1.0 + thalweg), 1.35);
                        prof = Math.max(0.0, prof);
                        double depMul = depthFactor(stage, sp);
                        double openBed = lv - Math.max(1.05, s.maxDepth * depMul * prof);
                        if (stage == STAGE_MARSH) {
                            double limb = sstep(0.36, 0.56, Math.abs(sp));
                            if (limb > 0) {
                                double nMarsh = Relief.fbmPublic(st.seed ^ 0x0B4A1L, x, z, 18, 2, 0.5);
                                double edgeRise = 0.35 * (1.0 - prof);
                                double marshBed = lv - 0.14 + 0.42 * sstep(-0.35, 0.45, nMarsh) + edgeRise;
                                openBed = openBed + (marshBed - openBed) * limb;
                            }
                        }
                        if (stage != STAGE_CONNECTED) {
                            double rFade = Drainage.riverAvoidFade(x, z, 1.5, 9.0);
                            if (rFade > 0.0 && openBed < cand) {
                                cand = cand + (openBed - cand) * rFade;
                            }
                        } else {
                            cand = Math.min(cand, openBed);
                        }
                    } else {
                        double rFade = Drainage.riverAvoidFade(x, z, 1.5, 9.0);
                        double throatW = (stage == STAGE_CONNECTED) ? sstep(0.84, 0.96, sp) : 0.0;
                        if (cand > lv + 0.4 + SLOPE_RATE * e && e < 18.0) {
                            double rimFade = sstep(18.0, 12.0, e) * Math.max(rFade, throatW);
                            double slopeTarget = lv + 0.4 + SLOPE_RATE * e;
                            cand = Math.min(cand, cand + (slopeTarget - cand) * rimFade);
                        }
                        // 防外溢余弦平滑低堤：连通咽喉平滑让位，其余全段按母河边缘渐隐保护湿槽
                        if (e <= LEVEE_W && cand < lv + 0.25) {
                            double fade = 0.5 * (1.0 + Math.cos(Math.PI * e / LEVEE_W));
                            double lift = (lv + 0.25 - cand) * fade * (1.0 - throatW) * rFade;
                            cand += Math.max(0.0, lift);
                        }
                    }
                }
                if (nearScar) {
                    double sd = scarDist(s, x, z);
                    if (sd <= s.scarHW + 6.5) {
                        double sw = (1.0 - sstep(s.scarHW * 0.5, s.scarHW + 6.5, sd))
                            * Drainage.riverAvoidFade(x, z, 1.5, 9.0);
                        double u = Math.min(1.0, sd / s.scarHW);
                        double scarFloor = lv + 0.52 + 0.48 * u * u;
                        if (cand > scarFloor) cand = cand + (scarFloor - cand) * sw;
                    }
                }
                if (nearOuterRaw && s.outerValid && od <= s.outerHW + 6.0) {
                    double ow = (1.0 - sstep(s.outerHW * 0.55, s.outerHW + 6.0, od))
                        * Drainage.riverAvoidFade(x, z, 1.5, 9.0);
                    double u = Math.min(1.0, od / Math.max(0.5, s.outerHW));
                    double nOuter = Relief.fbmPublic(st.seed ^ 0x0B4A2L, x, z, 16, 2, 0.5);
                    double outerFloor = lv + 0.12 + 0.24 * sstep(-0.4, 0.4, nOuter) + 0.48 * u * u;
                    if (cand > outerFloor) cand = cand + (outerFloor - cand) * ow;
                }
                out = out + (cand - out) * vnFade;
            }
        }
        return out;
    }

    /** 牛轭湖水面：湖内且地面低于水面 → 水位，否则 NaN。 */
    static double water(double x, double z, double ground) {
        if (MacroHydro.valleyNorm(x, z) >= 0.985) return Double.NaN;
        State st = STATE;
        int gx = Math.floorDiv((int) Math.floor(x), GRID), gz = Math.floorDiv((int) Math.floor(z), GRID);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                Site s = site(st, gx + dx, gz + dz);
                if (s == NONE || !s.inBox(x, z)) continue;
                double[] q = nearestOnLoop(s, x, z);
                double wLat = latWidth(q[2], q[3]);
                if (q[0] >= wLat) continue;
                double rawLv = s.level();
                if (rawLv != Double.NEGATIVE_INFINITY) {
                    double lv = MacroErosion.softTopCap(rawLv);
                    if (ground < lv) return lv;
                }
            }
        }
        return Double.NaN;
    }

    /** 供海岸动力学让位牛轭湖的连续掩膜 ∈ [0, 1]：在有效牛轭湖外缘 14 格以内渐隐至 0。 */
    static double coastalFade(double x, double z) {
        if (MacroHydro.valleyNorm(x, z) >= 0.985) return 1.0;
        State st = STATE;
        double fade = 1.0;
        int gx = Math.floorDiv((int) Math.floor(x), GRID), gz = Math.floorDiv((int) Math.floor(z), GRID);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                Site s = site(st, gx + dx, gz + dz);
                if (s == NONE || !s.inBox(x, z)) continue;
                if (s.level() == Double.NEGATIVE_INFINITY) continue;
                double[] q = nearestOnLoop(s, x, z);
                double wLat = latWidth(q[2], q[3]);
                fade *= sstep(0.0, 14.0, q[0] - wLat);
                if (fade <= 0.0) return 0.0;
            }
        }
        return fade;
    }

    /**
     * 生态与地表提示：0=无，1=牛轭湖水（含连通故道、成熟湖与老年残余弯月水塘），2=老年牛轭沼泽半淤浅滩或两端淤塞古河道凹槽。
     * 先检查低谷与包围盒，确认命中后再按需读取 finalHeight（避免在无牛轭湖的列触发额外最终高程求值）。
     */
    static int biomeHint(double x, double z) {
        if (MacroHydro.valleyNorm(x, z) >= 0.985) return 0;
        State st = STATE;
        int gx = Math.floorDiv((int) Math.floor(x), GRID), gz = Math.floorDiv((int) Math.floor(z), GRID);
        int hint = 0;
        double ground = Double.NaN;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                Site s = site(st, gx + dx, gz + dz);
                if (s == NONE || !s.inBox(x, z)) continue;
                double[] q = nearestOnLoop(s, x, z);
                double wLat = latWidth(q[2], q[3]);
                boolean inLoop = q[0] < wLat + 2.5;
                boolean inScar = scarDist(s, x, z) <= s.scarHW + 2.0;
                double od = s.outerPx != null ? polyDist(s.outerPx, s.outerPz, x, z) : Double.POSITIVE_INFINITY;
                boolean inOuterRaw = od <= s.outerHW + 2.0;
                if (!inLoop && !inScar && !inOuterRaw) continue;
                double rawLv = s.level();
                if (rawLv == Double.NEGATIVE_INFINITY) continue;
                double lv = MacroErosion.softTopCap(rawLv);
                if (Double.isNaN(ground)) ground = MacroErosion.finalHeight(x, z);
                if (q[0] < wLat && (int) Math.ceil(lv) - 1 >= (int) Math.ceil(ground)) {
                    if (s.effectiveStage == STAGE_MARSH && Math.abs(q[1]) > 0.45) hint = 2;
                    else return 1;
                } else if (inScar || (s.effectiveStage == STAGE_MARSH && inLoop && ground <= lv + 1.1)
                        || (inOuterRaw && s.outerValid && ground <= lv + 1.2)) {
                    hint = 2;
                }
            }
        }
        return hint;
    }

    private static double latWidth(double wHalf, double sideVal) {
        return wHalf * (1.15 - 0.25 * sstep(-0.25 * wHalf, 0.25 * wHalf, sideVal));
    }

    private static double depthFactor(int stage, double sParam) {
        if (stage == STAGE_CONNECTED) {
            return 1.0 - 0.18 * Math.pow(Math.max(0.0, -sParam), 2.2);
        }
        return Math.max(0.28, 1.0 - 0.62 * Math.pow(Math.abs(sParam), 3.0));
    }

    /** 返回 {dist, sParam ∈ [-1,1], wHalfInterpolated, signedSideVal}。 */
    private static double[] nearestOnLoop(Site s, double x, double z) {
        double bd2 = Double.POSITIVE_INFINITY, bt = 0;
        int bi = 0;
        double[] px = s.px, pz = s.pz;
        for (int k = 0; k < NP; k++) {
            double ax = px[k], az = pz[k], ex = px[k + 1] - ax, ez = pz[k + 1] - az;
            double l2 = ex * ex + ez * ez;
            double t = l2 <= 1e-12 ? 0.0 : Math.max(0.0, Math.min(1.0, ((x - ax) * ex + (z - az) * ez) / l2));
            double dx = ax + ex * t - x, dz = az + ez * t - z;
            double d2 = dx * dx + dz * dz;
            if (d2 < bd2) {
                bd2 = d2;
                bi = k;
                bt = t;
            }
        }
        double ex = px[bi + 1] - px[bi], ez = pz[bi + 1] - pz[bi];
        double len = Math.max(1e-9, Math.hypot(ex, ez));
        double sideVal = (ex * (z - pz[bi]) - ez * (x - px[bi])) * s.orient / len;
        double sp = s.ps[bi] + (s.ps[bi + 1] - s.ps[bi]) * bt;
        double wHalf = s.wArr[bi] + (s.wArr[bi + 1] - s.wArr[bi]) * bt;
        return new double[]{Math.sqrt(bd2), sp, wHalf, sideVal};
    }

    private static double scarDist(Site s, double x, double z) {
        double best = Double.POSITIVE_INFINITY;
        if (s.scarAx != null) best = Math.min(best, polyDist(s.scarAx, s.scarAz, x, z));
        if (s.scarBx != null) best = Math.min(best, polyDist(s.scarBx, s.scarBz, x, z));
        return best;
    }

    private static double polyDist(double[] xs, double[] zs, double x, double z) {
        double bd2 = Double.POSITIVE_INFINITY;
        for (int k = 0; k + 1 < xs.length; k++) {
            double ax = xs[k], az = zs[k], ex = xs[k + 1] - ax, ez = zs[k + 1] - az;
            double l2 = ex * ex + ez * ez;
            double t = l2 <= 1e-12 ? 0.0 : Math.max(0.0, Math.min(1.0, ((x - ax) * ex + (z - az) * ez) / l2));
            double dx = ax + ex * t - x, dz = az + ez * t - z;
            double d2 = dx * dx + dz * dz;
            if (d2 < bd2) bd2 = d2;
        }
        return Math.sqrt(bd2);
    }

    // ===== 选址与几何构建 =====

    private static Site site(State st, int gx, int gz) {
        long k = com.wegener.util.HashKeys.of(gx, gz);
        Site s = st.sites.get(k);
        if (s != null) return s;
        s = build(st, gx, gz);
        if (st.sites.size() > 48_000) st.sites.clear();
        Site prev = st.sites.putIfAbsent(k, s);
        return prev != null ? prev : s;
    }

    private static Site build(State st, int gx, int gz) {
        double[] bend = MacroHydro.oxbowBendAt(gx, gz, GRID);
        if (bend == null) return NONE;
        double bx = bend[0], bz = bend[1], tx = bend[2], tz = bend[3], ox = bend[4], oz = bend[5], chw = bend[6];
        double upX = bend.length >= 16 ? bend[8] : bx - 24.0 * tx;
        double upZ = bend.length >= 16 ? bend[9] : bz - 24.0 * tz;
        double upTx = bend.length >= 16 ? bend[10] : tx;
        double upTz = bend.length >= 16 ? bend[11] : tz;
        double dnX = bend.length >= 16 ? bend[12] : bx + 24.0 * tx;
        double dnZ = bend.length >= 16 ? bend[13] : bz + 24.0 * tz;
        double dnTx = bend.length >= 16 ? bend[14] : tx;
        double dnTz = bend.length >= 16 ? bend[15] : tz;
        if ((dnX - upX) * tx + (dnZ - upZ) * tz < 12.0) {
            upX = bx - 24.0 * tx; upZ = bz - 24.0 * tz; upTx = tx; upTz = tz;
            dnX = bx + 24.0 * tx; dnZ = bz + 24.0 * tz; dnTx = tx; dnTz = tz;
        }

        double stRoll = hash01(st.seed, gx, gz, 10);
        int stage = stRoll < 0.72 ? STAGE_MATURE : STAGE_MARSH;
        double h1 = hash01(st.seed, gx, gz, 1), h2 = hash01(st.seed, gx, gz, 2), h3 = hash01(st.seed, gx, gz, 3);
        double h4 = hash01(st.seed, gx, gz, 4), h5 = hash01(st.seed, gx, gz, 5), h6 = hash01(st.seed, gx, gz, 6);
        double phase = 6.28318 * hash01(st.seed, gx, gz, 7);

        double hw0 = chw * (0.76 + 0.18 * h6);
        double D = Math.min(68.0, Math.max(24.0, chw * (3.5 + 2.0 * h1)));
        double skew = (0.10 + 0.14 * h3) * D;
        double pinch = 0.45 * h2;
        double gapUp = 9.0 + 9.0 * h4;
        double gapDown = 9.0 + 9.0 * h5;

        double midX = 0.5 * (upX + dnX), midZ = 0.5 * (upZ + dnZ);
        double apexV = chw + 0.5 * (gapUp + Math.max(0.0, gapDown)) + D;
        double testX = midX + tx * skew + ox * apexV, testZ = midZ + tz * skew + oz * apexV;
        if (MacroHydro.valleyNorm(testX, testZ) >= 0.86
                || MacroHydro.hasRiverConfluenceOrBranchNear(testX, testZ, bx, bz, 115.0)) {
            double flipX = midX + tx * skew - ox * apexV, flipZ = midZ + tz * skew - oz * apexV;
            if (MacroHydro.valleyNorm(flipX, flipZ) < 0.86
                    && !MacroHydro.hasRiverConfluenceOrBranchNear(flipX, flipZ, bx, bz, 115.0)) {
                ox = -ox; oz = -oz;
            } else {
                return NONE;
            }
        }

        double dnConnShift = stage == STAGE_CONNECTED ? 6.0 : 0.0;
        double pUpX = upX + ox * (chw + gapUp), pUpZ = upZ + oz * (chw + gapUp);
        double pDnX = dnX + dnTx * dnConnShift + ox * (chw + gapDown), pDnZ = dnZ + dnTz * dnConnShift + oz * (chw + gapDown);
        double pApexX = midX + tx * skew + ox * apexV, pApexZ = midZ + tz * skew + oz * apexV;

        double chord = Math.hypot(dnX - upX, dnZ - upZ);
        double lHalf = Math.max(0.72 * D, 0.5 * chord);
        double tWeight = 0.30 - 0.85 * pinch;
        double duX = tWeight * upTx + 0.95 * ox, duZ = tWeight * upTz + 0.95 * oz;
        double duL = Math.max(1e-6, Math.hypot(duX, duZ));
        duX /= duL; duZ /= duL;

        double ddX, ddZ;
        if (stage == STAGE_CONNECTED) {
            ddX = 0.78 * dnTx - 0.62 * ox;
            ddZ = 0.78 * dnTz - 0.62 * oz;
        } else {
            ddX = tWeight * dnTx - 0.95 * ox;
            ddZ = tWeight * dnTz - 0.95 * oz;
        }
        double ddL = Math.max(1e-6, Math.hypot(ddX, ddZ));
        ddX /= ddL; ddZ /= ddL;

        double b1X = pUpX + duX * (0.60 * D), b1Z = pUpZ + duZ * (0.60 * D);
        double b2X = pApexX - tx * ((0.55 + 0.22 * pinch) * lHalf), b2Z = pApexZ - tz * ((0.55 + 0.22 * pinch) * lHalf);
        double c1X = pApexX + tx * ((0.55 + 0.22 * pinch) * lHalf), c1Z = pApexZ + tz * ((0.55 + 0.22 * pinch) * lHalf);
        double c2X = pDnX - ddX * (0.60 * D), c2Z = pDnZ - ddZ * (0.60 * D);

        double[] px = new double[NP + 1], pz = new double[NP + 1], ps = new double[NP + 1], wArr = new double[NP + 1];
        for (int k = 0; k <= NP; k++) {
            double s = -1.0 + 2.0 * k / NP;
            double cx, cz;
            if (k <= NP / 2) {
                double u = (double) k / (NP / 2);
                double omu = 1.0 - u;
                cx = omu * omu * omu * pUpX + 3.0 * omu * omu * u * b1X + 3.0 * omu * u * u * b2X + u * u * u * pApexX;
                cz = omu * omu * omu * pUpZ + 3.0 * omu * omu * u * b1Z + 3.0 * omu * u * u * b2Z + u * u * u * pApexZ;
            } else {
                double u = (double) (k - NP / 2) / (NP - NP / 2);
                double omu = 1.0 - u;
                cx = omu * omu * omu * pApexX + 3.0 * omu * omu * u * c1X + 3.0 * omu * u * u * c2X + u * u * u * pDnX;
                cz = omu * omu * omu * pApexZ + 3.0 * omu * omu * u * c1Z + 3.0 * omu * u * u * c2Z + u * u * u * pDnZ;
            }
            double jit = 0.040 * D * Math.sin(3.3 * s + phase) * Math.sin(0.5 * Math.PI * (1.0 - Math.abs(s)));
            px[k] = cx + ox * jit;
            pz[k] = cz + oz * jit;
            ps[k] = s;
            double taperEnd = Math.pow(Math.max(0.0, 1.0 - s * s * s * s), 0.45);
            double wF = stage == STAGE_CONNECTED && s > 0.0
                ? Math.max(0.62, 0.30 + 0.70 * taperEnd)
                : 0.30 + 0.70 * taperEnd;
            wArr[k] = hw0 * wF;
        }
        double orient = (tx * oz - tz * ox) >= 0 ? 1.0 : -1.0;

        // 封闭牛角端头沿顺流切向弯曲二次贝塞尔古河道迹线平滑回归母河岸
        double[] scarAx = new double[SCAR_NP], scarAz = new double[SCAR_NP];
        double sUp0X = upX - upTx * (1.25 * gapUp + 6.0) + ox * (chw + 0.8);
        double sUp0Z = upZ - upTz * (1.25 * gapUp + 6.0) + oz * (chw + 0.8);
        double sUp1X = upX + upTx * (0.15 * gapUp) + ox * (chw + 0.35 * gapUp);
        double sUp1Z = upZ + upTz * (0.15 * gapUp) + oz * (chw + 0.35 * gapUp);
        for (int k = 0; k < SCAR_NP; k++) {
            double u = (double) k / (SCAR_NP - 1), omu = 1.0 - u;
            scarAx[k] = omu * omu * sUp0X + 2.0 * omu * u * sUp1X + u * u * px[0];
            scarAz[k] = omu * omu * sUp0Z + 2.0 * omu * u * sUp1Z + u * u * pz[0];
        }
        double[] scarBx = null, scarBz = null;
        if (stage != STAGE_CONNECTED) {
            scarBx = new double[SCAR_NP];
            scarBz = new double[SCAR_NP];
            double sDn1X = dnX - dnTx * (0.15 * gapDown) + ox * (chw + 0.35 * gapDown);
            double sDn1Z = dnZ - dnTz * (0.15 * gapDown) + oz * (chw + 0.35 * gapDown);
            double sDn2X = dnX + dnTx * (1.25 * gapDown + 6.0) + ox * (chw + 0.8);
            double sDn2Z = dnZ + dnTz * (1.25 * gapDown + 6.0) + oz * (chw + 0.8);
            for (int k = 0; k < SCAR_NP; k++) {
                double u = (double) k / (SCAR_NP - 1), omu = 1.0 - u;
                scarBx[k] = omu * omu * px[NP] + 2.0 * omu * u * sDn1X + u * u * sDn2X;
                scarBz[k] = omu * omu * pz[NP] + 2.0 * omu * u * sDn1Z + u * u * sDn2Z;
            }
        }

        // 超宽泛滥平原外侧叠加更老一代同心淤塞沼泽古河道弧
        double[] outerPx = null, outerPz = null;
        double outerHW = 0.55 * hw0;
        double outerProbeX = px[NP / 2] + ox * (hw0 * 1.55 + 22.0);
        double outerProbeZ = pz[NP / 2] + oz * (hw0 * 1.55 + 22.0);
        if (MacroHydro.valleyNorm(outerProbeX, outerProbeZ) < 0.72 && hash01(st.seed, gx, gz, 11) < 0.58) {
            outerPx = new double[OUTER_NP];
            outerPz = new double[OUTER_NP];
            double offOuter = hw0 * 1.55 + 14.0 + 8.0 * hash01(st.seed, gx, gz, 12);
            double drift = (4.0 + 6.0 * hash01(st.seed, gx, gz, 13)) * (hash01(st.seed, gx, gz, 14) < 0.5 ? -1.0 : 1.0);
            for (int k = 0; k < OUTER_NP; k++) {
                double fk = 3.0 + (NP - 6.0) * k / (OUTER_NP - 1.0);
                int idx = Math.min(NP - 1, Math.max(1, (int) fk));
                double fu = fk - idx;
                double cx = px[idx] + (px[idx + 1] - px[idx]) * fu;
                double cz = pz[idx] + (pz[idx + 1] - pz[idx]) * fu;
                double ex = px[idx + 1] - px[idx - 1], ez = pz[idx + 1] - pz[idx - 1];
                double el = Math.max(1e-6, Math.hypot(ex, ez));
                double nOutX = orient * (-ez) / el, nOutZ = orient * ex / el;
                double uArc = -1.0 + 2.0 * k / (OUTER_NP - 1.0);
                double arcOff = offOuter * (0.85 + 0.15 * Math.cos(Math.PI * 0.5 * uArc));
                outerPx[k] = cx + nOutX * arcOff + tx * drift;
                outerPz[k] = cz + nOutZ * arcOff + tz * drift;
            }
        }

        double maxDepth = Math.min(3.8, 1.8 + 0.14 * chw);
        Site cand = new Site(stage, px, pz, ps, wArr, scarAx, scarAz, scarBx, scarBz,
            outerPx, outerPz, outerHW, orient, hw0, chw, maxDepth);
        // 4 色无环优先级去重：若周围高优先级邻格已有有效牛轭湖且包围盒重叠，则主动让位，防相邻格双环套叠
        int rk = rank(st, gx, gz);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if ((dx == 0 && dz == 0) || rank(st, gx + dx, gz + dz) <= rk) continue;
                Site nb = site(st, gx + dx, gz + dz);
                if (nb == NONE) continue;
                if (cand.maxX + 16 < nb.minX || cand.minX - 16 > nb.maxX || cand.maxZ + 16 < nb.minZ || cand.minZ - 16 > nb.maxZ) continue;
                if (nb.level() != Double.NEGATIVE_INFINITY) return NONE;
            }
        }
        return cand;
    }

    /** 沿 Ω 环线验证：先查廉价谷域与水体互斥，再取地面样本定水位，高差过大淘汰。 */
    private static double validate(Site s) {
        for (int k = 0; k <= NP; k += 2) {
            if (MacroHydro.valleyNorm(s.px[k], s.pz[k]) >= 0.90) return Double.NEGATIVE_INFINITY;
        }
        for (int k = 0; k <= NP; k++) {
            double x = s.px[k], z = s.pz[k];
            boolean connTail = s.stage == STAGE_CONNECTED && s.ps[k] > 0.74;
            if (!connTail) {
                double[] q = MacroHydro.channelProfile(x, z);
                if (q != null && q[0] < q[1] + Math.max(6.0, 1.15 * s.hw0 + 3.5)) return Double.NEGATIVE_INFINITY;
                if (!Double.isNaN(MacroHydro.waterLevelRaw(x, z))) return Double.NEGATIVE_INFINITY;
            } else {
                // 下游连通端不得撞湖，只允许接入流动河道
                if (!Double.isNaN(MacroHydro.lakeWaterLevel(x, z))) return Double.NEGATIVE_INFINITY;
            }
            double[] pn = Ponds.nearWithin(x, z, 1.35);
            if (pn != null && pn[0] < 1.35) return Double.NEGATIVE_INFINITY;
            if (GlacialPiedmontLakes.infoAt(x, z) != null) return Double.NEGATIVE_INFINITY;
            if (!Double.isNaN(GreatMarshes.rawWaterLevel(x, z))) return Double.NEGATIVE_INFINITY;
            if ((k & 1) == 0) {
                int k0 = Math.max(0, k - 1), k1 = Math.min(NP, k + 1);
                double tx = s.px[k1] - s.px[k0], tz = s.pz[k1] - s.pz[k0];
                double tl = Math.hypot(tx, tz);
                if (tl > 1e-6) {
                    double nx = -tz / tl, nz = tx / tl;
                    double bankOff = 1.15 * s.wArr[k] + LEVEE_W;
                    for (int side = -1; side <= 1; side += 2) {
                        double bx = x + side * nx * bankOff, bz = z + side * nz * bankOff;
                        double[] bpn = Ponds.nearWithin(bx, bz, 1.35);
                        if (bpn != null && bpn[0] < 1.35) return Double.NEGATIVE_INFINITY;
                        if (!Double.isNaN(GreatMarshes.rawWaterLevel(bx, bz))) return Double.NEGATIVE_INFINITY;
                        if (!Double.isNaN(MacroHydro.lakeWaterLevel(bx, bz))) return Double.NEGATIVE_INFINITY;
                        if (!connTail && MacroHydro.nearestRiverEdgeWithin(bx, bz, 12.0, true) < 6.0) {
                            return Double.NEGATIVE_INFINITY;
                        }
                    }
                }
            }
        }

        double[] gs = new double[NP + 1];
        int gn = 0;
        for (int k = 0; k <= NP; k++) {
            double g = MacroErosion.withCrater(s.px[k], s.pz[k], MacroErosion.finalNoCrater(s.px[k], s.pz[k]));
            if (g < 64.2) return Double.NEGATIVE_INFINITY;
            gs[gn++] = g;
        }
        double outerRimMin = Double.POSITIVE_INFINITY;
        for (int k = 0; k <= NP; k += 2) {
            if (s.stage == STAGE_CONNECTED && s.ps[k] > 0.74) continue;
            int k0 = Math.max(0, k - 1), k1 = Math.min(NP, k + 1);
            double tx = s.px[k1] - s.px[k0], tz = s.pz[k1] - s.pz[k0];
            double tl = Math.hypot(tx, tz);
            if (tl <= 1e-6) continue;
            double nx = -tz / tl, nz = tx / tl;
            double rimOff = 1.15 * s.wArr[k] + 2.5;
            for (int side = -1; side <= 1; side += 2) {
                double rx = s.px[k] + side * nx * rimOff;
                double rz = s.pz[k] + side * nz * rimOff;
                double rh = MacroErosion.withCrater(rx, rz, MacroErosion.finalNoCrater(rx, rz));
                if (rh < outerRimMin) outerRimMin = rh;
            }
        }
        if (outerRimMin < 64.0) return Double.NEGATIVE_INFINITY;

        double[] sorted = java.util.Arrays.copyOf(gs, gn);
        java.util.Arrays.sort(sorted);
        double p25 = sorted[Math.max(0, (int) (0.25 * (gn - 1)))];
        double level = p25 - 0.35;
        if (s.stage == STAGE_CONNECTED) {
            double[] joinCh = MacroHydro.channelProfile(s.px[NP], s.pz[NP]);
            if (joinCh == null || joinCh[4] > 0.5 || Double.isNaN(joinCh[2])) {
                return Double.NEGATIVE_INFINITY;
            }
            double rLv = joinCh[2];
            // 交汇处母河水位需能与牛轭湖地面平顺衔接（防高水外溢或深挖悬坎）
            if (rLv > sorted[0] + 1.2 || rLv > outerRimMin - 0.10 || sorted[gn - 1] - rLv > 7.5) {
                return Double.NEGATIVE_INFINITY;
            }
            level = rLv;
            s.effectiveStage = STAGE_CONNECTED;
        } else {
            level = Math.min(level, outerRimMin - 0.15);
        }
        for (int k = 0; k < gn; k++) {
            if (gs[k] - level > 7.5) return Double.NEGATIVE_INFINITY;
        }
        if (level < 64.2) return Double.NEGATIVE_INFINITY;

        // 全域硬隔离：严禁任何小溪穿过或靠近牛轭湖环线与两端淤塞母河岸，亦禁止存在邻近支流或汇流口
        double hostMidX = 0.5 * (s.px[0] + s.px[NP]), hostMidZ = 0.5 * (s.pz[0] + s.pz[NP]);
        if (s.scarAx != null) {
            int mid = SCAR_NP / 2;
            int[] sIdxs = {0, mid, SCAR_NP - 1};
            for (int si : sIdxs) {
                double sx = s.scarAx[si], sz = s.scarAz[si];
                double[] spn = Ponds.nearWithin(sx, sz, 1.35);
                if (!Double.isNaN(GreatMarshes.rawWaterLevel(sx, sz))
                        || !Double.isNaN(MacroHydro.lakeWaterLevel(sx, sz))
                        || (spn != null && spn[0] < 1.35)) {
                    return Double.NEGATIVE_INFINITY;
                }
            }
        }
        if (s.scarBx != null) {
            int mid = SCAR_NP / 2;
            int[] sIdxs = {0, mid, SCAR_NP - 1};
            for (int si : sIdxs) {
                double sx = s.scarBx[si], sz = s.scarBz[si];
                double[] spn = Ponds.nearWithin(sx, sz, 1.35);
                if (!Double.isNaN(GreatMarshes.rawWaterLevel(sx, sz))
                        || !Double.isNaN(MacroHydro.lakeWaterLevel(sx, sz))
                        || (spn != null && spn[0] < 1.35)) {
                    return Double.NEGATIVE_INFINITY;
                }
            }
        }
        if (s.scarAx != null && s.scarBx != null) {
            hostMidX = 0.5 * (s.scarAx[0] + s.scarBx[SCAR_NP - 1]);
            hostMidZ = 0.5 * (s.scarAz[0] + s.scarBz[SCAR_NP - 1]);
            if (Creeks.edgeDistance(s.scarAx[0], s.scarAz[0], 30, false) < 28.0
                    || Creeks.edgeDistance(s.scarBx[SCAR_NP - 1], s.scarBz[SCAR_NP - 1], 30, false) < 28.0
                    || Creeks.edgeDistance(hostMidX, hostMidZ, 30, false) < 28.0) {
                return Double.NEGATIVE_INFINITY;
            }
        }
        for (int k = 0; k <= NP; k += 2) {
            if (Creeks.edgeDistance(s.px[k], s.pz[k], 34, false) < 32.0) return Double.NEGATIVE_INFINITY;
            if (MacroHydro.hasRiverConfluenceOrBranchNear(s.px[k], s.pz[k], hostMidX, hostMidZ, 120.0)) {
                return Double.NEGATIVE_INFINITY;
            }
        }
        boolean oOk = false;
        if (s.outerPx != null) {
            oOk = true;
            for (int k = 0; k < s.outerPx.length; k++) {
                double oxp = s.outerPx[k], ozp = s.outerPz[k];
                if (MacroHydro.valleyNorm(oxp, ozp) >= 0.92) { oOk = false; break; }
                double[] q = MacroHydro.channelProfile(oxp, ozp);
                if (q != null && q[0] < q[1] + s.outerHW + 3.5) { oOk = false; break; }
                if (!Double.isNaN(MacroHydro.waterLevelRaw(oxp, ozp))) { oOk = false; break; }
                if (!Double.isNaN(GreatMarshes.rawWaterLevel(oxp, ozp))) { oOk = false; break; }
                if (Creeks.edgeDistance(oxp, ozp, 24, false) < 22.0) { oOk = false; break; }
                if (MacroHydro.hasRiverConfluenceOrBranchNear(oxp, ozp, hostMidX, hostMidZ, 105.0)) { oOk = false; break; }
                double[] pn = Ponds.nearWithin(oxp, ozp, 1.35);
                if (pn != null && pn[0] < 1.35) { oOk = false; break; }
                double g = MacroErosion.withCrater(oxp, ozp, MacroErosion.finalNoCrater(oxp, ozp));
                if (g < level - 1.5 || g > level + 5.5) { oOk = false; break; }
            }
        }
        s.outerValid = oOk;
        return level;
    }

    private static double sstep(double a, double b, double v) {
        double t = (v - a) / (b - a);
        if (t <= 0) return 0;
        if (t >= 1) return 1;
        return t * t * (3 - 2 * t);
    }

    private static double hash01(long seedVal, long a, long b, long c) {
        long h = seedVal * 0x9E3779B97F4A7C15L + a * 0xBF58476D1CE4E5B9L + b * 0x94D049BB133111EBL + c * 0x2545F4914F6CDD1DL + 0x0B0B0L;
        h ^= h >>> 30; h *= 0x94D049BB133111EBL;
        h ^= h >>> 27; h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }
}
