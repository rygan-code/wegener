// D5 阈值标定探针（0052）：多种子陆地占比（快扫 N=320）
// 用法: jshell --class-path build/classes/java/main tools/land_probe.jsh
import com.wegener.terrain.macro.MacroTerrain;

long[] SEEDS = {2115L, 7L, 42L, -1L, 12345L, 999L, -777L, 31L};
int N = 320; double STEP = 156.25, ORG = -25000.0;
double landSum = 0;
for (long SEED : SEEDS) {
    MacroTerrain.bindSeed(SEED);
    int c = 0;
    for (int j = 0; j < N; j++) for (int i = 0; i < N; i++)
        if (MacroTerrain.height(ORG + i * STEP, ORG + j * STEP) >= 63.0) c++;
    double land = c * 100.0 / (N * N);
    landSum += land;
    System.out.printf("seed=%d: %.1f%%%n", SEED, land);
}
System.out.printf("== 均值 %.1f%% ==%n", landSum / SEEDS.length);
/exit
