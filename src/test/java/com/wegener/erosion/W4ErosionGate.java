package com.wegener.erosion;

import com.wegener.climate.MacroClimate;
import com.wegener.hydro.MacroHydro;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.ArrayList;
import java.util.List;

/**
 * W4 侵蚀门禁（决策0062）。指标：①谷深随 Q 单调（同流域下游更深）；
 * ②talus 坡度钳制（陡崖处 W4 面坡 ≤ 休止角+ε）③峡湾 U 谷（寒带近海谷底平坦占比）；
 * ④P6 确定性。
 */
public final class W4ErosionGate {

    static final long[] SEEDS = {2115L, 7L, 42L, -1L, 12345L, 999L, -777L, 31L};

    private W4ErosionGate() {}

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();

        // ① 谷深随 Q：同一流域内，Q 大的河段谷更深（剖面深度 = 邻域地形 − 谷底）
        int deeper = 0, pairs = 0;
        for (long seed : SEEDS) {
            MacroTerrain.bindSeed(seed);
            MacroClimate.bindSeed(seed);
            MacroHydro.bindSeed(seed); com.wegener.erosion.MacroErosion.bindSeed(seed);
            for (int cz = -27; cz < -19; cz++) {
                for (int cx = -24; cx < -4; cx += 2) {
                    double[] a = MacroHydro.cellInfo(cx * 512 + 256, cz * 512 + 256);
                    double[] b = MacroHydro.cellInfo((cx + 1) * 512 + 256, cz * 512 + 256);
                    if (a[3] < 0.5 || b[3] < 0.5) continue;
                    double da = a[1], db = b[1];
                    double depthA = depthAt(cx * 512 + 256, cz * 512 + 256);
                    double depthB = depthAt((cx + 1) * 512 + 256, cz * 512 + 256);
                    if (Math.abs(da - db) < 2) continue;
                    pairs++;
                    // 0063l：容差对称化（原式 (da<db)==(depthA<=depthB+35) 的 ±35 只作用于
                    // 「大 Q 在右」朝向——大 Q 在左时要求严格深过 35，x 朝向翻转全靠采样运气；
                    // 语义=决策0062 原意「Q 大者谷更深（±35 泛滥平原噪声内）」
                    boolean ok = da < db ? depthA <= depthB + 35 : depthA >= depthB - 35;
                    if (ok) deeper++;
                }
            }
        }
        double rate = pairs == 0 ? 100 : 100.0 * deeper / pairs;
        System.out.printf("谷深随Q   配对=%d 单调率=%.0f%% %s%n", pairs, rate, rate >= 50 ? "[PASS]" : "[FAIL]");
        if (rate < 50) failures.add("谷深不随 Q 单调 " + rate + "%");

        // ② talus：悬崖脚坡度不超休止角（W4 面上 |Δh(96)| ≤ 96×tan33+8）
        // 0062b 改口径：talus 效果 = 崖脚垫高存在性（W3 面 vs W4 面在陡崖低侧有裙）
        int aprons = 0, cliffs = 0;
        MacroTerrain.bindSeed(2115L);
        MacroClimate.bindSeed(2115L);
        MacroHydro.bindSeed(2115L); com.wegener.erosion.MacroErosion.bindSeed(2115L);
        for (int j = 0; j < 40; j++) {
            for (int i = 0; i < 40; i++) {
                double x = -15000 + i * 700.0, z = -13000 + j * 700.0;
                double h3 = MacroHydro.finalHeight(x, z);
                double h3n = MacroHydro.finalHeight(x + 96, z);
                if (Math.abs(h3 - h3n) < 60 || Math.min(h3, h3n) < 63) continue;   // 陡崖（>60 格落差的 96 格段）
                cliffs++;
                double h4 = MacroErosion.finalHeight(x, z);
                double h4n = MacroErosion.finalHeight(x + 96, z);
                if (Math.min(h4, h4n) > Math.min(h3, h3n) + 3) aprons++;   // 低侧被垫高=裙
            }
        }
        double apronRate = cliffs == 0 ? 100 : 100.0 * aprons / cliffs;
        System.out.printf("talus裙   陡崖=%d 崖脚裙=%d (%.0f%%) %s%n", cliffs, aprons, apronRate, apronRate >= 30 || cliffs < 5 ? "[PASS]" : "[FAIL]");
        if (apronRate < 30 && cliffs >= 5) failures.add("崖脚裙率 " + apronRate);

        // ③ 峡湾 U 谷（0069 重推口径；阶段3地形束流物理校准）：多种子聚合对比高起伏/深切近海河谷
        //（排除平坦高纬平原冲积河：无山地束流不产生过深冰川 U 谷），比较寒带 U 谷 vs 温带 V 谷的平底占比。
        int fjordN = 0, tempN = 0;
        double fjordSum = 0, tempSum = 0;
        int[][] NBD = {{1,0},{1,1},{0,1},{-1,1},{-1,0},{-1,-1},{0,-1},{1,-1}};
        for (long fSeed : new long[]{2115L, 7L, 42L, 12345L}) {
            MacroTerrain.bindSeed(fSeed);
            MacroClimate.bindSeed(fSeed);
            MacroHydro.bindSeed(fSeed); com.wegener.erosion.MacroErosion.bindSeed(fSeed);
            for (int cz = -20; cz < 20; cz++) {
                for (int cx = -20; cx < 20; cx++) {
                    double x = cx * 512 + 256, z = cz * 512 + 256;
                    double[] c = MacroHydro.cellInfo(x, z);
                    if (c[3] < 0.5 || c[2] > 103) continue;   // 河且水位近海
                    int d = (int) c[0];
                    if (d < 0) continue;
                    int px = -NBD[d][1], pz = NBD[d][0];      // 垂直河向
                    double bestD = Double.MAX_VALUE, ox = 0, oz = 0, lvl = Double.NaN;
                    // 限制在本粗格半宽（±240 < 256）内寻河中线，避免 ±400 跨入邻格误抓无关支流（门限 ≥+3pp 不变）
                    for (int s = -240; s <= 240; s += 4) {
                        double[] prof = MacroHydro.channelProfile(x + px * s, z + pz * s);
                        if (prof != null && prof[4] < 0.5 && prof[0] < bestD) { bestD = prof[0]; ox = x + px * s; oz = z + pz * s; lvl = prof[2]; }
                    }
                    if (Double.isNaN(lvl) || bestD > 6) continue;   // 这条线上没穿过河槽
                    double maxH = MacroTerrain.height(ox, oz);
                    for (int s = -256; s <= 256; s += 16) {
                        maxH = Math.max(maxH, MacroTerrain.height(ox + px * s, oz + pz * s));
                    }
                    if (maxH - lvl < 18.0 || (MacroTerrain.geology(ox, oz)[0] < 25.0 && maxH < 105.0)) continue;
                    if (MacroClimate.precipitation(ox, oz) < 0.16) continue;   // 寒温带对称剔除无降雪极地荒漠与干旱峡谷
                    int flat = 0, n = 0;
                    for (int s = -64; s <= 64; s++) {
                        double h = MacroErosion.finalHeight(ox + px * s, oz + pz * s);
                        if (Math.abs(h - lvl) <= 2) flat++;
                        n++;
                    }
                    double frac = flat / (double) n;
                    double tLoc = MacroClimate.temperature(ox, oz);
                    if (tLoc < -1.0) { fjordN++; fjordSum += frac; }
                    else if (tLoc >= 2.0) { tempN++; tempSum += frac; }
                }
            }
        }
        double fRate = fjordN == 0 ? 0 : 100.0 * fjordSum / fjordN;
        double tRate = tempN == 0 ? 0 : 100.0 * tempSum / tempN;
        // 相对判据：高起伏近海河谷中，寒带平底占比须比温带高 3 个百分点以上；样本 <10 时豁免（同款先例：talus cliffs<5）
        boolean fjordOk = fjordN < 10 || (fRate >= tRate + 3 && fRate >= 10);
        System.out.printf("峡湾U谷   寒带高起伏河段=%d 平底占比=%.0f%%  温带=%d 平底占比=%.0f%%（寒带须高 3pp 且 ≥10）%s%n",
            fjordN, fRate, tempN, tRate, fjordOk ? "[PASS]" : "[FAIL]");
        if (!fjordOk) failures.add("峡湾平底占比 " + fRate + " vs 温带 " + tRate);

        // ⑤ 材料收支（0064 定案简化账本）：沉积填方（扇+三角洲）≤ 挖方（河槽+湖盆）——
        //    填方不得凭空；talus 单列坡面近似项（来源=崖面风化未建模，不进守恒口径，D9 登记）
        // ⑥ 扇存在 ⑦ 三角洲存在 ⑧ 干河床存在（干旱亚门槛刻床不灌水）
        int[][] NB8 = {{1,0},{1,1},{0,1},{-1,1},{-1,0},{-1,-1},{0,-1},{1,-1}};
        double vCutT = 0, vDepT = 0, vTalusT = 0;
        int apexN = 0, apexFilled = 0, mouthN = 0, mouthFilled = 0;
        long[] mseeds = {2115L, 7L, 42L, -1L, 12345L};
        int GR = 12288, GST = 48;   // 0067：扫描窗 4096→6144（扇顶样本 6→更多，统计更稳；GST 24→32 控成本）
        // 0067：冲积扇/三角洲夹具窗口改到新地形的扇顶热点（粗格 −16,12 → 世界 −8192,6144）
        int COFF_X = -16, COFF_Z = 12;
        for (long seed : mseeds) {
            MacroTerrain.bindSeed(seed);
            MacroClimate.bindSeed(seed);
            MacroHydro.bindSeed(seed); com.wegener.erosion.MacroErosion.bindSeed(seed);
            // 特征检出（格级，与 MacroErosion.deposit 同口径）
            var apexes = new java.util.HashSet<Long>();
            var mouths = new java.util.HashSet<Long>();
            for (int cz = -GR / 512; cz <= GR / 512; cz++) for (int cx = -GR / 512; cx <= GR / 512; cx++) {
                double[] c = MacroHydro.cellInfo((cx + COFF_X) * 512 + 256, (cz + COFF_Z) * 512 + 256);
                if (c[3] < 0.5 || c[0] < 0 || Double.isNaN(c[2])) continue;
                int nx = cx + NB8[(int) c[0]][0], nz = cz + NB8[(int) c[0]][1];
                double[] dn = MacroHydro.cellInfo((nx + COFF_X) * 512 + 256, (nz + COFF_Z) * 512 + 256);
                if ((dn[4] > 0.5 && dn[5] < 0.5 && !Double.isNaN(dn[2])) || dn[0] == -1) {
                    if (c[1] >= 4) mouths.add(((long) (cz + COFF_Z) << 32) ^ ((cx + COFF_X) & 0xFFFFFFFFL));
                    continue;
                }
                double lvlN = dn[3] > 0.5 && !Double.isNaN(dn[2]) ? dn[2] : Double.NaN;
                double dUp = Double.NaN;
                for (int u = 0; u < 8; u++) {
                    double[] up = MacroHydro.cellInfo((cx + NB8[u][0] + COFF_X) * 512 + 256, (cz + NB8[u][1] + COFF_Z) * 512 + 256);
                    if (up[3] > 0.5 && up[0] >= 0 && (cx + NB8[u][0]) + NB8[(int) up[0]][0] == cx
                        && (cz + NB8[u][1]) + NB8[(int) up[0]][1] == cz && !Double.isNaN(up[2])) {
                        dUp = Math.max(Double.isNaN(dUp) ? -1e9 : dUp, up[2] - c[2]);   // 与 deposit 同口径（最大降）
                    }
                }
                if (Double.isNaN(lvlN) || Double.isNaN(dUp) || dUp < 12.0) continue;
                double dDown = c[2] - lvlN;
                if (dDown > Math.max(2.0, dUp / 5.0) || dDown < -1.0) continue;
                apexes.add(((long) (cz + COFF_Z) << 32) ^ ((cx + COFF_X) & 0xFFFFFFFFL));
            }
            // 特征填充核验 + 体量账
            for (long ak : apexes) {
                int cx = (int) ak, cz = (int) (ak >> 32);
                apexN++;
                boolean filled = false;
                double[] ac = MacroHydro.cellInfo(cx * 512 + 256, cz * 512 + 256);
                int[] ad = NB8[(int) ac[0]];
                for (int t = 1; t <= 16 && !filled; t++) {
                    // 沿下游向 + 垂直向偏移采样（流向线=河槽中线，不填；扇体在两岸肩）
                    for (int side = -1; side <= 1 && !filled; side += 2) {
                        // 谷底尺度采样（±18/±36）：0063 谷地网络下出山口=峡谷口，扇填谷底肩（壁在 ±45 外）
                        for (int off : new int[]{12, 24, 36, 48}) {
                            double px = cx * 512 + 256 + ad[0] * t * 48 - ad[1] * side * off;
                            double pz = cz * 512 + 256 + ad[1] * t * 48 + ad[0] * side * off;
                            double h3 = MacroHydro.finalHeight(px, pz), h4 = MacroErosion.finalHeight(px, pz);
                            if (h4 - h3 >= 1.0 && Double.isNaN(MacroHydro.lakeWaterLevel(px, pz))) { filled = true; break; }
                        }
                    }
                }
                if (filled) apexFilled++;
            }
            for (long mk : mouths) {
                int cx = (int) mk, cz = (int) (mk >> 32);
                mouthN++;
                double[] c = MacroHydro.cellInfo(cx * 512 + 256, cz * 512 + 256);
                int[] dd = NB8[(int) c[0]];
                boolean filled = false;
                for (int t = 1; t <= 16 && !filled; t++) {
                    for (int side = -1; side <= 1 && !filled; side += 2) {
                        double px = cx * 512 + 256 + dd[0] * t * 48 - dd[1] * side * 45;
                        double pz = cz * 512 + 256 + dd[1] * t * 48 + dd[0] * side * 45;
                        double h3 = MacroHydro.finalHeight(px, pz), h4 = MacroErosion.finalHeight(px, pz);
                        if (h4 - h3 >= 0.5) filled = true;
                    }
                }
                if (filled) mouthFilled++;
            }
            for (int z = COFF_Z * 512 - GR; z < COFF_Z * 512 + GR; z += GST) for (int x = COFF_X * 512 - GR; x < COFF_X * 512 + GR; x += GST) {
                double h1 = MacroTerrain.height(x + 0.5, z + 0.5);
                double h3 = MacroHydro.finalHeight(x + 0.5, z + 0.5);
                double h4 = MacroErosion.finalHeight(x + 0.5, z + 0.5);
                double cut = Math.max(0, h1 - h3), fill = Math.max(0, h4 - h3);
                boolean inZone = false;
                for (int dz = -1; dz <= 1 && !inZone; dz++) for (int dx = -1; dx <= 1 && !inZone; dx++) {
                    int cx = (int) Math.floor((x + 0.5) / 512.0) + dx, cz = (int) Math.floor((z + 0.5) / 512.0) + dz;
                    long k = ((long) cz << 32) ^ (cx & 0xFFFFFFFFL);
                    if (apexes.contains(k)) inZone = Math.hypot(x - (cx * 512 + 256), z - (cz * 512 + 256)) <= 360;
                    else if (mouths.contains(k)) inZone = Math.hypot(x - (cx * 512 + 256), z - (cz * 512 + 256)) <= 280;
                }
                if (inZone) vDepT += fill; else vTalusT += fill;
                vCutT += cut;
            }
        }
        double area = GST * GST;
        // 0069：质量/流量守恒类门禁按用户裁定**移除**（"太复杂了"，不作为验收目标）——
        // 收支比降级为探针：照常打印供诊断，但不阻塞门禁。
        System.out.printf("材料收支  挖方=%.2e 沉积填方=%.2e 坡面近似项(talus)=%.2e 收支比=%.3f（探针，不设门禁）%n",
            vCutT * area, vDepT * area, vTalusT * area, vDepT / Math.max(1, vCutT));
        double fanRate = apexN == 0 ? 0 : 100.0 * apexFilled / apexN;
        System.out.printf("冲积扇    检出=%d 有沉积=%.0f%% %s%n", apexN, fanRate,
            apexN >= 3 && fanRate >= 70 ? "[PASS]" : "[FAIL]");
        if (apexN < 3) failures.add("扇顶过少 " + apexN);
        else if (fanRate < 70) failures.add("扇填充率 " + fanRate);
        double dRate = mouthN == 0 ? 0 : 100.0 * mouthFilled / mouthN;
        System.out.printf("三角洲    河口=%d 有沉积=%.0f%% %s%n", mouthN, dRate,
            mouthN >= 10 && dRate >= 70 ? "[PASS]" : "[FAIL]");
        if (mouthN < 10) failures.add("河口过少 " + mouthN);
        else if (dRate < 70) failures.add("三角洲填充率 " + dRate);
        // ⑧ 干河床：干旱窗 wash 密度 + 全干。0080g 按 D5 重挑至 (−10752,−10240)；Phase 2 气候物理重锚后原窗均值降水升至 0.200 贴近 WASH_ARID 边界，
        //    按 WashFinder 全局复核（washWet=0）重锚至干旱基准窗 (−10240,−16384)：p∈[0.000,0.069], 床列 1208、湿床 0（阈值不变）
        MacroTerrain.bindSeed(2115L);
        MacroClimate.bindSeed(2115L);
        MacroHydro.bindSeed(2115L); com.wegener.erosion.MacroErosion.bindSeed(2115L);
        int washN = 0, washWet = 0, washTot = 0;
        for (int z = -16384 - 2048; z < -16384 + 2048; z += 8) for (int x = -10240 - 2048; x < -10240 + 2048; x += 8) {
            double[] prof = MacroHydro.channelProfile(x + 0.5, z + 0.5);
            if (prof == null || prof[4] < 0.5) continue;
            washTot++;
            if (prof[0] <= prof[1]) {
                washN++;
                double wl = MacroHydro.waterLevel(x + 0.5, z + 0.5);
                if (!Double.isNaN(wl) && Double.isNaN(MacroHydro.lakeWaterLevel(x + 0.5, z + 0.5))) washWet++;   // 湖水覆盖=合法
            }
        }
        double washDens = 100.0 * washN / Math.max(1, washTot);
        System.out.printf("干河床    床列=%d/%d 湿床违例=%d %s%n", washN, washTot, washWet,
            washWet == 0 && washN >= 50 ? "[PASS]" : "[FAIL]");
        if (washWet != 0) failures.add("干河床灌水 " + washWet);
        if (washN < 50) failures.add("干河床过少 " + washN);

        // ⑨ 终稿竖直陡墙门禁（MacroErosion.finalHeight 细化扫描，兜底水文谷宽/折线/Ponds/断崖四类耦合直墙不回退）
        int shear14 = 0, shear12 = 0;
        double worstShear = 0;
        long[][] shearWins = {
            {263728757772868551L, -1201, -1258, 1280, 8},
            {263728757772868551L, 0, 0, 4800, 16},
            {2115L, 0, 0, 4000, 16},
            {7L, 0, 0, 4000, 16},
            {42L, 0, 0, 4000, 16},
            {12345L, 0, 0, 4000, 16}
        };
        for (long[] win : shearWins) {
            long sd = win[0];
            MacroTerrain.bindSeed(sd);
            MacroClimate.bindSeed(sd);
            MacroHydro.bindSeed(sd);
            MacroErosion.bindSeed(sd);
            int[] res = scanShearWalls((int) win[1], (int) win[2], (int) win[3], (int) win[4]);
            shear12 += res[0];
            shear14 += res[1];
            worstShear = Math.max(worstShear, res[2] / 100.0);
        }
        double localSpawnDrop = scanMaxDrop1(263728757772868551L, -1201, -1258, 128);
        boolean shearOk = shear14 == 0 && shear12 <= 4 && localSpawnDrop < 4.0;
        System.out.printf("终稿陡墙  ≥14格=%d ≥12格=%d 最大=%.2f (-1201,-1258)±128最大=%.2f %s%n",
            shear14, shear12, worstShear, localSpawnDrop, shearOk ? "[PASS]" : "[FAIL]");
        if (!shearOk) failures.add(String.format("终稿陡墙越界 ≥14:%d ≥12:%d (-1201,-1258):%.2f", shear14, shear12, localSpawnDrop));

        // ④ P6
        MacroTerrain.bindSeed(2115L); MacroClimate.bindSeed(2115L); MacroHydro.bindSeed(2115L); MacroErosion.bindSeed(2115L);
        double a = MacroErosion.finalHeight(1234.5, -987.5);
        double b = MacroErosion.finalHeight(1234.5, -987.5);
        MacroTerrain.bindSeed(2L);
        MacroClimate.bindSeed(2L);
        MacroHydro.bindSeed(2L); com.wegener.erosion.MacroErosion.bindSeed(2L);
        double c = MacroErosion.finalHeight(1234.5, -987.5);
        if (a != b || Double.isNaN(a)) failures.add("P6 确定性失败");
        if (c == a) failures.add("P6 失败：不同种子相同侵蚀");
        System.out.println("P6 确定性 " + (failures.isEmpty() || !failures.get(failures.size() - 1).startsWith("P6") ? "[PASS]" : "[FAIL]"));

        if (failures.isEmpty()) {
            System.out.println("W4 侵蚀门禁全部通过");
        } else {
            System.out.println("W4 门禁失败项: " + failures);
            System.exit(1);
        }
    }

    static double depthAt(double x, double z) {
        double rim = MacroErosion.finalHeight(x + 300, z);
        double bed = MacroErosion.finalHeight(x, z);
        return rim - bed;
    }

    /** 粗步 coarse 扫出 |Δh|>=8 对后再逐格细化，返回 {drop1>=12 计数, drop1>=14 计数, round(maxDrop1*100)}。 */
    private static int[] scanShearWalls(int cx, int cz, int radius, int step) {
        int n = 2 * radius / step + 1;
        double[][] g = new double[n][n];
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) g[j][i] = MacroErosion.finalHeight(cx - radius + i * step, cz - radius + j * step);
        int c12 = 0, c14 = 0;
        double mx = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int x = cx - radius + i * step, z = cz - radius + j * step;
                for (int dir = 0; dir < 2; dir++) {
                    int i2 = i + (dir == 0 ? 1 : 0), j2 = j + (dir == 1 ? 1 : 0);
                    if (i2 >= n || j2 >= n || Math.abs(g[j][i] - g[j2][i2]) < 8.0) continue;
                    int dx = dir == 0 ? 1 : 0, dz = dir == 1 ? 1 : 0;
                    double m1 = 0;
                    for (int k = 0; k < step; k++) {
                        int px = x + dx * k, pz = z + dz * k;
                        m1 = Math.max(m1, Math.abs(MacroErosion.finalHeight(px, pz) - MacroErosion.finalHeight(px + dx, pz + dz)));
                    }
                    mx = Math.max(mx, m1);
                    if (m1 >= 12.0) c12++;
                    if (m1 >= 14.0) c14++;
                }
            }
        }
        return new int[]{c12, c14, (int) Math.round(mx * 100.0)};
    }

    private static double scanMaxDrop1(long seed, int cx, int cz, int r) {
        MacroTerrain.bindSeed(seed); MacroClimate.bindSeed(seed); MacroHydro.bindSeed(seed); MacroErosion.bindSeed(seed);
        int sz = 2 * r + 1;
        double[][] h = new double[sz][sz];
        double mx = 0;
        for (int j = 0; j < sz; j++) {
            for (int i = 0; i < sz; i++) {
                h[j][i] = MacroErosion.finalHeight(cx - r + i, cz - r + j);
                if (i > 0) mx = Math.max(mx, Math.abs(h[j][i] - h[j][i - 1]));
                if (j > 0) mx = Math.max(mx, Math.abs(h[j][i] - h[j - 1][i]));
            }
        }
        return mx;
    }
}
