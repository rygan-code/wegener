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
    private static final double[] NO_COAST = new double[11];

    private static final class State {
        final long seed;
        final ConcurrentHashMap<Long, double[]> cells = new ConcurrentHashMap<>();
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

    /** 在连续侵蚀面 {@code h} 上施加风浪海岸侵蚀与沉积地貌塑形。 */
    static double apply(double x, double z, double h) {
        if (h <= 34.0 || h >= 112.0) return h;
        double hEnv = sstep(34.0, 52.0, h) * (1.0 - sstep(84.0, 110.0, h));
        if (hEnv <= 1e-4) return h;
        State st = STATE;
        double[] c = evalRawInfo(st, x, z, true);
        double er = c[0] * hEnv, bar = c[1] * hEnv, spt = c[2] * hEnv, bdn = c[3] * hEnv, tfl = c[4] * hEnv;
        if (er <= 1e-4 && bar <= 1e-4 && spt <= 1e-4 && bdn <= 1e-4 && tfl <= 1e-4) return h;

        double d = c[5], seaNx = c[6], seaNz = c[7], retreat = c[10];
        double dEff = d - retreat;
        long s = st.seed;
        double out = h;

        // 1. 侵蚀海岸（严格只削不垫，支持方案 A 向内后退切挖）：波浪从水下平台后退削入原生高坡并立起自然高崖
        if (er > 0.01) {
            double platW = 12.0 + 16.0 * er;
            double micro = 0.35 * Relief.fbmPublic(s ^ 0x91A7L, x, z, 20.0, 2, 0.5);
            double platH = 60.6 + 1.2 * sstep(-platW, 1.5 + retreat, d) + micro;
            double cliffTop = out;
            if (cliffTop > platH + 3.0) {
                double cliffSpan = 6.0 + 0.32 * Math.max(0.0, cliffTop - platH - 12.0);
                double target = platH + (cliffTop - platH) * sstep(0.5, 0.5 + cliffSpan, dEff);
                double env = sstep(-platW - 14.0, -platW + 2.0, d)
                    * (1.0 - sstep(0.5 + cliffSpan + 2.0, 0.5 + cliffSpan + 22.0, dEff));
                if (target < out) {
                    double strength = Math.min(1.0, er * 1.45 * env);
                    out = out + (target - out) * strength;
                }
            }
        }

        // 2. 离岸障壁岛 + 周期性潮汐口 + 浅水潟湖
        if (bar > 0.02) {
            double dBar = -(38.0 + 42.0 * (0.5 + 0.5 * Relief.fbmPublic(s ^ 0xBA42L, x, z, 280.0, 2, 0.5)));
            double barHW = 6.5 + 6.0 * bar;
            double inletNoise = Relief.fbmPublic(s ^ 0x1A1E7L, x, z, 110.0, 2, 0.5);
            double inletOpen = sstep(0.46, 0.72, inletNoise);
            double seaMask = 1.0 - sstep(61.5, 63.0, h);
            double barEnv = (1.0 - sstep(0.35 * barHW, 1.35 * barHW, Math.abs(d - dBar)))
                * (1.0 - inletOpen) * (1.0 - sstep(-12.0, -3.0, d)) * seaMask;
            if (barEnv > 1e-4) {
                double barH = 64.4 + 2.6 * barEnv + 0.6 * Relief.fbmPublic(s ^ 0xBA43L, x, z, 22.0, 2, 0.5);
                if (barH > out) out += (barH - out) * (bar * barEnv);
            }
            if (d > dBar - 4.0 && d < -1.0 && seaMask > 1e-4) {
                double lagEnv = sstep(dBar - 4.0, dBar + barHW, d) * (1.0 - sstep(-10.0, -1.0, d)) * seaMask;
                if (lagEnv > 1e-4) {
                    double lagH = 59.8 + 1.1 * (0.5 + 0.5 * Relief.fbmPublic(s ^ 0x1A60L, x, z, 36.0, 2, 0.5));
                    if (lagH > out) out += (lagH - out) * (bar * lagEnv * 0.85);
                }
            }
        }

        // 3. 海岸沙嘴
        if (spt > 0.02) {
            double dSpit = -14.0 - 18.0 * (0.5 + 0.5 * Relief.fbmPublic(s ^ 0x59172L, x, z, 140.0, 2, 0.5));
            double spitHW = 5.5 + 4.0 * spt;
            double seaMask = 1.0 - sstep(62.2, 63.6, h);
            double spitEnv = (1.0 - sstep(0.35 * spitHW, 1.35 * spitHW, Math.abs(d - dSpit)))
                * (1.0 - sstep(-4.0, 2.0, d)) * seaMask;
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
        double localMask = 1.0;
        if (withLocalMask) {
            double du = MacroErosion.deltaU(x, z);
            if (du <= 1.05) return NO_COAST;
            double af = CoralAtolls.atollFade(x, z);
            if (af <= 1e-4) return NO_COAST;
            double rrf = MacroHydro.riverReliefFade(x, z);
            if (rrf <= 1e-4) return NO_COAST;
            double crkD = Drainage.creekSignedEdgeDistance(x, z);
            if (crkD <= 4.0) return NO_COAST;
            double crkMask = sstep(4.0, 18.0, crkD);
            localMask = sstep(1.05, 1.85, du) * af * rrf * crkMask;
            if (localMask <= 1e-4) return NO_COAST;
        }
        double[] out = new double[11];
        out[0] = e0 * localMask;
        out[1] = e1 * localMask;
        out[2] = e2 * localMask;
        out[3] = e3 * localMask;
        out[4] = e4 * localMask;
        out[8] = c00[8] * w00 + c10[8] * w10 + c01[8] * w01 + c11[8] * w11;
        out[9] = c00[9] * w00 + c10[9] * w10 + c01[9] * w01 + c11[9] * w11;

        double gSum = 0.0, dSum = 0.0, nxSum = 0.0, nzSum = 0.0, rSum = 0.0;
        if (c00 != NO_COAST) { gSum += w00; dSum += c00[5] * w00; nxSum += c00[6] * w00; nzSum += c00[7] * w00; rSum += c00[10] * w00; }
        if (c10 != NO_COAST) { gSum += w10; dSum += c10[5] * w10; nxSum += c10[6] * w10; nzSum += c10[7] * w10; rSum += c10[10] * w10; }
        if (c01 != NO_COAST) { gSum += w01; dSum += c01[5] * w01; nxSum += c01[6] * w01; nzSum += c01[7] * w01; rSum += c01[10] * w01; }
        if (c11 != NO_COAST) { gSum += w11; dSum += c11[5] * w11; nxSum += c11[6] * w11; nzSum += c11[7] * w11; rSum += c11[10] * w11; }
        if (gSum > 1e-6) {
            out[5] = dSum / gSum;
            out[10] = rSum / gSum;
            double nl = Math.hypot(nxSum, nzSum);
            if (nl > 1e-6) {
                out[6] = nxSum / nl;
                out[7] = nzSum / nl;
            }
        }

        if (withLocalMask) {
            double[] vo = MacroTerrain.volcanoAt(x, z);
            if (vo != null && vo[4] <= 1.5 && vo[7] != 2 && vo[9] < 0.85) {
                double depFade = sstep(0.55, 0.85, vo[9]);
                for (int i = 1; i < 5; i++) out[i] *= depFade;
            }
        }
        return out;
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
        double h0 = Relief.macroHeightApprox(gx, gz);
        if (h0 < 24.0 || h0 > 112.0) return NO_COAST;

        double hE = Relief.macroHeightApprox(gx + 128.0, gz);
        double hW = Relief.macroHeightApprox(gx - 128.0, gz);
        double hS = Relief.macroHeightApprox(gx, gz + 128.0);
        double hN = Relief.macroHeightApprox(gx, gz - 128.0);
        if (h0 >= 70.0 && Math.min(Math.min(hE, hW), Math.min(hS, hN)) >= 66.0) return NO_COAST;
        if (h0 <= 53.0 && Math.max(Math.max(hE, hW), Math.max(hS, hN)) <= 56.0) return NO_COAST;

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
            return new double[]{0, 0, 0, 0, 0, signedD, seaNx, seaNz, 0, 0.5, 0.0};
        }
        if (MacroHydro.inlandSea(gx, gz)) {
            return new double[]{0, 0, 0, 0, 0, signedD, seaNx, seaNz, 0, 0.5, 0.0};
        }

        double sx = gx + seaNx * signedD, sz = gz + seaNz * signedD;

        // 上风 Fetch（3 射线 × 4 步距）× 盛行风迎风一致性 -> waveEnergy
        double[] uw = MacroClimate.windUpwindPublic(gz);
        double onshoreWind = Math.max(0.0, seaNx * uw[0] + seaNz * uw[1]);
        double[] rayAngs = {0.0, 0.61, -0.61};
        double[] fetchSteps = {96.0, 224.0, 448.0, 896.0};
        double fetchSum = 0.0;
        for (double da : rayAngs) {
            double ca = Math.cos(da), sa = Math.sin(da);
            double rx = seaNx * ca - seaNz * sa;
            double rz = seaNx * sa + seaNz * ca;
            int open = 0;
            for (double dist : fetchSteps) {
                if (Relief.macroHeightApprox(sx + rx * dist, sz + rz * dist) >= 62.5) break;
                open++;
            }
            fetchSum += open / 4.0;
        }
        double fetchScore = fetchSum / 3.0;
        double waveEnergy = clamp01(fetchScore * (0.45 + 0.55 * onshoreWind));

        // 海岸凹凸度（+1 突岬角 .. -1 深凹海湾）
        int seaPts = 0;
        for (int k = 0; k < 8; k++) {
            double a = k * (Math.PI * 0.25);
            if (Relief.macroHeightApprox(sx + 64.0 * Math.cos(a), sz + 64.0 * Math.sin(a)) < 62.6) seaPts++;
        }
        double convexity = clamp(-1.0, 1.0, (seaPts * 0.125 - 0.50) * 2.4);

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
            double prevH = SEA;
            for (int r = 4; r <= 36; r += 4) {
                double rh = Relief.macroHeightApprox(sx - r * seaNx, sz - r * seaNz);
                if (rh >= 72.5) {
                    double rHit = (r - 4.0) + 4.0 * ((72.5 - prevH) / Math.max(0.1, rh - prevH));
                    cliffRetreat = clamp(0.0, 30.0, rHit - 4.0) * sstep(0.15, 0.55, erRaw);
                    break;
                }
                prevH = rh;
            }
        }
        double erosionW = erRaw * domainFade;

        double depoRoom = (1.0 - sstep(0.15, 0.55, erRaw)) * domainFade;
        double barrierW = depoRoom * (1.0 - 0.65 * activeMargin) * gentleShelf
            * sstep(0.18, 0.52, waveEnergy) * sstep(0.18, 0.50, sedSupply)
            * sstep(0.05, 0.42, Relief.fbmPublic(s ^ 0xBA441L, gx, gz, 520.0, 2, 0.5) + 0.34);
        double spitW = depoRoom * (1.0 - barrierW) * sstep(-0.35, 0.22, convexity)
            * (1.0 - sstep(0.32, 0.68, convexity)) * gentleShelf * sstep(0.18, 0.55, sedSupply)
            * sstep(0.12, 0.48, Relief.fbmPublic(s ^ 0x59171L, gx, gz, 360.0, 2, 0.5) + 0.32);
        double tidalFlatW = depoRoom * (1.0 - Math.max(barrierW, spitW)) * sstep(0.54, 0.20, waveEnergy)
            * sstep(0.25, -0.25, convexity) * gentleShelf * sstep(-1.5, 2.0, temp)
            * (1.0 - sstep(20.0, 24.5, temp)) * sstep(0.16, 0.34, precip);
        double beachDuneW = depoRoom * (1.0 - 0.85 * tidalFlatW) * sstep(0.12, 0.48, sedSupply)
            * sstep(-3.0, 1.0, temp) * (1.0 - 0.55 * rockHard);

        return new double[]{erosionW, barrierW, spitW, beachDuneW, tidalFlatW, signedD, seaNx, seaNz, waveEnergy, rockHard, cliffRetreat};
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
