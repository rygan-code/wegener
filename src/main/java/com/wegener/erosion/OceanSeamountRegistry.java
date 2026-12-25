package com.wegener.erosion;

import com.wegener.terrain.macro.MacroTerrain;
import com.wegener.util.HashKeys;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 统一海洋热点海山达尔文下沉演化注册表（合并 {@link CoralAtolls} 与 {@link OceanLandforms} 平顶海山扫描）：
 * <ul>
 *   <li>以与 {@link MacroTerrain#volcanoCandidates} 严格对齐的 1000m 网格单次预筛海洋热点火山候选，
 *       95%+ 非热点海域实现 O(1) 空表早退，消除 Atoll / Guyot 重复扫描；</li>
 *   <li>按达尔文热沉降生命周期统一判定单座下沉海山（堡礁/珊瑚环礁 → 平顶海山 Guyot → 常规海山），
 *       共享单份有界缓存且保持 100% P6 位一致。</li>
 * </ul>
 */
public final class OceanSeamountRegistry {
    private OceanSeamountRegistry() {}

    private static final double ARC_GRID = 1000.0;
    private static final int CACHE_MAX = 24_000;
    private static final int CELL_CACHE_MAX = 16_384;
    static final Candidate[] EMPTY_CANDS = new Candidate[0];

    static final class Candidate {
        final double[] vo;
        final double vcx, vcz, baseR;
        final double rRing, wRing;
        final double atollReach, atollFadeReach, guyotReach;
        final long vk, seamountKey;
        final int j;

        Candidate(double[] vo) {
            this.vo = vo;
            this.vcx = vo[0];
            this.vcz = vo[1];
            this.baseR = vo[2];
            this.vk = MacroTerrain.volcanoKey(vo);
            this.j = (int) vo[4];
            this.seamountKey = HashKeys.of((int) (vk ^ (vk >>> 32)), j * 131 + (int) Math.round(vo[0]));
            this.rRing = Math.max(46.0, Math.min(140.0, 0.32 * baseR));
            this.wRing = Math.max(14.0, Math.min(26.0, 0.11 * baseR));
            this.atollReach = (rRing + wRing + 24.0) * 1.40;
            this.atollFadeReach = (rRing + wRing + 42.0) * 1.40;
            double rTopMax = Math.max(32.0, Math.min(88.0, 0.24 * baseR));
            this.guyotReach = (rTopMax + 38.0) * 1.35 + 12.0;
        }
    }

    static final class Guyot {
        final double vcx, vcz, rTop, rOuter, plateauY;
        final long vk;
        final int j;

        Guyot(double vcx, double vcz, double rTop, double rOuter, double plateauY, long vk, int j) {
            this.vcx = vcx;
            this.vcz = vcz;
            this.rTop = rTop;
            this.rOuter = rOuter;
            this.plateauY = plateauY;
            this.vk = vk;
            this.j = j;
        }
    }

    static final class Entry {
        static final Entry NONE = new Entry(null, null);
        final CoralAtolls.Atoll atoll;
        final Guyot guyot;

        Entry(CoralAtolls.Atoll atoll, Guyot guyot) {
            this.atoll = atoll;
            this.guyot = guyot;
        }
    }

    static final class State {
        final long seed;
        final long epoch;
        final boolean bound;
        final ConcurrentHashMap<Long, Entry> seamounts = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Candidate[]> cellCands = new ConcurrentHashMap<>();

        State(long seed, long epoch, boolean bound) {
            this.seed = seed;
            this.epoch = epoch;
            this.bound = bound;
        }
    }

    private static final class CellMemo {
        long epoch = Long.MIN_VALUE;
        final long[] keys = new long[64];
        final Candidate[][] vals = new Candidate[64][];
    }

    private static final AtomicLong EPOCH = new AtomicLong(1L);
    private static volatile State STATE = new State(0L, EPOCH.get(), false);
    private static final ThreadLocal<CellMemo> CELL_MEMO = ThreadLocal.withInitial(CellMemo::new);

    static State state() {
        return STATE;
    }

    static void bindSeedReset(long seed) {
        STATE = new State(seed, EPOCH.incrementAndGet(), true);
    }

    static void ensureSeed(long seed) {
        State cur = STATE;
        if (cur.bound && cur.seed == seed) return;
        STATE = new State(seed, EPOCH.incrementAndGet(), true);
    }

    static void clearState() {
        STATE = new State(0L, EPOCH.incrementAndGet(), false);
    }

    /** 获取 {@code (x, z)} 所在 1000m 火山网格内的全部下沉海洋热点海山候选（单次扫描，线程内 64 槽无锁缓存）。 */
    static Candidate[] candidatesAt(State st, double x, double z) {
        int ax0 = (int) Math.floor(x / ARC_GRID);
        int az0 = (int) Math.floor(z / ARC_GRID);
        long k = HashKeys.of(ax0, az0);
        CellMemo memo = CELL_MEMO.get();
        if (memo.epoch != st.epoch) {
            java.util.Arrays.fill(memo.vals, null);
            memo.epoch = st.epoch;
        }
        int slot = ((ax0 & 7) << 3) | (az0 & 7);
        Candidate[] local = memo.vals[slot];
        if (local != null && memo.keys[slot] == k) {
            return local;
        }
        Candidate[] cached = st.cellCands.get(k);
        if (cached == null) {
            double cx = (ax0 + 0.5) * ARC_GRID;
            double cz = (az0 + 0.5) * ARC_GRID;
            double[][] raw = MacroTerrain.volcanoCandidates(cx, cz);
            ArrayList<Candidate> list = null;
            for (double[] vo : raw) {
                if (vo[5] <= 0.5 || (vo.length > 7 && vo[7] != 0.0) || vo[4] < 1.0) continue;
                if (list == null) list = new ArrayList<>(4);
                list.add(new Candidate(vo));
            }
            cached = list == null ? EMPTY_CANDS : list.toArray(new Candidate[0]);
            if (st.cellCands.size() > CELL_CACHE_MAX) st.cellCands.clear();
            Candidate[] prev = st.cellCands.putIfAbsent(k, cached);
            if (prev != null) cached = prev;
        }
        memo.keys[slot] = k;
        memo.vals[slot] = cached;
        return cached;
    }

    /** 达尔文热沉降统一分类：同一次求值确定单座热点海山的最终阶段（Atoll / Guyot / NONE）。 */
    static Entry getOrEval(State st, Candidate c) {
        Entry cached = st.seamounts.get(c.seamountKey);
        if (cached != null) return cached;
        Entry computed = classifySeamount(st, c);
        if (st.seamounts.size() > CACHE_MAX) st.seamounts.clear();
        Entry prev = st.seamounts.putIfAbsent(c.seamountKey, computed);
        return prev != null ? prev : computed;
    }

    private static Entry classifySeamount(State st, Candidate c) {
        double vcx = c.vcx, vcz = c.vcz;
        double hCenter = MacroTerrain.height(vcx, vcz);
        if (hCenter < -24.0 || hCenter > 84.0) return Entry.NONE;
        if (MacroTerrain.inActiveVolcanoCore(vcx, vcz, 80.0)) return Entry.NONE;

        // 阶段 1：热带暖水下沉火山 → 堡礁/珊瑚环礁（hCenter ∈ [22, 84]，暖海且无浑浊羽流）
        if (hCenter >= 22.0) {
            CoralAtolls.Atoll atoll = CoralAtolls.validateAtoll(st.seed, c.vk, c.j, c.vo, hCenter);
            if (atoll != null) {
                return new Entry(atoll, null);
            }
        }

        // 阶段 2：冷海或深沉降热点海山 → 波切平顶海山 Guyot（hCenter ∈ [-24, 48] 且历史上曾触及海面波切带）
        if (hCenter <= 48.0) {
            double subFactor = Math.max(0.18, MacroTerrain.hotspotSubsideFactor(c.j));
            double origPeak = c.vo[3] / subFactor;
            double hBase = hCenter - c.vo[3];
            double historicalSummit = hBase + origPeak + 8.0; // +8 格热隆起余量
            if (historicalSummit >= 60.0 && !hasOtherAtollCovering(st, vcx, vcz, c.seamountKey)) {
                double rTop = Math.max(32.0, Math.min(88.0, 0.24 * c.baseR));
                double rOuter = rTop + 38.0;
                double plateauY = Math.max(-20.0, Math.min(46.0, hCenter - 2.0));
                return new Entry(null, new Guyot(vcx, vcz, rTop, rOuter, plateauY, c.vk, c.j));
            }
        }
        return Entry.NONE;
    }

    /** 检查是否存在其他重叠环礁覆盖 {@code (vcx, vcz)}（无递归，仅评估 Atoll 阶段）。 */
    private static boolean hasOtherAtollCovering(State st, double vcx, double vcz, long selfKey) {
        for (Candidate oc : candidatesAt(st, vcx, vcz)) {
            if (oc.seamountKey == selfKey) continue;
            double dx = vcx - oc.vcx, dz = vcz - oc.vcz;
            if (dx * dx + dz * dz > oc.atollReach * oc.atollReach) continue;
            CoralAtolls.Atoll otherAtoll;
            Entry cached = st.seamounts.get(oc.seamountKey);
            if (cached != null) {
                otherAtoll = cached.atoll;
            } else {
                double oh = MacroTerrain.height(oc.vcx, oc.vcz);
                if (oh < 22.0 || oh > 84.0 || MacroTerrain.inActiveVolcanoCore(oc.vcx, oc.vcz, 80.0)) continue;
                otherAtoll = CoralAtolls.validateAtoll(st.seed, oc.vk, oc.j, oc.vo, oh);
            }
            if (otherAtoll != null && CoralAtolls.hasActiveZoneAt(otherAtoll, st.seed, vcx, vcz)) {
                return true;
            }
        }
        return false;
    }
}
