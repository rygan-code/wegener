package com.wegener.compat.dh;

import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.objects.data.IDhApiFullDataSource;
import com.wegener.Wegener;
import com.wegener.worldgen.WegenerChunkGenerator;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinWorkerThread;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;

/**
 * 魏格纳与 DH Turbo（可选运行期桥接层，零编译期强依赖）：
 * <p>当运行环境存在 DH Turbo 时，通过反射安全复用其 {@code WorkerPool} 并发池（2×CPU 核心排队）、
 * {@code HorizonFill} 视野优先/预览瓦片调度以及 {@code FullDataSourceV2.applyToParent/applyToChildren}
 * 防冗余跨层重采样标记，并消除兼容检测误报；若未安装 DH Turbo 或其签名不匹配，则自动退化为
 * 魏格纳自带的有界守护 {@link ForkJoinPool}，不影响启动或原版/单 DH 运行。</p>
 */
public final class DhTurboBridge {
    private DhTurboBridge() {}

    private static final class BridgeHandles {
        final Method dhActive;
        final Method dhApplyPlan;
        final Method horizonGenerates;
        final Method horizonTakePreview;
        final Method workerPoolGet;
        final Method activityStarted;
        final Method activityFinished;
        final Method activityFailed;
        final Method terrainDrawnByUs;
        final Method sectionEncode;
        final Class<?> fullDataSourceV2Class;
        final Field applyToParentField;
        final Field applyToChildrenField;

        BridgeHandles() throws Exception {
            ClassLoader cl = DhTurboBridge.class.getClassLoader();
            Class<?> dhInt = Class.forName("com.pockyl.dhturbo.dh.DhIntegration", false, cl);
            Class<?> hFill = Class.forName("com.pockyl.dhturbo.dh.HorizonFill", false, cl);
            Class<?> wPool = Class.forName("com.pockyl.dhturbo.dh.WorkerPool", false, cl);
            Class<?> act = Class.forName("com.pockyl.dhturbo.dh.TurboActivity", false, cl);
            Class<?> tSup = Class.forName("com.pockyl.dhturbo.world.TerrainSupport", false, cl);

            this.dhActive = dhInt.getMethod("active");
            this.dhApplyPlan = dhInt.getMethod("applyPlan");
            this.horizonGenerates = hFill.getMethod("generates", String.class);
            this.horizonTakePreview = hFill.getMethod("takePreview", long.class);
            this.workerPoolGet = wPool.getMethod("get");
            this.activityStarted = act.getMethod("started");
            this.activityFinished = act.getMethod("finished", long.class);
            this.activityFailed = act.getMethod("failed");
            this.terrainDrawnByUs = tSup.getMethod("drawnByUs", ResourceKey.class);

            Method secEnc = null;
            try {
                Class<?> secPos = Class.forName("com.seibel.distanthorizons.core.pos.DhSectionPos", false, cl);
                secEnc = secPos.getMethod("encode", byte.class, int.class, int.class);
            } catch (Throwable ignored) {
            }
            this.sectionEncode = secEnc;

            Class<?> fdsClass = null;
            Field pField = null;
            Field cField = null;
            try {
                fdsClass = Class.forName("com.seibel.distanthorizons.core.dataObjects.fullData.sources.FullDataSourceV2", false, cl);
                pField = fdsClass.getField("applyToParent");
                cField = fdsClass.getField("applyToChildren");
            } catch (Throwable ignored) {
                fdsClass = null;
                pField = null;
                cField = null;
            }
            this.fullDataSourceV2Class = fdsClass;
            this.applyToParentField = pField;
            this.applyToChildrenField = cField;
        }
    }

    private static final class FallbackPool {
        static final ExecutorService EXECUTOR = create();

        private static ExecutorService create() {
            int cores = Runtime.getRuntime().availableProcessors();
            int threads = Math.max(2, Math.min(cores, Math.max(2, cores - 1)));
            AtomicInteger idx = new AtomicInteger(1);
            return new ForkJoinPool(
                threads,
                pool -> {
                    ForkJoinWorkerThread t = ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(pool);
                    t.setName("Wegener-DH-LOD-" + idx.getAndIncrement());
                    t.setDaemon(true);
                    t.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
                    return t;
                },
                null,
                true
            );
        }
    }

    private static final BridgeHandles HANDLES;
    private static volatile boolean broken = false;
    private static final Set<String> LOGGED_DIMS = ConcurrentHashMap.newKeySet();

    static {
        BridgeHandles h = null;
        try {
            h = new BridgeHandles();
        } catch (Throwable ignored) {
        }
        HANDLES = h;
    }

    public static boolean isAvailable() {
        return HANDLES != null && !broken;
    }

    public static boolean isActive() {
        if (!com.wegener.WegenerConfig.enableDhTurboBridge()) return false;
        BridgeHandles h = HANDLES;
        if (h == null || broken) return false;
        try {
            return (Boolean) h.dhActive.invoke(null);
        } catch (Throwable t) {
            broken = true;
            Wegener.LOGGER.debug("DH Turbo bridge deactivated cleanly after active() failure: {}", t.toString());
            return false;
        }
    }

    public static int tilesInFlight(Object generator) {
        if (!(generator instanceof WegenerDhWorldGenerator)) return 0;
        if (!isActive()) return 0;
        BridgeHandles h = HANDLES;
        try {
            if (h.workerPoolGet.invoke(null) instanceof ForkJoinPool fjp && !fjp.isShutdown()) {
                return Math.max(2, fjp.getParallelism() * 2);
            }
        } catch (Throwable t) {
            broken = true;
        }
        return 0;
    }

    /**
     * 若当前维度运行 {@link WegenerChunkGenerator}：
     * 在 DH Turbo 激活时登记 {@code drawnByUs} 与 {@code HorizonFill.generates}，并阻止 DH Turbo
     * 因识别不到原版噪声结构而误判不兼容或向宿主输出报错提示。
     *
     * @return {@code true} 表示此维度归魏格纳接管，DH Turbo {@code chooseGenerator} 应直接放行跳过
     */
    public static boolean onWegenerDimensionLoaded(IDhApiLevelWrapper wrapper, ServerLevel serverLevel) {
        if (wrapper == null || serverLevel == null) return false;
        if (!(serverLevel.getChunkSource().getGenerator() instanceof WegenerChunkGenerator)) return false;
        BridgeHandles h = HANDLES;
        if (h == null || broken) return true;
        try {
            if (isActive()) {
                String dimName = wrapper.getDimensionName();
                h.terrainDrawnByUs.invoke(null, serverLevel.dimension());
                h.horizonGenerates.invoke(null, dimName);
                h.dhApplyPlan.invoke(null);
                if (LOGGED_DIMS.add(dimName)) {
                    int workers = 0;
                    if (h.workerPoolGet.invoke(null) instanceof ForkJoinPool fjp) {
                        workers = fjp.getParallelism();
                    }
                    Wegener.LOGGER.info("Bridged Wegener LOD generator with DH Turbo acceleration for {} ({} workers).",
                        dimName, workers);
                }
            }
        } catch (Throwable t) {
            broken = true;
            Wegener.LOGGER.warn("Failed to activate DH Turbo bridge for {}: {}; using Wegener bounded LOD pool.",
                wrapper.getDimensionName(), t.toString());
        }
        return true;
    }

    public static Executor executor(Executor dhFallback) {
        BridgeHandles h = HANDLES;
        if (h != null && !broken && isActive()) {
            try {
                if (h.workerPoolGet.invoke(null) instanceof ExecutorService pool && !pool.isShutdown()) {
                    return pool;
                }
            } catch (Throwable t) {
                broken = true;
            }
        }
        return FallbackPool.EXECUTOR != null ? FallbackPool.EXECUTOR : dhFallback;
    }

    public static boolean takePreview(byte detailLevel, int posX, int posZ) {
        BridgeHandles h = HANDLES;
        if (h == null || broken || h.sectionEncode == null || !isActive()) return false;
        try {
            byte secDetail = (byte) (detailLevel + 6);
            long secPos = (Long) h.sectionEncode.invoke(null, secDetail, posX, posZ);
            return (Boolean) h.horizonTakePreview.invoke(null, secPos);
        } catch (Throwable t) {
            return false;
        }
    }

    public static long activityStarted() {
        BridgeHandles h = HANDLES;
        if (h == null || broken) return 0L;
        try {
            return (Long) h.activityStarted.invoke(null);
        } catch (Throwable t) {
            return 0L;
        }
    }

    public static void activityFinished(long startedNanos) {
        BridgeHandles h = HANDLES;
        if (h == null || broken) return;
        try {
            h.activityFinished.invoke(null, startedNanos);
        } catch (Throwable ignored) {
        }
    }

    public static void activityFailed() {
        BridgeHandles h = HANDLES;
        if (h == null || broken) return;
        try {
            h.activityFailed.invoke(null);
        } catch (Throwable ignored) {
        }
    }

    public static void markKeepToItself(IDhApiFullDataSource dataSource, boolean dedicatedServer) {
        if (dedicatedServer || dataSource == null) return;
        BridgeHandles h = HANDLES;
        if (h == null || broken || h.fullDataSourceV2Class == null || !isActive()) return;
        try {
            if (h.fullDataSourceV2Class.isInstance(dataSource)) {
                h.applyToParentField.set(dataSource, Boolean.FALSE);
                h.applyToChildrenField.set(dataSource, Boolean.FALSE);
            }
        } catch (Throwable ignored) {
        }
    }
}
