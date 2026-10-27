// 0064 材料账本（D5 口径）：挖方/填方/沉积特征存在率 标定与审计
// 用法: jshell --class-path build/classes/java/main tools/matledger.jsh
//   V_cut  = Σ max(0, h1−h3)（河槽+湖盆挖方）
//   V_dep  = Σ max(0, h4−h3)（沉积填方：扇+三角洲+talus）
//   V_dep_zone = 沉积区（检出扇顶/河口半径内）的填方；V_talus = 区外（坡面近似项）
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.erosion.MacroErosion;

long[] SEEDS = {2115L, 7L, 42L, -1L, 12345L};
int R = 8192, ST = 16;   // ±8192 窗，16 格采样
int[][] NB8 = {{1,0},{1,1},{0,1},{-1,1},{-1,0},{-1,-1},{0,-1},{1,-1}};
double FAN_STEEP = 12.0, FAN_R0 = 120.0, FAN_RQ = 30.0, DELTA_R0 = 80.0, DELTA_RQ = 25.0;

for (long SEED : SEEDS) {
    MacroTerrain.bindSeed(SEED); MacroClimate.bindSeed(SEED); MacroHydro.bindSeed(SEED); MacroErosion.bindSeed(SEED);
    // 检出扇顶/河口（格级）→ 沉积区掩码（粗格半径）
    var apexes = new java.util.HashSet<Long>();
    var mouths = new java.util.HashSet<Long>();
    int n = 2 * (R / 512) + 1;
    for (int cz = -R / 512; cz <= R / 512; cz++) for (int cx = -R / 512; cx <= R / 512; cx++) {
        double[] c = MacroHydro.cellInfo(cx * 512 + 256, cz * 512 + 256);
        if (c[3] < 0.5 || c[0] < 0 || Double.isNaN(c[2])) continue;
        int nx = cx + NB8[(int) c[0]][0], nz = cz + NB8[(int) c[0]][1];
        double[] dn = MacroHydro.cellInfo(nx * 512 + 256, nz * 512 + 256);
        if (dn[4] > 0.5 && dn[5] < 0.5 && !Double.isNaN(dn[2])) { mouths.add(((long) cz << 32) ^ (cx & 0xFFFFFFFFL)); continue; }
        if (dn[0] == -1) continue;
        double lvlN = dn[3] > 0.5 && !Double.isNaN(dn[2]) ? dn[2] : Double.NaN;
        double dUp = Double.NaN;
        for (int u = 0; u < 8; u++) {
            double[] up = MacroHydro.cellInfo((cx + NB8[u][0]) * 512 + 256, (cz + NB8[u][1]) * 512 + 256);
            if (up[3] > 0.5 && up[0] >= 0 && (cx + NB8[u][0]) + NB8[(int) up[0]][0] == cx
                && (cz + NB8[u][1]) + NB8[(int) up[0]][1] == cz && !Double.isNaN(up[2])) { dUp = up[2] - c[2]; break; }
        }
        if (Double.isNaN(lvlN) || Double.isNaN(dUp) || dUp < FAN_STEEP) continue;
        double dDown = c[2] - lvlN;
        if (dDown > Math.max(2.0, dUp / 5.0) || dDown < -1.0) continue;
        apexes.add(((long) cz << 32) ^ (cx & 0xFFFFFFFFL));
    }
    double vCut = 0, vDep = 0, vZone = 0, vTalus = 0;
    long cutN = 0, depN = 0;
    for (int z = -R; z < R; z += ST) for (int x = -R; x < R; x += ST) {
        double h1 = MacroTerrain.height(x + 0.5, z + 0.5);
        double h3 = MacroHydro.finalHeight(x + 0.5, z + 0.5);
        double h4 = MacroErosion.finalHeight(x + 0.5, z + 0.5);
        double cut = Math.max(0, h1 - h3), fill = Math.max(0, h4 - h3);
        vCut += cut; vDep += fill; if (cut > 0.5) cutN++; if (fill > 0.5) depN++;
        boolean inZone = false;
        for (int dz = -1; dz <= 1 && !inZone; dz++) for (int dx = -1; dx <= 1 && !inZone; dx++) {
            int cx = (int) Math.floor((x + 0.5) / 512.0) + dx, cz = (int) Math.floor((z + 0.5) / 512.0) + dz;
            long k = ((long) cz << 32) ^ (cx & 0xFFFFFFFFL);
            if (apexes.contains(k)) inZone = Math.hypot(x - (cx * 512 + 256), z - (cz * 512 + 256)) <= FAN_R0 + FAN_RQ * 8;
            else if (mouths.contains(k)) inZone = Math.hypot(x - (cx * 512 + 256), z - (cz * 512 + 256)) <= DELTA_R0 + DELTA_RQ * 8;
        }
        if (inZone) vZone += fill; else vTalus += fill;
    }
    double area = ST * ST;
    System.out.printf("seed %d: 挖方 %.2e 沉积区填方 %.2e 坡面近似项(talus) %.2e 总填方/挖方=%.2f 扇顶=%d 河口=%d%n",
        SEED, vCut * area, vZone * area, vTalus * area, vDep / Math.max(1, vCut), apexes.size(), mouths.size());
}
/exit
