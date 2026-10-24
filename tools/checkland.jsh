import com.wegener.terrain.macro.MacroTerrain;
MacroTerrain.bindSeed(2115L);
// 快速统计 40000² 的海陆比
int land = 0, total = 0;
for (int j = -20000; j < 20000; j += 400) {
    for (int i = -20000; i < 20000; i += 400) {
        double h = MacroTerrain.height(i, j);
        total++;
        if (h >= 63) land++;
    }
}
System.out.printf("40000² 窗口: 陆地 %d/%d = %.1f%%%n", land, total, land * 100.0 / total);
// 抽几个点看看
double[][] pts = {{0,0}, {5000,5000}, {-5000,-5000}, {10000,10000}, {-10000,5000}};
for (double[] p : pts) {
    System.out.printf("  (%.0f,%.0f): h=%.1f %s%n", p[0], p[1], MacroTerrain.height(p[0], p[1]),
        MacroTerrain.height(p[0], p[1]) >= 63 ? "陆" : "海");
}
/exit
