import com.wegener.terrain.macro.MacroTerrain;
MacroTerrain.bindSeed(2115L);
// 坡度统计：地形是否真的有连续起伏
int N = 400; double STEP = 20.0, ORG = -4000.0;
double[][] h = new double[N][N];
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++)
    h[j][i] = MacroTerrain.height(ORG + i * STEP, ORG + j * STEP);

double sumGrad = 0; double maxGrad = 0; int flat = 0, steep = 0, total = 0;
for (int j = 1; j < N - 1; j++) for (int i = 1; i < N - 1; i++) {
    double gx = (h[j][i+1] - h[j][i-1]) / (2 * STEP);
    double gz = (h[j+1][i] - h[j-1][i]) / (2 * STEP);
    double grad = Math.sqrt(gx * gx + gz * gz);
    sumGrad += grad; maxGrad = Math.max(maxGrad, grad);
    total++;
    if (grad < 0.02) flat++;       // 每格变化<0.02=近水平
    if (grad > 0.5) steep++;        // 每格变化>0.5=陡崖
}
System.out.printf("坡度：均值 %.3f | 最大 %.2f | 平坦(<0.02) %d%% | 陡崖(>0.5) %d%%%n",
    sumGrad / total, maxGrad, flat * 100 / total, steep * 100 / total);
System.out.println("（参照：丘陵 0.1-0.3，山脊 0.5-1.0，平原 <0.05）");

// 高程直方图（10格间隔）
int[] hist = new int[20];
for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) {
    int idx = Math.max(0, Math.min(19, (int)((h[j][i] + 100) / 40)));
    hist[idx]++;
}
System.out.println("高程直方图（-100..700，每40格一段）：");
for (int i = 0; i < 20; i++) {
    if (hist[i] > total / 200) {
        int bars = hist[i] * 50 / total;
        System.out.printf("  %4d..%4d: %s (%.1f%%)%n", i * 40 - 100, i * 40 - 60, "#".repeat(Math.max(1, bars)), hist[i] * 100.0 / total);
    }
}
/exit
