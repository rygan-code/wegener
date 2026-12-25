package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 牛轭湖（Howard–Knutson 非均质冲积河曲动态截弯取直 + 真实物理历时多代淤塞演替）：
 *
 * <ul>
 *   <li><b>连续动力学历时淤塞演替</b>：直接消费 {@link MacroHydro#oxbowCutoffsInGrid} 导出的 Howard–Knutson
 *       冲积平原动态颈缩截弯古河曲环；现行主河道在截弯后继续按曲率驱动摆动迁移，故道环按泥沙栓宽度内缩脱离现行河道，
 *       并基于真实演化截弯历时 {@code cutoffAge = (τ_end - τ_cut) / τ_end}、弧颈比、喉道泥沙栓脱开距、
 *       母河含沙量 ({@code sedFlux / Q}) 与气候水热连续推导淤塞度 {@code alpha ∈ [0, 1]}（零 {@code hash01} 骰子）。</li>
 *   <li><b>不对称断面、钝圆角端与点坝沙脊</b>：外凹岸陡深、内凸岸缓斜，角端平滑钝圆缩收并沿 {@code alpha} 由角向拱顶渐进沼泽化；
 *       内侧平阔点坝发育真实迁移遗留的同心沙脊与浅槽微起伏（绝不爬越山地谷坡，亦无斜坡硬切）。</li>
 * </ul>
 */
final class Oxbows {
    private Oxbows() {}

    static final int GRID = 512;
    static final int NP = 36;
    static final int SCAR_NP = 8;
    static final double LEVEE_W = 8.0;                         // 外缘平滑防溢低堤宽度
    private static final int[] SCAR_CHECK_IDX = {0, SCAR_NP / 2, SCAR_NP - 1};
    private static final ThreadLocal<double[]> LOOP_OUT = ThreadLocal.withInitial(() -> new double[4]);

    private static double hypotFast(double a, double b) {
        return Math.sqrt(a * a + b * b);
    }

    /** 一个牛轭湖站点：含真实截断河曲、连续淤积度 {@code alpha} 及双端弯曲泥沙栓迹线。 */
    static final class Site {
        final long seed;
        final double alpha, marshReach;
        final double[] px, pz, ps;       // 故道中心折线及参数 s ∈ [-1, 1]（0..NP）
        final double[] wArr;             // 各顶点半宽
        final double[] segEx, segEz, segInvL2, segInvLen;
        final double[] scarAx, scarAz, scarAEx, scarAEz, scarAInvL2;   // 上游喉道弯曲泥沙栓迹线（无则 null）
        final double[] scarBx, scarBz, scarBEx, scarBEz, scarBInvL2;   // 下游喉道弯曲泥沙栓迹线（无则 null）
        final double scarAMinX, scarAMaxX, scarAMinZ, scarAMaxZ;
        final double scarBMinX, scarBMaxX, scarBMinZ, scarBMaxZ;
        final double orient;             // +1 / -1：将线段叉积统一映射为“外凹岸为正”
        final double hw0, chw, maxDepth, scarHW;
        final double cutoffLv, lobeDepth, innerSpan;
        final double neckMidX, neckMidZ;
        final double minX, maxX, minZ, maxZ;

        volatile double level = Double.NaN;

        Site(long seed, double alpha, double marshReach,
             double[] px, double[] pz, double[] ps, double[] wArr,
             double[] scarAx, double[] scarAz, double[] scarBx, double[] scarBz,
             double orient, double hw0, double chw, double maxDepth,
             double cutoffLv, double lobeDepth, double neckMidX, double neckMidZ) {
            this.seed = seed;
            this.alpha = alpha;
            this.marshReach = marshReach;
            this.px = px;
            this.pz = pz;
            this.ps = ps;
            this.wArr = wArr;
            int segs = Math.max(0, px.length - 1);
            this.segEx = new double[segs];
            this.segEz = new double[segs];
            this.segInvL2 = new double[segs];
            this.segInvLen = new double[segs];
            for (int k = 0; k < segs; k++) {
                double ex = px[k + 1] - px[k], ez = pz[k + 1] - pz[k];
                double l2 = ex * ex + ez * ez;
                this.segEx[k] = ex;
                this.segEz[k] = ez;
                this.segInvL2[k] = l2 <= 1e-12 ? 0.0 : (1.0 / l2);
                this.segInvLen[k] = 1.0 / Math.max(1e-9, Math.sqrt(l2));
            }
            this.scarAx = scarAx;
            this.scarAz = scarAz;
            this.scarBx = scarBx;
            this.scarBz = scarBz;
            if (scarAx != null && scarAx.length >= 2) {
                int ns = scarAx.length - 1;
                this.scarAEx = new double[ns];
                this.scarAEz = new double[ns];
                this.scarAInvL2 = new double[ns];
                double ax0 = Double.POSITIVE_INFINITY, ax1 = Double.NEGATIVE_INFINITY;
                double az0 = Double.POSITIVE_INFINITY, az1 = Double.NEGATIVE_INFINITY;
                for (int k = 0; k < scarAx.length; k++) {
                    if (scarAx[k] < ax0) ax0 = scarAx[k];
                    if (scarAx[k] > ax1) ax1 = scarAx[k];
                    if (scarAz[k] < az0) az0 = scarAz[k];
                    if (scarAz[k] > az1) az1 = scarAz[k];
                }
                for (int k = 0; k < ns; k++) {
                    double ex = scarAx[k + 1] - scarAx[k], ez = scarAz[k + 1] - scarAz[k];
                    double l2 = ex * ex + ez * ez;
                    this.scarAEx[k] = ex;
                    this.scarAEz[k] = ez;
                    this.scarAInvL2[k] = l2 <= 1e-12 ? 0.0 : (1.0 / l2);
                }
                this.scarAMinX = ax0; this.scarAMaxX = ax1;
                this.scarAMinZ = az0; this.scarAMaxZ = az1;
            } else {
                this.scarAEx = null; this.scarAEz = null; this.scarAInvL2 = null;
                this.scarAMinX = 1e300; this.scarAMaxX = -1e300;
                this.scarAMinZ = 1e300; this.scarAMaxZ = -1e300;
            }
            if (scarBx != null && scarBx.length >= 2) {
                int ns = scarBx.length - 1;
                this.scarBEx = new double[ns];
                this.scarBEz = new double[ns];
                this.scarBInvL2 = new double[ns];
                double bx0 = Double.POSITIVE_INFINITY, bx1 = Double.NEGATIVE_INFINITY;
                double bz0 = Double.POSITIVE_INFINITY, bz1 = Double.NEGATIVE_INFINITY;
                for (int k = 0; k < scarBx.length; k++) {
                    if (scarBx[k] < bx0) bx0 = scarBx[k];
                    if (scarBx[k] > bx1) bx1 = scarBx[k];
                    if (scarBz[k] < bz0) bz0 = scarBz[k];
                    if (scarBz[k] > bz1) bz1 = scarBz[k];
                }
                for (int k = 0; k < ns; k++) {
                    double ex = scarBx[k + 1] - scarBx[k], ez = scarBz[k + 1] - scarBz[k];
                    double l2 = ex * ex + ez * ez;
                    this.scarBEx[k] = ex;
                    this.scarBEz[k] = ez;
                    this.scarBInvL2[k] = l2 <= 1e-12 ? 0.0 : (1.0 / l2);
                }
                this.scarBMinX = bx0; this.scarBMaxX = bx1;
                this.scarBMinZ = bz0; this.scarBMaxZ = bz1;
            } else {
                this.scarBEx = null; this.scarBEz = null; this.scarBInvL2 = null;
                this.scarBMinX = 1e300; this.scarBMaxX = -1e300;
                this.scarBMinZ = 1e300; this.scarBMaxZ = -1e300;
            }
            this.orient = orient;
            this.hw0 = hw0;
            this.chw = chw;
            this.maxDepth = maxDepth;
            this.scarHW = Math.max(2.4, 0.48 * hw0);
            this.cutoffLv = cutoffLv;
            this.lobeDepth = lobeDepth;
            this.innerSpan = Math.min(55.0, Math.max(12.0, 0.72 * lobeDepth));
            this.neckMidX = neckMidX;
            this.neckMidZ = neckMidZ;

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
            double pad = Math.max(1.25 * hw0 + LEVEE_W, scarHW + 10.0) + innerSpan * 0.25 + 16.0;
            this.minX = x0 - pad; this.maxX = x1 + pad;
            this.minZ = z0 - pad; this.maxZ = z1 + pad;
        }

        double level() {
            double l = level;
            if (Double.isNaN(l)) {
                synchronized (this) {
                    l = level;
                    if (Double.isNaN(l)) {
                        l = validate(this);
                        level = l;
                    }
                }
            }
            return l;
        }

        boolean inBox(double x, double z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }
    }

    private static final class State {
        final long seed;
        final long epoch;
        final ConcurrentHashMap<Long, Site[]> sites = new ConcurrentHashMap<>();
        State(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
        }
    }

    private static final Site[] NONE_ARR = new Site[0];
    private static volatile State STATE = new State(0L, 0L);

    private static final class CellWindow {
        long epoch = Long.MIN_VALUE;
        int gx, gz;
        Site[] sites = NONE_ARR;
    }
    private static final ThreadLocal<CellWindow> WIN_CACHE = ThreadLocal.withInitial(CellWindow::new);

    static void bindSeed(long s) {
        STATE = new State(s, com.wegener.util.SeedEpoch.nextErosion());
    }

    static void clearState() {
        STATE = new State(0L, com.wegener.util.SeedEpoch.nextErosion());
    }

    private static Site[] winSites(State st, double x, double z) {
        int gx = Math.floorDiv((int) Math.floor(x), GRID);
        int gz = Math.floorDiv((int) Math.floor(z), GRID);
        CellWindow cw = WIN_CACHE.get();
        if (cw.epoch == st.epoch && cw.gx == gx && cw.gz == gz) return cw.sites;
        ArrayList<Site> list = null;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                Site[] cellSites = sitesInCell(st, gx + dx, gz + dz);
                if (cellSites.length == 0) continue;
                if (list == null) list = new ArrayList<>(4);
                for (Site s : cellSites) list.add(s);
            }
        }
        Site[] out = (list == null || list.isEmpty()) ? NONE_ARR : list.toArray(new Site[0]);
        cw.epoch = st.epoch;
        cw.gx = gx;
        cw.gz = gz;
        cw.sites = out;
        return out;
    }

    /** 叠加真截弯牛轭湖与同漫滩多代淤塞疤痕后的地面（位于 withRelief 之前）。 */
    static double carve(double x, double z, double h) {
        State st = STATE;
        Site[] win = winSites(st, x, z);
        if (win.length == 0) return h;
        double[] q = LOOP_OUT.get();
        double out = h;
        for (Site s : win) {
            if (!s.inBox(x, z)) continue;
            nearestOnLoopInto(s, x, z, q);
            double d = q[0], sp = q[1], wHalf = q[2], sideVal = q[3];
            double sideF = sstep(-0.25 * wHalf, 0.25 * wHalf, sideVal);
            double wLat = wHalf * (1.15 - 0.25 * sideF);
            double e = d - wLat;
            double plugLim = s.scarHW + 6.5;
            double sd = e > 0.0 ? scarDistWithin(s, x, z, plugLim) : Double.POSITIVE_INFINITY;
            boolean nearPlug = sd <= plugLim;
            boolean inScroll = e >= 0.0 && sideVal < 0.0 && e <= s.innerSpan && Math.abs(sp) < 0.96;
            if (e > LEVEE_W + 2.0 && !nearPlug && !inScroll) {
                continue;
            }
            double lv = s.level();
            if (lv == Double.NEGATIVE_INFINITY) continue;
            double rFade = Drainage.hydroAvoidFade(x, z, true, 1.5, 9.0);
            if (rFade <= 0.0) continue;
            double cand = out;

            if (e < 0.0) {
                double qCut = Math.max(-1.0, Math.min(1.0, (2.0 * sideF - 1.0) * d / Math.max(0.5, wLat)));
                double prof = ChannelProfile.asymmetricCrossProfile(qCut, 0.35, 2.2, 1.35);
                double depMul = depthFactor(sp);
                double centerSilt = Math.max(0.0, (s.alpha - 0.35) / 0.65) * 0.40 * s.maxDepth;
                double openBed = Math.min(lv - 0.65, lv - Math.max(1.15, s.maxDepth * depMul * prof) + centerSilt);
                if (s.marshReach > 0.01) {
                    double hornStart = Math.max(0.05, 1.0 - s.marshReach);
                    double limb = sstep(hornStart - 0.14, hornStart + 0.08, Math.abs(sp));
                    if (limb > 0.0) {
                        double nMarsh = Relief.fbmPublic(st.seed ^ 0x0B4A1L, x, z, 18.0, 2, 0.5);
                        double edgeRise = 0.32 * (1.0 - prof);
                        double marshBed = lv - 0.12 + 0.40 * sstep(-0.35, 0.45, nMarsh) + edgeRise;
                        openBed = openBed + (marshBed - openBed) * limb;
                    }
                }
                if (openBed < cand) {
                    cand = cand + (openBed - cand) * rFade;
                }
            } else {
                // 环外零斜坡硬切：仅保留紧贴水缘防溢低堤与内侧平漫滩点坝沙脊微起伏
                if (e <= LEVEE_W && cand < lv + 0.35) {
                    double fade = 0.5 * (1.0 + Math.cos(Math.PI * e / LEVEE_W));
                    cand += Math.max(0.0, (lv + 0.35 - cand) * fade * rFade);
                }
                if (inScroll && cand >= lv - 0.3 && cand <= lv + 2.2) {
                    double waveLen = Math.max(8.0, 1.85 * s.hw0);
                    double amp = 0.28 * sstep(0.0, 8.0, e)
                        * (1.0 - sstep(0.45 * s.innerSpan, s.innerSpan, e))
                        * sstep(0.0, -0.35 * s.hw0, sideVal)
                        * (1.0 - sstep(0.72, 0.96, Math.abs(sp)));
                    if (amp > 1e-4) {
                        double scroll = amp * Math.sin((2.0 * Math.PI * e) / waveLen);
                        double targetS = Math.max(lv + 0.38, cand + scroll);
                        cand = cand + (targetS - cand) * rFade;
                    }
                }
            }

            if (nearPlug && (e >= -0.15 * wHalf || Math.abs(sp) >= 0.92)) {
                double sw = (1.0 - sstep(s.scarHW * 0.5, s.scarHW + 6.5, sd)) * rFade;
                double u = Math.min(1.0, sd / Math.max(0.5, s.scarHW));
                double plugFloor = lv + 0.48 + 0.45 * u * u;
                if (cand < plugFloor) {
                    cand = cand + (plugFloor - cand) * sw;
                } else if (cand <= lv + 2.2 && cand > plugFloor + 0.25) {
                    double gentleLower = Math.max(plugFloor, cand - 0.65);
                    cand = cand + (gentleLower - cand) * sw * 0.7;
                }
            }

            out = cand;
        }
        return out;
    }

    /** 牛轭湖水面：0 代湖内且地面严格低于水面 → 水位，否则 NaN。 */
    static double water(double x, double z, double ground) {
        State st = STATE;
        Site[] win = winSites(st, x, z);
        if (win.length == 0) return Double.NaN;
        double[] q = LOOP_OUT.get();
        for (Site s : win) {
            if (!s.inBox(x, z)) continue;
            nearestOnLoopInto(s, x, z, q);
            double wLat = latWidth(q[2], q[3]);
            if (q[0] >= wLat) continue;
            double rawLv = s.level();
            if (rawLv != Double.NEGATIVE_INFINITY) {
                double lv = MacroErosion.softTopCap(rawLv);
                if (ground < lv) return lv;
            }
        }
        return Double.NaN;
    }

    /** 起伏层掩膜：保护 0 代牛轭湖水缘及防溢低堤不被 withRelief 切漏。 */
    static double applyReliefMask(double x, double z, double h, double r) {
        if (r == 0.0) return r;
        State st = STATE;
        Site[] win = winSites(st, x, z);
        if (win.length == 0) return r;
        double[] q = LOOP_OUT.get();
        double out = r;
        for (Site s : win) {
            if (!s.inBox(x, z)) continue;
            double lv = s.level();
            if (lv == Double.NEGATIVE_INFINITY) continue;
            nearestOnLoopInto(s, x, z, q);
            double wLat = latWidth(q[2], q[3]);
            double e = q[0] - wLat;
            if (e < 16.0) {
                out *= sstep(0.0, 16.0, e);
                if (out == 0.0) return 0.0;
                if (out < 0.0 && e >= 0.0 && e <= 12.0) {
                    out = PolarBasinUtil.clampShoreNegativeRelief(out, lv, 0.35, h);
                }
            }
            if (out < 0.0 && (scarDistWithin(s, x, z, s.scarHW + 6.0) <= s.scarHW + 6.0)) {
                out = PolarBasinUtil.clampShoreNegativeRelief(out, lv, 0.40, h);
            }
        }
        return out;
    }

    /** 供海岸动力学让位牛轭湖的连续掩膜 ∈ [0, 1]：在有效牛轭湖外缘 14 格以内渐隐至 0。 */
    static double coastalFade(double x, double z) {
        State st = STATE;
        Site[] win = winSites(st, x, z);
        if (win.length == 0) return 1.0;
        double[] q = LOOP_OUT.get();
        double fade = 1.0;
        for (Site s : win) {
            if (!s.inBox(x, z)) continue;
            if (s.level() == Double.NEGATIVE_INFINITY) continue;
            nearestOnLoopInto(s, x, z, q);
            double wLat = latWidth(q[2], q[3]);
            fade *= sstep(0.0, 14.0, q[0] - wLat);
            if (fade <= 0.0) return 0.0;
        }
        return fade;
    }

    /**
     * 生态与地表提示：0=无，1=牛轭湖开阔水体，
     * 2=泥沙栓淤塞喉道与随 {@code alpha} 渐进沼泽化的牛轭湖角翅。
     */
    static int biomeHint(double x, double z) {
        State st = STATE;
        Site[] win = winSites(st, x, z);
        if (win.length == 0) return 0;
        double[] q = LOOP_OUT.get();
        int hint = 0;
        double ground = Double.NaN;
        for (Site s : win) {
            if (!s.inBox(x, z)) continue;
            nearestOnLoopInto(s, x, z, q);
            double wLat = latWidth(q[2], q[3]);
            boolean inLoop = q[0] < wLat + 2.5;
            boolean inPlug = scarDistWithin(s, x, z, s.scarHW + 2.0) <= s.scarHW + 2.0;
            if (!inLoop && !inPlug) continue;
            double rawLv = s.level();
            if (rawLv == Double.NEGATIVE_INFINITY) continue;
            double lv = MacroErosion.softTopCap(rawLv);
            if (Double.isNaN(ground)) ground = MacroErosion.finalHeight(x, z);
            if (q[0] < wLat && (int) Math.ceil(lv) - 1 >= (int) Math.ceil(ground)) {
                if (s.marshReach > 0.05 && Math.abs(q[1]) > Math.max(0.25, 1.0 - s.marshReach - 0.08)) hint = 2;
                else return 1;
            } else if ((inPlug && ground <= lv + 1.5)
                    || (s.marshReach > 0.05 && inLoop && Math.abs(q[1]) > Math.max(0.22, 1.0 - s.marshReach - 0.10) && ground <= lv + 1.1)) {
                hint = 2;
            }
        }
        return hint;
    }

    private static double latWidth(double wHalf, double sideVal) {
        return wHalf * (1.15 - 0.25 * sstep(-0.25 * wHalf, 0.25 * wHalf, sideVal));
    }

    private static double depthFactor(double sParam) {
        return Math.max(0.32, 1.0 - 0.58 * Math.pow(Math.abs(sParam), 4.0));
    }

    /** 零分配写入 {dist, sParam ∈ [-1,1], wHalfInterpolated, signedSideVal}。 */
    private static void nearestOnLoopInto(Site s, double x, double z, double[] out4) {
        ChannelProfile.nearestOnPolylinePrecompInto(
            s.px, s.pz, s.segEx, s.segEz, s.segInvL2, s.segInvLen, s.ps, s.wArr, s.orient, x, z, out4);
    }

    private static double scarDistWithin(Site s, double x, double z, double maxD) {
        double best2 = Double.POSITIVE_INFINITY;
        if (s.scarAEx != null && x >= s.scarAMinX - maxD && x <= s.scarAMaxX + maxD
                && z >= s.scarAMinZ - maxD && z <= s.scarAMaxZ + maxD) {
            best2 = ChannelProfile.polylineDist2Precomp(s.scarAx, s.scarAz, s.scarAEx, s.scarAEz, s.scarAInvL2, x, z);
        }
        if (s.scarBEx != null && x >= s.scarBMinX - maxD && x <= s.scarBMaxX + maxD
                && z >= s.scarBMinZ - maxD && z <= s.scarBMaxZ + maxD) {
            double d2 = ChannelProfile.polylineDist2Precomp(s.scarBx, s.scarBz, s.scarBEx, s.scarBEz, s.scarBInvL2, x, z);
            if (d2 < best2) best2 = d2;
        }
        return best2 == Double.POSITIVE_INFINITY ? Double.POSITIVE_INFINITY : Math.sqrt(best2);
    }

    // ===== 真截弯消费与多代疤痕生成 =====

    private static Site[] sitesInCell(State st, int gx, int gz) {
        long k = com.wegener.util.HashKeys.of(gx, gz);
        Site[] arr = st.sites.get(k);
        if (arr != null) return arr;
        arr = buildCellSites(st, gx, gz);
        if (st.sites.size() > 48_000) st.sites.clear();
        Site[] prev = st.sites.putIfAbsent(k, arr);
        return prev != null ? prev : arr;
    }

    private static Site[] buildCellSites(State st, int gx, int gz) {
        MacroHydro.OxbowCutoff[] cuts = MacroHydro.oxbowCutoffsInGrid(gx, gz, GRID);
        if (cuts.length == 0) return NONE_ARR;
        ArrayList<Site> built = new ArrayList<>(cuts.length);
        for (int idx = 0; idx < cuts.length; idx++) {
            Site s = buildFromCutoff(st, gx, gz, idx, cuts[idx]);
            if (s != null) built.add(s);
        }
        return built.isEmpty() ? NONE_ARR : built.toArray(new Site[0]);
    }

    private static Site buildFromCutoff(State st, int gx, int gz, int idx, MacroHydro.OxbowCutoff c) {
        if (c.rawX == null || c.rawX.length < 4) return null;
        if (MacroTerrain.inActiveVolcanoCore(c.midX, c.midZ, 120.0) || MacroTerrain.calderaAt(c.midX, c.midZ) != null) {
            return null;
        }
        double chw = c.w;
        double ratio = c.loopArcLen / Math.max(1.0, c.neckDist);
        // 真实物理截弯历时 cutoffAge ∈ [0, 1] + 弧颈过冲 + 喉道泥沙栓宽度 -> 连续淤积演替度 alpha
        double dtGeom0 = 3.10 * Math.max(0.0, c.cutoffAge)
            + Math.max(0.0, ratio - 3.20) / 3.80;
        double sedFactor = 0.65 + 0.55 * Math.min(2.0, c.sedFlux / Math.max(12.0, c.q));
        double tempMid = MacroClimate.temperature(c.midX, c.midZ);
        double precMid = MacroClimate.precipitation(c.midX, c.midZ);
        double vegRate = 0.70 + 0.55 * sstep(4.0, 22.0, tempMid) * sstep(0.20, 0.55, precMid);
        double tauInfill = (1.65 + 1.10 * (chw / 10.0)) / (sedFactor * vegRate);
        double alpha0 = Math.max(0.0, Math.min(0.92, 1.0 - Math.exp(-dtGeom0 / Math.max(0.45, tauInfill))));
        double hw0 = chw * (1.0 - 0.18 * alpha0);

        int rLen = c.rawX.length;
        double[] rCum = new double[rLen];
        for (int k = 1; k < rLen; k++) {
            rCum[k] = rCum[k - 1] + hypotFast(c.rawX[k] - c.rawX[k - 1], c.rawZ[k] - c.rawZ[k - 1]);
        }
        double totalL = rCum[rLen - 1];
        if (totalL < 70.0) return null;

        // 在截断弧内检索距现行河道保持完整隔离的连续中拱段作为 0 代牛轭湖开阔水体
        double minPlug = Math.max(10.0, Math.min(0.16 * totalL, 1.5 * hw0));
        double minEdgeClr = Math.max(8.0, 0.95 * hw0 + 6.0);
        int samples = Math.max(24, Math.min(160, (int) Math.ceil((totalL - 2.0 * minPlug) / 3.0)));
        double[] pt = new double[2];
        double[] sSample = new double[samples + 1];
        boolean[] sOk = new boolean[samples + 1];
        for (int i = 0; i <= samples; i++) {
            double sArc = minPlug + (totalL - 2.0 * minPlug) * i / samples;
            sSample[i] = sArc;
            evalRawAtArc(c.rawX, c.rawZ, rCum, sArc, pt);
            sOk[i] = MacroHydro.nearestRiverEdgeWithin(pt[0], pt[1], minEdgeClr + 4.0, true) >= minEdgeClr;
        }
        int bestA = -1, bestB = -1, curA = -1;
        for (int i = 0; i <= samples; i++) {
            if (sOk[i]) {
                if (curA < 0) curA = i;
                if (i - curA > bestB - bestA) { bestA = curA; bestB = i; }
            } else {
                curA = -1;
            }
        }
        if (bestA < 0) return null;
        double sA = sSample[bestA], sB = sSample[bestB];
        double plugNorm = (sA + (totalL - sB)) / (2.0 * Math.max(3.0, chw));
        double plugRatio = Math.max(0.0, plugNorm - 2.20) / 4.20;
        double dtGeom = dtGeom0 + plugRatio;
        double alpha = Math.max(0.0, Math.min(0.92, 1.0 - Math.exp(-dtGeom / Math.max(0.45, tauInfill))));
        hw0 = chw * (1.0 - 0.18 * alpha);
        double marshReach = 0.72 * sstep(0.24, 0.88, alpha);
        if (sB - sA < Math.max(56.0, 8.2 * hw0)) return null;

        double[] px = new double[NP + 1], pz = new double[NP + 1], ps = new double[NP + 1], wArr = new double[NP + 1];
        for (int k = 0; k <= NP; k++) {
            double u = (double) k / NP;
            double sArc = sA + (sB - sA) * u;
            evalRawAtArc(c.rawX, c.rawZ, rCum, sArc, pt);
            px[k] = pt[0];
            pz[k] = pt[1];
            double sp = -1.0 + 2.0 * u;
            ps[k] = sp;
            double tipTaper = 1.0 - 0.32 * sstep(0.75, 1.0, Math.abs(sp));
            wArr[k] = hw0 * tipTaper;
        }
        double hornChord = hypotFast(px[NP] - px[0], pz[NP] - pz[0]);
        if (hornChord < Math.max(12.0, 2.2 * hw0)) return null;

        // 上游/下游喉道自然弯曲泥沙栓迹线（衔接现行河岸与牛轭湖角端）
        double[] scarAx = new double[SCAR_NP], scarAz = new double[SCAR_NP];
        double aStart = Math.min(sA * 0.85, Math.max(4.0, 0.35 * hw0));
        for (int k = 0; k < SCAR_NP; k++) {
            double u = (double) k / (SCAR_NP - 1);
            evalRawAtArc(c.rawX, c.rawZ, rCum, aStart + (sA - aStart) * u, pt);
            scarAx[k] = pt[0]; scarAz[k] = pt[1];
        }
        double[] scarBx = new double[SCAR_NP], scarBz = new double[SCAR_NP];
        double bEnd = Math.max(sB + 0.15 * (totalL - sB), totalL - Math.max(4.0, 0.35 * hw0));
        for (int k = 0; k < SCAR_NP; k++) {
            double u = (double) k / (SCAR_NP - 1);
            evalRawAtArc(c.rawX, c.rawZ, rCum, sB + (bEnd - sB) * u, pt);
            scarBx[k] = pt[0]; scarBz[k] = pt[1];
        }

        double maxDepth = Math.min(4.2, Math.max(2.0, 0.30 * hw0 + 1.1));
        return new Site(
            st.seed, alpha, marshReach, px, pz, ps, wArr,
            scarAx, scarAz, scarBx, scarBz,
            c.orient, hw0, chw, maxDepth, c.lv, c.lobeDepth, c.neckMidX, c.neckMidZ
        );
    }

    private static void evalRawAtArc(double[] xs, double[] zs, double[] cum, double targetArc, double[] out) {
        int n = xs.length;
        if (targetArc <= cum[0]) { out[0] = xs[0]; out[1] = zs[0]; return; }
        if (targetArc >= cum[n - 1]) { out[0] = xs[n - 1]; out[1] = zs[n - 1]; return; }
        int lo = 0, hi = n - 2;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (cum[mid] <= targetArc) lo = mid;
            else hi = mid - 1;
        }
        double span = Math.max(1e-9, cum[lo + 1] - cum[lo]);
        double u = Math.max(0.0, Math.min(1.0, (targetArc - cum[lo]) / span));
        out[0] = xs[lo] + (xs[lo + 1] - xs[lo]) * u;
        out[1] = zs[lo] + (zs[lo + 1] - zs[lo]) * u;
    }

    /**
     * 沿 Ω 截弯故道验证平坦冲积平原与水系互斥，并在同一平漫滩上裁剪出 1–2 代迁移故道疤痕。
     */
    private static double validate(Site s) {
        double hostMidX = s.neckMidX, hostMidZ = s.neckMidZ;
        for (int k = 0; k <= NP; k++) {
            double x = s.px[k], z = s.pz[k];
            double activeEd = MacroHydro.nearestRiverEdgeWithin(x, z, 0.70 * s.hw0 + 6.0, true);
            if (activeEd < Math.max(4.0, 0.55 * s.wArr[k] + 2.5)) return Double.NEGATIVE_INFINITY;
            if (!Double.isNaN(MacroHydro.waterLevelRaw(x, z))) return Double.NEGATIVE_INFINITY;
            if (!Double.isNaN(MacroHydro.lakeWaterLevel(x, z))) return Double.NEGATIVE_INFINITY;
            if (Ponds.hasPondWithin(x, z, 1.35)) return Double.NEGATIVE_INFINITY;
            if (GlacialPiedmontLakes.infoAt(x, z) != null) return Double.NEGATIVE_INFINITY;
            if (!Double.isNaN(GreatMarshes.rawWaterLevel(x, z))) return Double.NEGATIVE_INFINITY;
            if (Creeks.edgeDistance(x, z, 28, false) < 24.5) return Double.NEGATIVE_INFINITY;
            int k0 = Math.max(0, k - 1), k1 = Math.min(NP, k + 1);
            double tx = s.px[k1] - s.px[k0], tz = s.pz[k1] - s.pz[k0];
            double tl = hypotFast(tx, tz);
            if (tl > 1e-6) {
                double nx = -tz / tl, nz = tx / tl;
                double wOff = 1.15 * s.wArr[k];
                for (int side = -1; side <= 1; side += 2) {
                    if (Creeks.edgeDistance(x + side * nx * wOff, z + side * nz * wOff, 28, false) < 24.5) {
                        return Double.NEGATIVE_INFINITY;
                    }
                }
                if ((k & 1) == 0) {
                    if (MacroHydro.hasRiverConfluenceOrBranchNear(x, z, hostMidX, hostMidZ, 105.0)) {
                        return Double.NEGATIVE_INFINITY;
                    }
                    double bankOff = wOff + 3.5;
                    for (int side = -1; side <= 1; side += 2) {
                        double bx = x + side * nx * bankOff, bz = z + side * nz * bankOff;
                        if (Ponds.hasPondWithin(bx, bz, 1.35)) return Double.NEGATIVE_INFINITY;
                        if (!Double.isNaN(GreatMarshes.rawWaterLevel(bx, bz))) return Double.NEGATIVE_INFINITY;
                        if (!Double.isNaN(MacroHydro.lakeWaterLevel(bx, bz))) return Double.NEGATIVE_INFINITY;
                        if (MacroHydro.nearestRiverEdgeWithin(bx, bz, 6.0, true) < 2.0) {
                            return Double.NEGATIVE_INFINITY;
                        }
                    }
                }
            } else if ((k & 1) == 0) {
                if (MacroHydro.hasRiverConfluenceOrBranchNear(x, z, hostMidX, hostMidZ, 105.0)) {
                    return Double.NEGATIVE_INFINITY;
                }
            }
        }

        double[] gs = new double[NP + 1];
        int gn = 0;
        for (int k = 0; k <= NP; k++) {
            double g = MacroErosion.baseFinal(s.px[k], s.pz[k]);
            if (g < 64.2) return Double.NEGATIVE_INFINITY;
            gs[gn++] = g;
        }
        double outerRimMin = Double.POSITIVE_INFINITY;
        for (int k = 0; k <= NP; k++) {
            int k0 = Math.max(0, k - 1), k1 = Math.min(NP, k + 1);
            double tx = s.px[k1] - s.px[k0], tz = s.pz[k1] - s.pz[k0];
            double tl = hypotFast(tx, tz);
            if (tl <= 1e-6) continue;
            double nx = -tz / tl, nz = tx / tl;
            double rimOff = 1.15 * s.wArr[k] + 2.5;
            for (int side = -1; side <= 1; side += 2) {
                double rx = s.px[k] + side * nx * rimOff;
                double rz = s.pz[k] + side * nz * rimOff;
                double rh = MacroErosion.baseFinal(rx, rz);
                if (rh < outerRimMin) outerRimMin = rh;
            }
            if (k == 0 || k == NP) {
                double dirSign = (k == 0) ? -1.0 : 1.0;
                double capOff = s.wArr[k] + 3.0;
                double capX = s.px[k] + dirSign * (tx / tl) * capOff;
                double capZ = s.pz[k] + dirSign * (tz / tl) * capOff;
                double ch = MacroErosion.baseFinal(capX, capZ);
                if (ch < outerRimMin) outerRimMin = ch;
            }
        }
        if (outerRimMin < 64.0) return Double.NEGATIVE_INFINITY;

        double[] sorted = Arrays.copyOf(gs, gn);
        Arrays.sort(sorted);
        double p25 = sorted[Math.max(0, (int) (0.25 * (gn - 1)))];
        double level = Math.min(s.cutoffLv - 0.10, Math.min(p25 - 0.30, outerRimMin - 0.35));
        for (int k = 0; k < gn; k++) {
            if (gs[k] - level > 3.2) return Double.NEGATIVE_INFINITY;
        }
        if (level < 64.2) return Double.NEGATIVE_INFINITY;

        // 泥沙栓端头与湿地/湿湖隔离（允许干泥沙栓邻接干岸小溪入河）
        if (s.scarAx != null) {
            for (int si : SCAR_CHECK_IDX) {
                double sx = s.scarAx[si], sz = s.scarAz[si];
                if (!Double.isNaN(GreatMarshes.rawWaterLevel(sx, sz))
                        || !Double.isNaN(MacroHydro.lakeWaterLevel(sx, sz))) {
                    return Double.NEGATIVE_INFINITY;
                }
            }
        }
        if (s.scarBx != null) {
            for (int si : SCAR_CHECK_IDX) {
                double sx = s.scarBx[si], sz = s.scarBz[si];
                if (!Double.isNaN(GreatMarshes.rawWaterLevel(sx, sz))
                        || !Double.isNaN(MacroHydro.lakeWaterLevel(sx, sz))) {
                    return Double.NEGATIVE_INFINITY;
                }
            }
        }

        return level;
    }

    private static double sstep(double a, double b, double v) {
        double t = (v - a) / (b - a);
        if (t <= 0) return 0;
        if (t >= 1) return 1;
        return t * t * (3 - 2 * t);
    }
}
