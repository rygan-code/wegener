package com.wegener.erosion;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 侵蚀/水文测试探针：供回归单测从包内读取 {@link Ponds} 与 {@link Creeks} 拓扑状态，验证零非汇入小溪穿湖与大喀斯特溶蚀湖承接来溪不变量。
 */
public final class ErosionTestProbe {
    private ErosionTestProbe() {}

    /**
     * 统计指定世界坐标窗口内“既不从该湖出流、也不在该湖结束却穿越湖内 {@code rho < 1.0}”的非汇入溪—湖配对数量。
     */
    public static int countNonJoiningCreekPondCrossings(double minX, double minZ, double maxX, double maxZ,
                                                         List<String> diagnostics) {
        int pgx0 = Math.floorDiv((int) Math.floor(minX), Ponds.CELL) - 1;
        int pgx1 = Math.floorDiv((int) Math.floor(maxX), Ponds.CELL) + 1;
        int pgz0 = Math.floorDiv((int) Math.floor(minZ), Ponds.CELL) - 1;
        int pgz1 = Math.floorDiv((int) Math.floor(maxZ), Ponds.CELL) + 1;
        List<Ponds.Pond> ponds = new ArrayList<>();
        for (int gz = pgz0; gz <= pgz1; gz++) {
            for (int gx = pgx0; gx <= pgx1; gx++) {
                for (double[] row : Ponds.list(gx, gz)) {
                    double px = row[0], pz = row[1];
                    if (px < minX || px > maxX || pz < minZ || pz > maxZ) continue;
                    Ponds.Pond p = Ponds.at(px, pz);
                    if (p != null) ponds.add(p);
                }
            }
        }
        if (ponds.isEmpty()) return 0;

        int ccx0 = Math.floorDiv((int) Math.floor(minX - 64.0), Creeks.CELL) - 2;
        int ccx1 = Math.floorDiv((int) Math.floor(maxX + 64.0), Creeks.CELL) + 2;
        int ccz0 = Math.floorDiv((int) Math.floor(minZ - 64.0), Creeks.CELL) - 2;
        int ccz1 = Math.floorDiv((int) Math.floor(maxZ + 64.0), Creeks.CELL) + 2;
        List<Creeks.Creek> creeks = new ArrayList<>();
        for (int cz = ccz0; cz <= ccz1; cz++) {
            for (int cx = ccx0; cx <= ccx1; cx++) {
                for (Creeks.Creek c : Creeks.creeksOf(cx, cz)) {
                    if (c.maxX < minX - 64.0 || c.minX > maxX + 64.0
                            || c.maxZ < minZ - 64.0 || c.minZ > maxZ + 64.0) continue;
                    creeks.add(c);
                }
            }
        }
        if (creeks.isEmpty()) return 0;

        int violations = 0;
        for (Ponds.Pond p : ponds) {
            double pad = Ponds.reach(p.rawQ) + 4.0;
            for (Creeks.Creek c : creeks) {
                if (c.maxX < p.cx - pad || c.minX > p.cx + pad
                        || c.maxZ < p.cz - pad || c.minZ > p.cz + pad) continue;
                int last = c.xs.length - 1;
                boolean startsIn = c.fromLake && p.rho(c.xs[0], c.zs[0]) < 1.05;
                boolean endsIn = c.into == null && p.rho(c.xs[last], c.zs[last]) < 1.05;
                boolean sawOut = false;
                boolean sawIn = false;
                boolean sawOutAfterIn = false;
                boolean sawInAfterOut = false;
                double minRho = Double.POSITIVE_INFINITY;
                for (int k = 0; k + 1 < c.sx.length; k++) {
                    double ax = c.sx[k], az = c.sz[k], bx = c.sx[k + 1], bz = c.sz[k + 1];
                    if (Math.max(ax, bx) < p.cx - pad || Math.min(ax, bx) > p.cx + pad
                            || Math.max(az, bz) < p.cz - pad || Math.min(az, bz) > p.cz + pad) {
                        if (sawIn) sawOutAfterIn = true;
                        sawOut = true;
                        continue;
                    }
                    double segL = Math.hypot(bx - ax, bz - az);
                    int steps = Math.max(1, (int) Math.ceil(segL / 2.0));
                    for (int s = (k == 0 ? 0 : 1); s <= steps; s++) {
                        double t = s / (double) steps;
                        double px = ax + (bx - ax) * t;
                        double pz = az + (bz - az) * t;
                        double rho = p.rho(px, pz);
                        if (rho < minRho) minRho = rho;
                        if (rho < 1.0) {
                            sawIn = true;
                            if (sawOut) sawInAfterOut = true;
                        } else if (rho > 1.05) {
                            sawOut = true;
                            if (sawIn) sawOutAfterIn = true;
                        }
                    }
                }
                if (minRho >= 1.0) continue;
                boolean legal = (startsIn && endsIn)
                    || (startsIn && !sawInAfterOut)
                    || (endsIn && !sawOutAfterIn);
                if (!legal) {
                    violations++;
                    if (diagnostics != null) {
                        diagnostics.add(String.format(Locale.ROOT,
                            "Pond(%.1f,%.1f r=%.2f gen=%d out=%.0f) <-> Creek(%d,%d#%d fromLake=%s into=%s) startsIn=%s endsIn=%s minRho=%.3f",
                            p.cx, p.cz, p.r, p.genesis, p.rawQ[Ponds.I_OUT],
                            c.cellX, c.cellZ, c.idx, c.fromLake, c.into != null,
                            startsIn, endsIn, minRho));
                    }
                }
            }
        }
        return violations;
    }

    /**
     * 校验给定坐标处是否存在大型喀斯特湖，以及来溪在其上的拓扑关系（{@code ENDS_INSIDE} / {@code PASSES_THROUGH} / {@code NO_INFLOW}）。
     */
    public static String verifyKarstPondInflow(double cx, double cz) {
        Ponds.Pond p = Ponds.at(cx, cz);
        if (p == null) return "NO_POND";
        if (p.genesis != Ponds.GEN_KARST || p.r < Ponds.CHAIN_R_MIN) return "NOT_LARGE_KARST";
        int c0x = Math.floorDiv((int) Math.floor(p.cx), Creeks.CELL);
        int c0z = Math.floorDiv((int) Math.floor(p.cz), Creeks.CELL);
        double pad = Ponds.reach(p.rawQ) + 4.0;
        boolean hasEnding = false;
        boolean hasPassThrough = false;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (Creeks.Creek c : Creeks.creeksOf(c0x + dx, c0z + dz)) {
                    if (c.maxX < p.cx - pad || c.minX > p.cx + pad
                            || c.maxZ < p.cz - pad || c.minZ > p.cz + pad) continue;
                    int last = c.xs.length - 1;
                    boolean startsIn = c.fromLake && p.rho(c.xs[0], c.zs[0]) < 1.05;
                    boolean endsIn = c.into == null && p.rho(c.xs[last], c.zs[last]) < 1.05;
                    double minRho = Double.POSITIVE_INFINITY;
                    boolean sawOutAfterIn = false, sawIn = false;
                    for (int k = 0; k + 1 < c.sx.length; k++) {
                        double ax = c.sx[k], az = c.sz[k], bx = c.sx[k + 1], bz = c.sz[k + 1];
                        double segL = Math.hypot(bx - ax, bz - az);
                        int steps = Math.max(1, (int) Math.ceil(segL / 2.0));
                        for (int s = (k == 0 ? 0 : 1); s <= steps; s++) {
                            double t = s / (double) steps;
                            double rho = p.rho(ax + (bx - ax) * t, az + (bz - az) * t);
                            if (rho < minRho) minRho = rho;
                            if (rho < 1.0) sawIn = true;
                            else if (rho > 1.05 && sawIn) sawOutAfterIn = true;
                        }
                    }
                    if (endsIn && !sawOutAfterIn) hasEnding = true;
                    else if (minRho < 1.0 && !startsIn) hasPassThrough = true;
                }
            }
        }
        if (hasPassThrough) return "PASSES_THROUGH";
        return hasEnding ? "ENDS_INSIDE" : "NO_INFLOW";
    }

    /** 返回 SaltPlayas.carve(x, z, baseFinal(x, z)) - baseFinal(x, z)，用于检验纯向上加积不变式 (>= 0)。 */
    public static double saltPlayaCarveDelta(double x, double z) {
        double base = MacroErosion.baseFinal(x, z);
        return SaltPlayas.carve(x, z, base) - base;
    }
}
