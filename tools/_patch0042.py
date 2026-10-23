import io

p = 'src/main/java/com/wegener/terrain/macro/MacroTerrain.java'
s = io.open(p, encoding='utf-8').read()

# 1) 恢复 0034 常量（三级等权格点 + 统一度量 + 抖动），加活动带
old_consts_start = s.index('    // ===== 板块镶嵌（0037')
old_consts_end = s.index('    // ===== 区域分异场')
new_consts = '''    // ===== 板块镶嵌（0042 回退到 0034/0035 架构：三级等权格点+活动带，用户指定）=====
    static final double[] LEVEL_LATTICE = {12800, 4267, 2133};   // 巨/中/残块三级
    static final double[] LEVEL_TERMINAL_Q = {0.55, 0.30, 1.0};  // 各层终止概率
    static final int PLATE_LOOKUP = 1;                  // 每层查 ±1 格点（等权、无远站）
    static final double JITTER_FRAC = 0.35;
    static final double ORIENT_WAVELENGTH = 16000;     // 区域走向场：统一度量（边界直线+条带走向）
    static final int ORIENT_OCTAVES = 2;
    static final double ANISO_REG_MIN = 0.72;          // 区域度量椭圆度（统一施加）
    static final double ACTIVITY_WAVELENGTH = 12000;  // 活动带场（0035：零等值线=碎裂带）
    static final int ACTIVITY_OCTAVES = 1;            // 1 倍频=长而光滑的带
    static final double BELT_HALF_WIDTH = 0.28;       // 带半宽
    static final double SPLIT_NEARFAULT_BOOST = 1.10; // 断层邻近碎屑化（深2+）
    static final double PASSIVE_PAIR_CHANCE = 0.45;    // 被动板块对
    static final double PLATE_CONT_CHANCE = 0.40;      // 板块大陆极性概率
    static final double SUBDUCT_LIGHTER_BIAS = 0.80;   // 轻板块俯冲先验
    static final double POLARITY_LAND_BIAS = 0.15;     // 极性-地壳耦合

'''
s = s[:old_consts_start] + new_consts + s[old_consts_end:]

# 2) 恢复撕裂参数（0035 的双尺度）
s = s.replace('''    static final double TEAR1_AMP = 260, TEAR1_WL = 900;   // 撕裂三尺度（全线性插值=真折点，犬牙交错）
    static final double TEAR2_AMP = 130, TEAR2_WL = 280;
    static final double TEAR3_AMP = 60, TEAR3_WL = 90;''',
'''    static final double TEAR1_AMP = 120, TEAR1_WL = 600;   // 撕裂双尺度（0035：中频平滑+细频线性）
    static final double TEAR2_AMP = 50, TEAR2_WL = 160;''')

# 3) 恢复弧度参数
s = s.replace('''    static final double ARC_AMP = 2600, ARC_WL = 16000;               // 长波弧度（0040 加强：长条带大弧度弯曲）''',
'''    static final double ARC_AMP = 2200, ARC_WL = 12000;               // 长波弧度：俯冲带弧形基因''')

# 4) 恢复应力场参数（仅用于撕裂的宏观调制，不用于断层取向）
s = s.replace('static final double STRESS_WL = 22000;             // 区域应力场（0041：放宽——15000 致面条化，0039 的 20000 最好）',
              'static final double STRESS_WL = 22000;             // 应力场（仅撕裂调制用，0042 回退取消断层取向绑定）')
s = s.replace('static final double STRESS_DEV = Math.PI / 4.0;    // 断层角偏差（±45°，0041：打破平行面条）',
              '')
s = s.replace('static final double STRESS_INHERIT = 0.28;         // 子断层向父拉近（0041：降低——0.4 传播过强致面条）',
              '')
s = s.replace('static final int STRESS_OCT = 2;', '')

# 5) warpPlate：恢复 0035 双尺度撕裂（无 rough 分区、无三尺度）
old_warp = s.index('    /** 统一板块域扭曲')
old_warp_end = s.index('    private static boolean terminal')
new_warp = '''    /** 板块域扭曲：平滑长波 + 双尺度撕裂（0035 风格）。 */
    private static double[] warpPlate(long seed, double x, double z) {
        double wx = x + ARC_AMP * noise(seed ^ 0xA0FA1L, x, z, ARC_WL, 2)
            + WARP_PLATE_AMP * noise(seed ^ 0xA17E9L, x, z, WARP_PLATE_WL, WARP_PLATE_OCT)
            + TEAR1_AMP * noise(seed ^ 0xA39FBL, x, z, TEAR1_WL, 2)
            + TEAR2_AMP * noiseLinear(seed ^ 0xA49FCL, x, z, TEAR2_WL);
        double wz = z + ARC_AMP * noise(seed ^ 0xA1EB2L, x, z, ARC_WL, 2)
            + WARP_PLATE_AMP * noise(seed ^ 0xA28EFL, x, z, WARP_PLATE_WL, WARP_PLATE_OCT)
            + TEAR1_AMP * noise(seed ^ 0xA5AFDL, x, z, TEAR1_WL, 2)
            + TEAR2_AMP * noiseLinear(seed ^ 0xA6CD3L, x, z, TEAR2_WL);
        return new double[] {wx, wz};
    }

    /** 活动带场：零等值线 |n|≈0 为碎裂带。 */
    private static double beltActivity(long seed, double x, double z) {
        double n = noise(seed ^ 0xADCF1L, x, z, ACTIVITY_WAVELENGTH, ACTIVITY_OCTAVES);
        return 1.0 - Math.min(1.0, Math.abs(n) / BELT_HALF_WIDTH);
    }

'''
s = s[:old_warp] + new_warp + s[old_warp_end:]

# 6) 恢复 terminal() + plateAt（0034 统一可见性 + 0035 活动带 + 适配新接口）
old_plate_start = s.index('    private static boolean terminal')
old_plate_end = s.index('    private static boolean polarity')
new_plate = '''    private static boolean terminal(long seed, int lvl, long gx, long gz) {
        if (lvl >= LEVEL_LATTICE.length - 1) {
            return true;
        }
        double lat = LEVEL_LATTICE[lvl];
        double act = beltActivity(seed, (gx + 0.5) * lat, (gz + 0.5) * lat);
        double gain = lvl == 0 ? lerp(1.55, 0.20, act) : lerp(1.35, 0.35, act);
        double q = Math.max(0.02, Math.min(0.95, LEVEL_TERMINAL_Q[lvl] * gain));
        return hash01(seed, pack(60 + lvl, gx), pack(62 + lvl, gz)) < q;
    }

    private static PlateHit plateAt(long seed, double x, double z) {
        // 统一区域度量（等权直线边界，区域条带走向）
        double ox = noise(seed ^ 0xF1731L, x, z, ORIENT_WAVELENGTH, ORIENT_OCTAVES);
        double oz = noise(seed ^ 0xF2842L, x, z, ORIENT_WAVELENGTH, ORIENT_OCTAVES);
        double olen = Math.sqrt(ox * ox + oz * oz) + 1e-9;
        ox /= olen; oz /= olen;
        double aniso = lerp(ANISO_REG_MIN, 1.0, 0.5 + 0.5 * noise(seed ^ 0xF3953L, x, z, ORIENT_WAVELENGTH, ORIENT_OCTAVES));

        PlateHit hit = new PlateHit();
        double bestScore = Double.MAX_VALUE, secondScore = Double.MAX_VALUE;
        long bestId = 0, secondId = 0;
        int bestLevel = 0;
        double bestWeight = 1.0;

        // 三级等权格点：每层 ±1 格点收集「存在」的站点（统一可见性）
        for (int lvl = 0; lvl < LEVEL_LATTICE.length; lvl++) {
            double lat = LEVEL_LATTICE[lvl];
            long cx = (long) Math.floor(x / lat);
            long cz = (long) Math.floor(z / lat);
            for (int dx = -PLATE_LOOKUP; dx <= PLATE_LOOKUP; dx++) {
                for (int dz = -PLATE_LOOKUP; dz <= PLATE_LOOKUP; dz++) {
                    long gx = cx + dx, gz = cz + dz;
                    if (!terminal(seed, lvl, gx, gz)) {
                        continue;
                    }
                    boolean exists = true;
                    for (int pl = lvl - 1; pl >= 0; pl--) {
                        double plat = LEVEL_LATTICE[pl];
                        if (terminal(seed, pl, (long) Math.floor(gx * lat / plat), (long) Math.floor(gz * lat / plat))) {
                            exists = false;
                            break;
                        }
                    }
                    if (!exists) {
                        continue;
                    }
                    double jx = (hash01(seed, pack(10 * lvl, gx), pack(7 + 10 * lvl, gz)) - 0.5) * JITTER_FRAC * lat;
                    double jz = (hash01(seed, pack(13 + 10 * lvl, gx), pack(19 + 10 * lvl, gz)) - 0.5) * JITTER_FRAC * lat;
                    double sx = (gx + 0.5) * lat + jx;
                    double sz = (gz + 0.5) * lat + jz;
                    double ddx = x - sx, ddz = z - sz;
                    double u = (ddx * ox + ddz * oz) / aniso;
                    double v = (-ddx * oz + ddz * ox) * aniso;
                    double score = Math.sqrt(u * u + v * v);       // 等权：直线边界
                    if (score < bestScore) {
                        secondScore = bestScore; secondId = bestId;
                        bestScore = score; bestId = mix(pack(200 + lvl, gx), pack(240 + lvl, gz)); bestLevel = lvl; bestWeight = 1.0;
                    } else if (score < secondScore) {
                        secondScore = score; secondId = mix(pack(200 + lvl, gx), pack(240 + lvl, gz));
                    }
                }
            }
        }

        double gapSpatial = (secondScore - bestScore) * bestWeight;
        hit.tn = Math.min(1.0, gapSpatial / T_NARROW);
        hit.tm = Math.min(1.0, gapSpatial / T_MID);
        hit.tw = Math.min(1.0, gapSpatial / T_WIDE);
        hit.scale = LEVEL_LATTICE[bestLevel];
        hit.pairKey = bestId ^ secondId;
        hit.bestCont = polarity(seed, bestId);
        hit.secondCont = polarity(seed, secondId);
        hit.bestLighter = bestLevel >= 1;
        hit.key = bestId;
        hit.passive = hash01(seed, hit.pairKey, 7001) < PASSIVE_PAIR_CHANCE;
        // 缝合线：巨板块（层0）内部取一条隐伏断层
        if (bestLevel == 0) {
            double sang = Math.PI * hash01(seed, bestId, 9101);
            hit.sutureDist = Math.abs((x - 6400.0) * Math.cos(sang) + (z - 6400.0) * Math.sin(sang)); // 简化
            hit.sutureKey = bestId;
            hit.sutureScale = LEVEL_LATTICE[0];
        }
        return hit;
    }

'''
s = s[:old_plate_start] + new_plate + s[old_plate_end:]

# 7) 删掉多余的 faultAngle/noiseLinear/beltActivity（如重复）
import re
# 删重复 beltActivity（新块中已有）
s = re.sub(r'    /\*\* 活动带场（0036/0037：零等值线.*?\n    \}\n\n', '', s, flags=re.S)
# 删 faultAngle（不再需要）
s = re.sub(r'    /\*\* 断层取向：区域应力角.*?\n    \}\n\n', '', s, flags=re.S)
# 删 SPLIT_BASE_P 相关残留（常量块已被替换，但可能残留引用）
s = re.sub(r'    static final double\[\] SPLIT_BASE_P.*?\n', '', s)
s = re.sub(r'    static final int SPLIT_MAX_DEPTH.*?\n', '', s)
s = re.sub(r'    static final double CHILD_OFFSET_FRAC.*?\n', '', s)
s = re.sub(r'    static final double ROOT_LATTICE.*?\n', '', s)
s = re.sub(r'    static final double ROOT_JITTER_FRAC.*?\n', '', s)

# 8) 删残留的 noiseLinear 和 faultFactorForSuture（简化缝合线不再用）
s = re.sub(r'    /\*\* 线性插值值噪声.*?\n    \}\n\n', '', s, flags=re.S)
s = re.sub(r'    private static double faultFactorForSuture.*?\n    \}\n\n', '', s, flags=re.S)

io.open(p, 'w', encoding='utf-8', newline='\n').write(s)
print('0042 applied')
