package com.wegener.hydro;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Offline diagnostic & map-rendering bridge into package-private {@link MacroHydro} state.
 * Works identically on both Phase 0 (via reflection fallback for Stage 2 methods) and Phase 1+.
 */
public final class HydroPreviewBridge {
    private HydroPreviewBridge() {}

    public static final int CELL = MacroHydro.CELL;
    public static final double SEA = MacroHydro.SEA;
    public static final int[][] NEIGHBORS = MacroHydro.NEIGHBORS;

    private static final Method M_INLAND_KIND;
    private static final Method M_INLAND_WL;
    private static final Method M_PIECE_MONO;

    static {
        Method mk = null, mw = null, mm = null;
        try {
            mk = MacroHydro.class.getMethod("inlandBasinKind", double.class, double.class);
            mw = MacroHydro.class.getMethod("inlandBasinWaterLevel", double.class, double.class);
        } catch (NoSuchMethodException ignored) {
        }
        try {
            mm = MacroHydro.Piece.class.getDeclaredMethod("monoLevelAt", MacroHydro.State.class, double.class);
            mm.setAccessible(true);
        } catch (NoSuchMethodException ignored) {
        }
        M_INLAND_KIND = mk;
        M_INLAND_WL = mw;
        M_PIECE_MONO = mm;
    }

    public record CellSnapshot(
        int cx, int cz, double h, int dir, double q, double level,
        boolean river, boolean lake, boolean dryLake, boolean wash, boolean exorheicWetLake
    ) {}

    public record PieceSnapshot(
        boolean wash, boolean offshore, int taper,
        double q0, double q1, double q2, double[] jn,
        double l0, double l1, double l2,
        double[] worldX, double[] worldZ, double[] ts
    ) {}

    public record ConfluenceDefect(double wx, double wz, boolean uphill, boolean barbed) {}

    public static CellSnapshot cellSnapshot(int cx, int cz) {
        MacroHydro.State st = MacroHydro.stateForTests();
        double h = MacroHydro.height(st, cx, cz);
        MacroHydro.HCell c = MacroHydro.cell(st, cx, cz);
        boolean exo = c.lake && !c.dryLake && MacroHydro.isExorheicWetLakeCell(st, cx, cz);
        double lv = c.level;
        if (c.lake) {
            lv = c.dryLake ? MacroHydro.fillLevel(st, cx, cz) : MacroHydro.lakeLevelOf(st, cx, cz);
        }
        return new CellSnapshot(cx, cz, h, c.dir, c.q, lv, c.river, c.lake, c.dryLake, c.wash, exo);
    }

    public static List<PieceSnapshot> cellPiecesWorld(int cx, int cz) {
        MacroHydro.State st = MacroHydro.stateForTests();
        MacroHydro.Piece[] pcs = MacroHydro.cellPiecesForTest(st, cx, cz);
        List<PieceSnapshot> out = new ArrayList<>(pcs.length);
        for (MacroHydro.Piece pc : pcs) {
            int n = pc.pl.xs.length;
            double[] wx = new double[n];
            double[] wz = new double[n];
            for (int i = 0; i < n; i++) {
                double[] r = MacroHydro.unwarp(st, pc.pl.xs[i], pc.pl.zs[i]);
                wx[i] = r[0];
                wz[i] = r[1];
            }
            out.add(new PieceSnapshot(
                pc.wash, pc.offshore, pc.taper, pc.q0, pc.q1, pc.q2, pc.jn,
                pc.l0, pc.l1, pc.l2, wx, wz, pc.pl.ts.clone()));
        }
        return out;
    }

    public static List<ConfluenceDefect> auditConfluencesInCell(int cx, int cz) {
        MacroHydro.State st = MacroHydro.stateForTests();
        MacroHydro.Piece[] pcs = MacroHydro.cellPiecesForTest(st, cx, cz);
        List<ConfluenceDefect> out = new ArrayList<>();
        if (pcs.length < 2) return out;
        MacroHydro.Piece mainPc = null;
        double bestQ = -1.0;
        for (MacroHydro.Piece pc : pcs) {
            if (!pc.wash && pc.taper != 4 && pc.taper != 5 && pc.taper != 6 && pc.taper != 2 && pc.q2 > bestQ) {
                bestQ = pc.q2;
                mainPc = pc;
            }
        }
        if (mainPc == null) {
            for (MacroHydro.Piece pc : pcs) {
                if (pc.taper != 4 && pc.taper != 5 && pc.taper != 6 && pc.taper != 2 && pc.q2 > bestQ) {
                    bestQ = pc.q2;
                    mainPc = pc;
                }
            }
        }
        for (MacroHydro.Piece tr : pcs) {
            if (tr.taper != 4 && tr.taper != 5) continue;
            if (tr.offshore || tr.wash || tr.pl.xs.length < 2) continue;
            double[] endW = MacroHydro.unwarp(st, tr.pl.xs[tr.pl.xs.length - 1], tr.pl.zs[tr.pl.zs.length - 1]);
            boolean uphill = Double.isFinite(tr.l0) && Double.isFinite(tr.l2) && tr.l2 > tr.l0 + 0.05;
            boolean barbed = false;
            if (mainPc != null) {
                double ex = tr.pl.xs[tr.pl.xs.length - 1], ez = tr.pl.zs[tr.pl.zs.length - 1];
                double[] cp = closestOnPoly(mainPc.pl, ex, ez);
                if (cp[0] < 3.0) {
                    double mainLv = mainPieceLevelAt(st, mainPc, cp[1]);
                    if (Double.isFinite(tr.l0) && Double.isFinite(mainLv) && mainLv > tr.l0 + 0.05) {
                        uphill = true;
                    }
                    double cdx = ex - tr.pl.xs[0], cdz = ez - tr.pl.zs[0];
                    double clen = Math.hypot(cdx, cdz);
                    if (clen > 4.0) {
                        double[] tan = polyTangent(mainPc.pl, cp[1]);
                        double dot = (cdx * tan[0] + cdz * tan[1]) / clen;
                        if (dot < -0.15) barbed = true;
                    }
                }
            }
            if (uphill || barbed) {
                out.add(new ConfluenceDefect(endW[0], endW[1], uphill, barbed));
            }
        }
        return out;
    }

    private static double[] closestOnPoly(MacroHydro.Poly pl, double wx, double wz) {
        double[] xs = pl.xs, zs = pl.zs;
        int nSeg = xs.length - 1;
        double bestD2 = Double.MAX_VALUE, bestT = 0.0;
        for (int i = 0; i < nSeg; i++) {
            double ax = xs[i], az = zs[i], ex = xs[i + 1] - ax, ez = zs[i + 1] - az;
            double l2 = ex * ex + ez * ez;
            double u = l2 <= 1e-9 ? 0.0 : Math.max(0.0, Math.min(1.0, ((wx - ax) * ex + (wz - az) * ez) * 1.0 / l2));
            double dx = ax + ex * u - wx, dz = az + ez * u - wz;
            double d2 = dx * dx + dz * dz;
            if (d2 < bestD2) {
                bestD2 = d2;
                bestT = pl.ts[i] + (pl.ts[i + 1] - pl.ts[i]) * u;
            }
        }
        return new double[]{Math.sqrt(bestD2), bestT};
    }

    private static double[] polyTangent(MacroHydro.Poly pl, double t) {
        int nSeg = pl.xs.length - 1;
        double f = Math.max(0.0, Math.min(nSeg - 1e-6, t * nSeg));
        int i = Math.min(nSeg - 1, Math.max(0, (int) f));
        int i0 = Math.max(0, i - 1), i1 = Math.min(nSeg, i + 1);
        double tx = pl.xs[i1] - pl.xs[i0], tz = pl.zs[i1] - pl.zs[i0];
        double tl = Math.hypot(tx, tz);
        return tl > 1e-6 ? new double[]{tx / tl, tz / tl} : new double[]{1.0, 0.0};
    }

    private static double mainPieceLevelAt(MacroHydro.State st, MacroHydro.Piece pc, double t) {
        if (M_PIECE_MONO != null) {
            try {
                return (Double) M_PIECE_MONO.invoke(pc, st, t);
            } catch (Throwable ignored) {
            }
        }
        if (Double.isNaN(pc.l0) || Double.isNaN(pc.l1) || Double.isNaN(pc.l2)) {
            return !Double.isNaN(pc.l1) ? pc.l1 : pc.l2;
        }
        double u = pc.fallDrop > 0
            ? 0.25 * t + 0.75 * sstep01((t - (pc.fallT - pc.fallHw)) / (2.0 * pc.fallHw))
            : t;
        double omt = 1.0 - u;
        return omt * omt * pc.l0 + 2.0 * omt * u * pc.l1 + u * u * pc.l2;
    }

    private static double sstep01(double t) {
        double c = Math.max(0.0, Math.min(1.0, t));
        return c * c * (3.0 - 2.0 * c);
    }

    /** Returns {kind, eqLevel}: 0=openOcean/land, 1=subSeaLake, 2=dryDepression, 3=highOverflow. */
    public static double[] inlandBasinAt(double x, double z) {
        if (M_INLAND_KIND != null && M_INLAND_WL != null) {
            try {
                int kind = (Integer) M_INLAND_KIND.invoke(null, x, z);
                double wl = (Double) M_INLAND_WL.invoke(null, x, z);
                return new double[]{kind, wl};
            } catch (Throwable ignored) {
            }
        }
        boolean inSea = MacroHydro.inlandSea(x, z);
        return new double[]{inSea ? 1.0 : 0.0, Double.NaN};
    }

    public static double[] inlandBasinCellAt(int cx, int cz) {
        return MacroHydro.inlandBasinCellForTest(MacroHydro.stateForTests(), cx, cz);
    }

    public static double qAt(PieceSnapshot pc, double t) {
        return MacroHydro.qAt(t, pc.q0, pc.q1, pc.q2, pc.jn);
    }

    public static double maxCrossTiltInCell(int cx, int cz) {
        MacroHydro.State st = MacroHydro.stateForTests();
        MacroHydro.Piece[] pcs = MacroHydro.cellPiecesForTest(st, cx, cz);
        double maxTilt = 0.0;
        for (MacroHydro.Piece pc : pcs) {
            if (pc.wash || pc.offshore || pc.pl.xs.length < 4) continue;
            int idx = pc.pl.xs.length / 2;
            if (pc.fallDrop > 0.0 && Math.abs(pc.pl.ts[idx] - pc.fallT) <= Math.max(0.14, pc.fallHw + 0.08)) {
                idx = pc.fallT >= 0.5
                    ? Math.max(1, pc.pl.xs.length / 4)
                    : Math.min(pc.pl.xs.length - 2, (3 * pc.pl.xs.length) / 4);
                if (Math.abs(pc.pl.ts[idx] - pc.fallT) <= Math.max(0.14, pc.fallHw + 0.08)) continue;
            }
            int i0 = Math.max(0, idx - 1), i1 = Math.min(pc.pl.xs.length - 1, idx + 1);
            double[] r0 = MacroHydro.unwarp(st, pc.pl.xs[i0], pc.pl.zs[i0]);
            double[] r1 = MacroHydro.unwarp(st, pc.pl.xs[i1], pc.pl.zs[i1]);
            double tx = r1[0] - r0[0], tz = r1[1] - r0[1];
            double tl = Math.hypot(tx, tz);
            if (tl < 1e-6) continue;
            double nx = -tz / tl, nz = tx / tl;
            double[] rM = MacroHydro.unwarp(st, pc.pl.xs[idx], pc.pl.zs[idx]);
            double[] prof = MacroHydro.channelProfile(rM[0], rM[1]);
            if (prof == null || prof[4] > 0.5) continue;
            double off = Math.min(8.0, Math.max(1.5, prof[1] * 0.65));
            double wlL = MacroHydro.waterLevel(rM[0] + nx * off, rM[1] + nz * off);
            double wlR = MacroHydro.waterLevel(rM[0] - nx * off, rM[1] - nz * off);
            if (!Double.isNaN(wlL) && !Double.isNaN(wlR)) {
                maxTilt = Math.max(maxTilt, Math.abs(wlL - wlR));
            }
        }
        return maxTilt;
    }

    public static double cellCenter(int c) {
        return MacroHydro.cellCenter(c);
    }
}
