// W1 盆地结构河网指标（决策0063g：大尺度单向倾斜盆地——前后对比口径固化，D5）
// 用法: jshell --class-path build/classes/java/main tools/basin_stats.jsh（窗口半格数改下方 R）
// 指标（赤道窗口 ±R 格，512 格水网）：
//   平行率  = 垂直邻域(1-2格, 两侧)存在同向河格的河格 / 河格数（并排不汇流）
//   汇流率  = 有≥2条河格流入的河格 / 河格数（真汇流点）
//   最长干流 = 连续河格 D8 链长×512（窗口内）＋断因统计（海/湖/非河格间隙）
//   河格密度 = 河格 / 陆格；盆覆盖 = 陆面 basinMix>0.4 占比；对齐 = 河向主方向份额
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;

long[] SEEDS = {2115L, 7L, 42L, -1L, 12345L};
int R = 34;   // ±34 格 = ±17408（0063g：固定赤道窗口遇多种子布局运气——加宽以含整大陆）
int[][] NB = {{1,0},{1,1},{0,1},{-1,1},{-1,0},{-1,-1},{0,-1},{1,-1}};
double pSum = 0, cSum = 0, dSum = 0, covSum = 0, alignSum = 0; long trunkMaxAll = 0;
for (long SEED : SEEDS) {
    MacroTerrain.bindSeed(SEED);
    MacroClimate.bindSeed(SEED);
    MacroHydro.bindSeed(SEED);
    int n = 2 * R + 1;
    int[] dir = new int[n * n];
    boolean[] river = new boolean[n * n];
    boolean[] lake = new boolean[n * n];
    double[] lvl = new double[n * n];
    int landCells = 0, riverCells = 0, covCells = 0, probeCells = 0;
    int[] dirHist = new int[8];
    for (int cz = -R; cz <= R; cz++) {
        for (int cx = -R; cx <= R; cx++) {
            double[] c = MacroHydro.cellInfo(cx * 512 + 256, cz * 512 + 256);
            int i = (cz + R) * n + (cx + R);
            dir[i] = (int) c[0];
            river[i] = c[3] > 0.5;
            lake[i] = c[4] > 0.5;
            lvl[i] = Double.isNaN(c[2]) ? -999 : c[2];
            if (c[0] == -1) continue;
            if (!lake[i]) landCells++;
            if (river[i]) { riverCells++; if (dir[i] >= 0) dirHist[dir[i]]++; }
            if (((cx + R) % 4 == 0) && ((cz + R) % 4 == 0) && !lake[i] && c[0] != -1) {
                double[] b = MacroTerrain.lastBasin(cx * 512 + 256, cz * 512 + 256);
                probeCells++;
                if (b[0] > 0.4) covCells++;
            }
        }
    }
    int parallel = 0, confluence = 0;
    long trunkMax = 0;
    int endSea = 0, endLake = 0, endGap = 0, endWin = 0;
    for (int cz = -R; cz <= R; cz++) {
        for (int cx = -R; cx <= R; cx++) {
            int i = (cz + R) * n + (cx + R);
            if (!river[i] || dir[i] < 0) continue;
            int d = dir[i];
            boolean par = false;
            for (int p : new int[]{(d + 2) % 8, (d + 6) % 8}) {
                for (int k = 1; k <= 2 && !par; k++) {
                    int px = cx + NB[p][0] * k, pz = cz + NB[p][1] * k;
                    if (px < -R || px > R || pz < -R || pz > R) continue;
                    int j = (pz + R) * n + (px + R);
                    if (river[j] && dir[j] == d) par = true;
                }
            }
            if (par) parallel++;
            int inflow = 0;
            for (int u = 0; u < 8; u++) {
                int ux = cx + NB[u][0], uz = cz + NB[u][1];
                if (ux < -R || ux > R || uz < -R || uz > R) continue;
                int j = (uz + R) * n + (ux + R);
                if (river[j] && dir[j] >= 0
                    && ux + NB[dir[j]][0] == cx && uz + NB[dir[j]][1] == cz) inflow++;
            }
            if (inflow >= 2) confluence++;
            long len = 0;
            int tx = cx, tz = cz;
            while (len <= 10000) {   // 干流链；0063h 穿流湖：遇湖 BFS 找同湖出流口跳过湖体
                int j = (tz + R) * n + (tx + R);
                if (river[j] && dir[j] >= 0) {
                    len++;
                    int nx = tx + NB[dir[j]][0], nz = tz + NB[dir[j]][1];
                    if (nx < -R || nx > R || nz < -R || nz > R) break;
                    int nj = (nz + R) * n + (nx + R);
                    if (!river[nj] && !lake[nj]) {
                        double[] nc = MacroHydro.cellInfo(nx * 512 + 256, nz * 512 + 256);
                        if (nc[0] == -1) endSea++; else if (nc[4] > 0.5) endLake++; else endGap++;
                    }
                    tx = nx; tz = nz;
                    continue;
                }
                if (lake[j] && dir[j] < 0) {
                    // 0063h 穿流湖：BFS 同湖找受水格（非湖、有下游 dir 的陆格——flow() 在那里并入湖泄流）
                    var que = new java.util.ArrayDeque<Integer>();
                    var seenL = new java.util.HashSet<Integer>();
                    que.add(j); seenL.add(j);
                    int[] out = null;
                    while (!que.isEmpty() && out == null && seenL.size() < 3000) {
                        int cur = que.poll();
                        int ox2 = cur % n - R, oz2 = cur / n - R;
                        for (int u = 0; u < 8; u++) {
                            int px = ox2 + NB[u][0], pz = oz2 + NB[u][1];
                            if (px < -R || px > R || pz < -R || pz > R) continue;
                            int pj = (pz + R) * n + (px + R);
                            if (lake[pj]) {
                                if (seenL.contains(pj) || Math.abs(lvl[pj] - lvl[j]) >= 0.01) continue;
                                seenL.add(pj); que.add(pj);
                            } else if (dir[pj] >= 0 && lvl[pj] < lvl[j]) {
                                // 受水格（低于湖面的岸侧陆格）；其流向不得指回同湖（伪受水格=自吞环）
                                int tq = (pz + R) * n + (px + R) + 0;
                                int dx2 = NB[dir[pj]][0], dz2 = NB[dir[pj]][1];
                                int rx = px + dx2, rz = pz + dz2;
                                if (rx < -R || rx > R || rz < -R || rz > R) continue;
                                int rj = (rz + R) * n + (rx + R);
                                if (lake[rj] && Math.abs(lvl[rj] - lvl[j]) < 0.01) continue;
                                out = new int[]{px, pz};
                            }
                        }
                    }
                    if (out == null) { endLake++; break; }   // 内流湖（无受水格）
                    len++;   // 湖体穿越计 1 格（近似）
                    tx = out[0]; tz = out[1];
                    continue;
                }
                break;
            }
            trunkMax = Math.max(trunkMax, len * 512);
        }
    }
    int topDir = 0;
    for (int k = 1; k < 8; k++) if (dirHist[k] > dirHist[topDir]) topDir = k;
    int dirTotal = 0; for (int v : dirHist) dirTotal += v;
    System.out.printf("seed=%d: 平行 %.1f%% | 汇流 %.1f%% | 干流 %d | 密度 %.1f%% | 盆覆盖 %.1f%% | 对齐 %.1f%%%n",
        SEED, 100.0 * parallel / riverCells, 100.0 * confluence / riverCells,
        trunkMax, 100.0 * riverCells / landCells,
        100.0 * covCells / Math.max(1, probeCells), 100.0 * dirHist[topDir] / Math.max(1, dirTotal));
    System.out.printf("    干流断因: 海 %d | 湖 %d | 非河格间隙 %d%n", endSea, endLake, endGap);
    pSum += 100.0 * parallel / riverCells;
    cSum += 100.0 * confluence / riverCells;
    trunkMaxAll = Math.max(trunkMaxAll, trunkMax);
    dSum += 100.0 * riverCells / landCells;
    covSum += 100.0 * covCells / Math.max(1, probeCells);
    alignSum += 100.0 * dirHist[topDir] / Math.max(1, dirTotal);
}
System.out.printf("== 均值：平行 %.1f%% | 汇流 %.1f%% | 密度 %.1f%% | 盆覆盖 %.1f%% | 对齐 %.1f%% | 全局最长干流 %d ==%n",
    pSum / SEEDS.length, cSum / SEEDS.length, dSum / SEEDS.length, covSum / SEEDS.length,
    alignSum / SEEDS.length, trunkMaxAll);
/exit
