// 0052 定位探针：刀切跳变对两侧的构造语境（kind/faultDist/base），按带型聚合
// 用法: jshell --class-path build/classes/java/main tools/knife_locate.jsh
import com.wegener.terrain.macro.MacroTerrain;

long[] SEEDS = {2115L, 42L, -777L, 31L};   // 刀切最多的 4 个种子
int N = 400; double STEP = 125.0, ORG = -25000.0;
var byKind = new java.util.TreeMap<Integer, int[]>();

for (long SEED : SEEDS) {
    MacroTerrain.bindSeed(SEED);
    double[][] h = new double[N][N];
    for (int j = 0; j < N; j++) for (int i = 0; i < N; i++)
        h[j][i] = MacroTerrain.height(ORG + i * STEP, ORG + j * STEP);
    for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) {
        double a = h[j][i];
        for (int[] d : new int[][]{{0,1},{1,0}}) {
            int jj = j + d[1], ii = i + d[0];
            if (jj >= N || ii >= N) continue;
            double b = h[jj][ii];
            if (!((a >= 150 && b < 0) || (b >= 150 && a < 0)) || Math.abs(a - b) < 180) continue;
            // 陆侧格
            int lj = a >= 150 ? j : jj, li = a >= 150 ? i : ii;
            int sj = a < 0 ? j : jj, si = a < 0 ? i : ii;
            double lx = ORG + li * STEP, lz = ORG + lj * STEP;
            double sx = ORG + si * STEP, sz = ORG + sj * STEP;
            double lbase = MacroTerrain.baseValue(lx, lz);
            double sbase = MacroTerrain.baseValue(sx, sz);
            int lk = MacroTerrain.plateKind(lx, lz), sk = MacroTerrain.plateKind(sx, sz);
            double lfd = MacroTerrain.faultDist(lx, lz), sfd = MacroTerrain.faultDist(sx, sz);
            int[] agg = byKind.computeIfAbsent(lk * 10 + Math.max(-1, Math.min(4, sk)), k -> new int[3]);
            agg[0]++; agg[1] += (int) lbase; agg[2] += (int) sbase;
        }
    }
}
System.out.println("陆侧kind*10+海侧kind → 对数 | 陆侧基面均值 | 海侧基面均值");
for (var e : byKind.entrySet())
    System.out.printf("  %2d → %d 对 | 陆基 %.0f | 海基 %.0f%n",
        e.getKey(), e.getValue()[0], e.getValue()[1] / (double) e.getValue()[0], e.getValue()[2] / (double) e.getValue()[0]);
/exit
