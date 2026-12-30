package com.wegener.erosion;

import java.util.List;

/**
 * Offline diagnostic & map-rendering bridge into package-private {@link Creeks} state.
 */
public final class ErosionPreviewBridge {
    private ErosionPreviewBridge() {}

    public static List<double[][]> creekPolylinesInCell(int cx, int cz) {
        return Creeks.polylines(cx, cz);
    }

    public static double creekWater(double x, double z) {
        return Creeks.water(x, z);
    }

    public static double creekSignedEdgeDist(double x, double z) {
        return Creeks.signedEdgeDistance(x, z);
    }

    public static int countUphillStepsInCell(int cx, int cz, List<double[]> uphillSpotsOut) {
        int bad = 0;
        for (double[][] poly : Creeks.polylines(cx, cz)) {
            double[] xs = poly[0], zs = poly[1];
            double prevLv = Double.NaN;
            for (int i = 0; i < xs.length; i++) {
                double wl = Creeks.water(xs[i], zs[i]);
                if (!Double.isNaN(wl)) {
                    if (!Double.isNaN(prevLv) && wl > prevLv + 0.05) {
                        bad++;
                        if (uphillSpotsOut != null) {
                            uphillSpotsOut.add(new double[]{xs[i], zs[i]});
                        }
                    }
                    prevLv = wl;
                }
            }
        }
        return bad;
    }

    public static List<double[]> pondDetailsInCell(int gx, int gz) {
        return Ponds.listDetails(gx, gz);
    }

    public static double pondBudykoSurplusRatio(double cx, double cz, double r) {
        return Ponds.budykoSurplusRatio(cx, cz, r);
    }
}
