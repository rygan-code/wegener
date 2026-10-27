package com.wegener.hydro;

import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 0063l 等高线连通域：湖面 = 包含湖坑的 {h1&lt;水位} 亚格连通分量。
 *
 * <p>治两症状（用户 4k 图实证，决策0063 §八）：①湖岸直角——512 整格泛洪把岸线裁成格边界
 * 直角；②湖-出流口不接触——链终点法下受水格（排离本湖）的低地永不为湖面，出流渠道与湖
 * 之间恒留旱带（四修仍 0%，判结构性）。</p>
 *
 * <p>判定：64 格细粒下降链（最陡下降，哈希平局）——链从细格心单调下降，只可能终于
 * 湖坑（=本湖分量）或自成洼地/入海/步数封顶（≠本湖分量）。<b>下降链不过分水岭</b>：
 * 溢流点下游像素的链背离湖坑直奔入海，0063k 的「越溢流点沿下游河谷无限蔓延」在
 * 像素下降语义下结构性不成立（该轮格粒度链传播已证伪入档）。</p>
 *
 * <p>链走<b>平滑场</b>（smoothedHeight——求解器 D8 场的连续版，无亚格噪声坑；
 * 首版走原始 h1 实测链死在 λ640-1800 噪声局部坑里，环带水 198k→36k 像素），深度
 * 测试用逐像素原始 h1——岸线跟等高线走；噪声洼坑在平滑流域内照常充水=岸线平滑。</p>
 *
 * <p>快路径（远离水的像素零额外求解）：仅当包含格 8 邻存在「湿湖且湖面高于本像素」时
 * 进环带慢路径；邻格用解算版 cell()（P6 序无关——0063j 的 CELLS.get 环带受求解顺序
 * 打得时有时无的教训）。深度测试用逐像素精确 h1——岸线跟等高线走。</p>
 *
 * <p>登记近似（D9）：连通性按细格心单链判定——同细格内分属两湖的像素按格心归属；
 * 环带宽 1 格（距湖格 ≥2 格的浅臂不延伸，由链终点法兜底）；下降链入湖格矩形即确认
 * （肩部高角进入时细格标记略宽于真分量）。</p>
 */
final class LakeShore {

    static final int FINE = 64;          // 亚格粒度（512 粗格的 1/8——岸线精度与步数成本折中）
    static final int STEP = 32;          // 下降链步长（半细格：链路径跳格但终点判定不受影响）
    static final int MAX_STEPS = 128;    // 128×32=4096 格=8 粗格，环带内足够抵达湖格
    static final int CACHE_MAX = 300_000;

    private static final ConcurrentHashMap<Long, Double> SHORE = new ConcurrentHashMap<>();
    private static final AtomicLong WALKS = new AtomicLong();

    private LakeShore() {}

    static void clear() {
        SHORE.clear();
        WALKS.set(0);
    }

    /** 本像素的湖面水位（亚格连通分量内），非湖 NaN。h1=调用方已算的床高（finalHeight，
     *  等高线场=玩家所见的床；求解器仍在平滑 h₁ 场上算水位/流向，D6）。 */
    static double level(double x, double z, double h1) {
        // 环带门：包含格 8 邻存在湿湖且湖面高于本像素（解算版——序无关）
        int cx = MacroHydro.cellX(x), cz = MacroHydro.cellZ(z);
        double gate = Double.NaN;
        for (int u = 0; u < 8; u++) {
            MacroHydro.HCell nb = MacroHydro.cell(cx + MacroHydro.NEIGHBORS[u][0], cz + MacroHydro.NEIGHBORS[u][1]);
            if (nb.lake && !nb.dryLake && nb.level > h1 && (Double.isNaN(gate) || nb.level > gate)) gate = nb.level;
        }
        if (Double.isNaN(gate)) return Double.NaN;
        double lvl = shoreOf((int) Math.floor(x / FINE), (int) Math.floor(z / FINE));
        return !Double.isNaN(lvl) && h1 < lvl ? lvl : Double.NaN;
    }

    /** 细格下降链（记忆化）：终点湿湖水位 / NaN。 */
    static double shoreOf(int fx, int fz) {
        long k = ((long) fz << 32) ^ (fx & 0xFFFFFFFFL);
        Double cached = SHORE.get(k);
        if (cached != null) return cached;
        if (SHORE.size() > CACHE_MAX) SHORE.clear();   // 确定性重算（纯函数）
        WALKS.incrementAndGet();
        double px = fx * FINE + FINE * 0.5, pz = fz * FINE + FINE * 0.5;
        double h = MacroClimate.smoothedHeight(px, pz);
        double result = Double.NaN;
        for (int s = 0; s < MAX_STEPS; s++) {
            MacroHydro.HCell c = MacroHydro.cell(MacroHydro.cellX(px), MacroHydro.cellZ(pz));
            if (c.lake && !c.dryLake) { result = c.level; break; }   // 抵达湖格=分量确认
            if (h < MacroHydro.SEA) break;                            // 入海（连海非湖）
            int best = -1;
            double bestDrop = 1e-9, tbA = 0, nhBest = h;
            for (int d = 0; d < 8; d++) {
                double nx = px + MacroHydro.NEIGHBORS[d][0] * STEP, nz = pz + MacroHydro.NEIGHBORS[d][1] * STEP;
                double nh = MacroClimate.smoothedHeight(nx, nz);
                double drop = (h - nh) / (d % 2 == 0 ? 1 : Math.sqrt(2));
                if (drop > bestDrop) { bestDrop = drop; best = d; tbA = tieBreak(nx, nz); nhBest = nh; }
                else if (best >= 0 && drop > 0 && Math.abs(drop - bestDrop) < 1e-9) {
                    double tb = tieBreak(nx, nz);
                    if (tb > tbA) { best = d; bestDrop = drop; tbA = tb; nhBest = nh; }
                }
            }
            if (best < 0) break;   // 亚格局部坑：自成洼地，不连本湖
            px += MacroHydro.NEIGHBORS[best][0] * STEP;
            pz += MacroHydro.NEIGHBORS[best][1] * STEP;
            h = nhBest;
        }
        SHORE.put(k, result);
        return result;
    }

    static double tieBreak(double x, double z) {
        return MacroHydro.hash01(MacroHydro.seed() ^ 0x5EEDL, (long) x, (long) z);
    }

    /** 探针（D5 证据）：[SHORE 缓存条数, 下降链执行次数]。 */
    static double[] info() {
        return new double[] {SHORE.size(), WALKS.get()};
    }
}
