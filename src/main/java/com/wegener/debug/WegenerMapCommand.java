package com.wegener.debug;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * 调试命令：{@code /wegener map [radius] [step] [interval] [centerX] [centerZ]}。
 *
 * <p>默认：半径 512 格、步长 4、等高距 16、中心 (0,0)。从服务器控制台/RCON 也可执行
 * （权限 2）。输出 PNG 到运行目录 wegener-maps/。</p>
 */
public final class WegenerMapCommand {

    private static final java.util.concurrent.atomic.AtomicBoolean RUNNING = new java.util.concurrent.atomic.AtomicBoolean(false);

    private WegenerMapCommand() {}

    public static void onRegisterCommands(RegisterCommandsEvent event) {
        register(event.getDispatcher());
    }

    private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("wegener")
            .requires(source -> source.hasPermission(2))
            .then(Commands.literal("map")
                .executes(ctx -> execute(ctx.getSource(), 512, 4, 16, 0, 0))
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 30000))   // 0063h：8192→30000（50000² 全窗口总览；MAX_SAMPLES 4M 兜底）
                    .executes(ctx -> execute(ctx.getSource(),
                        IntegerArgumentType.getInteger(ctx, "radius"), 4, 16, 0, 0))
                    .then(Commands.argument("step", IntegerArgumentType.integer(1, 256))   // 0063h：64→256（全窗口粗步总览）
                        .executes(ctx -> execute(ctx.getSource(),
                            IntegerArgumentType.getInteger(ctx, "radius"),
                            IntegerArgumentType.getInteger(ctx, "step"), 16, 0, 0))
                        .then(Commands.argument("interval", IntegerArgumentType.integer(1, 128))
                            .executes(ctx -> execute(ctx.getSource(),
                                IntegerArgumentType.getInteger(ctx, "radius"),
                                IntegerArgumentType.getInteger(ctx, "step"),
                                IntegerArgumentType.getInteger(ctx, "interval"), 0, 0))
                            .then(Commands.argument("centerX", IntegerArgumentType.integer())
                                .then(Commands.argument("centerZ", IntegerArgumentType.integer())
                                    .executes(ctx -> execute(ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "radius"),
                                        IntegerArgumentType.getInteger(ctx, "step"),
                                        IntegerArgumentType.getInteger(ctx, "interval"),
                                        IntegerArgumentType.getInteger(ctx, "centerX"),
                                        IntegerArgumentType.getInteger(ctx, "centerZ")))))))))
            .then(Commands.literal("info")
                .executes(ctx -> queryInfo(ctx.getSource(),
                    (int) Math.floor(ctx.getSource().getPosition().x),
                    (int) Math.floor(ctx.getSource().getPosition().z)))
                .then(Commands.argument("x", IntegerArgumentType.integer())
                    .then(Commands.argument("z", IntegerArgumentType.integer())
                        .executes(ctx -> queryInfo(ctx.getSource(),
                            IntegerArgumentType.getInteger(ctx, "x"),
                            IntegerArgumentType.getInteger(ctx, "z")))))));
    }

    private static int queryInfo(CommandSourceStack source, int x, int z) {
        ServerLevel level = source.getServer().overworld();
        if (!(level.getChunkSource().getGenerator() instanceof com.wegener.worldgen.WegenerChunkGenerator)) {
            source.sendFailure(Component.literal("[Wegener] 当前主世界并非魏格纳地形生成器，无法执行 /wegener info。"));
            return 0;
        }
        String report = buildInfoReport(x, z);
        source.sendSuccess(() -> Component.literal(report), false);
        return com.mojang.brigadier.Command.SINGLE_SUCCESS;
    }

    /** 构建只读地质勘探与地貌简报（纯确定性函数，支持指令与离线单测复用）。 */
    public static String buildInfoReport(int x, int z) {
        return com.wegener.erosion.MacroErosion.geologyInfoReport(x, z);
    }

    private static int execute(CommandSourceStack source, int radius, int step, int interval, int cx, int cz) {
        ServerLevel level = source.getServer().overworld();
        if (!(level.getChunkSource().getGenerator() instanceof com.wegener.worldgen.WegenerChunkGenerator)) {
            source.sendFailure(Component.literal("[Wegener] 当前主世界并非魏格纳地形生成器，无法执行 /wegener map 导出。"));
            return 0;
        }
        if (!RUNNING.compareAndSet(false, true)) {
            source.sendFailure(Component.literal("[Wegener] 已有 /wegener map 导出任务正在运行，请等待其结束后再试。"));
            return 0;
        }
        // 采样是重活（每列一次完整噪声列计算），放后台线程，避免卡死服务器 tick（Watchdog）
        Thread worker = new Thread(() -> {
            try {
                WegenerMapDump.dump(level, radius, step, interval, cx, cz);
            } catch (Exception e) {
                com.mojang.logging.LogUtils.getLogger().error("[Wegener] 地图导出失败", e);
            } finally {
                RUNNING.set(false);
            }
        }, "wegener-map-dump");
        worker.setDaemon(true);
        worker.start();
        source.sendSuccess(() -> Component.literal(String.format(
            "[Wegener] 地图导出已启动（后台线程）：radius=%d step=%d interval=%d center=(%d,%d) -> %s",
            radius, step, interval, cx, cz, WegenerMapDump.outputDirName())), false);
        return com.mojang.brigadier.Command.SINGLE_SUCCESS;
    }
}
