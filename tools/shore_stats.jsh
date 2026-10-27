// 0063l 湖岸形态指标（D5 口径固化）：湖-出流口接触率 + 湖岸轴对齐率
// 用法: jshell --class-path build/classes/java/main tools/shore_stats.jsh
// 只用稳定公开 API（waterLevel/cellInfo）——改码前后同口径 A/B。
//   出流口接触率 = 存在「湖格水像素 ∔8邻 出流口水像素（outlet 旗格、有水）」的湖 / 采样湖数
//            （0063j 四修仍 0% 的症状即此——入流河经流域格天然贴湖，不算；>0 为治，比例看量级）
//   对齐率 = 湖水像素(含岸带延伸、除河道)中，局部 ±24 格岸线恰好轴向平直的 / 岸像素
//            （512 整格裁剪的直角岸在此聚集；基线=等高线自然岸 ~3-5%）
//   带内像素 = 湖 bbox+1 环内 wl!=NaN 且非湖格（岸带延伸+河道混布，只作辅助计数）
import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;

long[] SEEDS = {2115L, 7L, 42L, -1L, 12345L};
int R = 17;                 // ±17 格 = ±8704 粗格扫描窗
int STEP = 8;               // 采样步长（与 0063h 导出器水文通道同档）
int[][] NB = {{1,0},{1,1},{0,1},{-1,1},{-1,0},{-1,-1},{0,-1},{1,-1}};

boolean isWater(int[][] kind, int j, int i) { return kind[j][i] == 1; }
// 出流侧河格：本格 dir 指向的下游格不是湖（指向湖=入流河）；dir<0（自身是终点）也算出流侧
boolean isOutflowSide(double gx, double gz, double[] ci) {
    int d = (int) ci[0];
    if (d < 0) return true;
    int tx = (int) Math.floor((gx + NB[d][0] * 512) / 512), tz = (int) Math.floor((gz + NB[d][1] * 512) / 512);
    double[] tc = MacroHydro.cellInfo(tx * 512 + 256, tz * 512 + 256);
    return tc[4] < 0.5;
}
boolean isDry(int[][] kind, int j, int i) { return kind[j][i] != 1; }
boolean isDryN(int[][] kind, int j, int i, int dx, int dz, int w, int h) {
    int ni = i + dx, nj = j + dz;
    if (ni < 0 || nj < 0 || ni >= w || nj >= h) return false;
    return isDry(kind, nj, ni);
}
boolean isAxis(int[][] kind, int j, int i, int probe, int w, int h) {
    if (j < 0 || i < 0 || j >= h || i >= w) return false;
    if (kind[j][i] != 1 && kind[j][i] != 2) return false;
    boolean wxm = i-probe >= 0 && isWater(kind, j, i-probe), wxp = i+probe < w && isWater(kind, j, i+probe);
    boolean wzm = j-probe >= 0 && isWater(kind, j-probe, i), wzp = j+probe < h && isWater(kind, j+probe, i);
    boolean dxm = i-probe >= 0 && isDry(kind, j, i-probe), dxp = i+probe < w && isDry(kind, j, i+probe);
    boolean dzm = j-probe >= 0 && isDry(kind, j-probe, i), dzp = j+probe < h && isDry(kind, j+probe, i);
    return (wxm && wxp && dzm && dzp) || (wzm && wzp && dxm && dxp);
}

long t0 = System.currentTimeMillis();
int gapTouch = 0, gapNear = 0, gapFar = 0;
int lakesAllT = 0, lakesContactT = 0, lakesWithChanT = 0;
long shorePix = 0, axisPix = 0, lakePix = 0, bandPix = 0, chanPix = 0, runPix = 0;
long wlCalls = 0, maxRun = 0;

for (long SEED : SEEDS) {
    MacroTerrain.bindSeed(SEED);
    MacroClimate.bindSeed(SEED);
    MacroHydro.bindSeed(SEED);
    // 粗格扫描：湖格 → 同水位连通分量
    var lakeOf = new java.util.HashMap<Long, Integer>();
    var lakeLvl = new java.util.ArrayList<Double>();
    var lakeCells = new java.util.ArrayList<java.util.List<long[]>>();
    for (int cz = -R; cz <= R; cz++)
        for (int cx = -R; cx <= R; cx++) {
            double[] c = MacroHydro.cellInfo(cx * 512 + 256, cz * 512 + 256);
            if (c[4] < 0.5 || c[5] > 0.5) continue;   // 湿湖
            long k = ((long) cz << 32) ^ (cx & 0xFFFFFFFFL);
            if (lakeOf.containsKey(k)) continue;
            double lvl = c[2];
            int id = lakeLvl.size();
            var cells = new java.util.ArrayList<long[]>();
            var que = new java.util.ArrayDeque<long[]>();
            que.add(new long[]{cx, cz});
            lakeOf.put(k, id);
            while (!que.isEmpty()) {
                long[] e = que.poll();
                cells.add(e);
                for (int u = 0; u < 8; u++) {
                    int nx = (int) e[0] + NB[u][0], nz = (int) e[1] + NB[u][1];
                    long nk = ((long) nz << 32) ^ (nx & 0xFFFFFFFFL);
                    if (lakeOf.containsKey(nk)) continue;
                    double[] nc = MacroHydro.cellInfo(nx * 512 + 256, nz * 512 + 256);
                    if (nc[4] > 0.5 && nc[5] < 0.5 && Math.abs(nc[2] - lvl) < 0.01) {
                        lakeOf.put(nk, id);
                        que.add(new long[]{nx, nz});
                    }
                }
            }
            lakeLvl.add(lvl);
            lakeCells.add(cells);
        }
    // 采样每个湖（bbox+1 环），按格数降序取前 10，区域超限跳过
    var order = new java.util.ArrayList<Integer>();
    for (int i = 0; i < lakeCells.size(); i++) order.add(i);
    order.sort((a, b) -> lakeCells.get(b).size() - lakeCells.get(a).size());
    int sampled = 0;
    for (int id : order) {
        if (sampled >= 10) break;
        var cells = lakeCells.get(id);
        int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE;
        for (long[] e : cells) {
            x0 = Math.min(x0, (int) e[0]); x1 = Math.max(x1, (int) e[0]);
            z0 = Math.min(z0, (int) e[1]); z1 = Math.max(z1, (int) e[1]);
        }
        int bx0 = (x0 - 1) * 512, bx1 = (x1 + 2) * 512, bz0 = (z0 - 1) * 512, bz1 = (z1 + 2) * 512;
        int w = (bx1 - bx0) / STEP, h = (bz1 - bz0) / STEP;
        if ((long) w * h > 400_000) continue;
        sampled++;
        lakesAllT++;
        boolean contact = false, hasChan = false;
        int gapTouchL = 0, gapNearL = 0, gapFarL = 0;
        int[][] kind = new int[h][w];   // 0 干 1 湖水(湖格) 2 岸带水 3 河道水
        for (int j = 0; j < h; j++) {
            int gz = bz0 + j * STEP + STEP / 2;
            for (int i = 0; i < w; i++) {
                int gx = bx0 + i * STEP + STEP / 2;
                double wl = MacroHydro.waterLevel(gx, gz);
                wlCalls++;
                if (Double.isNaN(wl)) continue;
                double[] ci = MacroHydro.cellInfo(gx, gz);
                // 0063l 水源分类（版本稳定）：湖水=本像素无渠道覆盖的 wl；河道水=渠道覆盖内。
                // 出流侧河格=河格且 dir 不指入邻湖（入流河天然贴湖，不算接触症状）
                Object ch = MacroHydro.channelAtPublic(gx, gz);
                boolean inChan = false;
                if (ch != null) {   // Channel 包私有——toString "d=.. w=.. lvl=.." 解析
                    var m = java.util.regex.Pattern.compile("d=(-?[\\d.]+) w=([\\d.]+)").matcher(ch.toString());
                    if (m.find()) inChan = Double.parseDouble(m.group(1)) <= Double.parseDouble(m.group(2));
                }
                if (!inChan) { kind[j][i] = 1; lakePix++; }
                else if (ci[3] > 0.5 && isOutflowSide(gx, gz, ci)) { kind[j][i] = 3; chanPix++; hasChan = true; }
                else if (ci[3] > 0.5) { kind[j][i] = 4; }
                else { kind[j][i] = 2; bandPix++; }
            }
        }
        // 出流口接触：湖水像素到出流水像素的最小距离（步）
        if (hasChan) {
            int minGap = 999;
            for (int j = 0; j < h && minGap > 1; j++)
                for (int i = 0; i < w && minGap > 1; i++) {
                    if (kind[j][i] != 3) continue;
                    for (int r = 1; r <= 12 && r < minGap; r++) {
                        boolean found = false;
                        for (int jj = j - r; jj <= j + r && !found; jj++)
                            for (int ii = i - r; ii <= i + r && !found; ii++) {
                                if (Math.max(Math.abs(ii - i), Math.abs(jj - j)) != r) continue;
                                if (ii < 0 || jj < 0 || ii >= w || jj >= h) continue;
                                if (kind[jj][ii] == 1) found = true;
                            }
                        if (found) minGap = r;
                    }
                }
            if (minGap <= 1) { contact = true; gapTouch++; }
            else if (minGap <= 4) { gapNear++; }
            else { gapFar++; }
        }
        if (hasChan) lakesWithChanT++;
        if (contact) lakesContactT++;
        // 对齐：水集 W = 湖面（kind1=湖源水；河道直线不混入——那是河的属性非湖岸）
        for (int j = 0; j < h; j++)
            for (int i = 0; i < w; i++) {
                if (kind[j][i] != 1) continue;
                boolean shore = isDryN(kind, j, i, -1, 0, w, h) || isDryN(kind, j, i, 1, 0, w, h)
                             || isDryN(kind, j, i, 0, -1, w, h) || isDryN(kind, j, i, 0, 1, w, h);
                if (!shore) continue;
                shorePix++;
                int probe = 24 / STEP;   // ±24 格=3 采样步
                boolean wxm = i-probe >= 0 && isWater(kind, j, i-probe), wxp = i+probe < w && isWater(kind, j, i+probe);
                boolean wzm = j-probe >= 0 && isWater(kind, j-probe, i), wzp = j+probe < h && isWater(kind, j+probe, i);
                boolean dxm = i-probe >= 0 && isDry(kind, j, i-probe), dxp = i+probe < w && isDry(kind, j, i+probe);
                boolean dzm = j-probe >= 0 && isDry(kind, j-probe, i), dzp = j+probe < h && isDry(kind, j+probe, i);
                if ((wxm && wxp && dzm && dzp) || (wzm && wzp && dxm && dxp)) {
                    axisPix++;
                    // 长直段：沿岸轴延伸，连续轴对齐岸像素 ≥8 步（64 格）计入
                    boolean horiz = wxm && wxp;
                    int len = 1;
                    for (int s = 1; s < 12; s++) {
                        int ii = horiz ? i + s : i, jj = horiz ? j : j + s;
                        if (ii >= w || jj >= h || !isAxis(kind, jj, ii, probe, w, h)) break;
                        len++;
                    }
                    for (int s = 1; s < 12; s++) {
                        int ii = horiz ? i - s : i, jj = horiz ? j : j - s;
                        if (ii < 0 || jj < 0 || !isAxis(kind, jj, ii, probe, w, h)) break;
                        len++;
                    }
                    maxRun = Math.max(maxRun, len);
                    if (len >= 8) runPix++;
                }
            }
    }
    System.out.printf("seed %d: 湖分量 %d 采样 %d（累计接触 %d / 有出流水 %d）%n",
        SEED, lakeCells.size(), sampled, lakesContactT, lakesWithChanT);
}
System.out.printf("== 汇总（%d 种子，step=%d）==%n", SEEDS.length, STEP);
System.out.printf("湖-出流口接触率      %d/%d = %.1f%%（间隙分布 有出流水湖：贴(≤8格)=%d 近(≤32格)=%d 远(>32格)=%d）%n",
    lakesContactT, lakesAllT, 100.0 * lakesContactT / Math.max(1, lakesAllT), gapTouch, gapNear, gapFar);
System.out.printf("湖岸轴对齐率         %d/%d = %.1f%%%n", axisPix, shorePix, 100.0 * axisPix / Math.max(1, shorePix));
System.out.printf("长直岸段占比(≥64格) %d/%d = %.1f%%（最长 %d 步=%d 格）%n", runPix, shorePix, 100.0 * runPix / Math.max(1, shorePix), maxRun, maxRun * STEP);
System.out.printf("像素计数 湖=%d 岸带=%d 出流水=%d（waterLevel 调用 %d）%n", lakePix, bandPix, chanPix, wlCalls);
System.out.printf("耗时 %.1fs%n", (System.currentTimeMillis() - t0) / 1000.0);
/exit
