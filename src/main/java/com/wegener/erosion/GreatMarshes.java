package com.wegener.erosion;

import com.wegener.hydro.Discharge;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import com.wegener.util.SeedEpoch;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0.5.0 地理成因型大泽湿地（洞庭/鄱阳/云梦通江大泽 &amp; 苏德/奥卡万戈强蒸散内陆大泽）：
 * <ul>
 *   <li>由 {@link MacroHydro#marshCellAt} 经纯静态地形/沉积盆地/汇流势 3×3 NMS 锚定在 {@code 512×512} 粗格，
 *       并与 {@code MacroHydro.flowPair} 单遍 Budyko 水量平衡耦合；</li>
 *   <li>构建通江主浅水泽湖（130–300 格）、同水位伴生次级浅泊、进/泄洪切向分汊水道与平缓芦苇沙洲岛，
 *       外缘做 32 点地形圈闭校验与缓斜防漏包封岸堤，全程单遍无环（P8/P6）且零 1×1 棋盘格。</li>
 * </ul>
 */
public final class GreatMarshes {
    private GreatMarshes() {}

    static final int GRID = 512;
    private static final double SEA = 63.0;
    private static final double APRON_W = 24.0;
    private static final double MAX_SEARCH_PAD = 320.0;
    private static final int RIM_N = 32;
    private static final int CACHE_MAX = 16_384;
    private static final Object NO_BASIN = new Object();

    private static final class State {
        final long seed, epoch;
        final ConcurrentHashMap<Long, Object> basins = new ConcurrentHashMap<>();
        State(long seed, long epoch) {
            this.seed = seed;
            this.epoch = epoch;
        }
    }

    private static volatile State STATE = new State(0L, SeedEpoch.erosion());
    private static final ThreadLocal<double[]> SAMPLE_OUT = ThreadLocal.withInitial(() -> new double[8]);

    static void bindSeed(long seed) {
        STATE = new State(seed, SeedEpoch.erosion());
    }

    static void clearState() {
        STATE = new State(0L, SeedEpoch.erosion());
    }

    private static final class Lobe {
        final double cx, cz, halfLen, halfWid, axisX, axisZ, depth;
        final double a2, p2, a3, p3, distScale;

        Lobe(double cx, double cz, double halfLen, double halfWid, double axisX, double axisZ,
             double depth, double a2, double p2, double a3, double p3) {
            this.cx = cx;
            this.cz = cz;
            this.halfLen = halfLen;
            this.halfWid = halfWid;
            this.axisX = axisX;
            this.axisZ = axisZ;
            this.depth = depth;
            this.a2 = a2;
            this.p2 = p2;
            this.a3 = a3;
            this.p3 = p3;
            this.distScale = Math.min(halfLen, halfWid) * 0.85;
        }

        double shape(double th) {
            return 1.0 + a2 * Math.cos(2.0 * th + p2) + a3 * Math.sin(3.0 * th + p3);
        }

        double rho(double x, double z) {
            double dx = x - cx, dz = z - cz;
            double uA = dx * axisX + dz * axisZ;
            double uC = -dx * axisZ + dz * axisX;
            double u = uA / halfLen, v = uC / halfWid;
            double dEll = Math.hypot(u, v);
            if (dEll < 1e-9) return 0.0;
            return dEll / shape(Math.atan2(v, u));
        }

        double[] pointAt(double rhoTarget, double th) {
            double rr = rhoTarget * shape(th);
            double uA = rr * Math.cos(th) * halfLen;
            double uC = rr * Math.sin(th) * halfWid;
            return new double[] {
                cx + uA * axisX - uC * axisZ,
                cz + uA * axisZ + uC * axisX
            };
        }

        double maxExtent() {
            return Math.max(halfLen, halfWid) * (1.0 + Math.abs(a2) + Math.abs(a3));
        }
    }

    private static final class Island {
        final double cx, cz, halfLen, halfWid, axisX, axisZ, crownHeight;

        Island(double cx, double cz, double halfLen, double halfWid, double axisX, double axisZ, double crownHeight) {
            this.cx = cx;
            this.cz = cz;
            this.halfLen = halfLen;
            this.halfWid = halfWid;
            this.axisX = axisX;
            this.axisZ = axisZ;
            this.crownHeight = crownHeight;
        }

        double rho(double x, double z) {
            double dx = x - cx, dz = z - cz;
            double uA = dx * axisX + dz * axisZ;
            double uC = -dx * axisZ + dz * axisX;
            return Math.hypot(uA / halfLen, uC / halfWid);
        }
    }

    private static final class ChannelArc {
        final double[] xs, zs, lvs, hws, depths;
        final double minX, maxX, minZ, maxZ;

        ChannelArc(double[] xs, double[] zs, double[] lvs, double[] hws, double[] depths) {
            this.xs = xs;
            this.zs = zs;
            this.lvs = lvs;
            this.hws = hws;
            this.depths = depths;
            double x0 = Double.POSITIVE_INFINITY, x1 = Double.NEGATIVE_INFINITY;
            double z0 = Double.POSITIVE_INFINITY, z1 = Double.NEGATIVE_INFINITY;
            double maxHW = 0.0;
            for (int i = 0; i < xs.length; i++) {
                if (xs[i] < x0) x0 = xs[i];
                if (xs[i] > x1) x1 = xs[i];
                if (zs[i] < z0) z0 = zs[i];
                if (zs[i] > z1) z1 = zs[i];
                if (hws[i] > maxHW) maxHW = hws[i];
            }
            double pad = maxHW + APRON_W + 4.0;
            this.minX = x0 - pad;
            this.maxX = x1 + pad;
            this.minZ = z0 - pad;
            this.maxZ = z1 + pad;
        }
    }

    private static final class Basin {
        final int cx, cz, mode;
        final double marshWL, qIn, qOut, eMarsh, areaFrac;
        final Lobe mainLobe;
        final Lobe[] satellites;
        final ChannelArc[] channels;
        final Island[] islands;
        final double minX, maxX, minZ, maxZ;

        Basin(int cx, int cz, int mode, double marshWL, double qIn, double qOut, double eMarsh, double areaFrac,
              Lobe mainLobe, Lobe[] satellites, ChannelArc[] channels, Island[] islands) {
            this.cx = cx;
            this.cz = cz;
            this.mode = mode;
            this.marshWL = marshWL;
            this.qIn = qIn;
            this.qOut = qOut;
            this.eMarsh = eMarsh;
            this.areaFrac = areaFrac;
            this.mainLobe = mainLobe;
            this.satellites = satellites;
            this.channels = channels;
            this.islands = islands;

            double x0 = mainLobe.cx - mainLobe.maxExtent() - APRON_W - 6.0;
            double x1 = mainLobe.cx + mainLobe.maxExtent() + APRON_W + 6.0;
            double z0 = mainLobe.cz - mainLobe.maxExtent() - APRON_W - 6.0;
            double z1 = mainLobe.cz + mainLobe.maxExtent() + APRON_W + 6.0;
            for (Lobe s : satellites) {
                double e = s.maxExtent() + APRON_W + 6.0;
                x0 = Math.min(x0, s.cx - e);
                x1 = Math.max(x1, s.cx + e);
                z0 = Math.min(z0, s.cz - e);
                z1 = Math.max(z1, s.cz + e);
            }
            for (ChannelArc ch : channels) {
                x0 = Math.min(x0, ch.minX);
                x1 = Math.max(x1, ch.maxX);
                z0 = Math.min(z0, ch.minZ);
                z1 = Math.max(z1, ch.maxZ);
            }
            this.minX = x0;
            this.maxX = x1;
            this.minZ = z0;
            this.maxZ = z1;
        }
    }

    /** 刻低大泽浅湖底、伴生泊、进泄洪分汊通道与温和冲积洲岛，并平整缓外堤以绝防渗漏。 */
    static double carve(double x, double z, double h) {
        if (h < SEA - 6.0 || h > 118.0) return h;
        Basin b = at(x, z);
        if (b == null) return h;
        double[] smp = SAMPLE_OUT.get();
        sampleBasin(b, x, z, smp);
        double targetBed = smp[0];
        if (Double.isNaN(targetBed)) return h;
        double targetWL = smp[1];
        double dWater = smp[2];

        double riverEdge = MacroHydro.riverEdgeDistance(x, z);
        double hostBedFade = sstep(-1.5, 4.5, riverEdge);
        double hostRimFade = sstep(0.5, 6.5, riverEdge);

        double out = h;
        double riverWL = Double.isFinite(MacroHydro.waterLevelForBed(x, z, h)) ? MacroHydro.waterLevelForBed(x, z, h) : Double.NaN;
        if (smp[6] > 0.5) {
            out = h + (targetBed - h) * hostBedFade;
        } else if (dWater < 0.0) {
            if (targetBed < h) {
                out = h + (targetBed - h) * hostBedFade;
            }
        } else if (dWater <= APRON_W) {
            double refWL = Double.isFinite(smp[7]) ? smp[7] : (Double.isNaN(targetWL) ? b.marshWL : targetWL);
            double minContain = Math.ceil(refWL) + 0.25;
            double rimTarget = Math.max(refWL + 0.55, minContain) - 0.35 * sstep01(dWater / APRON_W);
            if (!Double.isFinite(riverWL) && riverEdge >= -0.35 && h < rimTarget && h >= refWL - 4.2) {
                double wRim = 1.0 - sstep01(dWater / APRON_W);
                out = Math.max(out, h + (rimTarget - h) * wRim);
            }
        }
        return out;
    }

    /** 大泽水面：处于大泽主湖/伴生泊/分汊水道内且真实最终地面低于水面 → 返回水位，否则 NaN。 */
    static double water(double x, double z, double finalBed) {
        if (finalBed > 118.0) return Double.NaN;
        Basin b = at(x, z);
        if (b == null) return Double.NaN;
        double[] smp = SAMPLE_OUT.get();
        sampleBasin(b, x, z, smp);
        double wl = smp[1];
        if (Double.isNaN(wl) || finalBed >= wl - 1e-6) return Double.NaN;
        return wl;
    }

    /** 预判是否位于大泽湿区（供 Ponds/Creeks/Oxbows 快速接入与互斥）。 */
    static double rawWaterLevel(double x, double z) {
        Basin b = at(x, z);
        if (b == null) return Double.NaN;
        double[] smp = SAMPLE_OUT.get();
        sampleBasin(b, x, z, smp);
        return smp[1];
    }

    /** 保护大泽湿地与近岸带免受后置起伏/构造抬升破坏（湖面/渠道/沙洲岛内 0，外缘 12–28 格渐恢复 1）。 */
    static double reliefFade(double x, double z) {
        Basin b = at(x, z);
        if (b == null) return 1.0;
        double[] smp = SAMPLE_OUT.get();
        sampleBasin(b, x, z, smp);
        return smp[4];
    }

    /**
     * 公开透传大泽地貌信息：{wetlandWeight, waterDepth, distToWaterEdge, mode, marshWL}；不在大泽范围返回 null。
     */
    public static double[] infoAt(double x, double z) {
        Basin b = at(x, z);
        if (b == null) return null;
        double[] smp = SAMPLE_OUT.get();
        sampleBasin(b, x, z, smp);
        if (smp[3] <= 1e-4 && Double.isNaN(smp[1])) return null;
        return new double[] {smp[3], smp[5], smp[2], b.mode, b.marshWL};
    }

    /** 粗格大泽汇总元数据（供测试与离线水文图预览用），无大泽返回 null。 */
    public static double[] cellSummary(int cx, int cz) {
        State st = STATE;
        Basin b = getBasin(st, cx, cz);
        if (b == null) return null;
        return new double[] {
            b.mainLobe.cx, b.mainLobe.cz, b.mainLobe.halfLen, b.mainLobe.halfWid,
            b.marshWL, b.mode, b.qIn, b.qOut, b.eMarsh, b.areaFrac
        };
    }

    private static Basin at(double x, double z) {
        State st = STATE;
        int gx0 = Math.floorDiv((int) Math.floor(x - MAX_SEARCH_PAD), GRID);
        int gx1 = Math.floorDiv((int) Math.floor(x + MAX_SEARCH_PAD), GRID);
        int gz0 = Math.floorDiv((int) Math.floor(z - MAX_SEARCH_PAD), GRID);
        int gz1 = Math.floorDiv((int) Math.floor(z + MAX_SEARCH_PAD), GRID);
        for (int cz = gz0; cz <= gz1; cz++) {
            for (int cx = gx0; cx <= gx1; cx++) {
                Basin b = getBasin(st, cx, cz);
                if (b == null) continue;
                if (x >= b.minX && x <= b.maxX && z >= b.minZ && z <= b.maxZ) {
                    return b;
                }
            }
        }
        return null;
    }

    private static Basin getBasin(State st, int cx, int cz) {
        MacroHydro.MarshCell mc = MacroHydro.marshCellAt(cx, cz);
        if (mc == null) return null;
        long key = HashKeys.of(cx, cz);
        Object cached = st.basins.get(key);
        if (cached != null) return cached == NO_BASIN ? null : (Basin) cached;
        Basin built = buildBasin(st, cx, cz, mc);
        Object val = built != null ? built : NO_BASIN;
        if (st.basins.size() > CACHE_MAX) st.basins.clear();
        Object prev = st.basins.putIfAbsent(key, val);
        Object chosen = prev != null ? prev : val;
        return chosen == NO_BASIN ? null : (Basin) chosen;
    }

    private static Basin buildBasin(State st, int cx, int cz, MacroHydro.MarshCell mc) {
        MacroHydro.MarshHostInfo host = MacroHydro.marshHostInfo(cx, cz);
        if (host == null) return null;
        double ccX = cx * (double) GRID + 256.0;
        double ccZ = cz * (double) GRID + 256.0;
        double marshWL = host.marshWL();
        double areaFrac = mc.areaFrac();

        boolean terminal = mc.mode() == MacroHydro.MARSH_TERMINAL;
        double[] spX = host.spineX();
        double[] spZ = host.spineZ();
        double[] spLv = host.spineLv();
        double[] spHW = host.spineHW();

        double axisX, axisZ, baseAnchorX, baseAnchorZ, probeBaseOff;
        if (!terminal && spX != null && spX.length >= 13) {
            int mid = spX.length / 2;
            int iA = 2, iB = spX.length - 3;
            double dx = spX[iB] - spX[iA], dz = spZ[iB] - spZ[iA];
            double dl = Math.hypot(dx, dz);
            if (dl <= 1e-6) { axisX = mc.flowDx(); axisZ = mc.flowDz(); }
            else { axisX = dx / dl; axisZ = dz / dl; }
            baseAnchorX = spX[mid];
            baseAnchorZ = spZ[mid];
            probeBaseOff = Math.max(46.0, spHW[mid] + 42.0);
        } else {
            axisX = host.termInTx();
            axisZ = host.termInTz();
            double len = Math.hypot(axisX, axisZ);
            if (len <= 1e-6) { axisX = mc.flowDx(); axisZ = mc.flowDz(); }
            else { axisX /= len; axisZ /= len; }
            double fwd = 95.0 + 55.0 * areaFrac;
            double rawX = host.termInX() + axisX * fwd;
            double rawZ = host.termInZ() + axisZ * fwd;
            double rx = rawX - ccX, rz = rawZ - ccZ;
            double rd = Math.hypot(rx, rz);
            if (rd > 125.0) {
                rawX = ccX + rx * (125.0 / rd);
                rawZ = ccZ + rz * (125.0 / rd);
            }
            baseAnchorX = rawX;
            baseAnchorZ = rawZ;
            probeBaseOff = 0.0;
        }

        double rawLen = Math.min(146.0, 64.0 + 78.0 * areaFrac);
        double rawWid = Math.min(90.0, 38.0 + 48.0 * areaFrac);
        double depth = 2.2 + 2.0 * areaFrac;
        double a2 = 0.05 + 0.06 * hash01(st.seed, cx, cz, 0x94A1L);
        double p2 = hash01(st.seed, cx, cz, 0x94A2L) * Math.PI * 2.0;
        double a3 = 0.03 + 0.03 * hash01(st.seed, cx, cz, 0x94A3L);
        double p3 = hash01(st.seed, cx, cz, 0x94A4L) * Math.PI * 2.0;

        Lobe mainLobe = null;
        if (!terminal && spX != null) {
            double leftX = baseAnchorX - axisZ * (probeBaseOff + 36.0);
            double leftZ = baseAnchorZ + axisX * (probeBaseOff + 36.0);
            double rightX = baseAnchorX + axisZ * (probeBaseOff + 36.0);
            double rightZ = baseAnchorZ - axisX * (probeBaseOff + 36.0);
            double hLeft = MacroHydro.finalHeight(leftX, leftZ);
            double hRight = MacroHydro.finalHeight(rightX, rightZ);
            int mid = spX.length / 2;
            double[] sides = (hLeft <= hRight) ? new double[] {1.0, -1.0} : new double[] {-1.0, 1.0};
            double[] scales = {1.0, 0.78, 0.60, 0.48};
            for (double side : sides) {
                double nX = -side * axisZ, nZ = side * axisX;
                for (double sc : scales) {
                    double hl = rawLen * sc;
                    double hw = sc <= 0.50 ? rawWid * sc * 0.78 : rawWid * sc;
                    double off = sc <= 0.50
                        ? Math.max(26.0, spHW[mid] + 20.0) + hw * 0.55
                        : probeBaseOff + hw * 0.72;
                    double candCx = baseAnchorX + nX * off;
                    double candCz = baseAnchorZ + nZ * off;
                    // 钳制到锚格周边安全半径内，保证整个复合体不超过 MAX_SEARCH_PAD
                    double dxC = candCx - ccX, dzC = candCz - ccZ;
                    double dC = Math.hypot(dxC, dzC);
                    if (dC > 135.0) {
                        candCx = ccX + dxC * (135.0 / dC);
                        candCz = ccZ + dzC * (135.0 / dC);
                    }
                    Lobe cand = new Lobe(candCx, candCz, hl, hw, axisX, axisZ, depth, a2, p2, a3, p3);
                    if (validateLobe(cand, marshWL)) {
                        mainLobe = cand;
                        break;
                    }
                }
                if (mainLobe != null) break;
            }
        } else {
            double[] latOffs = {0.0, -40.0, 40.0};
            double[] scales = {1.0, 0.78, 0.60};
            for (double sc : scales) {
                for (double lo : latOffs) {
                    double candCx = baseAnchorX - axisZ * lo;
                    double candCz = baseAnchorZ + axisX * lo;
                    Lobe cand = new Lobe(candCx, candCz, rawLen * sc, rawWid * sc, axisX, axisZ, depth, a2, p2, a3, p3);
                    if (validateLobe(cand, marshWL)) {
                        mainLobe = cand;
                        break;
                    }
                }
                if (mainLobe != null) break;
            }
        }
        if (mainLobe == null) return null;

        List<Lobe> satList = new ArrayList<>(2);
        List<ChannelArc> chanList = new ArrayList<>(6);
        List<Island> islList = new ArrayList<>(3);

        // 主进/泄洪切向分汊水道
        if (!terminal && spX != null && spX.length >= 13) {
            // 进水口 1（主干上游 ~t=0.17）
            addRiverToLobeChannel(mainLobe, spX[2], spZ[2], spX[3] - spX[1], spZ[3] - spZ[1],
                spLv[2], marshWL, Math.max(4.5, Math.min(11.0, spHW[2] * 0.56)), true, chanList, st.seed, cx, cz, 1);
            // 大来水加配第 2 条分汊进水水道（~t=0.33）
            if (mc.qIn() >= 22.0) {
                addRiverToLobeChannel(mainLobe, spX[4], spZ[4], spX[5] - spX[3], spZ[5] - spZ[3],
                    spLv[4], marshWL, Math.max(3.6, Math.min(8.5, spHW[4] * 0.44)), true, chanList, st.seed, cx, cz, 2);
            }
            // 下游泄洪港汊（~t=0.83 顺流切向汇回干流）
            double outMult = (mc.mode() == MacroHydro.MARSH_THROUGHPUT) ? 0.74 : 0.48;
            addRiverToLobeChannel(mainLobe, spX[10], spZ[10], spX[11] - spX[9], spZ[11] - spZ[9],
                marshWL, spLv[10], Math.max(5.5, Math.min(14.0, spHW[10] * outMult)), false, chanList, st.seed, cx, cz, 3);
        } else {
            // 奥卡万戈终端大泽：由上游入格边界主河直接蜿蜒伸入大泽湖心，口前展宽淤积
            double mouthTh = Math.atan2(
                -(host.termInZ() - mainLobe.cz) * mainLobe.axisZ + (host.termInX() - mainLobe.cx) * mainLobe.axisX,
                (host.termInX() - mainLobe.cx) * mainLobe.axisX + (host.termInZ() - mainLobe.cz) * mainLobe.axisZ);
            // 精确从来水方向指向主湖近岸边界
            double dxM = host.termInX() - mainLobe.cx, dzM = host.termInZ() - mainLobe.cz;
            double thFromCenter = Math.atan2(-dxM * mainLobe.axisZ + dzM * mainLobe.axisX,
                dxM * mainLobe.axisX + dzM * mainLobe.axisZ);
            double[] mouthPt = mainLobe.pointAt(0.84, thFromCenter);
            double distIn = Math.hypot(mouthPt[0] - host.termInX(), mouthPt[1] - host.termInZ());
            double ctrlX = host.termInX() + axisX * (0.45 * distIn);
            double ctrlZ = host.termInZ() + axisZ * (0.45 * distIn);
            double hwStart = Math.max(3.5, Math.min(18.0, host.termInHW()));
            double hwEnd = Math.max(hwStart * 1.35, 11.0);
            chanList.add(buildArc(host.termInX(), host.termInZ(), ctrlX, ctrlZ, mouthPt[0], mouthPt[1],
                host.termInLv(), marshWL, hwStart, hwEnd, Math.max(2.2, depth * 0.75)));
            // 进水三角洲前缘心滩
            double barX = mouthPt[0] + axisX * 22.0, barZ = mouthPt[1] + axisZ * 22.0;
            if (mainLobe.rho(barX, barZ) < 0.78) {
                islList.add(new Island(barX, barZ, 16.0, 8.5, axisX, axisZ, 0.65));
            }
        }

        // 伴生次级浅泊（1–2 座，与主湖共享 marshWL 并以宽浅水道直连）
        double[] satAngles = {
            (hash01(st.seed, cx, cz, 0x94B1L) < 0.5 ? 0.58 : -0.58),
            (hash01(st.seed, cx, cz, 0x94B2L) < 0.5 ? 2.45 : -2.45)
        };
        for (int k = 0; k < satAngles.length; k++) {
            double ang = satAngles[k];
            double sHL = 28.0 + 18.0 * hash01(st.seed, cx, cz, 0x94B3L + k);
            double sHW = 18.0 + 12.0 * hash01(st.seed, cx, cz, 0x94B5L + k);
            double[] rimRef = mainLobe.pointAt(1.0, ang);
            double dirX = rimRef[0] - mainLobe.cx, dirZ = rimRef[1] - mainLobe.cz;
            double dirL = Math.max(1e-6, Math.hypot(dirX, dirZ));
            dirX /= dirL; dirZ /= dirL;
            double gap = 18.0 + 14.0 * hash01(st.seed, cx, cz, 0x94B7L + k);
            double sCx = rimRef[0] + dirX * (sHL * 0.78 + gap);
            double sCz = rimRef[1] + dirZ * (sHW * 0.78 + gap);
            double dc = Math.hypot(sCx - ccX, sCz - ccZ);
            if (dc > 205.0) continue;
            if (!terminal && spX != null && Math.hypot(sCx - baseAnchorX, sCz - baseAnchorZ) < sHW + 24.0) continue;
            Lobe sat = new Lobe(sCx, sCz, sHL, sHW, dirX, dirZ, Math.max(1.8, depth * 0.78),
                0.06, hash01(st.seed, cx, cz, 0x94B9L + k) * Math.PI * 2.0, 0.03, 1.1 * k);
            if (validateLobe(sat, marshWL)) {
                satList.add(sat);
                double[] pA = mainLobe.pointAt(0.75, ang);
                double[] pB = new double[] {sCx, sCz};
                double cMidX = 0.5 * (pA[0] + pB[0]) - dirZ * 10.0 * (k == 0 ? 1.0 : -1.0);
                double cMidZ = 0.5 * (pA[1] + pB[1]) + dirX * 10.0 * (k == 0 ? 1.0 : -1.0);
                chanList.add(buildArc(pA[0], pA[1], cMidX, cMidZ, pB[0], pB[1],
                    marshWL, marshWL, 8.5, 8.5, 2.0));
            }
        }

        // 大湖内部的开阔平缓芦苇沙洲岛（至多 1–2 座，保证大片开阔水面可供泛舟）
        if (mainLobe.halfLen >= 82.0) {
            double iOff = (hash01(st.seed, cx, cz, 0x94C1L) - 0.5) * 0.28;
            double[] iPt = mainLobe.pointAt(0.28 + Math.abs(iOff), iOff >= 0 ? 1.2 : -1.2);
            double iHL = 18.0 + 12.0 * areaFrac;
            double iHW = 9.0 + 6.0 * areaFrac;
            islList.add(new Island(iPt[0], iPt[1], iHL, iHW, axisX, axisZ, 0.75 + 0.55 * hash01(st.seed, cx, cz, 0x94C2L)));
        }

        return new Basin(
            cx, cz, mc.mode(), marshWL, mc.qIn(), mc.qOut(), mc.eMarsh(), areaFrac,
            mainLobe, satList.toArray(new Lobe[0]), chanList.toArray(new ChannelArc[0]), islList.toArray(new Island[0])
        );
    }

    private static void addRiverToLobeChannel(Lobe lobe, double rx, double rz, double rTx, double rTz,
                                              double lvStart, double lvEnd, double hw, boolean isInlet,
                                              List<ChannelArc> out, long seed, int cx, int cz, int saltIdx) {
        double tl = Math.hypot(rTx, rTz);
        double tx = tl > 1e-6 ? rTx / tl : lobe.axisX;
        double tz = tl > 1e-6 ? rTz / tl : lobe.axisZ;
        double dx = rx - lobe.cx, dz = rz - lobe.cz;
        double th = Math.atan2(-dx * lobe.axisZ + dz * lobe.axisX, dx * lobe.axisX + dz * lobe.axisZ);
        double[] lakePt = lobe.pointAt(0.82, th);
        double dist = Math.hypot(lakePt[0] - rx, lakePt[1] - rz);
        double sign = isInlet ? 1.0 : -1.0;
        double ctrlX = rx + tx * sign * Math.min(48.0, 0.45 * dist);
        double ctrlZ = rz + tz * sign * Math.min(48.0, 0.45 * dist);
        if (isInlet) {
            out.add(buildArc(rx, rz, ctrlX, ctrlZ, lakePt[0], lakePt[1], lvStart, lvEnd, hw, hw * 1.25, 2.2));
        } else {
            out.add(buildArc(lakePt[0], lakePt[1], ctrlX, ctrlZ, rx, rz, lvStart, lvEnd, hw * 1.15, hw, 2.4));
        }
    }

    private static ChannelArc buildArc(double x0, double z0, double x1, double z1, double x2, double z2,
                                       double lv0, double lv1, double hw0, double hw1, double depth) {
        final int n = 10;
        double[] xs = new double[n], zs = new double[n], lvs = new double[n], hws = new double[n], deps = new double[n];
        for (int i = 0; i < n; i++) {
            double t = i / (double) (n - 1), omt = 1.0 - t;
            xs[i] = omt * omt * x0 + 2.0 * omt * t * x1 + t * t * x2;
            zs[i] = omt * omt * z0 + 2.0 * omt * t * z1 + t * t * z2;
            double s = sstep01(t);
            lvs[i] = lv0 + (lv1 - lv0) * s;
            hws[i] = hw0 + (hw1 - hw0) * t;
            deps[i] = depth;
        }
        return new ChannelArc(xs, zs, lvs, hws, deps);
    }

    /** 32 点外缘地形与湖岸高差校验：仅读 MacroHydro.finalHeight（严防递归），零泄漏且零高山悬崖开挖。 */
    private static boolean validateLobe(Lobe lobe, double marshWL) {
        double hCenter = MacroHydro.finalHeight(lobe.cx, lobe.cz);
        if (hCenter < SEA - 0.5 || hCenter > marshWL + 9.0) return false;
        if (MacroTerrain.inActiveVolcanoCore(lobe.cx, lobe.cz, 48.0) || MacroTerrain.calderaAt(lobe.cx, lobe.cz) != null) {
            return false;
        }
        for (int k = 0; k < RIM_N; k++) {
            double ang = (2.0 * Math.PI * k) / RIM_N;
            for (double rhoProbe : new double[] {1.12, 1.28}) {
                double[] pt = lobe.pointAt(rhoProbe, ang);
                double px = pt[0], pz = pt[1];
                if (!Double.isNaN(MacroHydro.lakeWaterLevel(px, pz)) || !Double.isNaN(MacroHydro.nearDryLakeLevel(px, pz))) {
                    return false;
                }
                double hr = MacroHydro.finalHeight(px, pz);
                if (hr < SEA - 0.5 || hr > marshWL + 10.5) return false;
                if (hr < marshWL - 2.8 && MacroHydro.riverEdgeDistance(px, pz) > 8.0) {
                    return false;
                }
            }
        }
        return true;
    }

    private static void sampleBasin(Basin b, double x, double z, double[] out) {
        double dWater = Double.POSITIVE_INFINITY;
        double wetBed = Double.NaN;
        double wetWL = Double.NaN;
        double refWL = b.marshWL;

        // 1) 主湖 + 伴生浅泊
        double rhoM = b.mainLobe.rho(x, z);
        double dm = (rhoM - 1.0) * b.mainLobe.distScale;
        if (dm < dWater) {
            dWater = dm;
            refWL = b.marshWL;
            if (dm < 0.0) {
                double u = Math.min(1.0, rhoM);
                double bedD = b.mainLobe.depth * (1.0 - Math.pow(u, 1.7));
                wetBed = b.marshWL - Math.max(0.15, bedD);
                wetWL = b.marshWL;
            }
        }
        for (Lobe sat : b.satellites) {
            double rhoS = sat.rho(x, z);
            double ds = (rhoS - 1.0) * sat.distScale;
            if (ds < dWater) {
                dWater = ds;
                refWL = b.marshWL;
                if (ds < 0.0) {
                    double u = Math.min(1.0, rhoS);
                    double bedD = sat.depth * (1.0 - Math.pow(u, 1.7));
                    wetBed = b.marshWL - Math.max(0.15, bedD);
                    wetWL = b.marshWL;
                }
            }
        }

        // 2) 进水 / 泄洪 / 泊间连通分汊水道
        for (ChannelArc arc : b.channels) {
            if (x < arc.minX || x > arc.maxX || z < arc.minZ || z > arc.maxZ) continue;
            double bestD2 = Double.POSITIVE_INFINITY;
            double bestLv = b.marshWL, bestHw = 5.0, bestDep = 2.0;
            for (int i = 0; i + 1 < arc.xs.length; i++) {
                double ax = arc.xs[i], az = arc.zs[i];
                double vx = arc.xs[i + 1] - ax, vz = arc.zs[i + 1] - az;
                double l2 = vx * vx + vz * vz;
                double t = l2 > 1e-9 ? Math.max(0.0, Math.min(1.0, ((x - ax) * vx + (z - az) * vz) / l2)) : 0.0;
                double px = ax + vx * t, pz = az + vz * t;
                double d2 = (x - px) * (x - px) + (z - pz) * (z - pz);
                if (d2 < bestD2) {
                    bestD2 = d2;
                    bestLv = arc.lvs[i] + (arc.lvs[i + 1] - arc.lvs[i]) * t;
                    bestHw = arc.hws[i] + (arc.hws[i + 1] - arc.hws[i]) * t;
                    bestDep = arc.depths[i] + (arc.depths[i + 1] - arc.depths[i]) * t;
                }
            }
            double dc = Math.sqrt(bestD2) - bestHw;
            if (dc < dWater) {
                dWater = dc;
                refWL = bestLv;
                if (dc < 0.0) {
                    double u = Math.min(1.0, Math.sqrt(bestD2) / Math.max(0.5, bestHw));
                    wetBed = bestLv - Math.max(0.35, bestDep * (1.0 - Math.pow(u, 1.8)));
                    wetWL = bestLv;
                }
            }
        }

        // 3) 湖内低缓冲积沙洲岛
        double islWaterDist = -1e9;
        double islBed = Double.NaN;
        boolean insideIslandMask = false;
        for (Island isl : b.islands) {
            double rI = isl.rho(x, z);
            if (rI < 1.25) {
                insideIslandMask = true;
                double liftCos = 0.5 * (1.0 + Math.cos(Math.PI * rI / 1.25));
                double floorI = (b.marshWL - 1.1) + (isl.crownHeight + 1.1) * liftCos;
                if (Double.isNaN(islBed) || floorI > islBed) {
                    islBed = floorI;
                }
                double dEmergent = Math.max(-6.0, (0.72 - rI) * Math.min(isl.halfLen, isl.halfWid));
                if (dEmergent > islWaterDist) islWaterDist = dEmergent;
            }
        }
        if (insideIslandMask && dWater < 0.0) {
            if (!Double.isNaN(islBed) && (Double.isNaN(wetBed) || islBed > wetBed)) {
                wetBed = islBed;
            }
            if (islBed >= b.marshWL - 0.02) {
                dWater = Math.max(0.05, islWaterDist);
                wetWL = Double.NaN;
            }
        }

        if (dWater > APRON_W) {
            out[0] = Double.NaN;
            out[1] = Double.NaN;
            out[2] = dWater;
            out[3] = 0.0;
            out[4] = 1.0;
            out[5] = 0.0;
            out[6] = 0.0;
            out[7] = b.marshWL;
            return;
        }

        double wetlandW = (dWater <= 0.0) ? 1.0 : (1.0 - sstep01(dWater / APRON_W));
        double relFade = (dWater <= 12.0) ? 0.0 : sstep01((dWater - 12.0) / (APRON_W - 12.0));
        double depth = (!Double.isNaN(wetWL) && !Double.isNaN(wetBed)) ? Math.max(0.0, wetWL - wetBed) : 0.0;
        out[0] = !Double.isNaN(wetBed) ? wetBed : b.marshWL + 0.35;
        out[1] = wetWL;
        out[2] = dWater;
        out[3] = wetlandW;
        out[4] = relFade;
        out[5] = depth;
        out[6] = insideIslandMask ? 1.0 : 0.0;
        out[7] = refWL;
    }

    private static double sstep(double a, double b, double x) {
        return sstep01((x - a) / (b - a));
    }

    private static double sstep01(double t) {
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        return t * t * (3.0 - 2.0 * t);
    }

    private static double hash01(long seed, int x, int z, long salt) {
        long h = (seed ^ salt) * 0x9E3779B97F4A7C15L + x * 0xBF58476D1CE4E5B9L + z * 0x94D049BB133111EBL;
        h ^= h >>> 30;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 31;
        return (h >>> 11) * (1.0 / (1L << 53));
    }
}
