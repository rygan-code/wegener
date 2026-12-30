package com.wegener.season;

import com.wegener.climate.WegenerSeasonMath;

/**
 * 纯 Java 季节运行态容器（零 {@code net.minecraft.*} / NeoForge 依赖，供 {@code MacroClimate}、{@code BiomeMixin} 与离线单测共用）。
 *
 * <p>严格区分服务端运行态与客户端同步态，并在世界关闭/登出时自动清零，防止跨存档状态残留。</p>
 */
public final class WegenerSeasonState {
    private WegenerSeasonState() {}

    private static volatile boolean serverSeasonsActive = false;
    private static volatile int serverDaysPerYear = WegenerSeasonMath.DEFAULT_DAYS_PER_YEAR;
    private static volatile double serverNorthYearFrac = WegenerSeasonMath.SPRING_EQUINOX_TERM / 24.0;
    private static volatile long serverAbsoluteDay = 0L;

    private static volatile boolean clientSeasonsActive = false;
    private static volatile int clientDaysPerYear = WegenerSeasonMath.DEFAULT_DAYS_PER_YEAR;
    private static volatile double clientNorthYearFrac = WegenerSeasonMath.SPRING_EQUINOX_TERM / 24.0;
    private static volatile long clientAbsoluteDay = 0L;

    /** 仅用于离线单测强制注入季节相位（运行期由 {@code WegenerSeasonManager} 与网络同步维护）。 */
    public static void setServerState(boolean active, int daysPerYear, double northYearFrac, long absoluteDay) {
        serverSeasonsActive = active;
        serverDaysPerYear = Math.max(24, daysPerYear);
        serverNorthYearFrac = WegenerSeasonMath.wrap01(northYearFrac);
        serverAbsoluteDay = Math.max(0L, absoluteDay);
    }

    public static void setClientState(boolean active, int daysPerYear, double northYearFrac, long absoluteDay) {
        clientSeasonsActive = active;
        clientDaysPerYear = Math.max(24, daysPerYear);
        clientNorthYearFrac = WegenerSeasonMath.wrap01(northYearFrac);
        clientAbsoluteDay = Math.max(0L, absoluteDay);
    }

    public static void clearServer() {
        serverSeasonsActive = false;
        serverDaysPerYear = WegenerSeasonMath.DEFAULT_DAYS_PER_YEAR;
        serverNorthYearFrac = WegenerSeasonMath.SPRING_EQUINOX_TERM / 24.0;
        serverAbsoluteDay = 0L;
    }

    public static void clearClient() {
        clientSeasonsActive = false;
        clientDaysPerYear = WegenerSeasonMath.DEFAULT_DAYS_PER_YEAR;
        clientNorthYearFrac = WegenerSeasonMath.SPRING_EQUINOX_TERM / 24.0;
        clientAbsoluteDay = 0L;
    }

    public static boolean isServerActive() {
        return serverSeasonsActive;
    }

    public static boolean isClientActive() {
        return clientSeasonsActive;
    }

    public static int serverDaysPerYear() {
        return serverDaysPerYear;
    }

    public static double serverNorthYearFrac() {
        return serverNorthYearFrac;
    }

    public static long serverAbsoluteDay() {
        return serverAbsoluteDay;
    }

    public static int clientDaysPerYear() {
        return clientDaysPerYear;
    }

    public static double clientNorthYearFrac() {
        return clientNorthYearFrac;
    }

    public static long clientAbsoluteDay() {
        return clientAbsoluteDay;
    }

    /** 按调用线程返回当前生效的季节激活标志（与 {@code WegenerClimateState} 同构）。 */
    public static boolean isActiveForQuery(boolean isClientDist, boolean isRenderThread, boolean isServerThread) {
        if (isClientDist && (isRenderThread || !isServerThread)) {
            return clientSeasonsActive;
        }
        return serverSeasonsActive;
    }

    /** 按调用线程返回当前生效的北半球年相位 [0, 1)。 */
    public static double northYearFracForQuery(boolean isClientDist, boolean isRenderThread, boolean isServerThread) {
        if (isClientDist && (isRenderThread || !isServerThread)) {
            return clientNorthYearFrac;
        }
        return serverNorthYearFrac;
    }
}
