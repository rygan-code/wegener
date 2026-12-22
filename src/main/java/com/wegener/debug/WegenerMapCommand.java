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
                    (int) Math.floor(ctx.getSource().getPosition().y),
                    (int) Math.floor(ctx.getSource().getPosition().z),
                    true))
                .then(Commands.argument("x", IntegerArgumentType.integer())
                    .then(Commands.argument("z", IntegerArgumentType.integer())
                        .executes(ctx -> queryInfo(ctx.getSource(),
                            IntegerArgumentType.getInteger(ctx, "x"),
                            0,
                            IntegerArgumentType.getInteger(ctx, "z"),
                            false))))));
    }

    private static int queryInfo(CommandSourceStack source, int x, int y, int z, boolean hasY) {
        ServerLevel level = hasY ? source.getLevel() : source.getServer().overworld();
        if (level == null || !(level.getChunkSource().getGenerator() instanceof com.wegener.worldgen.WegenerChunkGenerator)) {
            source.sendFailure(Component.translatable("command.wegener.not_wegener_world"));
            return 0;
        }
        com.wegener.worldgen.WegenerChunkGenerator.ensureAllBound(level.getSeed());
        var survey = hasY
            ? com.wegener.erosion.MacroErosion.geologySurvey(x, y, z)
            : com.wegener.erosion.MacroErosion.geologySurvey(x, z);
        var rockComp = survey.secondaryRockCode().isEmpty()
            ? Component.translatable("wegener.rock." + survey.primaryRockCode())
            : Component.translatable("wegener.rock." + survey.primaryRockCode())
                .append(" / ")
                .append(Component.translatable("wegener.rock." + survey.secondaryRockCode()));
        if (!survey.depthRockCode().isEmpty()) {
            rockComp = rockComp.copy().append(" (").append(Component.translatable("wegener.subrock." + survey.depthRockCode())).append(")");
        }
        var oreComp = Component.translatable("wegener.ore." + survey.oreProvinceCode());
        if (!survey.extraOreCodes().isEmpty()) {
            for (String extra : survey.extraOreCodes().split(",")) {
                if (!extra.isEmpty()) {
                    oreComp = oreComp.copy().append(" + ").append(Component.translatable("wegener.ore." + extra));
                }
            }
        }
        var line1 = Component.translatable(
            "command.wegener.info.line1",
            survey.x(), survey.z(), survey.sampleY(),
            Component.translatable("wegener.tectonic." + survey.tectonicCode()),
            String.format(java.util.Locale.ROOT, "%.1f", survey.temperatureC()),
            Math.round(survey.precipitation() * 100.0)
        );
        var lfComp = Component.translatable("wegener.landform." + survey.landformCode());
        if (!survey.secondaryLandformCode().isEmpty()) {
            lfComp = lfComp.copy().append(" + ").append(Component.translatable("wegener.landform." + survey.secondaryLandformCode()));
        }
        var line2 = Component.translatable(
            "command.wegener.info.line2",
            rockComp,
            oreComp,
            Component.translatable("wegener.ore_depth." + survey.oreProvinceCode()),
            lfComp,
            survey.biomeId()
        );
        source.sendSuccess(() -> line1, false);
        source.sendSuccess(() -> line2, false);
        if (!survey.macroContextCodes().isEmpty() || !survey.caveCode().isEmpty()) {
            Component bgComp;
            if (survey.macroContextCodes().isEmpty()) {
                bgComp = Component.translatable("wegener.none");
            } else {
                String[] bgs = survey.macroContextCodes().split(",");
                bgComp = Component.translatable("wegener.macro_bg." + bgs[0]);
                for (int i = 1; i < bgs.length; i++) {
                    if (!bgs[i].isEmpty()) {
                        bgComp = bgComp.copy().append(" / ").append(Component.translatable("wegener.macro_bg." + bgs[i]));
                    }
                }
            }
            Component caveComp = survey.caveCode().isEmpty()
                ? Component.translatable("wegener.none")
                : Component.translatable("wegener.cave." + survey.caveCode());
            var line3 = Component.translatable("command.wegener.info.line3", bgComp, caveComp);
            source.sendSuccess(() -> line3, false);
        }
        return com.mojang.brigadier.Command.SINGLE_SUCCESS;
    }

    /** 构建只读地质勘探与地貌简报（纯确定性函数，支持指令与离线单测复用）。 */
    public static String buildInfoReport(int x, int z) {
        return com.wegener.erosion.MacroErosion.geologyInfoReport(x, z);
    }

    private static int execute(CommandSourceStack source, int radius, int step, int interval, int cx, int cz) {
        ServerLevel level = source.getServer().overworld();
        if (level == null || !(level.getChunkSource().getGenerator() instanceof com.wegener.worldgen.WegenerChunkGenerator)) {
            source.sendFailure(Component.translatable("command.wegener.not_wegener_world"));
            return 0;
        }
        com.wegener.worldgen.WegenerChunkGenerator.ensureAllBound(level.getSeed());
        long size = 2L * radius / step + 1L;
        long samples = size * size;
        if (samples > WegenerMapDump.MAX_SAMPLES) {
            source.sendFailure(Component.translatable("command.wegener.map.too_many_samples", samples, WegenerMapDump.MAX_SAMPLES));
            return 0;
        }
        if (!RUNNING.compareAndSet(false, true)) {
            source.sendFailure(Component.translatable("command.wegener.map.already_running"));
            return 0;
        }
        // 采样是重活（每列一次完整噪声列计算），放后台线程，避免卡死服务器 tick（Watchdog）
        var server = source.getServer();
        Thread worker = new Thread(() -> {
            try {
                int count = WegenerMapDump.dump(level, radius, step, interval, cx, cz);
                if (server.isRunning()) {
                    server.execute(() -> {
                        if (count > 0) {
                            source.sendSuccess(() -> Component.translatable(
                                "command.wegener.map.done", count, WegenerMapDump.outputDirName()), false);
                        } else {
                            source.sendFailure(Component.translatable("command.wegener.map.aborted"));
                        }
                    });
                }
            } catch (Throwable t) {
                com.mojang.logging.LogUtils.getLogger().error("[Wegener] Map export failed", t);
                String msg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                if (server.isRunning()) {
                    server.execute(() ->
                        source.sendFailure(Component.translatable("command.wegener.map.failed", msg)));
                }
            } finally {
                RUNNING.set(false);
            }
        }, "wegener-map-dump");
        worker.setDaemon(true);
        worker.start();
        source.sendSuccess(() -> Component.translatable(
            "command.wegener.map.started",
            radius, step, interval, cx, cz, WegenerMapDump.outputDirName()
        ), false);
        return com.mojang.brigadier.Command.SINGLE_SUCCESS;
    }
}
