// 0052 D5 证据探针 v4：刀切跳变 + 断崖接触 + 陆地占比（多种子）
// 刀切跳变（用户批评的断崖本身）：相邻采样对(125格)中，一侧山地(≥150)、一侧深洋(<0)、|Δh|≥180 的对数
// 断崖接触(v1，与 0051 基线可比)：山地(>200) 375 格内邻海(<0) 的栅格数
// 用法: jshell --class-path build/classes/java/main tools/margin_probe.jsh
import com.wegener.terrain.macro.MacroTerrain;

long[] SEEDS = {2115L, 7L, 42L, -1L, 12345L, 999L, -777L, 31L};
int N = 400; double STEP = 125.0, ORG = -25000.0;
double knifeSum = 0, cliffSum = 0, landSum = 0;
for (long SEED : SEEDS) {
    MacroTerrain.bindSeed(SEED);
    double[][] h = new double[N][N];
    for (int j = 0; j < N; j++) for (int i = 0; i < N; i++)
        h[j][i] = MacroTerrain.height(ORG + i * STEP, ORG + j * STEP);
    // 刀切跳变：相邻对（右/下）
    int knife = 0;
    for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) {
        double a = h[j][i];
        if (i + 1 < N) { double b = h[j][i+1];
            if ((a >= 150 && b < 0 || b >= 150 && a < 0) && Math.abs(a - b) >= 180) knife++; }
        if (j + 1 < N) { double b = h[j+1][i];
            if ((a >= 150 && b < 0 || b >= 150 && a < 0) && Math.abs(a - b) >= 180) knife++; }
    }
    // 断崖接触 v1
    int cliff = 0;
    for (int j = 1; j < N - 1; j++) for (int i = 1; i < N - 1; i++) {
        if (h[j][i] > 200) {
            for (int[] d : new int[][]{{0,3},{3,0},{0,-3},{-3,0},{2,2},{-2,-2},{2,-2},{-2,2}}) {
                int jj = j + d[1], ii = i + d[0];
                if (jj >= 0 && jj < N && ii >= 0 && ii < N && h[jj][ii] < 0) { cliff++; break; }
            }
        }
    }
    double land = 0; for (double[] r : h) for (double v : r) if (v >= 63) land++;
    System.out.printf("seed=%d: 刀切跳变 %d | 断崖接触 %d | 陆地 %.1f%%%n",
        SEED, knife, cliff, land / (N * N) * 100);
    knifeSum += knife; cliffSum += cliff; landSum += land / (N * N) * 100;
}
int S = SEEDS.length;
System.out.printf("== 均值: 刀切跳变 %.0f | 断崖接触 %.0f | 陆地 %.1f%% ==%n",
    knifeSum / S, cliffSum / S, landSum / S);
/exit
