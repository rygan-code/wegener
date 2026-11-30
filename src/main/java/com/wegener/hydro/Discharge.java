package com.wegener.hydro;

/**
 * 0123 水系统一（合并第 1 步）：河流与小溪共用的"流量 → 宽、深"定律。
 *
 * <p>原两套：河流半宽 1.2 + 1.05·√q（河源 q 2→10 再 ×0.45→1 收窄），小溪半宽按上游长度 2.25→4.5——最大的小溪（~9 格）比刚出现的河（q≈4，~3.4 格）还宽，
 * 溪汇入、河出现处宽度跳变。现统一为 q 的幂律：半宽 2.0 + 1.3·q^0.4、深 1.2 + 0.6·q^0.3（游戏尺度代理：真实 400 km 的河宽几十米，不到 1 格；
 * 指数压低让小溪 ~8–10 格、q=4 的河 ~12.5 格、q=160 的大河 ~28 格，宽度随流量连续）。</p>
 *
 * <p>流量单位同 MacroHydro：q = Σ 上游面积 × 降水 / 256²（格²）。小溪的上游面积按 Hack 定律由上游河长反推：L(km) = 1.4·A(km²)^0.6，1 格 ≈ 0.83 km。
 * 最长的小溪（480 格 ≈ 400 km）A ≈ 1.2 万 km²、q ≈ 0.27·降水；粗格河网从 q ≈ 4（~2000 km 级）起——中间缺一档，由合并第 2 步（统一拓扑）补。</p>
 */
public final class Discharge {
    private Discharge() {}

    public static final double HW0 = 5.0, HWK = 1.85, HWE = 0.40;   // 半宽 = HW0 + HWK·q^HWE（加宽 1.3–1.4×：成河 ~16 格、大河 ~38–42 格）
    public static final double D0 = 2.4, DK = 1.25, DE = 0.32;      // 深：中下游小溪 ~3.0–3.3、中河 ~4.3、大河缓封顶 ~6.5 格（满足 3 格深水刷怪与 5×5×2 开阔垂钓）
    static final double KM_PER_BLOCK = 0.83, HACK_C = 1.4, HACK_E = 0.6, Q_AREA = 256.0 * 256.0;

    public static double halfWidth(double q) {
        return HW0 + HWK * Math.pow(Math.max(0, q), HWE);
    }

    public static double depth(double q) {
        double raw = D0 + DK * Math.pow(Math.max(0, q), DE);
        return raw <= 4.5 ? raw : 4.5 + 3.0 * (raw - 4.5) / (3.0 + (raw - 4.5));
    }

    /** 上游河长（格）与降水 → 流量（Hack 定律反推上游面积）。 */
    public static double fromLength(double lenBlocks, double precip) {
        double lkm = KM_PER_BLOCK * Math.max(0, lenBlocks);
        double akm2 = Math.pow(lkm / HACK_C, 1 / HACK_E);
        return Math.max(0, precip) * akm2 / (KM_PER_BLOCK * KM_PER_BLOCK) / Q_AREA;
    }
}
