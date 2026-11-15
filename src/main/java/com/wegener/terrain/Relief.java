package com.wegener.terrain;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0081a 中小尺度起伏层（10–200 格）：按地质省份给样式与幅度，叠在原地形上（MacroHydro 刻河谷之前）。
 *
 * <p>用户"林带都没什么地形起伏……太过单调"，并要求"一定得要符合地质的逻辑"。实测 32×32 窗去平面趋势后的起伏中位只有
 * 0.1–0.4 格、相邻格高差 ≥2 的陡坎 0%——原地形最短起伏波长 ~270 格（褶皱）/420 格（沟谷），玩家尺度上近乎光滑斜面。
 *
 * <p>地质逻辑（省份来自 {@link MacroTerrain#geology}，64 格网格缓存、双线性插值）：
 * <ul>
 *   <li>沉积盆地（层状软岩、冲积平原）：低缓波状起伏（λ~150，幅 ~2 格）——西西伯利亚、北美大平原；其余大陆 ~4 格；</li>
 *   <li>克拉通/地盾（结晶岩）：丘岗与洼地相间的"岩丘地形"（λ~90 脊状，幅 ~6）——加拿大地盾、芬兰；</li>
 *   <li>丘陵省：圆丘（λ~110，幅 ~12）；盆岭：短轴丘（幅 +5）；</li>
 *   <li>造山带：随山体包络加大（0.15×包络高）、脊状（λ~70）——岩脊、山肋；</li>
 *   <li>寒带（年均 &lt; −2 °C）：冰碛丘（λ~35，幅 ≤2.5）——冰川退缩后的丘状冰碛地形；</li>
 *   <li>干旱区：中尺度起伏减弱（风积/洪积平原平坦；沙丘另议）。</li>
 * </ul>
 * 海岸低地（原地形 64–72）渐隐；河谷内与湖边的处理在 MacroHydro（谷内渐隐、湖边只抬不挖，免得水外溢）。纯函数，种子换了缓存作废。
 */
public final class Relief {
    private Relief() {}

    static final int GEO = 64;   // 地质网格（格）
    // 0125 谷—岭抬升下切项 = 0.42·max(0, U − 10)·(0.5 + K)。U0 = 10 格（~220 m）：低于此的抬升（平原上的微弱山体包络、穹隆边缘）河流已近均衡、不深切
    //（原项的 "海拔 − 100" 门槛同义；不减 U0 时平原中位 2 → 7 格，低地起伏整体变多）。系数按 4 种子随机陆地点与原项均值匹配 0.38–0.45；
    // 取 0.42 时 64 格窗高差 ≥14 格（&gt;300 m）40.2% → 43.1%（山地已偏多，见 0122），降到 0.38
    static final double DRAIN_UK = 0.20, DRAIN_U0 = 22, DRAIN_KB = 0.5;   // 0127 按 22 m/格 与地球山地占比 ~25% 标定（U0=22 排除平缓地盾台面）

    /** 起伏增量（格，有正有负）。h1 = 本列原地形。 */
    public static double at(double x, double z, double h1) {
        double[] p = parts(x, z, h1);
        return p[0] + p[1];
    }

    /**
     * 0083 分项：{随机起伏（中尺度+岩丘+岩脊+微起伏）, 陡崖与孤山, 谷—岭幅度}，都已乘海岸渐隐。
     * 谷—岭幅度给 MacroErosion：地面随离最近水道（河谷边缘/溪）的距离升高到这个幅度——水道处谷底、分水岭处山脊（树枝状谷—岭），
     * 随机起伏降为细节。用户"水系的形成还是不够真实"：原地形起伏是与水流无关的噪声，河谷是事后挖进去的。
     */
    public static double[] parts(double x, double z, double h1) {
        double fc = com.wegener.erosion.WaterMask.coastFade(h1);   // 海岸低地渐隐（0115 近水掩膜）
        double fcE = com.wegener.erosion.WaterMask.coastFadeEscarp(h1);  // 0092 大断崖只避开紧贴海面的一圈（它就立在离岸一两百格的海岸低地上，按 64–72 渐隐会被整个抹掉）
        if (fcE <= 0) return new double[3];
        double[] g = geo(x, z);
        if (fc <= 0) return new double[] {0, fcE * greatEscarpment(MacroClimate.seed(), x, z, g), 0};
        double mtn = g[0], crat = g[1], sed = g[2], hill = g[3], br = g[4], t = g[5], p = g[6];
        long s = MacroClimate.seed();
        // 幅度（半峰谷，格）
        double aBase = 2.5 * (1 - 0.5 * sed);      // 0127 4.0→2.5（22 m/格）
        double aKnob = 3.5 * crat;                 // 0127 6.0→3.5（地盾岩丘 ~50–80 m）
        double aHill = 7.0 * hill + 3.5 * br;      // 0127 18/5→7/3.5（0111 按 11 m/格 翻倍；丘陵省高差回归 110–300 m = 5–14 格）
        double aMtn = 0.06 * Math.max(0, mtn);   // 0086 0.15→0.06：λ70 各向同性岩脊在山高 150 处 ±22 格，盖过了定向的岭谷（"橘皮"）
        double arid = g[14];                                // 0129 共享干旱度 Geology.ARID
        double glac = sstep(-2, -9, t);                     // 寒带：冰碛丘
        double mesaW = Math.max(sed * sstep(0.65, 0.97, arid) * sstep(5, 12, t), badlandsW(s, x, z, g));   // 0088 恶地省同为水平岩层台地
        double mesaTop = mesaW > 0.02 ? mesaW * sstep(0.35, 0.39, fbm(s ^ 0x3E5AL, x, z, 420, 3, 0.5)) : 0;
        double flat = 1 - 0.8 * mesaTop;   // 平顶山台面平整（硬帽岩），丘陵起伏压低
        // 0093 两个固定波长按丘陵权重混合——原 fbm(…, 150 − 40·hill) 波长随空间变：采样坐标 = 世界坐标/波长，世界坐标 ~10⁴ 时波长每格变一点就让采样坐标急移，
        // 等效频率放大几十倍，丘陵省边缘成一排排 ~20 格周期的平行直纹（用户"过直的褶皱带"一问时实测：2115 (−5500,−6650) 一带南北直纹）
        double f150 = fbm(s ^ 0x5E11L, x, z, 150, 3, 0.5);
        double mh = Math.min(1, hill);
        double mesoN = mh > 0 ? f150 + (fbm(s ^ 0x5E19L, x, z, 110, 3, 0.5) - f150) * mh : f150;
        double meso = flat * (aBase + aHill) * (1 - 0.5 * arid) * mesoN;
        // 脊状噪声实测均值 0.555、标准差 0.202：居中并缩放到标准差 0.5（不整体抬高地面）
        double knob = aKnob > 0 ? aKnob * (ridged(s ^ 0x5E12L, x, z, 90) - 0.555) * 2.5 : 0;
        double crag = aMtn > 0 ? aMtn * (ridged(s ^ 0x5E13L, x, z, 70) - 0.555) * 2.5 : 0;
        double micro = flat * (0.3 * (aBase + aHill + aKnob) + 2.5 * glac) * fbm(s ^ 0x5E14L, x, z, 35, 2, 0.5);
        // 0112 低地缓丘（游戏尺度）：用户"森林平原几乎没有地形起伏，全是平地"——水平 1 格 ≈ 0.83 km，真实平原几十米高、一两公里宽的缓丘不到 2 格画不出，
        // 平原起伏只 ±1–2 格。λ64 + λ28 两层、幅 ~±3–5 格，只给非丘陵/非山地（它们已有起伏），沉积平原、干旱区减弱；水体附近照常渐隐（MacroErosion.withRelief）
        double lowland = (1 - mh) * (1 - sstep(20, 60, mtn)) * flat;
        double undul = lowland > 0 ? lowland * (1 - 0.4 * sed) * (1 - 0.5 * arid)
            * (1.8 * fbm(s ^ 0x5E21L, x, z, 64, 2, 0.5) + 0.8 * fbm(s ^ 0x5E22L, x, z, 28, 2, 0.5)) : 0;   // 0127 3.2/1.3→1.8/0.8（22 m/格 下平原缓丘 ~30–60 m）
        // 0092 断崖以被动陆缘大断崖为主（平行海岸），内陆克拉通边缘断崖为少数——用户"断崖改成平行海岸为主"；0119 有无由干旱 × 台面高差决定（见 escarpment）
        double cliffs = mesas(s, x, z, sed, t, arid) + badlandsRelief(s, x, z, g, h1) + faultScarps(s, x, z, br, g[7])
            + escarpment(s, x, z, crat, arid) + inselbergs(s, x, z);
        double ge = greatEscarpment(s, x, z, g);
        // 谷—岭幅度：同地质省份的起伏幅度（沉积平原 ~3、一般大陆 ~6、丘陵省 ~25、地盾 +6、山地 +0.5×岩脊），干旱区减半、平顶山台面压低
        // 0111 山地 + 0.2×山体包络、高地 + 0.15×(海拔 − 100)：用户"山脉、丘陵比较少，大多数是平原"——玩家尺度（64 格 ≈ 53 km 窗）高差 &gt;300 m
        // 只占陆地 ~10%（地球 ~1/4）：山体是宽缓的大鼓包，缺深切的谷—岭。四种子平均 ~10% → ~21%
        // 0125 抬升下切项改由 U × K 驱动（原 0.28·山体 + 0.2·(海拔 − 100)：海拔是 U 的粗代理，实测二者 R² ≈ 0.9，但与岩性、气候无关）：
        // 谷深 ∝ 被抬起的高度 U（可下切的势能）× (b + K)（下切效率：软岩、湿润、冻融快）——同样抬升的软岩褶皱带/湿润山地沟谷深、干旱结晶岩高原浅。
        // b = 0.5：硬岩也会被切（K 只到 0.1–0.2，纯 U·K 让干旱地盾与山地谷—岭几乎消失：对原项拟合 R² 0.63–0.72，b = 0.5 时 0.81–0.87、减 U0 后相关 0.92–0.96）。干旱由 K 承担，不再乘外层 (1 − 0.5·干旱)
        double inc = DRAIN_UK * Math.max(0, g[10] - DRAIN_U0) * (DRAIN_KB + g[11]);
        double drain = flat * ((1.0 * (aBase + aHill) + aKnob + 0.5 * aMtn) * (1 - 0.5 * arid) + inc);   // 0127 1.6→1.0
        return new double[] {fc * (meso + knob + crag + micro + undul), fc * cliffs + fcE * ge, fc * drain};
    }

    // ===== 0081b 陡崖与孤山（地质逻辑见各函数；都在覆盖层，水体附近由 MacroErosion.withRelief 渐隐）=====

    /**
     * 0088 恶地省权重 0..1（层状台地峡谷型：科罗拉多高原 / 恶地国家公园）。用户"恶地的柱子现在有点丑了，而且现在恶地大多都是沙漠的点缀……大片的那种结构"。
     * 地质逻辑：软硬相间的水平沉积岩层（沉积盆地、克拉通高原）+ 半干旱到干旱（植被稀、暴雨冲刷）+ 温暖；造山带除外。
     * λ2400 区域场切成上千格的成片省份。群系（MacroClimate.classify）与地形共用此权重。
     */
    public static double badlands(double x, double z) {
        return badlandsW(MacroClimate.seed(), x, z, geo(x, z));
    }

    static final double LAYER = 10;   // 0088 恶地岩层厚（格）

    static final double BAD_INC_LO = 9, BAD_INC_HI = 15;   // 0120 恶地下切门槛（A3 刻深，格）；0127 随 A3 K 24→18 等比缩放 12/20→9/15

    static double badlandsW(long s, double x, double z, double[] g) {
        double sub = Math.max(g[2], 0.8 * g[1]);
        if (sub <= 0.05) return 0;
        // 0091 降水 0.40→0.26 收紧到 0.32→0.20（真实恶地是明显的半干旱草原；0129 改读共享 Geology.ARID g[14]）
        double a = sstep(0.50, 0.88, g[14]) * sstep(4, 10, g[5]) * (1 - sstep(30, 80, g[0]));
        if (a <= 0) return 0;
        // 0091 要有可切割的高差：地面（宏观面）72 以下不成恶地、72→90 渐起——沿海/低平原紧贴侵蚀基准面，切不出冲沟与台阶（同上例：地面 66.6、离海很近）
        a *= sstep(72, 90, MacroTerrain.height(x, z));
        if (a <= 0) return 0;
        // 0120 有无由下切强度决定（原 λ2400 区域场取候选 12–23%）：恶地是软沉积岩被河流快速下切的谷坡（南达科他 White River 恶地、蒙大拿 Missouri Breaks）——
        // 用 A3 解剖层的刻深（汇水面积 × 坡度的河流功率代理）12→20 格（~260→440 m）渐起，取候选 14–32%，恶地沿下切最强的水系带分布
        return sstep(0.15, 0.6, sub) * a * sstep(BAD_INC_LO, BAD_INC_HI, com.wegener.erosion.A3Dissection.depth(x, z));
    }

    /**
     * 0088 恶地地形：阶梯台地（4 级 × 8 格岩层，崖宽 ~2–3 格，崖脚碎石坡）+ 台地边缘外的孤丘（残留方山，有底座）+ 全区细密冲沟（±2）。
     * 取代原版侵蚀恶地的随机陶土尖柱（不再使用 ERODED_BADLANDS）。台面高度按岩层，原版 bandlands 地表规则按绝对高度给陶土分色 → 层状岩壁。
     */
    static double badlandsRelief(long s, double x, double z, double[] g, double h1) {
        double w = badlandsW(s, x, z, g);
        if (w <= 0.02) return 0;
        // 水平岩层阶梯：按绝对高度每 LAYER 格一层，层顶 85% 平缓（软层剥蚀面）、15% 陡崖（硬层）——任何坡上都成层状阶梯，
        // 与原版 bandlands 按绝对高度分色的陶土带对齐。增量 = 阶梯化高度 − 原高度（只改坡面形状，平均不变）
        // 岩层轻微起伏（±4 格，λ260）：真实岩层不绝对水平、各处后退快慢不同——崖线曲折、台面宽窄不一（否则崖线是一圈圈等高线）
        double hh = h1 + 0.5 * LAYER + 8 * (fbm(s ^ 0xBAD3L, x, z, 260, 2, 0.5) - 0.5);
        double fr = hh / LAYER - Math.floor(hh / LAYER);
        double terr = Math.floor(hh / LAYER) * LAYER + LAYER * sstep(0.85, 1.0, fr) - (hh - h1);
        double m = fbm(s ^ 0x3E5AL, x, z, 420, 3, 0.5);   // 与 mesas 同一侵蚀面（台地轮廓一致）
        double stairs = 0, butte = 0;
        for (int k = 0; k < 4; k++) {
            double tk = 0.40 + 0.09 * k;
            stairs += 8 * sstep(tk - 0.012, tk + 0.012, m);
            // 孤丘：每级崖前 0.05 带内（崖已后退处的残留），λ38 脊状噪声的高值点 → 6–12 格宽、高同一级岩层
            double band = sstep(tk - 0.075, tk - 0.05, m) * (1 - sstep(tk - 0.02, tk - 0.012, m));
            if (band > 0) butte = Math.max(butte, 8 * band * sstep(0.74, 0.80, ridged(s ^ (0xB077L + k), x, z, 38)));
        }
        double talus = 5 * sstep(0.26, 0.40, m);
        // 冲沟只在崖下软层坡发育（层内 0.55–0.85 段），硬岩台面上减到 1/4
        double rills = 1.2 * (0.25 + 0.75 * sstep(0.55, 0.85, fr)) * (ridged(s ^ 0xB078L, x, z, 22) - 0.555) * 2.5;
        return w * (stairs + talus + butte + rills + (terr - h1));
    }

    /** 平顶山/孤峰：干旱沉积区（水平岩层，硬帽岩下软层被侵蚀后退）——台面 +22、第二层 +12，崖壁 ~5 格，崖脚碎石缓坡。 */
    static double mesas(long s, double x, double z, double sed, double t, double arid) {
        double w = sed * sstep(0.65, 0.97, arid) * sstep(5, 12, t);
        if (w <= 0.02) return 0;
        double m = fbm(s ^ 0x3E5AL, x, z, 420, 3, 0.5);
        double h = 22 * sstep(0.35, 0.39, m) + 12 * sstep(0.78, 0.82, m)   // 台面（崖壁 Δm 0.04 ≈ 5 格）
                 + 6 * sstep(0.20, 0.35, m);                                 // 崖脚碎石坡
        return w * h;
    }

    /**
     * 断层崖：拉张区（盆岭区、裂谷带）的正断层——掀斜断块：断层线（λ900 噪声零线）一侧是 ~24 格高、~6 格宽的陡峭断层面，
     * 抬升盘背面向远离断层方向缓缓倾斜下去（~100 格）。0081d：原高度按盆岭权重成比例（大多 2–3 格，游戏里看不出）、漏了裂谷带——
     * 改为拉张区内给足高度（权重只管有无）。
     */
    static double faultScarps(long s, double x, double z, double br, double rift) {
        double w = Math.max(sstep(0.03, 0.15, br), sstep(2, 15, rift));
        if (w <= 0.02) return 0;
        // 0084：按到断层线的实际距离（噪声值 / 梯度）做——原按噪声值阈值，断层面宽随噪声坡度变，坡度大处只 2–3 格宽、成绝壁（出生点南 13–20 格墙）。
        // 现断层面统一 ~10 格宽（最陡 ~3.5 格/格）、崖脚 ~15 格碎石坡、抬升盘背面 ~100 格缓倾
        double n = faultNoise(s, x, z);
        double gx = (faultNoise(s, x + 2, z) - faultNoise(s, x - 2, z)) / 4, gz = (faultNoise(s, x, z + 2) - faultNoise(s, x, z - 2)) / 4;
        double d = n / Math.max(1e-5, Math.hypot(gx, gz));   // 到断层线的有向距离（格）
        double face = sstep(-5, 5, d);
        double back = Math.exp(-Math.max(0, d) / 100);
        double talus = 0.18 * (1 - face) * sstep(-20, -4, d);
        return w * 24 * (face * (0.4 + 0.6 * back) + talus - 0.3);
    }

    static double faultNoise(long s, double x, double z) {
        return perlin(s ^ 0xFA17L, x / 900, z / 900) + 0.12 * perlin(s ^ 0xFA18L, x / 160, z / 160);
    }

    /** 高原陡坎：克拉通高原边缘（大断崖型）——把克拉通值的平缓过渡收紧到中点附近（加噪声免直线），台面与低地之间一道 ~20 格陡坎。 */
    static double escarpment(long s, double x, double z, double crat, double arid) {
        if (crat <= 0.02 || crat >= 0.98) return 0;
        // 0081d：两级噪声让崖线弯曲、带凹口
        // 0122 + λ1200 ±0.15（崖线千公里尺度进退 ~190 格）：陆核瓣是简单椭圆，边缘是半径数千公里的平滑大弧（2000 km 段偏离比 ~0.07，近直）；
        // 真实克拉通边缘很不规则（形态细节，同海岸分形，登记为尺度代理）
        double c = crat + 0.15 * perlin(s ^ 0xE5C9L, x / 1200, z / 1200) + 0.08 * perlin(s ^ 0xE5CAL, x / 150, z / 150) + 0.02 * perlin(s ^ 0xE5CBL, x / 30, z / 30);
        // 0109 改成局部陡崖（同大断崖）：崖线附近崖顶一侧抬起 ESC_H、向高原内部 ~250 格回落，崖下一侧不动。
        // 原 32·(阶跃 − 克拉通值) 把克拉通值的平缓过渡收成一道崖——崖下整片压低 ~15、崖上整片抬高，再乘"只取 1/4"的区域场后，区域场边界成了
        // 凹陷盆地的直边（用户种子 4974871473676422092 (1600,5400) 一带方形凹地）
        double u = (c - 0.5) / ESC_GRAD;   // 到崖线的有向距离（格，高原侧为正）
        if (u < -40 || u > 520) return 0;
        // 0119 有无（原 λ2500 区域场取约 1/4）：高原边缘在干旱区保持成陡崖（风化慢、坡面以崩落为主——科罗拉多高原 Mogollon Rim、马里 Bandiagara、
        // 撒哈拉塔西利），湿润区被土壤蠕移与流水磨成圆缓坡；且台面须明显高出周边（高差 35→50 格 ≈ 770→1100 m 渐起；边缘高差中位 ~20 格）。
        // 只按干旱：有崖边缘 10–15% → 50–64%（内陆断崖成主流，违背"以大断崖为主"）
        // 0122 湿润区也有崖（单面山崖靠坚硬盖层，尼亚加拉断崖在湿润区），只是被磨得较圆缓：高度 ×0.5；原湿润区为 0 → 有崖边缘只 1–10%
        double rel = cratContrastAt(x, z);
        double gate = (0.5 + 0.5 * arid) * sstep(ESC_REL_LO, ESC_REL_HI, rel) * Math.min(1, rel / ESC_H);   // 0122 崖高不超过台面高差；0129 改读共享 Geology.ARID
        if (gate <= 0.02) return 0;
        double face = sstep(-5, 5, u);
        double back = Math.exp(-Math.max(0, u) / 250) * (1 - sstep(320, 500, u));
        double talus = 0.15 * (1 - face) * sstep(-20, -5, u);
        return gate * ESC_H * (face * back + talus);
    }

    static final double ESC_REL_LO = 12, ESC_REL_HI = 25;   // 0119 内陆断崖台面高差门槛（格）；0122 35/50 → 12/25（地盾比地台只高 ~28 格，边缘高差中位 9–22；地球单面山崖落差 100–600 m）

    /** 0119 克拉通高原边缘高差（格）：64 格节点双线性插值。 */
    static double cratContrastAt(double x, double z) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double a = cratContrast(i, j), b = cratContrast(i + 1, j), c = cratContrast(i, j + 1), d = cratContrast(i + 1, j + 1);
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    private static final ConcurrentHashMap<Long, Double> CONTR = new ConcurrentHashMap<>();
    private static volatile long contrSeed = Long.MIN_VALUE;

    /** 节点处：沿克拉通值上升方向 ±400 格的宏观高程差（台面 − 周边低地）；只在高原边缘带求（其余 0）。 */
    static double cratContrast(int i, int j) {
        long s = MacroClimate.seed();
        if (contrSeed != s) { CONTR.clear(); contrSeed = s; }
        long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
        Double v = CONTR.get(key);
        if (v != null) return v;
        double[] n0 = node(i, j);
        double r = 0;
        // 只取克拉通自身轮廓形成的边缘：克拉通范围另乘"离板界 1200→2600 格"与"非造山带"渐变，这两段边缘平行于板界/造山带（近直线），
        // 地质上是朝活动带缓倾、不成崖（实测直段：弦 2192 km、偏离 0.06）
        if (n0[1] > 0.02 && n0[1] < 0.98 && n0[8] > 0.87 && n0[0] < 15 && n0[9] > 600) {
            double gx = node(i + 1, j)[1] - node(i - 1, j)[1], gz = node(i, j + 1)[1] - node(i, j - 1)[1], gl = Math.hypot(gx, gz);
            if (gl > 1e-6) {
                double x = (double) i * GEO, z = (double) j * GEO;
                r = MacroTerrain.height(x + gx / gl * 400, z + gz / gl * 400) - MacroTerrain.height(x - gx / gl * 400, z - gz / gl * 400);
            }
        }
        if (CONTR.size() > 400_000) CONTR.clear();
        CONTR.put(key, r);
        return r;
    }

    static final double ESC_H = 26, ESC_GRAD = 0.0008;   // 0109 内陆断崖高、克拉通值每格变化（换算格距）

    static final double GE_H = 40, GE_C = 0.655, GE_GRAD = 0.0005;   // 0092 大断崖：崖高（格）、地壳值等值线（离海 ~100–220 格）、地壳值每格变化（换算格距）

    /**
     * 0092 被动陆缘大断崖（南部非洲大断崖 / 德拉肯斯山、西高止山、巴西海岸山脉、澳大利亚东部大断崖）：抬升的被动大陆边缘被侵蚀后退，
     * 离海一两百格处一道平行海岸的连续陡崖，崖顶最高、背坡向内陆缓倾（崖顶 = 分水岭）。等值线取平滑地壳场（大尺度海岸的平行线，不随细碎海湾弯折），
     * 两级噪声让崖线弯曲带凹口；崖面 ~10 格、崖脚碎石坡、背坡 ~300 格降到 0（不抬高整个内陆）。
     * 只在被动陆缘（离板界 800→1800 渐起）、非造山带、非强沉积盆地、λ4000 区域场取约六成海岸。
     */
    static double greatEscarpment(long s, double x, double z, double[] g) {
        double[] wu = greatEscarpmentLine(s, x, z, g);
        if (wu == null) return 0;
        double w = wu[0], u = wu[1];
        double face = sstep(-5, 5, u);
        double back = Math.exp(-Math.max(0, u) / 300) * (1 - sstep(300, 480, u));   // 背坡 480 格内平滑归零（下面按地壳值提前退出处 u≈500，原剩 19% 成 7–8 格台阶）
        double talus = 0.15 * (1 - face) * sstep(-22, -5, u);
        return w * GE_H * (face * back + talus);
    }

    /** 大断崖门控权重与到崖线的有向距离 {w, u}（格，内陆为正）；不在大断崖带 → null。探针测崖线长度/弯曲度也用它。 */
    static double[] greatEscarpmentLine(long s, double x, double z, double[] g) {
        double c = g[8], e1 = g[9];
        if (c < GE_C - 0.15 || c > GE_C + 0.38) return null;   // 弯曲（±0.063）+ 后退距离（−0.03…+0.11）后放宽提前退出
        // 门控：离板界 800→1800（被动陆缘，只排除紧贴活动陆缘的海岸）、非造山带、只排除很强的沉积盆地（崖前本就是沿海沉积平原）
        double w = sstep(800, 1800, e1) * (1 - sstep(30, 80, g[0])) * (1 - sstep(0.5, 0.9, g[2]));
        if (w <= 0.02) return null;
        // 0118 有无由"内陆是否被抬高"决定（原 λ4000 区域场取 ~60% 海岸）：大断崖都在海岸后紧挨高原的抬升被动陆缘
        //（南部非洲高地 ~1500 m、德干、巴西高原、澳大利亚东部高地）；内陆低平的被动陆缘没有（美国东岸、阿根廷、西伯利亚）。
        // 内陆高 = 朝内陆 300/600/900 格处宏观高程的最大值 − 63（格；1 格 = 22 m）：20 → 40 格（~440 → ~880 m）渐起（0122）。高原成片不连续 → 崖段自然分段
        // 崖线弯曲 + 山嘴/沟谷：λ600 ±80 格、λ150 ±30 格、λ50 脊状 ±16 格（真实大断崖被溪流切得破碎）。原 λ180 ±24 / λ35 ±8，实测成一条笔直长崖带平行直纹
        double cn = c + 0.040 * (fbm(s ^ 0x6E5DL, x, z, 600, 2, 0.5) - 0.5) * 2
                      + 0.015 * (fbm(s ^ 0x6E5FL, x, z, 150, 2, 0.5) - 0.5) * 2
                      + 0.008 * (ridged(s ^ 0x6E5EL, x, z, 50) - 0.555) * 2.5;
        // 0118 崖线后退距离 ∝ 侵蚀速率（Geology.K 可蚀性，0129 改读共享 g[11]）；后退 −100…+220 格（相对等值线）。沿海岸随气候/岩性大尺度进退——
        // 原崖线贴平滑地壳等值线，覆盖一长就成几千格笔直长墙（离线实测弦 >800 km、偏离比 <0.08 的直段 1–7 条）
        double retreat = GE_RETREAT * g[11] - 100;
        double u = (cn - GE_C) / GE_GRAD - retreat;               // 到崖线的有向距离（格，内陆为正）
        if (u < -30 || u > 490) return null;                      // 崖脚碎石坡 −22、背坡 480 外为 0——内陆高只在崖带内求（全陆地求让冷启动 ×3）
        w *= sstep(GE_HINT_LO, GE_HINT_HI, hinterlandAt(x, z));
        if (w <= 0.02) return null;
        return new double[] {w, u};
    }

    static final double GE_HINT_LO = 20, GE_HINT_HI = 40;   // 0118 大断崖内陆高（格，高出海面）；0122 30/55 → 20/40（0121 宏观重做后覆盖降到 2.9–3.6%，地球粗估 5–10%；德干高原 600–900 m）
    static final double GE_RETREAT = 320;                    // 0118 崖线后退距离 = 320·可蚀性 − 100（格）

    /** 0118 内陆高（格）：64 格节点双线性插值。 */
    static double hinterlandAt(double x, double z) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double a = hinterland(i, j), b = hinterland(i + 1, j), c = hinterland(i, j + 1), d = hinterland(i + 1, j + 1);
        double h0 = a + (b - a) * tx, h1 = c + (d - c) * tx;
        return h0 + (h1 - h0) * tz;
    }

    private static final ConcurrentHashMap<Long, Double> HINT = new ConcurrentHashMap<>();
    private static volatile long hintSeed = Long.MIN_VALUE;

    /** 节点处：沿地壳值上升方向（朝内陆，取相邻节点地壳值差）300/600/900 格的宏观高程最大值 − 63；只在大断崖带附近求（其余 0，不费时）。 */
    static double hinterland(int i, int j) {
        long s = MacroClimate.seed();
        if (hintSeed != s) { HINT.clear(); hintSeed = s; }
        long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
        Double v = HINT.get(key);
        if (v != null) return v;
        double[] n0 = node(i, j);
        double r = 0;
        if (n0[8] > GE_C - 0.2 && n0[8] < GE_C + 0.4 && n0[9] > 600 && n0[0] < 90) {
            double gx = node(i + 1, j)[8] - node(i - 1, j)[8], gz = node(i, j + 1)[8] - node(i, j - 1)[8], gl = Math.hypot(gx, gz);
            if (gl > 1e-6) {
                double x = (double) i * GEO, z = (double) j * GEO, m = -1e9;
                for (double d : new double[] {300, 600, 900}) m = Math.max(m, MacroTerrain.height(x + gx / gl * d, z + gz / gl * d));
                r = Math.max(0, m - 63);
            }
        }
        if (HINT.size() > 400_000) HINT.clear();
        HINT.put(key, r);
        return r;
    }

    static final double INS_GRID = 700;

    /** 岛山（乌鲁鲁/糖面包山型 bornhardt）：古老结晶岩基底在湿热/稀树气候下深风化、剥蚀后留下的陡壁圆顶孤丘——非沉积区、年均 ≥8 °C，克拉通上更多。 */
    static double inselbergs(long s, double x, double z) {
        long gx0 = (long) Math.floor(x / INS_GRID), gz0 = (long) Math.floor(z / INS_GRID);
        double sum = 0;
        for (long gz = gz0 - 1; gz <= gz0 + 1; gz++) {
            for (long gx = gx0 - 1; gx <= gx0 + 1; gx++) {
                long h = hash(s ^ 0x1A5EL, gx, gz);
                double cx = (gx + 0.2 + 0.6 * u01(hash(h, 1, 0))) * INS_GRID, cz = (gz + 0.2 + 0.6 * u01(hash(h, 2, 0))) * INS_GRID;
                double r = 50 + 80 * u01(hash(h, 3, 0));
                double dx = x - cx, dz = z - cz;
                if (dx * dx + dz * dz > 4 * r * r) continue;
                double[] g = geo(cx, cz);
                // 0120 + 非山地 + 0129 改读共享结晶基底权重 g[12]（排除沉积/褶皱带/火山）：岛山是夷平面上的剥蚀残丘（结晶基底、湿热/稀树深风化、低起伏）
                double prob = g[12] * (0.12 + 0.5 * g[1]) * sstep(8, 16, g[5]) * (1 - sstep(20, 60, g[0]));
                if (u01(hash(h, 4, 0)) >= prob) continue;
                if (!dryFootprint(gx, gz, cx, cz, r)) continue;   // 占地内有河谷/溪/小湖就不放（岛山是剥蚀残留的硬岩，水不会在山体里）
                double hh = 25 + 40 * u01(hash(h, 5, 0));
                double ang = Math.PI * u01(hash(h, 6, 0)), ex = 0.7 + 0.6 * u01(hash(h, 7, 0));
                if (u01(hash(h, 8, 0)) < 0.35) {
                    // 0081d 岩丘群（卡塔丘塔型）：3–5 个穹丘挤在一起，丘间深沟
                    int nd = 3 + (int) (3 * u01(hash(h, 9, 0)));
                    double best = 0;
                    for (int d = 0; d < nd; d++) {
                        double da = 2 * Math.PI * u01(hash(h, 10, d)), dr = 0.55 * r * Math.sqrt(u01(hash(h, 11, d)));
                        double sr = r * (0.35 + 0.2 * u01(hash(h, 12, d))), sh = hh * (0.6 + 0.4 * u01(hash(h, 13, d)));
                        best = Math.max(best, bornhardt(hash(h, 14, d), x, z, cx + dr * Math.cos(da), cz + dr * Math.sin(da), sr, sh, da, 1));
                    }
                    sum += best;
                } else {
                    sum += bornhardt(h, x, z, cx, cz, r, hh, ang, ex);
                }
            }
        }
        return sum;
    }

    /**
     * 0081d 单个岛山（bornhardt）：原椭圆 √(1−q²) 圆顶在游戏里像一个光滑的蛋——改为：轮廓按角度不规则扰动（±15% + 三瓣），
     * 剖面陡壁圆顶 (1−q^2.4)^0.45，表面沿节理的沟槽（片状剥落/节理风化，λ~28 脊状沟）与粗糙起伏，坡脚一圈碎石裙。
     */
    static double bornhardt(long h, double x, double z, double cx, double cz, double r, double hh, double ang, double ex) {
        double dx = x - cx, dz = z - cz;
        if (dx * dx + dz * dz > 2.2 * r * r * Math.max(ex, 1 / ex) * Math.max(ex, 1 / ex)) return 0;
        double ca = Math.cos(ang), sa = Math.sin(ang);
        double u = (dx * ca + dz * sa) / (r * ex), v = (-dx * sa + dz * ca) * ex / r;
        double th = Math.atan2(v, u);
        double rr = 1 + 0.15 * perlin(h, Math.cos(th) * 1.6 + 7.3, Math.sin(th) * 1.6) * 1.6 + 0.08 * Math.cos(3 * th + 6.28 * u01(hash(h, 20, 0)));
        double q = Math.sqrt(u * u + v * v) / rr;
        if (q >= 1.3) return 0;
        if (q >= 1) return hh * 0.06 * (1.3 - q) / 0.3;   // 碎石裙
        double base = hh * Math.pow(1 - Math.pow(q, 2.4), 0.45);
        // 节理沟槽：旋转坐标里沿一个方向的脊状噪声（1−|n|）⁴ 取细沟，越靠顶越深
        double ja = 3.14 * u01(hash(h, 21, 0)), jc = Math.cos(ja), js = Math.sin(ja);
        double gx = (dx * jc + dz * js) / 28, gz = (-dx * js + dz * jc) / 90;
        double groove = 1 - Math.min(1, Math.abs(perlin(h ^ 0x6A0L, gx, gz) * 1.6));
        groove = groove * groove * groove * groove;
        double rough = fbm(h ^ 0x6A1L, x, z, 14, 2, 0.5);
        return Math.max(0, base - hh * 0.10 * groove * (1 - q * 0.5) + hh * 0.03 * rough + hh * 0.06 * Math.max(0, (q - 0.9) / 0.1));
    }

    /** 水体探针（由 MacroErosion 注入：地形层不反向依赖水系层）：(x,z) 半径 r 内有无河谷/溪/小湖。 */
    public interface WaterProbe {
        boolean wet(double x, double z, double r);
    }

    private static volatile WaterProbe probe = (x, z, r) -> false;

    public static void setWaterProbe(WaterProbe p) {
        probe = p;
    }

    private static final ConcurrentHashMap<Long, Boolean> DRY = new ConcurrentHashMap<>();
    private static volatile long drySeed = Long.MIN_VALUE;

    /** 岛山站点占地是否无水（按站点缓存）。 */
    static boolean dryFootprint(long gx, long gz, double cx, double cz, double r) {
        long s = MacroClimate.seed();
        if (drySeed != s) { DRY.clear(); drySeed = s; }
        long k = (gx << 32) ^ (gz & 0xFFFFFFFFL);
        Boolean v = DRY.get(k);
        if (v == null) {
            v = !probe.wet(cx, cz, r * 1.3);
            if (DRY.size() > 200_000) DRY.clear();
            DRY.put(k, v);
        }
        return v;
    }

    static long hash(long seed, long a, long b) {
        long h = seed * 0x9E3779B97F4A7C15L + a * 0xBF58476D1CE4E5B9L + b * 0x94D049BB133111EBL;
        h ^= h >>> 31; h *= 0xD6E8FEB86659FD93L; h ^= h >>> 32; h *= 0x9E3779B97F4A7C15L; h ^= h >>> 29;
        return h;
    }

    static double u01(long h) {
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    // ===== 地质网格（64 格节点：省份分量 + 节点气温/降水）=====

    /** 公开版 {@link #geo}（小气候用）。 */
    public static double[] geology(double x, double z) {
        return geo(x, z);
    }

    /** {山体包络, 克拉通, 沉积, 丘陵省, 盆岭, 年均气温, 降水, 裂谷深, 地壳值, 离板界距离（封顶 1e5）, 0125 U, K, 0129 BASEMENT, SOFT, ARID}，双线性插值。 */
    static double[] geo(double x, double z) {
        double fx = x / GEO, fz = z / GEO;
        int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
        double tx = fx - i, tz = fz - j;
        double[] a = node(i, j), b = node(i + 1, j), c = node(i, j + 1), d = node(i + 1, j + 1);
        double[] r = new double[15];
        for (int k = 0; k < 15; k++) {
            double h0 = a[k] + (b[k] - a[k]) * tx, h1 = c[k] + (d[k] - c[k]) * tx;
            r[k] = h0 + (h1 - h0) * tz;
        }
        return r;
    }

    private static final ConcurrentHashMap<Long, double[]> NODES = new ConcurrentHashMap<>();
    private static volatile long nodeSeed = Long.MIN_VALUE;

    /** 线程内直接映射小缓存（同一区块反复查同几个节点）。 */
    private static final class Memo {
        final long[] k = new long[64];
        final double[][] v = new double[64][];
        long seed = Long.MIN_VALUE;
    }
    private static final ThreadLocal<Memo> MEMO = ThreadLocal.withInitial(Memo::new);

    static double[] node(int i, int j) {
        long s = MacroClimate.seed();
        Memo m = MEMO.get();
        if (m.seed != s) { java.util.Arrays.fill(m.k, Long.MIN_VALUE); java.util.Arrays.fill(m.v, null); m.seed = s; }
        long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
        int slot = (int) ((i * 31 + j) & 63);
        if (m.k[slot] == key && m.v[slot] != null) return m.v[slot];
        if (nodeSeed != s) { NODES.clear(); nodeSeed = s; }
        double[] v = NODES.get(key);
        if (v == null) {
            double x = (double) i * GEO, z = (double) j * GEO;
            double[] g = MacroTerrain.geology(x, z);
            double mtn = g[0], crat = g[1], sed = g[2], hill = g[3], br = g[5];
            double t = MacroClimate.temperature(x, z), p = MacroClimate.precipitation(x, z);
            double[] q = Geology.fromGeology(g, p, t);   // 0125 U、K + 0129 BASEMENT、SOFT、ARID
            v = new double[] {mtn, crat, sed, hill, br, t, p, g[14], g[6], Math.min(1e5, g[7]),
                q[Geology.U], q[Geology.K], q[Geology.BASEMENT], q[Geology.SOFT], q[Geology.ARID]};
            if (NODES.size() > 400_000) NODES.clear();
            NODES.put(key, v);
        }
        m.k[slot] = key;
        m.v[slot] = v;
        return v;
    }

    // ===== 噪声 =====

    static double sstep(double a, double b, double v) {
        double t = (v - a) / (b - a);
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }

    /** 0096 供别的包用（小溪域扭曲）。 */
    public static double fbmPublic(long seed, double x, double z, double wl, int oct, double persist) {
        return fbm(seed, x, z, wl, oct, persist);
    }

    /** 分形梯度噪声 ∈ 约 [−1,1]。 */
    static double fbm(long seed, double x, double z, double wl, int oct, double persist) {
        double sum = 0, amp = 1, norm = 0;
        for (int o = 0; o < oct; o++) {
            sum += amp * perlin(seed + o * 0x9E37L, x / wl, z / wl);
            norm += amp;
            amp *= persist;
            wl *= 0.5;
        }
        return sum / norm * 3.5;   // 实测：归一化后标准差 0.226（三倍频）/ 0.257（两倍频）→ ×3.5 后约 0.5，峰值约 ±1.7
    }

    /** 脊状噪声 ∈ [0,1]：1 − |n|，两倍频。 */
    static double ridged(long seed, double x, double z, double wl) {
        double a = 1 - Math.abs(perlin(seed, x / wl, z / wl) * 1.6);
        double b = 1 - Math.abs(perlin(seed + 0x51L, x / (wl * 0.5), z / (wl * 0.5)) * 1.6);
        a = Math.max(0, a);
        b = Math.max(0, b);
        return (a * a * 0.7 + b * b * 0.3);
    }

    static double perlin(long seed, double x, double z) {
        long ix = (long) Math.floor(x), iz = (long) Math.floor(z);
        double fx = x - ix, fz = z - iz;
        double u = fx * fx * fx * (fx * (fx * 6 - 15) + 10), v = fz * fz * fz * (fz * (fz * 6 - 15) + 10);
        double n00 = grad(seed, ix, iz, fx, fz), n10 = grad(seed, ix + 1, iz, fx - 1, fz);
        double n01 = grad(seed, ix, iz + 1, fx, fz - 1), n11 = grad(seed, ix + 1, iz + 1, fx - 1, fz - 1);
        double a = n00 + (n10 - n00) * u, b = n01 + (n11 - n01) * u;
        return a + (b - a) * v;
    }

    private static double grad(long seed, long ix, long iz, double dx, double dz) {
        long h = seed * 0x9E3779B97F4A7C15L + ix * 0xBF58476D1CE4E5B9L + iz * 0x94D049BB133111EBL;
        h ^= h >>> 31; h *= 0xD6E8FEB86659FD93L; h ^= h >>> 32;
        double ang = (h >>> 11) * (1.0 / (1L << 53)) * Math.PI * 2;
        return Math.cos(ang) * dx + Math.sin(ang) * dz;
    }
}
