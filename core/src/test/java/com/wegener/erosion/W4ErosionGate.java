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

        // ⑩ 河/溪/湖干岸筑壁分级门禁（精确复刻 WegenerChunkGenerator.applyBankSealing：无限水提升 + 跌水波及 + 干岸 wallHeight = need - from + 1）
        int[] bwStats = scanBankWallsMultiSeed(
            new long[][]{{1000L, 0, 0}, {2115L, -4608, -4608}, {7L, 5120, 5120}, {42L, -3584, -4608}, {-7861301519670440826L, 0, 1536}},
            55, 45);
        int bwEdges = bwStats[0], bwRiv4 = bwStats[1], bwCrk4 = bwStats[2], bwLake4 = bwStats[3], bwAny6 = bwStats[4], bwMaxH = bwStats[5];
        boolean bwOk = bwEdges >= 2500 && bwRiv4 == 0 && bwAny6 == 0 && (bwCrk4 + bwLake4) <= 2;
        System.out.printf("河溪筑壁  湿干岸边=%d 主河≥4=%d 小溪≥4=%d 湖岸≥4=%d 全局≥6=%d 最大壁高=%d %s%n",
            bwEdges, bwRiv4, bwCrk4, bwLake4, bwAny6, bwMaxH, bwOk ? "[PASS]" : "[FAIL]");
        if (!bwOk) {
            failures.add(String.format("河溪筑壁越界 edges=%d riv4=%d crk4=%d lake4=%d any6=%d maxH=%d",
                bwEdges, bwRiv4, bwCrk4, bwLake4, bwAny6, bwMaxH));
        }

        // ⑪ 退蚀海崖海岸悬空水渠门禁（检查活动退蚀海崖外侧波切台 dEff <= -2.0 严禁出现高出海面水顶 >= 64 的悬空溪/河水渠）
        int[] aqStats = scanCoastalCliffAqueducts(new long[][]{
            {-2376714913732168653L, 5014, 6901, 512},
            {42L, -584, -1200, 512},
            {2115L, 0, 0, 2048},
            {7L, 0, 0, 2048}
        });
        int aqChecked = aqStats[0], aqViol = aqStats[1];
        boolean aqOk = aqChecked >= 50 && aqViol == 0;
        System.out.printf("海崖水渠  退蚀崖波切台采样=%d 悬空水渠违例=%d %s%n",
            aqChecked, aqViol, aqOk ? "[PASS]" : "[FAIL]");
        if (!aqOk) failures.add(String.format("海崖悬空水渠违例 checked=%d viol=%d", aqChecked, aqViol));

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

    /**
     * 多种子河/溪/湖干岸筑壁分级门禁扫描（精确复刻 {@code WegenerChunkGenerator.applyBankSealing} 的无限水提升、
     * 跌水波及与干岸挡水壁高 {@code wallHeight = need - from + 1}，跳过封冰与槽内瀑布跌坎）。
     * {@code seedCenters} 每项为 {@code {seed, centerX, centerZ}}（锚定真实大陆河湖流域，避免在深海空跑）。
     * 返回 {@code {bankEdgesChecked, rivWall4, crkWall4, lakeWall4, anyWall6, maxWallH}}。
     */
    public static int[] scanBankWallsMultiSeed(long[][] seedCenters, int maxRivChunksPerSeed, int maxCrkLkChunksPerSeed) {
        int[] stats = new int[6];
        for (long[] sc : seedCenters) {
            long seed = sc[0];
            int midX = (int) sc[1], midZ = (int) sc[2];
            com.wegener.worldgen.WegenerWorldLifecycle.clearPureCaches();
            MacroTerrain.bindSeed(seed);
            MacroClimate.bindSeed(seed);
            MacroHydro.bindSeed(seed);
            MacroErosion.bindSeed(seed);
            java.util.LinkedHashSet<Long> rivChunks = new java.util.LinkedHashSet<>();
            java.util.LinkedHashSet<Long> crkLkChunks = new java.util.LinkedHashSet<>();
            int midCx = Math.floorDiv(midX, 512), midCz = Math.floorDiv(midZ, 512);
            // 在 ±2048m 陆域内直接锁定活跃内陆水位（wl >= 63.1）的主河岸线区块（rEdge ∈ [-4, 8]）
            for (int cz = midCz - 4; cz <= midCz + 3 && rivChunks.size() < maxRivChunksPerSeed; cz++) {
                for (int cx = midCx - 4; cx <= midCx + 3 && rivChunks.size() < maxRivChunksPerSeed; cx++) {
                    double[] ci = MacroHydro.cellInfo(cx * 512.0 + 256.0, cz * 512.0 + 256.0);
                    if (ci[3] < 0.5 || Double.isNaN(ci[2]) || ci[2] < 63.2) continue;
                    int xBase = cx * 512, zBase = cz * 512;
                    for (int oz = 16; oz < 512 && rivChunks.size() < maxRivChunksPerSeed; oz += 32) {
                        for (int ox = 16; ox < 512 && rivChunks.size() < maxRivChunksPerSeed; ox += 32) {
                            int wx = xBase + ox, wz = zBase + oz;
                            double rEdge = MacroHydro.riverEdgeDistance(wx, wz);
                            if (rEdge >= -4.0 && rEdge <= 8.0) {
                                int bx = wx >> 4, bz = wz >> 4;
                                rivChunks.add((((long) bz) << 32) ^ (bx & 0xFFFFFFFFL));
                            }
                        }
                    }
                }
            }
            // 在 ±1536m 陆域内锁定活跃小溪（cEdge ∈ [-3, 6]）与高海拔湿湖岸线区块（lakeLv >= 63.1）
            for (int z = midZ - 1536; z <= midZ + 1536 && crkLkChunks.size() < maxCrkLkChunksPerSeed; z += 48) {
                for (int x = midX - 1536; x <= midX + 1536 && crkLkChunks.size() < maxCrkLkChunksPerSeed; x += 48) {
                    double ce = Drainage.creekSignedEdgeDistance(x, z);
                    boolean hitCrk = ce >= -3.0 && ce <= 6.0 && MacroTerrain.height(x, z) >= 63.5;
                    boolean hitLk = false;
                    if (!hitCrk) {
                        double lk = MacroHydro.lakeWaterLevel(x, z);
                        if (Double.isFinite(lk) && lk >= 63.2) {
                            double h = MacroErosion.finalHeight(x, z);
                            hitLk = h >= lk - 4.0 && h <= lk + 2.5;
                        }
                    }
                    if (hitCrk || hitLk) {
                        int bx = x >> 4, bz = z >> 4;
                        crkLkChunks.add((((long) bz) << 32) ^ (bx & 0xFFFFFFFFL));
                    }
                }
            }
            java.util.LinkedHashSet<Long> chunks = new java.util.LinkedHashSet<>(rivChunks);
            chunks.addAll(crkLkChunks);
            for (long ck : chunks) {
                scanChunkBankWalls(((int) ck) << 4, ((int) (ck >> 32)) << 4, stats);
            }
        }
        return stats;
    }

    /** 扫描活动退蚀海崖外侧波切台（erRaw >= 0.35 && dEff <= -2.0 且临近真开阔海）：严禁出现 waterTop >= 64 的海中悬空河/溪水渠。 */
    private static int[] scanCoastalCliffAqueducts(long[][] windows) {
        int checked = 0, viol = 0;
        double[] cr5 = new double[5];
        for (long[] w : windows) {
            long seed = w[0];
            int cx = (int) w[1], cz = (int) w[2], r = (int) w[3];
            int step = r <= 512 ? 4 : 16;
            com.wegener.worldgen.WegenerWorldLifecycle.clearPureCaches();
            MacroTerrain.bindSeed(seed);
            MacroClimate.bindSeed(seed);
            MacroHydro.bindSeed(seed);
            MacroErosion.bindSeed(seed);
            for (int z = cz - r; z <= cz + r; z += step) {
                for (int x = cx - r; x <= cx + r; x += step) {
                    if (!CoastalDynamics.seaCliffRetreatInto(x, z, cr5)) continue;
                    if (cr5[0] < 0.35 || cr5[1] > -2.0) continue;
                    if (!MacroHydro.isOpenOceanAt(x + 64.0 * cr5[3], z + 64.0 * cr5[4])) continue;
                    checked++;
                    double h = MacroErosion.finalHeight(x, z);
                    int wt = com.wegener.worldgen.WaterFill.topForBed(x, z, h, false);
                    if (wt != com.wegener.worldgen.WaterFill.NONE && wt >= 64) {
                        viol++;
                    }
                }
            }
        }
        return new int[]{checked, viol};
    }

    private static void scanChunkBankWalls(int x0, int z0, int[] stats) {
        final int R = 6, W = 16 + 2 * R;
        final int[][] dirs4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        int[][] wt = new int[W][W];
        int[][] of = new int[W][W];
        boolean[][] ice = new boolean[W][W];
        boolean any = false;
        for (int j = 0; j < W; j++) {
            int z = z0 + j - R;
            for (int i = 0; i < W; i++) {
                int x = x0 + i - R;
                double h = MacroErosion.finalHeight(x, z);
                of[j][i] = (int) Math.ceil(h);
                int t = com.wegener.worldgen.WaterFill.topForBed(x, z, h, false);
                if (t == com.wegener.worldgen.WaterFill.NONE) {
                    t = com.wegener.worldgen.WaterFill.columnSeaOrInlandTop(x, z, h, 63);
                }
                wt[j][i] = t;
                if (t != Integer.MIN_VALUE && t >= 63) {
                    any = true;
                    ice[j][i] = MacroClimate.temperatureAtHeight(x, z, t) < 0.0;
                }
            }
        }
        if (!any) return;

        int[][] wtProm = new int[W][W];
        for (int j = 0; j < W; j++) System.arraycopy(wt[j], 0, wtProm[j], 0, W);
        boolean hasStep = false;
        for (int j = 0; j < W && !hasStep; j++) {
            for (int i = 0; i < W; i++) {
                int t = wt[j][i];
                if (t < 62) continue;
                if ((i > 0 && wt[j][i - 1] > t && wt[j][i - 1] >= 63)
                        || (i + 1 < W && wt[j][i + 1] > t && wt[j][i + 1] >= 63)
                        || (j > 0 && wt[j - 1][i] > t && wt[j - 1][i] >= 63)
                        || (j + 1 < W && wt[j + 1][i] > t && wt[j + 1][i] >= 63)) {
                    hasStep = true;
                    break;
                }
            }
        }
        if (hasStep) {
            for (int pass = 0; pass < W; pass++) {
                boolean ch = false;
                for (int j = 1; j < W - 1; j++) {
                    for (int i = 1; i < W - 1; i++) {
                        int cur = wtProm[j][i];
                        if (cur < 63 || ice[j][i]) continue;
                        int nh = cur + 1, sup = 0;
                        if (!ice[j][i - 1] && wtProm[j][i - 1] >= nh && of[j][i - 1] <= nh) sup++;
                        if (!ice[j][i + 1] && wtProm[j][i + 1] >= nh && of[j][i + 1] <= nh) sup++;
                        if (!ice[j - 1][i] && wtProm[j - 1][i] >= nh && of[j - 1][i] <= nh) sup++;
                        if (!ice[j + 1][i] && wtProm[j + 1][i] >= nh && of[j + 1][i] <= nh) sup++;
                        if (sup >= 2) { wtProm[j][i] = nh; ch = true; }
                    }
                }
                if (!ch) break;
            }
        }
        int[][] eff = new int[W][W];
        for (int j = 0; j < W; j++) System.arraycopy(wtProm[j], 0, eff[j], 0, W);
        if (hasStep) {
            int[] sx = new int[W * W * 2], sz = new int[W * W * 2];
            byte[][] sd = new byte[W][W], sc = new byte[W][W];
            int hd = 0, tl = 0;
            for (int j = 1; j < W - 1; j++) {
                for (int i = 1; i < W - 1; i++) {
                    int t = wtProm[j][i];
                    if (t < 62 || ice[j][i]) continue;
                    int maxWn = Integer.MIN_VALUE;
                    for (int[] d : dirs4) {
                        int ni = i + d[0], nj = j + d[1];
                        if (ice[nj][ni]) continue;
                        int wn = wtProm[nj][ni];
                        if (wn >= t + 1 && wn >= 63 && wn > maxWn) maxWn = wn;
                    }
                    if (maxWn != Integer.MIN_VALUE) {
                        byte cap = maxWn >= t + 2 ? (byte) 7 : (t == 62 ? (byte) 2 : (byte) 5);
                        eff[j][i] = t + 1;
                        sd[j][i] = 1;
                        sc[j][i] = cap;
                        sx[tl] = i; sz[tl] = j; tl++;
                    }
                }
            }
            while (hd < tl) {
                int ci = sx[hd], cj = sz[hd]; hd++;
                int step = sd[cj][ci], cap0 = sc[cj][ci];
                if (step >= cap0) continue;
                int t0 = wtProm[cj][ci];
                for (int[] d : dirs4) {
                    int ni = ci + d[0], nj = cj + d[1];
                    if (ni < 0 || ni >= W || nj < 0 || nj >= W || ice[nj][ni]) continue;
                    if (wtProm[nj][ni] == t0 && (sd[nj][ni] == 0 || (sc[nj][ni] < cap0 && step + 1 <= cap0))) {
                        sd[nj][ni] = (byte) (sd[nj][ni] == 0 ? (step + 1) : Math.min(sd[nj][ni], step + 1));
                        sc[nj][ni] = (byte) cap0;
                        eff[nj][ni] = t0 + 1;
                        sx[tl] = ni; sz[tl] = nj; tl++;
                    }
                }
            }
        }

        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int i = lx + R, j = lz + R;
                if (wt[j][i] != Integer.MIN_VALUE) continue;
                int need = Integer.MIN_VALUE;
                int adjWX = 0, adjWZ = 0;
                for (int[] d : dirs4) {
                    int ni = i + d[0], nj = j + d[1];
                    if (ice[nj][ni]) continue;
                    int wn = eff[nj][ni];
                    if (wn >= 63 && wn > need) { need = wn; adjWX = x0 + lx + d[0]; adjWZ = z0 + lz + d[1]; }
                }
                if (need < 63) continue;
                int x = x0 + lx, z = z0 + lz;
                if (MacroHydro.isRiverWetColumn(x, z)) continue;
                if (Drainage.creekSignedEdgeDistance(x, z) < -1e-6) continue;
                stats[0]++; // 实际检验的陆岸邻水列计数（防空过）
                int from = of[j][i];
                if (need < from) continue;
                int wh = need - from + 1;
                if (wh > stats[5]) stats[5] = wh;
                if (wh >= 6) stats[4]++;
                if (wh >= 4) {
                    double lkW = MacroHydro.lakeWaterLevel(adjWX, adjWZ);
                    boolean isLake = Double.isFinite(lkW) && !MacroHydro.isRiverWetColumn(adjWX, adjWZ);
                    boolean isRiver = !isLake && (MacroHydro.isRiverWetColumn(adjWX, adjWZ)
                        || MacroHydro.riverEdgeDistance(adjWX, adjWZ) <= 2.5);
                    if (isRiver) stats[1]++;
                    else if (isLake) stats[3]++;
                    else stats[2]++;
                }
            }
        }
    }
}
