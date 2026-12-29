package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Step 7 专项水力几何连续性与沿程流量守恒探针：
 * ① Manning 不变量精度；② 跨 512 格边界 C0 连续性；③ 汇流/独立入海/湖溢流/分汊流量守恒；
 * ④ 沙漠三段消亡、封闭湖蒸发断流、非冲积瀑布/冰川喀斯特源头特例、|κ|·W 限幅与单口入海主导检查。
 */
public final class HydroConservationProbeTest {

    private static final long[] PROBE_SEEDS = {
        2115L,
        -6503436409849451742L,
        42L,
        -7861301519670440826L
    };

    public static void main(String[] args) {
        verifyAll();
        System.out.println("HydroConservationProbeTest [PASS]");
    }

    @Test
    public void verifyManningAndDischargeConservation() {
        verifyAll();
    }

    public static void verifyAll() {
        verifyManningInvariant();
        int totalCont = 0;
        int totalConf = 0;
        int totalLakeCut = 0;
        int totalDelta = 0;
        int totalSingleMouth = 0;
        int totalLosing = 0;
        int totalWashTerm = 0;
        for (long seed : PROBE_SEEDS) {
            int[] c = verifySeed(seed);
            totalCont += c[0];
            totalConf += c[1];
            totalLakeCut += c[2];
            totalDelta += c[3];
            totalSingleMouth += c[4];
            totalLosing += c[5];
            totalWashTerm += c[6];
        }
        assertTrue(totalCont > 200, "Expected >200 cross-cell continuity checks, got " + totalCont);
        assertTrue(totalConf > 50, "Expected >50 confluence ledger checks, got " + totalConf);
        assertTrue(totalLakeCut > 0, "Expected closed/dry lake zero-outflow checks, got " + totalLakeCut);
        assertTrue(totalSingleMouth > 40, "Expected >40 single ocean mouths, got " + totalSingleMouth);
        assertTrue(totalSingleMouth > totalDelta * 4,
            "Expected clean single mouths >> delta forks, got mouths=" + totalSingleMouth + " deltas=" + totalDelta);
        assertTrue(totalLosing > 0 && totalWashTerm > 0,
            "Expected 3-stage desert terminus (losing=" + totalLosing + ", washTerm=" + totalWashTerm + ")");
        System.out.printf("HydroConservationProbe summary: cont=%d conf=%d lakeCut=%d delta=%d singleMouth=%d losing=%d washTerm=%d%n",
            totalCont, totalConf, totalLakeCut, totalDelta, totalSingleMouth, totalLosing, totalWashTerm);
    }

    private static void verifyManningInvariant() {
        double[] qs = {0.2, 4.0, 16.0, 40.0, 120.0, 200.0};
        double[] slopes = {0.0, 0.001, 0.0015, 0.008, 0.025, 0.06, 0.12};
        double[] rhs = {0.0, 0.4, 0.9};
        double[] seds = {0.0, 25.0, 90.0};
        double[] vegs = {0.0, 0.5, 1.0};
        double[] wets = {0.0, 0.5, 1.0};

        for (double q : qs) {
            double refS = Discharge.S_REF;
            double refInv = (2.0 * Discharge.halfWidth(q))
                * Math.pow(Discharge.baseMeanDepth(q), 5.0 / 3.0)
                * Math.sqrt(refS)
                / Discharge.N_REF;
            for (double s : slopes) {
                for (double rh : rhs) {
                    for (double sf : seds) {
                        for (double veg : vegs) {
                            for (double wet : wets) {
                                double n = Discharge.bedRoughness(s, rh, wet, q);
                                double rW = Discharge.aspectRatioRW(rh, sf, veg);
                                double w = Discharge.manningHalfWidth(q, s, n, rW);
                                double dm = Discharge.manningMeanDepth(q, s, n, rW);
                                double sEff = Discharge.effectiveSlope(s);
                                double inv = (2.0 * w) * Math.pow(dm, 5.0 / 3.0) * Math.sqrt(sEff) / n;
                                assertEquals(1.0, inv / refInv, 1e-9,
                                    String.format("Manning invariant mismatch: q=%.1f s=%.4f rh=%.1f sf=%.1f veg=%.1f wet=%.1f",
                                        q, s, rh, sf, veg, wet));
                            }
                        }
                    }
                }
            }
        }
    }

    private static int[] verifySeed(long seed) {
        MacroTerrain.bindSeed(seed);
        MacroClimate.bindSeed(seed);
        MacroHydro.bindSeed(seed);
        MacroHydro.State st = MacroHydro.stateForTests();

        int contChecks = 0;
        int confChecks = 0;
        int lakeCutChecks = 0;
        int deltaForkChecks = 0;
        int singleMouthTotal = 0;
        int losingChecks = 0;
        int washTermChecks = 0;

        double[] hydUp = new double[3];
        double[] hydDn = new double[3];

        for (int cz = -28; cz <= 28; cz++) {
            for (int cx = -28; cx <= 28; cx++) {
                double h = MacroHydro.height(st, cx, cz);
                if (h < MacroHydro.SEA) continue;
                MacroHydro.HCell c = MacroHydro.cell(st, cx, cz);

                if (c.lake) {
                    if (!MacroHydro.isExorheicWetLakeCell(st, cx, cz)) {
                        double[] fp = MacroHydro.flowPairForTest(st, cx, cz);
                        assertEquals(0.0, fp[0], 1e-9,
                            String.format("Non-spilling closed/dry lake has non-zero outflow %.4f at (%d,%d)", fp[0], cx, cz));
                        lakeCutChecks++;
                    }
                    continue;
                }
                if (!c.river && !c.wash) continue;

                MacroHydro.Piece[] pcs = MacroHydro.cellPiecesForTest(st, cx, cz);
                boolean hasDelta = false;
                int taper0Count = 0;
                int mainCount = 0;
                MacroHydro.Piece mainCand = null;
                double indepSum = 0.0;

                for (MacroHydro.Piece pc : pcs) {
                    if (pc.washTermEnd) washTermChecks++;
                    if (pc.losingEnd) losingChecks++;
                    if (!pc.wash && !Double.isNaN(pc.tMouth)) singleMouthTotal++;
                    if (pc.taper == 6) hasDelta = true;
                    if (!pc.wash && pc.taper == 0) taper0Count++;

                    boolean isIndepOutlet = !pc.wash && pc.taper == 3 && pc.est == MacroHydro.EST_SEA && mainCand != pc;
                    if (!pc.wash && (pc.taper == 0 || (pc.taper == 3 && pc.est == 0.0))) {
                        mainCand = pc;
                        mainCount++;
                    } else if (isIndepOutlet) {
                        indepSum += MacroHydro.qAt(1.0, pc.q0, pc.q1, pc.q2, pc.jn);
                    }

                    // Waterfall non-pinch: alluvial slope s1 discounted below segSlope, and at fixed bed roughness n0, s0 relieves raw slope pinch
                    if (!pc.wash && pc.fallDrop > 0.0 && pc.taper == 0 && pc.segSlope > pc.s0 + 0.005) {
                        assertTrue(pc.s1 < pc.segSlope,
                            String.format("Waterfall s1 not discounted below segSlope at (%d,%d)", cx, cz));
                        if (Discharge.effectiveSlope(pc.s0) < Discharge.effectiveSlope(pc.segSlope) - 1e-4) {
                            evalEndHydraulics(pc, 0.0, pc.q0, 1.0, false, hydUp);
                            double n0 = Discharge.bedRoughness(pc.s0, pc.rh0, pc.wet0, pc.q0);
                            double rW0 = Discharge.aspectRatioRW(pc.rh0, pc.sf0, pc.veg0);
                            double wRawSlope = Discharge.manningHalfWidth(pc.q0, pc.segSlope, n0, rW0);
                            assertTrue(hydUp[0] > wRawSlope,
                                String.format("Waterfall s0 did not relieve slope pinch at (%d,%d)", cx, cz));
                        }
                    }

                    // Glacial / karst headwater: short natural portal flare (0.45 glacial / 0.55 karst at t=0, converging to full 1.0 Manning width past 32m)
                    if (pc.isHead && !pc.headTaperWidth && !pc.karstResurg) {
                        evalEndHydraulics(pc, 0.0, pc.q0, 1.0, true, hydUp);
                        evalEndHydraulics(pc, 0.0, pc.q0, 1.0, false, hydDn);
                        double minPortalScale = pc.karstHead ? 0.55 : 0.45;
                        assertTrue(hydUp[0] >= Math.max(Discharge.HW0, hydDn[0] * minPortalScale) - 1e-6,
                            String.format("Glacial/karst headwater over-pinched at (%d,%d): up=%.4f raw=%.4f", cx, cz, hydUp[0], hydDn[0]));
                        evalEndHydraulics(pc, 0.30, pc.q0, 1.0, true, hydUp);
                        evalEndHydraulics(pc, 0.30, pc.q0, 1.0, false, hydDn);
                        assertEquals(hydDn[0], hydUp[0], 1e-9,
                            String.format("Glacial/karst headwater failed to reach full Manning width past flare at (%d,%d)", cx, cz));
                    }

                    // Giant river curvature clamp: |kap| * W < 0.72 in interior [0.18, 0.82]
                    if (!pc.wash && pc.c.q >= 60.0 && pc.pl.kap != null) {
                        for (int i = 1; i + 1 < pc.pl.xs.length; i++) {
                            double ti = pc.pl.ts[i];
                            if (ti < 0.18 || ti > 0.82) continue;
                            double qPt = MacroHydro.qAt(ti, pc.q0, pc.q1, pc.q2, pc.jn);
                            double kw = Math.abs(pc.pl.kap[i]) * Discharge.halfWidth(qPt);
                            assertTrue(kw < 0.72,
                                String.format("Giant river |kap|*W=%.3f >= 0.72 at (%d,%d) t=%.2f", kw, cx, cz, ti));
                        }
                    }
                }

                // Lake-outlet single-piece check (no duplicate u = -1 full-c.q piece)
                if (c.outlet) {
                    assertTrue(taper0Count <= 1,
                        String.format("Lake outlet cell (%d,%d) emitted %d taper==0 main pieces", cx, cz, taper0Count));
                }

                // Confluence + indepOutlet ledger conservation
                if (c.river && !c.wash && mainCount == 1 && mainCand != null
                        && !hasDelta && !mainCand.losingEnd
                        && Double.isNaN(mainCand.tMouth) && mainCand.est == 0.0) {
                    double mainEnd = MacroHydro.qAt(1.0, mainCand.q0, mainCand.q1, mainCand.q2, mainCand.jn);
                    assertEquals(c.q, mainEnd + indepSum, 1e-4,
                        String.format("Confluence/indepOutlet ledger mismatch at (%d,%d): c.q=%.4f mainEnd=%.4f indep=%.4f",
                            cx, cz, c.q, mainEnd, indepSum));
                    if (mainCand.jn != null || indepSum > 0.0) {
                        confChecks++;
                    }
                }

                // Delta bifurcation conservation & high-sediment gate
                if (hasDelta) {
                    MacroHydro.Piece deltaMain = null;
                    int deltaMainCount = 0;
                    for (MacroHydro.Piece pc : pcs) {
                        if (pc.taper == 6) {
                            assertTrue(pc.deltaBranched);
                        } else if (!pc.wash && pc.taper != 4 && pc.taper != 5) {
                            if (pc.deltaBranched) {
                                deltaMain = pc;
                                deltaMainCount++;
                            } else if (deltaMain == null) {
                                deltaMain = pc;
                            }
                        }
                    }
                    assertEquals(1, deltaMainCount, "Expected exactly 1 deltaBranched mainstem at (" + cx + "," + cz + ")");
                    assertTrue(deltaMain != null, "Missing delta main piece at (" + cx + "," + cz + ")");
                    assertTrue(deltaMain.deltaBranched, "Mainstem must mark deltaBranched when bifurcating");
                    assertTrue(deltaMain.sedFlux >= 20.0, "Delta sedFlux below 20 at (" + cx + "," + cz + "): " + deltaMain.sedFlux);

                    double forkDeductMain = 0.0;
                    if (deltaMain.jn != null) {
                        for (int i = 1; i < deltaMain.jn.length; i += 2) {
                            if (deltaMain.jn[i] < 0.0) forkDeductMain += -deltaMain.jn[i];
                        }
                    }
                    double actualPrimSum = 0.0;
                    for (MacroHydro.Piece pc : pcs) {
                        if (pc.taper != 6) continue;
                        if (pc.jn != null && pc.jn.length >= 2 && pc.jn[1] < 0.0) {
                            double subDeduct = -pc.jn[1];
                            double matchedSub = 0.0;
                            for (MacroHydro.Piece sp : pcs) {
                                if (sp != pc && sp.taper == 6 && sp.jn == null && Math.abs(sp.q0 - subDeduct) < 1e-6) {
                                    matchedSub += sp.q0;
                                }
                            }
                            assertEquals(subDeduct, matchedSub, 1e-5,
                                String.format("Secondary delta sub-branch q mismatch at (%d,%d)", cx, cz));
                        }
                        boolean fromMain = false;
                        double[] mxs = deltaMain.pl.xs, mzs = deltaMain.pl.zs;
                        for (int pi = 0; pi < mxs.length - 1; pi++) {
                            double ex = mxs[pi + 1] - mxs[pi], ez = mzs[pi + 1] - mzs[pi];
                            double l2 = ex * ex + ez * ez;
                            double u = l2 > 1e-9 ? Math.max(0.0, Math.min(1.0, ((pc.p0x - mxs[pi]) * ex + (pc.p0z - mzs[pi]) * ez) / l2)) : 0.0;
                            if (Math.hypot(pc.p0x - (mxs[pi] + ex * u), pc.p0z - (mzs[pi] + ez * u)) < 1.0) {
                                fromMain = true;
                                break;
                            }
                        }
                        if (fromMain) actualPrimSum += pc.q0;
                    }
                    assertEquals(forkDeductMain, actualPrimSum, 1e-4,
                        String.format("Delta parent deduction != primary branch sum at (%d,%d)", cx, cz));
                    deltaForkChecks++;
                }

                // Cross-512-cell C0 continuity
                if (c.river && !c.wash && c.dir >= 0 && c.dir <= 7) {
                    int dnx = cx + MacroHydro.NEIGHBORS[c.dir][0];
                    int dnz = cz + MacroHydro.NEIGHBORS[c.dir][1];
                    MacroHydro.HCell dn = MacroHydro.cell(st, dnx, dnz);
                    if (dn.river && !dn.wash) {
                        MacroHydro.Piece upMain = findSingleCellContinuationOut(pcs, cx, cz, dnx, dnz);
                        MacroHydro.Piece[] dnPcs = MacroHydro.cellPiecesForTest(st, dnx, dnz);
                        MacroHydro.Piece dnMain = findCellMainIn(dnPcs, cx, cz);
                        if (upMain != null && dnMain != null
                                && !upMain.losingEnd && !dnMain.losingEnd
                                && !upMain.deltaBranched
                                && Double.isNaN(upMain.tMouth) && Double.isNaN(dnMain.tMouth)
                                && upMain.est == 0.0 && dnMain.est == 0.0
                                && !upMain.isHead && !dnMain.isHead
                                && Math.hypot(upMain.p2x - dnMain.p0x, upMain.p2z - dnMain.p0z) < 1e-4) {
                            double qUp1 = MacroHydro.qAt(1.0, upMain.q0, upMain.q1, upMain.q2, upMain.jn);
                            double qDn0 = MacroHydro.qAt(0.0, dnMain.q0, dnMain.q1, dnMain.q2, dnMain.jn);
                            assertEquals(qUp1, qDn0, 1e-5,
                                String.format("Cross-cell Q jump at (%d,%d)->(%d,%d)", cx, cz, dnx, dnz));
                            evalEndHydraulics(upMain, 1.0, qUp1, 1.0, false, hydUp);
                            evalEndHydraulics(dnMain, 0.0, qDn0, 1.0, false, hydDn);
                            assertEquals(hydUp[0], hydDn[0], 1e-3,
                                String.format("Cross-cell W jump at (%d,%d)->(%d,%d)", cx, cz, dnx, dnz));
                            assertEquals(hydUp[1], hydDn[1], 1e-3,
                                String.format("Cross-cell D jump at (%d,%d)->(%d,%d)", cx, cz, dnx, dnz));
                            contChecks++;
                        }
                    }
                }
            }
        }

        assertTrue(contChecks >= 25, "Expected >=25 cross-cell continuity samples on seed " + seed + ", got " + contChecks);
        assertTrue(singleMouthTotal >= 6, "Expected >=6 ocean mouths on seed " + seed + ", got " + singleMouthTotal);
        return new int[]{contChecks, confChecks, lakeCutChecks, deltaForkChecks, singleMouthTotal, losingChecks, washTermChecks};
    }

    private static void evalEndHydraulics(MacroHydro.Piece pc, double t, double q, double fw, boolean applyHeadTaper, double[] out) {
        double a0 = (1.0 - t) * (1.0 - t), a1 = 2.0 * t * (1.0 - t), a2 = t * t;
        double lv = a0 * pc.l0 + a1 * pc.l1 + a2 * pc.l2;
        double relief = 1.0 - (a0 * pc.pl.lw0 + a1 * pc.pl.lw1 + a2 * pc.pl.lw2);
        MacroHydro.evalPieceHydraulicsForTest(pc, t, q, 0.0, lv, relief, 0.0, 0.0, fw, 0.0, applyHeadTaper, out);
    }

    private static MacroHydro.Piece findSingleCellContinuationOut(MacroHydro.Piece[] pcs, int cx, int cz, int dnx, int dnz) {
        MacroHydro.Piece found = null;
        for (MacroHydro.Piece pc : pcs) {
            if (pc.ownerCx == cx && pc.ownerCz == cz && pc.outCx == dnx && pc.outCz == dnz
                    && pc.taper == 0 && !pc.wash) {
                if (found != null) return null;
                found = pc;
            }
        }
        return found;
    }

    private static MacroHydro.Piece findCellMainIn(MacroHydro.Piece[] pcs, int inCx, int inCz) {
        for (MacroHydro.Piece pc : pcs) {
            if (pc.inCx == inCx && pc.inCz == inCz && pc.taper == 0 && !pc.wash) {
                return pc;
            }
        }
        return null;
    }
}
