package com.wegener.worldgen;

import com.wegener.erosion.Drainage;
import com.wegener.erosion.MacroErosion;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.Relief;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.SeedEpoch;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 纯 Java 离线可测的活火山山坡熔岩外流通道系统（零 {@code net.minecraft.*} 依赖）：
 * <p>在约 18% 的高耸活火山锥上生成 1–2 条沿最陡下坡与辐射外倾合成的熔岩流，
 * 涵盖火山口最低缺口溢出流与侧翼裂隙溢出流；输出活性熔岩流芯、半凝固岩浆壳与冷却玄武岩/黑曜石熔岩堤，
 * 并严格停步于海滨与常流河谷之外。</p>
 */
public final class VolcanicLavaFlows {
    private VolcanicLavaFlows() {}

    public static final int KIND_NONE = 0;
    public static final int KIND_LAVA = 1;
    public static final int KIND_GLOW_CRUST = 2;
    public static final int KIND_BASALT_LEVEE = 3;

    private static final int PLAN_CACHE_MAX = 4096;

    private static final class PolyFlow {
        final double[] xs, zs, hs, widths;
        final double minX, maxX, minZ, maxZ;
        PolyFlow(double[] xs, double[] zs, double[] hs, double[] widths,
                 double minX, double maxX, double minZ, double maxZ) {
            this.xs = xs; this.zs = zs; this.hs = hs; this.widths = widths;
            this.minX = minX; this.maxX = maxX; this.minZ = minZ; this.maxZ = maxZ;
        }
    }

    private static final class FlowPlan {
        final PolyFlow[] flows;
        final double minX, maxX, minZ, maxZ;
        FlowPlan(PolyFlow[] flows, double minX, double maxX, double minZ, double maxZ) {
            this.flows = flows;
            this.minX = minX; this.maxX = maxX; this.minZ = minZ; this.maxZ = maxZ;
        }
    }

    private static final FlowPlan NO_FLOW = new FlowPlan(new PolyFlow[0], 0, -1, 0, -1);

    private static final class State {
        final long seed, epoch;
        final ConcurrentHashMap<Long, FlowPlan> plans = new ConcurrentHashMap<>();
        State(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
        }
    }

    private static volatile State STATE = new State(0L, Long.MIN_VALUE);

    public static void clearState() {
        STATE = new State(0L, Long.MIN_VALUE);
    }

    private static State stateFor(long seed) {
        long e = SeedEpoch.world();
        State s = STATE;
        if (s.seed == seed && s.epoch == e) return s;
        if (!MacroTerrain.isBoundTo(seed)) return new State(seed, e);
        synchronized (VolcanicLavaFlows.class) {
            e = SeedEpoch.world();
            s = STATE;
            if (s.seed != seed || s.epoch != e) {
                s = new State(seed, e);
                STATE = s;
            }
            return s;
        }
    }

    private static FlowPlan getPlan(long seed, double[] vo) {
        long vk = MacroTerrain.volcanoKey(vo);
        State st = stateFor(seed);
        FlowPlan plan = st.plans.get(vk);
        if (plan == null) {
            plan = buildPlan(seed, vo, vk);
            if (st.plans.size() > PLAN_CACHE_MAX) st.plans.clear();
            FlowPlan prev = st.plans.putIfAbsent(vk, plan);
            if (prev != null) plan = prev;
        }
        return plan;
    }

    /**
     * 判定点 {@code (x, z)} 是否位于喷发熔岩河活火山（约 18%）的火山口/上锥核心或外流熔岩河沿岸。
     */
    public static boolean isEruptingVolcanoCore(long seed, double x, double z) {
        for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
            if (vo[4] > 0.5 || vo[7] == 2) continue;
            double q = Math.hypot(x - vo[0], z - vo[1]) / vo[2];
            if (q > 0.80) continue;
            FlowPlan plan = getPlan(seed, vo);
            if (plan == NO_FLOW || plan.flows.length == 0) continue;
            if (q <= 0.34 || closestFlow(plan, x, z, 10.0, 0.0, 6.0, null)) return true;
        }
        return false;
    }

    /**
     * 快速判定点 {@code (x, z)} 是否落入活火山外流熔岩或冷却玄武岩堤影响区：
     * 返回 {@code null} 或 {@code {kind, distNorm, progress01, halfW}}。
     */
    public static double[] sample(long seed, double x, double z) {
        double edgeJit = Double.NaN;
        double[] hit = new double[3];
        double bestEdgeDelta = Double.POSITIVE_INFINITY;
        double bestD = 0.0, bestHw = 0.0, bestU = 0.0;
        boolean found = false;

        for (double[] vo : MacroTerrain.volcanoCandidates(x, z)) {
            if (vo[4] > 0.5 || vo[7] == 2) continue;
            double q = Math.hypot(x - vo[0], z - vo[1]) / vo[2];
            if (q > 0.80) continue;
            FlowPlan plan = getPlan(seed, vo);
            if (plan == NO_FLOW || plan.flows.length == 0) continue;
            if (Double.isNaN(edgeJit)) {
                edgeJit = 0.40 * Relief.fbmPublic(seed ^ 0x1A7AE1L, x, z, 11.0, 2, 0.5);
            }
            if (!closestFlow(plan, x, z, 2.9, edgeJit, 0.0, hit)) continue;
            double edgeDelta = hit[0] - hit[1];
            if (!found || edgeDelta < bestEdgeDelta) {
                found = true;
                bestEdgeDelta = edgeDelta;
                bestD = hit[0];
                bestHw = hit[1];
                bestU = hit[2];
            }
        }
        if (!found) return null;
        if (MacroErosion.finalHeight(x, z) <= 64.5 || !Double.isNaN(MacroHydro.waterLevel(x, z))
                || WaterFill.top((int) Math.floor(x), (int) Math.floor(z)) != WaterFill.NONE) {
            return null;
        }

        int kind;
        if (bestU > 0.86) {
            if (bestU <= 0.92 && bestD <= bestHw * 0.70) {
                kind = KIND_GLOW_CRUST;
            } else if (bestD <= bestHw + 1.8) {
                kind = KIND_BASALT_LEVEE;
            } else {
                return null;
            }
        } else if (bestD <= bestHw) {
            double crustNoise = Relief.fbmPublic(seed ^ 0x1A7AC1L, x, z, 9.0, 2, 0.5);
            kind = (bestU > 0.25 && bestD > bestHw * 0.42 && crustNoise > 0.42) ? KIND_GLOW_CRUST : KIND_LAVA;
        } else if (bestD <= bestHw + 1.3) {
            kind = KIND_GLOW_CRUST;
        } else if (bestD <= bestHw + 2.9) {
            kind = KIND_BASALT_LEVEE;
        } else {
            return null;
        }
        return new double[]{kind, bestD / Math.max(0.5, bestHw), bestU, bestHw};
    }

    private static boolean closestFlow(FlowPlan plan, double x, double z,
                                       double edgePad, double edgeJit, double extraBoxPad,
                                       double[] outBest) {
        if (x < plan.minX - extraBoxPad || x > plan.maxX + extraBoxPad
                || z < plan.minZ - extraBoxPad || z > plan.maxZ + extraBoxPad) {
            return false;
        }
        double bestMargin = Double.POSITIVE_INFINITY;
        double bestDist = Double.POSITIVE_INFINITY;
        double bestHalfW = 2.0;
        double bestU = 0.0;
        for (PolyFlow f : plan.flows) {
            if (x < f.minX - extraBoxPad || x > f.maxX + extraBoxPad
                    || z < f.minZ - extraBoxPad || z > f.maxZ + extraBoxPad) {
                continue;
            }
            int nSeg = f.xs.length - 1;
            for (int i = 0; i < nSeg; i++) {
                double ax = f.xs[i], az = f.zs[i];
                double bx = f.xs[i + 1], bz = f.zs[i + 1];
                double dx = bx - ax, dz = bz - az;
                double l2 = dx * dx + dz * dz;
                double t = l2 > 1e-9 ? Math.max(0.0, Math.min(1.0, ((x - ax) * dx + (z - az) * dz) / l2)) : 0.0;
                double px = ax + dx * t, pz = az + dz * t;
                double d = Math.hypot(x - px, z - pz) + edgeJit;
                double hw = f.widths[i] + (f.widths[i + 1] - f.widths[i]) * t;
                double margin = d - (hw + edgePad);
                if (margin < bestMargin) {
                    bestMargin = margin;
                    bestDist = Math.max(0.0, d);
                    bestHalfW = hw;
                    bestU = (i + t) / nSeg;
                }
            }
        }
        if (bestMargin > 0.0) return false;
        if (outBest != null) {
            outBest[0] = bestDist;
            outBest[1] = bestHalfW;
            outBest[2] = bestU;
        }
        return true;
    }

    private static FlowPlan buildPlan(long seed, double[] vo, long vk) {
        double vx = vo[0], vz = vo[1], baseR = vo[2];
        if (hash01(seed, vk, 101L) >= 0.18) return NO_FLOW;
        double summitH = MacroTerrain.height(vx, vz);
        if (summitH < 95.0) return NO_FLOW;

        int nFlows = hash01(seed, vk, 102L) < 0.72 ? 1 : 2;
        double rc0 = MacroTerrain.craterRadius(vk, 0) * baseR;
        if (rc0 <= 0.0) return NO_FLOW;

        // 寻找最低口沿方向作为首选突破溢出流（0 号熔岩流从口缘外溢下山）
        double bestRimA = 0.0;
        double bestRimH = Double.POSITIVE_INFINITY;
        for (int k = 0; k < 16; k++) {
            double a = k * (Math.PI * 0.125);
            double rRim = 1.05 * rc0 * MacroTerrain.craterShape(vk, 0, a);
            double h = MacroErosion.finalHeight(vx + rRim * Math.cos(a), vz + rRim * Math.sin(a));
            if (h < bestRimH) {
                bestRimH = h;
                bestRimA = a;
            }
        }

        double[] chosenAngs = new double[nFlows];
        java.util.List<PolyFlow> list = new java.util.ArrayList<>(nFlows);
        double gMinX = Double.POSITIVE_INFINITY, gMaxX = -Double.POSITIVE_INFINITY;
        double gMinZ = Double.POSITIVE_INFINITY, gMaxZ = -Double.POSITIVE_INFINITY;

        for (int fi = 0; fi < nFlows; fi++) {
            double ang;
            boolean isOverflow;
            if (fi == 0) {
                ang = bestRimA + (hash01(seed, vk, 110L) - 0.5) * 0.25;
                isOverflow = true;
            } else {
                ang = hash01(seed, vk, 120L + fi) * (2.0 * Math.PI);
                for (int attempt = 0; attempt < 8; attempt++) {
                    boolean farEnough = true;
                    for (int prev = 0; prev < fi; prev++) {
                        double da = Math.abs(Math.atan2(Math.sin(ang - chosenAngs[prev]), Math.cos(ang - chosenAngs[prev])));
                        if (da < 1.1) { farEnough = false; break; }
                    }
                    if (farEnough) break;
                    ang = (ang + 1.37) % (2.0 * Math.PI);
                }
                isOverflow = hash01(seed, vk, 140L + fi) < 0.38;
            }
            chosenAngs[fi] = ang;

            double rStart = isOverflow
                ? 0.95 * rc0 * MacroTerrain.craterShape(vk, 0, ang)
                : Math.max(1.25 * rc0 * MacroTerrain.craterShape(vk, 0, ang),
                           (0.14 + 0.10 * hash01(seed, vk, 150L + fi)) * baseR);
            double sx = vx + rStart * Math.cos(ang);
            double sz = vz + rStart * Math.sin(ang);
            double maxRad = (0.36 + 0.30 * hash01(seed, vk, 160L + fi)) * baseR;
            double baseHW = isOverflow
                ? 2.0 + 0.6 * hash01(seed, vk, 170L + fi)
                : 1.7 + 0.7 * hash01(seed, vk, 170L + fi);

            PolyFlow pf = traceFlow(seed, vx, vz, sx, sz, maxRad, baseHW, vk ^ (fi * 0x9E3779B9L));
            if (pf != null) {
                list.add(pf);
                if (pf.minX < gMinX) gMinX = pf.minX;
                if (pf.maxX > gMaxX) gMaxX = pf.maxX;
                if (pf.minZ < gMinZ) gMinZ = pf.minZ;
                if (pf.maxZ > gMaxZ) gMaxZ = pf.maxZ;
            }
        }
        if (list.isEmpty()) return NO_FLOW;
        return new FlowPlan(list.toArray(new PolyFlow[0]), gMinX, gMaxX, gMinZ, gMaxZ);
    }

    private static PolyFlow traceFlow(long seed, double vx, double vz, double sx, double sz,
                                      double maxRad, double baseHW, long flowSalt) {
        final int maxPts = 49;
        final double step = 8.0;
        double[] txs = new double[maxPts];
        double[] tzs = new double[maxPts];
        double[] ths = new double[maxPts];
        int count = 0;

        double x = sx, z = sz;
        double curH = MacroErosion.finalHeight(x, z);
        if (curH <= 68.0) return null;

        txs[count] = x; tzs[count] = z; ths[count] = curH; count++;
        int flatStall = 0;

        for (int s = 0; s < maxPts - 1; s++) {
            double hE = MacroErosion.finalHeight(x + 8.0, z);
            double hW = MacroErosion.finalHeight(x - 8.0, z);
            double hS = MacroErosion.finalHeight(x, z + 8.0);
            double hN = MacroErosion.finalHeight(x, z - 8.0);
            double gx = -(hE - hW) / 16.0;
            double gz = -(hS - hN) / 16.0;
            double gLen = Math.hypot(gx, gz);

            double rx = x - vx, rz = z - vz;
            double rLen = Math.hypot(rx, rz);
            double rux = rLen > 1e-6 ? rx / rLen : 1.0;
            double ruz = rLen > 1e-6 ? rz / rLen : 0.0;

            double gdx = gLen > 1e-4 ? gx / gLen : rux;
            double gdz = gLen > 1e-4 ? gz / gLen : ruz;

            double dirX = 0.55 * gdx + 0.45 * rux;
            double dirZ = 0.55 * gdz + 0.45 * ruz;
            double wLen = Math.hypot(dirX, dirZ);
            if (wLen < 1e-6) break;
            dirX /= wLen;
            dirZ /= wLen;

            // 自然蛇曲轻微摆动
            double wob = 0.24 * Relief.fbmPublic(seed ^ flowSalt, x, z, 38.0, 2, 0.5);
            double finalDx = dirX - dirZ * wob;
            double finalDz = dirZ + dirX * wob;
            double fLen = Math.hypot(finalDx, finalDz);
            finalDx /= fLen;
            finalDz /= fLen;

            double nx = x + finalDx * step;
            double nz = z + finalDz * step;
            if (Math.hypot(nx - vx, nz - vz) > maxRad) break;
            double nh = MacroErosion.finalHeight(nx, nz);
            if (nh <= 65.0) break;
            if (!Double.isNaN(MacroHydro.waterLevel(nx, nz))) break;
            if (MacroHydro.riverEdgeDistance(nx, nz) <= 14.0) break;
            if (Drainage.creekSignedEdgeDistance(nx, nz) <= 8.0) break;
            if (nh > curH + 1.5) break;

            if (curH - nh < 0.15) {
                flatStall++;
                if (flatStall > 3) break;
            } else {
                flatStall = 0;
            }

            txs[count] = nx; tzs[count] = nz; ths[count] = nh; count++;
            x = nx; z = nz; curH = nh;
        }

        if (count < 6) return null; // 至少 5 段 = 40 格长
        double[] xs = java.util.Arrays.copyOf(txs, count);
        double[] zs = java.util.Arrays.copyOf(tzs, count);
        double[] hs = java.util.Arrays.copyOf(ths, count);
        double[] widths = new double[count];
        double minX = Double.POSITIVE_INFINITY, maxX = -Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY, maxZ = -Double.POSITIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            double u = (double) i / (count - 1);
            double w;
            if (u < 0.70) {
                w = baseHW + (u / 0.70) * (baseHW * 0.55);
            } else {
                double fade = (u - 0.70) / 0.30;
                w = baseHW * 1.55 * (1.0 - 0.35 * fade * fade);
            }
            widths[i] = w;
            double pad = w + 5.0;
            if (xs[i] - pad < minX) minX = xs[i] - pad;
            if (xs[i] + pad > maxX) maxX = xs[i] + pad;
            if (zs[i] - pad < minZ) minZ = zs[i] - pad;
            if (zs[i] + pad > maxZ) maxZ = zs[i] + pad;
        }
        return new PolyFlow(xs, zs, hs, widths, minX, maxX, minZ, maxZ);
    }

    private static double hash01(long seed, long a, long salt) {
        long h = seed ^ (a * 0x9E3779B97F4A7C15L) ^ (salt * 0xBF58476D1CE4E5B9L);
        h ^= (h >>> 30);
        h *= 0xBF58476D1CE4E5B9L;
        h ^= (h >>> 27);
        h *= 0x94D049BB133111EBL;
        h ^= (h >>> 31);
        return ((h >>> 11) & 0x1FFFFFFFFFFFFFL) * (1.0 / (double) (1L << 53));
    }
}
