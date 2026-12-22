package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 连续湖泊岸线场（64 格角点最陡下降 + 双线性隶属度 + 3×3 距离包络）：
 * <ul>
 * <li>消除了原 64 格心与 512 粗格的二元硬截断（治好 64 格/512 格直线湖崖）；</li>
 * <li>仅在 s ∈ [0, 0.60] 的低洼鞍部边界（无湿河槽处）做平缓堤缘闭合，确保静水只在自然岸线床面 h≥L 处收口；</li>
 * <li>下降步长 STEP = FINE = 64，沿链整数格点路径记忆化，显著降低活跃湖区冷启动成本。</li>
 * </ul>
 */
final class LakeShore {

    static final int FINE = 64;
    static final int STEP = 64;
    static final int MAX_STEPS = 24;
    static final double ENV_FULL = 320.0;
    static final double RIM_END = 0.60;
    static final double RIM_PEAK = 0.25;
    static final double RIM_MARGIN = 0.8;
    static final int CACHE_MAX = 48_000;

    private static final class State {
        final long gen;
        final ConcurrentHashMap<Long, double[]> shore = new ConcurrentHashMap<>();
        final AtomicLong walks = new AtomicLong();
        State(long gen) { this.gen = gen; }
    }
    private static final AtomicLong GEN = new AtomicLong(1L);
    private static volatile State STATE = new State(GEN.get());

    private static final class QuadMemo {
        long gen = -1;
        int vx = Integer.MIN_VALUE, vz = Integer.MIN_VALUE;
        double l00, l10, l01, l11;
        final long[] path = new long[MAX_STEPS];
        final long[] seenAnchors = new long[4];
        final double[] outS = new double[4];
        final double[] outL = new double[4];
        final double[] outDepth = new double[4];
        final double[] outK = new double[4];
        final boolean[] outFine16 = new boolean[4];
    }

    private static final double FINE16_LEVEL_MIN = 0.04;

    private static final ThreadLocal<QuadMemo> QM = ThreadLocal.withInitial(QuadMemo::new);

    private LakeShore() {}

    static void clear() {
        STATE = new State(GEN.incrementAndGet());
    }

    /** 连续湖床雕刻与低鞍部闭合（供 finalHeightUncached 使用；按湖成因平滑分档刻深，多湖交汇平滑融合，消除单胜者截断）。 */
    static double applyBed(double x, double z, double h, MacroHydro.Channel ch) {
        State st = STATE;
        QuadMemo m = QM.get();
        int cnt = sampleAllLakes(st, x, z, m);
        if (cnt == 0) return h;
        double hCarved = h;
        for (int i = 0; i < cnt; i++) {
            double L = m.outL[i];
            if (h < L) {
                double maxD = m.outDepth[i];
                double kSh = m.outK[i];
                double cut = maxD * Math.tanh((kSh * (L - h)) / Math.max(1.0, maxD));
                double cand = Math.min(h, Math.max(-48.0, L - m.outS[i] * cut));
                if (cand < hCarved) hCarved = cand;
            }
        }
        double hOut = hCarved;
        double clear = Double.NaN;
        for (int i = 0; i < cnt; i++) {
            double s = m.outS[i], L = m.outL[i];
            if (m.outFine16[i]) {
                // Wave 4G: 16m 岸带已将全部封闭湖湾按真实等高线漫满，彻底废除高大坝垫岸；
                // 仅在 16m 岸环最外边界 s ∈ (0.005, 0.10) 保留 <= 1.0 格微幅防裂隙兜底（并让行河口）
                if (s > 0.005 && s < 0.10 && hCarved >= L - 1.0 && hCarved < L + 0.30) {
                    double lowFade = MacroHydro.sstep01((hCarved - (L - 1.0)) / 0.35);
                    double rimT = MacroHydro.sstep01((s - 0.005) / 0.035)
                                * (1.0 - MacroHydro.sstep01((s - 0.04) / 0.06)) * lowFade;
                    if (rimT > 0.0) {
                        if (Double.isNaN(clear)) clear = channelRimClear(ch);
                        double cand = hCarved + (L + 0.28 - hCarved) * rimT * clear;
                        if (cand > hOut) hOut = cand;
                    }
                }
            } else if (s > 0.05 && s < 0.50 && hCarved >= L - 1.8 && hCarved < L + 0.5) {
                double rimT = MacroHydro.sstep01((s - 0.05) / 0.15)
                            * (1.0 - MacroHydro.sstep01((s - 0.25) / 0.25));
                if (rimT > 0.0) {
                    if (Double.isNaN(clear)) clear = channelRimClear(ch);
                    double cand = hCarved + (L + 0.4 - hCarved) * rimT * clear;
                    if (cand > hOut) hOut = cand;
                }
            }
        }
        return hOut;
    }

    /** 连续湖面水位判定（非湖返回 NaN），与 applyBed 共用完全相同的多湖 (s, L) 场。 */
    static double level(double x, double z, double bed) {
        State st = STATE;
        QuadMemo m = QM.get();
        int cnt = sampleAllLakes(st, x, z, m);
        double bestL = Double.NaN;
        for (int i = 0; i < cnt; i++) {
            double L = m.outL[i];
            double sMin = m.outFine16[i] ? FINE16_LEVEL_MIN : RIM_PEAK;
            if (m.outS[i] >= sMin && bed < L && (Double.isNaN(bestL) || L > bestL)) {
                bestL = L;
            }
        }
        return bestL;
    }

    /** 基于连续湖岸权重 s 的平滑保护衰减 ∈ [0, 1]（在 s→0 处平稳回到 1，避免岸线硬切）。 */
    static double shoreFade(double x, double z, double h, double span) {
        State st = STATE;
        QuadMemo m = QM.get();
        int cnt = sampleAllLakes(st, x, z, m);
        if (cnt == 0) return 1.0;
        double sp = Math.max(0.5, span);
        double fade = 1.0;
        for (int i = 0; i < cnt; i++) {
            double sRef = m.outFine16[i] ? 0.16 : RIM_PEAK;
            double wLake = MacroHydro.sstep01(m.outS[i] / sRef);
            double hf = MacroHydro.sstep01((h - (m.outL[i] + 0.5)) / sp);
            double f = 1.0 - wLake * (1.0 - hf);
            if (f < fade) fade = f;
        }
        return fade;
    }

    /** 连续湖岸平面不规则扰动包络 ∈ [0, 1]（在 s→0 及湖面上下端平稳归零，消灭 bed=L 岸线跳变）。 */
    static double shoreIrregEnvelope(double x, double z, double h) {
        State st = STATE;
        QuadMemo m = QM.get();
        int cnt = sampleAllLakes(st, x, z, m);
        if (cnt == 0) return 0.0;
        double env = 0.0;
        for (int i = 0; i < cnt; i++) {
            double L = m.outL[i];
            double sRef = m.outFine16[i] ? 0.16 : RIM_PEAK;
            double sW = MacroHydro.sstep01(m.outS[i] / sRef);
            double hW = MacroHydro.sstep01((h - (L - 4.2)) / 3.4) * (1.0 - MacroHydro.sstep01((h - (L + 0.6)) / 3.2));
            double cand = sW * hW;
            if (cand > env) env = cand;
        }
        return env;
    }

    private static double channelRimClear(MacroHydro.Channel ch) {
        double clear = 1.0;
        for (MacroHydro.Channel c = ch; c != null; c = c.second) {
            if (!c.wash) {
                double ww = Math.max(1.0, c.width);
                clear = Math.min(clear, MacroHydro.sstep01((c.dist - (ww + 2.0)) / 6.0));
            }
        }
        return clear;
    }

    private static int sampleAllLakes(State st, double x, double z, QuadMemo m) {
        MacroHydro.WetLake[] wl = MacroHydro.wetBoxesAt(MacroHydro.cellX(x), MacroHydro.cellZ(z));
        if (wl.length == 0) return 0;

        int cnt = 0;
        long[] seenAnchors = m.seenAnchors;
        boolean hasLegacy = false;
        for (MacroHydro.WetLake b : wl) {
            if (b.basin == null) {
                hasLegacy = true;
                continue;
            }
            long ak = b.basin.anchorKey;
            boolean dup = false;
            for (int j = 0; j < cnt; j++) {
                if (seenAnchors[j] == ak) { dup = true; break; }
            }
            if (dup) continue;
            double s = b.basin.sampleWetS(x, z);
            if (s > 0.0) {
                seenAnchors[cnt] = ak;
                m.outS[cnt] = s;
                m.outL[cnt] = b.level;
                m.outDepth[cnt] = b.maxDepth;
                m.outK[cnt] = b.shoreK;
                m.outFine16[cnt] = b.basin.hasFine16();
                cnt++;
                if (cnt >= 4) break;
            }
        }
        if (!hasLegacy || cnt >= 4) return cnt;

        boolean inRange = false;
        for (MacroHydro.WetLake b : wl) {
            if (b.basin == null && b.distToBox(x, z) < MacroHydro.LAKE_SHORE_RANGE) {
                inRange = true;
                break;
            }
        }
        if (!inRange) return cnt;

        double fx = x / FINE, fz = z / FINE;
        int vx = (int) Math.floor(fx), vz = (int) Math.floor(fz);
        double tx = fx - vx, tz = fz - vz;

        if (m.gen != st.gen || m.vx != vx || m.vz != vz) {
            m.l00 = cornerLakeLevel(st, vx, vz);
            m.l10 = cornerLakeLevel(st, vx + 1, vz);
            m.l01 = cornerLakeLevel(st, vx, vz + 1);
            m.l11 = cornerLakeLevel(st, vx + 1, vz + 1);
            m.vx = vx; m.vz = vz; m.gen = st.gen;
        }
        double l00 = m.l00, l10 = m.l10, l01 = m.l01, l11 = m.l11;
        if (Double.isNaN(l00) && Double.isNaN(l10) && Double.isNaN(l01) && Double.isNaN(l11)) return cnt;

        for (int i = 0; i < 4 && cnt < 4; i++) {
            double L = i == 0 ? l00 : i == 1 ? l10 : i == 2 ? l01 : l11;
            if (Double.isNaN(L)) continue;
            boolean dup = false;
            for (int j = 0; j < cnt; j++) {
                if (Math.abs(m.outL[j] - L) < 0.01) { dup = true; break; }
            }
            if (dup) continue;
            double m00 = sameLevel(l00, L) ? 1.0 : 0.0;
            double m10 = sameLevel(l10, L) ? 1.0 : 0.0;
            double m01 = sameLevel(l01, L) ? 1.0 : 0.0;
            double m11 = sameLevel(l11, L) ? 1.0 : 0.0;
            double wQuad = ((m00 + (m10 - m00) * tx) * (1.0 - tz))
                         + ((m01 + (m11 - m01) * tx) * tz);
            if (wQuad <= 0.0) continue;
            double dMin = Double.MAX_VALUE;
            double genDepth = MacroHydro.LAKE_DEPTH, genK = MacroHydro.LAKE_SHORE_K;
            for (MacroHydro.WetLake b : wl) {
                if (b.basin == null && sameLevel(b.level, L)) {
                    double bd = b.distToBox(x, z);
                    if (bd < dMin) {
                        dMin = bd;
                        genDepth = b.maxDepth;
                        genK = b.shoreK;
                    }
                }
            }
            if (dMin >= MacroHydro.LAKE_SHORE_RANGE) continue;
            double wEnv = 1.0 - MacroHydro.sstep01((dMin - ENV_FULL) / (MacroHydro.LAKE_SHORE_RANGE - ENV_FULL));
            double s = wQuad * wEnv;
            if (s > 0.0) {
                seenAnchors[cnt] = Long.MIN_VALUE;
                m.outS[cnt] = s;
                m.outL[cnt] = L;
                m.outDepth[cnt] = genDepth;
                m.outK[cnt] = genK;
                m.outFine16[cnt] = false;
                cnt++;
            }
        }
        return cnt;
    }

    private static boolean sameLevel(double a, double b) {
        return !Double.isNaN(a) && Math.abs(a - b) < 0.01;
    }

    /** 64 格角点最陡下降链（沿途所有非截断整数角点连同剩余步数一并记忆化；步数耗尽截断只记起点）。 */
    static double cornerLakeLevel(int vx, int vz) {
        return cornerLakeLevel(STATE, vx, vz);
    }

    private static double cornerLakeLevel(State st, int vx, int vz) {
        long startKey = com.wegener.util.HashKeys.of(vx, vz);
        double[] cached = st.shore.get(startKey);
        if (cached != null) return cached[0];

        st.walks.incrementAndGet();
        long[] path = QM.get().path;
        int pLen = 0;
        int cvx = vx, cvz = vz;
        double h = MacroClimate.smoothedHeight(cvx * (double) FINE, cvz * (double) FINE);
        double result = Double.NaN;
        int tailRem = -1;
        boolean hitCache = false;
        boolean truncated = true;

        for (int s = 0; s < MAX_STEPS; s++) {
            long ck = com.wegener.util.HashKeys.of(cvx, cvz);
            double[] hit = s > 0 ? st.shore.get(ck) : null;
            if (hit != null) {
                if (s + (int) hit[1] < MAX_STEPS) {
                    result = hit[0];
                    tailRem = (int) hit[1];
                    hitCache = true;
                    truncated = false;
                } else {
                    result = Double.NaN;
                    truncated = true;
                }
                break;
            }
            path[pLen++] = ck;

            double px = cvx * (double) FINE, pz = cvz * (double) FINE;
            double ll = MacroHydro.lakeLevelOf(MacroHydro.cellX(px), MacroHydro.cellZ(pz));
            if (!Double.isNaN(ll)) { result = ll; tailRem = 0; truncated = false; break; }
            if (h < MacroHydro.SEA) { result = Double.NaN; tailRem = 0; truncated = false; break; }

            int best = -1;
            double bestDrop = 1e-9, tbA = 0.0, nhBest = h;
            for (int d = 0; d < 8; d++) {
                double nx = (cvx + MacroHydro.NEIGHBORS[d][0]) * (double) STEP;
                double nz = (cvz + MacroHydro.NEIGHBORS[d][1]) * (double) STEP;
                double nh = MacroClimate.smoothedHeight(nx, nz);
                double drop = (h - nh) / (d % 2 == 0 ? 1.0 : Math.sqrt(2.0));
                if (drop > bestDrop) {
                    bestDrop = drop; best = d; tbA = tieBreak(nx, nz); nhBest = nh;
                } else if (best >= 0 && drop > 0.0 && Math.abs(drop - bestDrop) < 1e-9) {
                    double tb = tieBreak(nx, nz);
                    if (tb > tbA) { best = d; bestDrop = drop; tbA = tb; nhBest = nh; }
                }
            }
            if (best < 0) { result = Double.NaN; tailRem = 0; truncated = false; break; }
            cvx += MacroHydro.NEIGHBORS[best][0];
            cvz += MacroHydro.NEIGHBORS[best][1];
            h = nhBest;
        }

        if (st.shore.size() > CACHE_MAX) st.shore.clear();
        if (truncated) {
            st.shore.putIfAbsent(startKey, new double[]{Double.NaN, MAX_STEPS});
        } else {
            int baseDist = hitCache ? pLen : pLen - 1;
            for (int i = 0; i < pLen; i++) {
                int rem = (baseDist - i) + tailRem;
                st.shore.putIfAbsent(path[i], new double[]{result, rem});
            }
        }
        return result;
    }

    static double tieBreak(double x, double z) {
        return MacroHydro.hash01(MacroHydro.seed() ^ 0x5EEDL, (long) x, (long) z);
    }

    /** 探针（D5 证据）：[SHORE 缓存条数, 下降链执行次数]。 */
    static double[] info() {
        State st = STATE;
        return new double[] {st.shore.size(), st.walks.get()};
    }
}
