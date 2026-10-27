// 0065 W5 性能剖面：离线分项计时（冷/热），口径=每区块实际查询负载
//   密度列 256× MacroErosion.finalHeight（4 格量化的列缓存吸收 y 重复）
//   群系   1536× MacroClimate.classify（4×4×96 四分格；每次含 waterLevel）
//   灌水   256× MacroHydro.waterLevel（buildSurface）
// 用法: jshell --class-path build/classes/java/main tools/perf_profile.jsh
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.erosion.MacroErosion;

long SEED = 2115L;
int CHUNKS = 16;   // 4×4 区块
int[][] PHASES = {{0, 1}, {1, 0}};   // 先密度→群系→灌水；再测纯热（二次）
for (int round = 0; round < 2; round++) {
    MacroTerrain.bindSeed(SEED); MacroClimate.bindSeed(SEED); MacroHydro.bindSeed(SEED); MacroErosion.bindSeed(SEED);
    long tD = 0, tB = 0, tW = 0;
    long t0;
    for (int cz = 0; cz < 4; cz++) for (int cx = 0; cx < 4; cx++) {
        int bx = -1024 + cx * 16, bz = -1024 + cz * 16;   // 含湖/河/扇的窗口（冷=全新求解）
        // 密度列（含 8 个 y 采样×列——列缓存吸收）
        t0 = System.nanoTime();
        for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++)
            for (int y = 0; y < 8; y++) MacroErosion.finalHeight(bx + lx, bz + lz);
        tD += System.nanoTime() - t0;
        // 群系（1536 四分格）
        t0 = System.nanoTime();
        for (int qy = 0; qy < 96; qy += 8) for (int qz = 0; qz < 4; qz++) for (int qx = 0; qx < 4; qx++)
            MacroClimate.classify((bx + qx * 4) * 1.0, (bz + qz * 4) * 1.0);
        tB += System.nanoTime() - t0;
        // 灌水
        t0 = System.nanoTime();
        for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++)
            MacroHydro.waterLevel(bx + lx + 0.5, bz + lz + 0.5);
        tW += System.nanoTime() - t0;
    }
    System.out.printf("%s: 密度 %.2f ms/chunk | 群系 %.2f | 灌水 %.2f | 合计 %.2f（%d 区块）%n",
        round == 0 ? "冷" : "热", tD / 1e6 / CHUNKS, tB / 1e6 / CHUNKS, tW / 1e6 / CHUNKS,
        (tD + tB + tW) / 1e6 / CHUNKS, CHUNKS);
    // 缓存规模
    System.out.println("  水文缓存: " + MacroHydro.shoreInfo()[0] + " 细格 / 链走 " + (long) MacroHydro.shoreInfo()[1]);
}
/exit
