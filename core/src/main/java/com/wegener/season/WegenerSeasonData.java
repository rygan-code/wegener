package com.wegener.season;

import com.wegener.climate.MacroClimate;
import com.wegener.climate.WegenerSeasonMath;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * 魏格纳四季单调历法持久化（{@code data/wegener_season.dat}，纯服务端磁盘存储，零网络强同步）。
 *
 * <p>核心防错设计：
 * <ul>
 *   <li>新档第 0 天按出生点所在半球自动将 {@code dayOffset} 对齐到当地**春分**，避免开局即陷严冬暴雪；</li>
 *   <li>通过 {@code lastObservedDayTime} 追踪 {@code ServerLevel#getDayTime()} 的正向增量：睡觉跳夜与 {@code /time add} 正常推进季节，
 *       而 {@code /time set day} 等时间回拨操作**不会意外重置季节**；</li>
 *   <li>管理员可通过 {@code /wegener season set} 显式调整 {@code dayOffset}。</li>
 * </ul></p>
 */
public final class WegenerSeasonData extends SavedData {
    private static final String DATA_NAME = "wegener_season";
    private static final long TICKS_PER_DAY = 24_000L;

    private boolean initialized = false;
    private long seasonElapsedTicks = 0L;
    private long lastObservedDayTime = -1L;
    private double dayOffset = 0.0;
    private boolean spawnNorthHemisphere = true;

    public static WegenerSeasonData getOrCreate(ServerLevel overworld) {
        return overworld.getDataStorage().computeIfAbsent(
            new SavedData.Factory<>(WegenerSeasonData::new, WegenerSeasonData::load),
            DATA_NAME
        );
    }

    private WegenerSeasonData() {}

    private static WegenerSeasonData load(CompoundTag tag, HolderLookup.Provider registries) {
        WegenerSeasonData d = new WegenerSeasonData();
        d.initialized = tag.getBoolean("initialized");
        d.seasonElapsedTicks = Math.max(0L, tag.getLong("seasonElapsedTicks"));
        d.lastObservedDayTime = tag.contains("lastObservedDayTime") ? tag.getLong("lastObservedDayTime") : -1L;
        d.dayOffset = tag.getDouble("dayOffset");
        d.spawnNorthHemisphere = !tag.contains("spawnNorthHemisphere") || tag.getBoolean("spawnNorthHemisphere");
        return d;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putBoolean("initialized", initialized);
        tag.putLong("seasonElapsedTicks", seasonElapsedTicks);
        tag.putLong("lastObservedDayTime", lastObservedDayTime);
        tag.putDouble("dayOffset", dayOffset);
        tag.putBoolean("spawnNorthHemisphere", spawnNorthHemisphere);
        return tag;
    }

    /** 首次绑定主世界出生点，将第 0 天对齐至出生点所在半球的春分（term 3）。 */
    public void ensureInitialized(ServerLevel overworld, int daysPerYear) {
        if (initialized) return;
        int spawnZ = overworld.getSharedSpawnPos().getZ();
        boolean north = MacroClimate.isBound() ? MacroClimate.isNorthernHemisphere(spawnZ) : true;
        this.spawnNorthHemisphere = north;
        int startNorthTerm = north ? WegenerSeasonMath.SPRING_EQUINOX_TERM : WegenerSeasonMath.AUTUMN_EQUINOX_TERM;
        this.dayOffset = (startNorthTerm / (double) WegenerSeasonMath.SOLAR_TERMS) * Math.max(24, daysPerYear);
        this.lastObservedDayTime = overworld.getDayTime();
        this.seasonElapsedTicks = 0L;
        this.initialized = true;
        setDirty();
    }

    /** 每服务端 tick 单调推进季节时间（睡觉与 /time add 正常前推；/time set day 回拨仅重锚基线不倒退季节）。 */
    public boolean advanceFromDayTime(long currentDayTime) {
        if (lastObservedDayTime < 0L) {
            lastObservedDayTime = currentDayTime;
            setDirty();
            return true;
        }
        long delta = currentDayTime - lastObservedDayTime;
        if (delta == 0L) return false;
        lastObservedDayTime = currentDayTime;
        if (delta > 0L) {
            // 保护上限：单次跳变最多计 144,000 ticks（6 游戏日，足够覆盖睡觉与常规 /time add），防异常超大跳变
            long clamped = Math.min(delta, 6L * TICKS_PER_DAY);
            seasonElapsedTicks += clamped;
        }
        setDirty();
        return delta > 0L;
    }

    /** 当前累计历法天数（连续实数，含日内小数进度）。 */
    public double totalSeasonDays() {
        return (seasonElapsedTicks / (double) TICKS_PER_DAY) + dayOffset;
    }

    /** 当前整数历法日（用于区块追赶时间戳与指令显示）。 */
    public long absoluteDay() {
        return (long) Math.floor(Math.max(0.0, seasonElapsedTicks / (double) TICKS_PER_DAY));
    }

    /** 当前北半球年相位 ∈ [0, 1)。 */
    public double northYearFrac(int daysPerYear) {
        int dpy = Math.max(24, daysPerYear);
        return WegenerSeasonMath.wrap01(totalSeasonDays() / dpy);
    }

    /** 管理员显式设定当前北半球年相位 ∈ [0, 1)（供 {@code /wegener season set} 调用）。 */
    public void setNorthYearFrac(double targetNorthFrac, int daysPerYear) {
        int dpy = Math.max(24, daysPerYear);
        double elapsedDays = seasonElapsedTicks / (double) TICKS_PER_DAY;
        double curFrac = WegenerSeasonMath.wrap01((elapsedDays + dayOffset) / dpy);
        double deltaFrac = WegenerSeasonMath.wrap01(WegenerSeasonMath.wrap01(targetNorthFrac) - curFrac);
        dayOffset += deltaFrac * dpy;
        setDirty();
    }

    /** 管理员显式设定年内第几日（0..daysPerYear-1，以北半球立春为第 0 日）。 */
    public void setDayOfYear(int targetDayOfYear, int daysPerYear) {
        int dpy = Math.max(24, daysPerYear);
        int wrapped = Math.floorMod(targetDayOfYear, dpy);
        setNorthYearFrac(wrapped / (double) dpy, dpy);
    }

    public boolean isSpawnNorthHemisphere() {
        return spawnNorthHemisphere;
    }
}
