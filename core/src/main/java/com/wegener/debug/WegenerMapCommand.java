package com.wegener.debug;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.wegener.WegenerConfig;
import com.wegener.api.WegenerOreCompatApi;
import com.wegener.climate.MacroClimate;
import com.wegener.climate.WegenerSeasonMath;
import com.wegener.erosion.GeologySurveyService;
import com.wegener.season.WegenerSeasonManager;
import com.wegener.season.WegenerSeasonState;
import com.wegener.worldgen.SurveyTextFormatter;
import com.wegener.worldgen.WegenerOreCompatLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.resources.ResourceLocation;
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
    private static final java.util.concurrent.atomic.AtomicBoolean LOCATE_RUNNING = new java.util.concurrent.atomic.AtomicBoolean(false);
    private static final int LOCATE_MAX_RADIUS = 12_000;
    private static final long LOCATE_TIMEOUT_MS = 10_000L;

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
                            false)))))
            .then(Commands.literal("locate")
                .then(Commands.argument("target", StringArgumentType.greedyString())
                    .suggests((ctx, builder) ->
                        SharedSuggestionProvider.suggest(GeologySurveyService.locatableTargets(), builder))
                    .executes(ctx -> executeLocate(
                        ctx.getSource(),
                        StringArgumentType.getString(ctx, "target")))))
            .then(Commands.literal("season")
                .executes(ctx -> querySeason(ctx.getSource()))
                .then(Commands.literal("get")
                    .executes(ctx -> querySeason(ctx.getSource())))
                .then(Commands.literal("set")
                    .then(Commands.argument("target", StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            java.util.List<String> opts = new java.util.ArrayList<>(28);
                            opts.add("spring");
                            opts.add("summer");
                            opts.add("autumn");
                            opts.add("winter");
                            java.util.Collections.addAll(opts, WegenerSeasonMath.TERM_IDS);
                            return SharedSuggestionProvider.suggest(opts, builder);
                        })
                        .executes(ctx -> setSeason(ctx.getSource(), StringArgumentType.getString(ctx, "target"))))))
            .then(Commands.literal("compat")
                .then(Commands.literal("ores")
                    .executes(ctx -> queryCompatOres(ctx.getSource())))));
    }

    private static Component formatLocateTarget(String target) {
        if (target.startsWith("ore:")) {
            return SurveyTextFormatter.tr("wegener.ore." + target.substring(4));
        }
        if (GeologySurveyService.isMacroBackgroundTarget(target)) {
            return SurveyTextFormatter.tr("wegener.macro_bg." + target);
        }
        return SurveyTextFormatter.tr("wegener.landform." + target);
    }

    private static int executeLocate(CommandSourceStack source, String rawTarget) {
        ServerLevel level = source.getServer().overworld();
        if (level == null || !(level.getChunkSource().getGenerator() instanceof com.wegener.worldgen.WegenerChunkGenerator)) {
            source.sendFailure(SurveyTextFormatter.tr("command.wegener.not_wegener_world"));
            return 0;
        }
        String normalized = GeologySurveyService.normalizeLocateTarget(rawTarget);
        if (normalized == null) {
            source.sendFailure(SurveyTextFormatter.tr("command.wegener.locate.unknown_target", rawTarget));
            return 0;
        }
        if (!LOCATE_RUNNING.compareAndSet(false, true)) {
            source.sendFailure(SurveyTextFormatter.tr("command.wegener.locate.already_running"));
            return 0;
        }

        int startX = (int) Math.floor(source.getPosition().x);
        int startZ = (int) Math.floor(source.getPosition().z);
        var server = source.getServer();
        long seed = level.getSeed();
        Component targetLabel = formatLocateTarget(normalized);

        Thread worker = new Thread(() -> {
            try {
                com.wegener.worldgen.WegenerChunkGenerator.ensureAllBound(seed);
                GeologySurveyService.LocateResult hit = GeologySurveyService.locateFeature(
                    normalized, startX, startZ, LOCATE_MAX_RADIUS, LOCATE_TIMEOUT_MS, () -> !server.isRunning());
                if (server.isRunning()) {
                    server.execute(() -> {
                        if (hit == null) {
                            source.sendFailure(SurveyTextFormatter.tr(
                                "command.wegener.locate.not_found", targetLabel, LOCATE_MAX_RADIUS));
                        } else {
                            Component coords = ComponentUtils.wrapInSquareBrackets(
                                Component.translatable("chat.coordinates", hit.x(), hit.y(), hit.z())
                            ).withStyle(style -> style
                                .withColor(ChatFormatting.GREEN)
                                .withClickEvent(new ClickEvent(
                                    ClickEvent.Action.SUGGEST_COMMAND,
                                    "/tp @s " + hit.x() + " " + hit.y() + " " + hit.z()))
                                .withHoverEvent(new HoverEvent(
                                    HoverEvent.Action.SHOW_TEXT,
                                    Component.translatable("chat.coordinates.tooltip"))));
                            source.sendSuccess(() -> SurveyTextFormatter.tr(
                                "command.wegener.locate.found",
                                targetLabel,
                                coords,
                                hit.distanceBlocks()
                            ), false);
                        }
                    });
                }
            } catch (Throwable t) {
                com.mojang.logging.LogUtils.getLogger().error("[Wegener] Locate search failed for {}", normalized, t);
                String msg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                if (server.isRunning()) {
                    server.execute(() ->
                        source.sendFailure(SurveyTextFormatter.tr("command.wegener.locate.failed", msg)));
                }
            } finally {
                LOCATE_RUNNING.set(false);
            }
        }, "wegener-locate");
        worker.setDaemon(true);
        worker.start();

        source.sendSuccess(() -> SurveyTextFormatter.tr(
            "command.wegener.locate.started", targetLabel, LOCATE_MAX_RADIUS
        ), false);
        return com.mojang.brigadier.Command.SINGLE_SUCCESS;
    }

    private static int queryInfo(CommandSourceStack source, int x, int y, int z, boolean hasY) {
        ServerLevel level = hasY ? source.getLevel() : source.getServer().overworld();
        if (level == null || !(level.getChunkSource().getGenerator() instanceof com.wegener.worldgen.WegenerChunkGenerator)) {
            source.sendFailure(SurveyTextFormatter.tr("command.wegener.not_wegener_world"));
            return 0;
        }
        com.wegener.worldgen.WegenerChunkGenerator.ensureAllBound(level.getSeed());
        var survey = hasY
            ? com.wegener.erosion.MacroErosion.geologySurvey(x, y, z)
            : com.wegener.erosion.MacroErosion.geologySurvey(x, z);
        var rockComp = SurveyTextFormatter.formatRock(
            survey.primaryRockCode(), survey.secondaryRockCode(), survey.depthRockCode());
        var oreComp = SurveyTextFormatter.formatOre(survey.oreProvinceCode(), survey.extraOreCodes());
        var line1 = SurveyTextFormatter.tr(
            "command.wegener.info.line1",
            survey.x(), survey.z(), survey.sampleY(),
            SurveyTextFormatter.formatTectonic(survey.tectonicCode()),
            SurveyTextFormatter.formatTempC(survey.temperatureC()),
            SurveyTextFormatter.formatPrecipPercent(survey.precipitation())
        );
        var lfComp = SurveyTextFormatter.formatLandform(survey.landformCode(), survey.secondaryLandformCode());
        var line2 = SurveyTextFormatter.tr(
            "command.wegener.info.line2",
            rockComp,
            oreComp,
            SurveyTextFormatter.formatOreDepth(survey.oreProvinceCode()),
            lfComp,
            survey.biomeId()
        );
        source.sendSuccess(() -> line1, false);
        source.sendSuccess(() -> line2, false);
        if (!survey.macroContextCodes().isEmpty() || !survey.caveCode().isEmpty()) {
            var line3 = SurveyTextFormatter.tr(
                "command.wegener.info.line3",
                SurveyTextFormatter.formatMacroBackground(survey.macroContextCodes()),
                SurveyTextFormatter.formatCave(survey.caveCode())
            );
            source.sendSuccess(() -> line3, false);
        }
        if (WegenerConfig.enableModOreCompat()) {
            String compatRaw = WegenerOreCompatLoader.matchedCompatOresForSurvey(
                level.registryAccess().registryOrThrow(Registries.PLACED_FEATURE),
                survey.oreProvinceCode(), survey.extraOreCodes());
            if (!compatRaw.isEmpty()) {
                var compatLine = SurveyTextFormatter.tr(
                    "command.wegener.info.compat_ores",
                    SurveyTextFormatter.formatCompatOres(compatRaw)
                );
                source.sendSuccess(() -> compatLine, false);
            }
        }
        if (WegenerSeasonState.isServerActive()) {
            sendSeasonSummary(source, survey.x(), survey.sampleY(), survey.z());
        }
        return com.mojang.brigadier.Command.SINGLE_SUCCESS;
    }

    private static int queryCompatOres(CommandSourceStack source) {
        ServerLevel level = source.getServer().overworld();
        if (level == null || !(level.getChunkSource().getGenerator() instanceof com.wegener.worldgen.WegenerChunkGenerator)) {
            source.sendFailure(SurveyTextFormatter.tr("command.wegener.not_wegener_world"));
            return 0;
        }
        boolean enabled = WegenerConfig.enableModOreCompat();
        var activeRules = WegenerOreCompatApi.activeRules();
        var reg = level.registryAccess().registryOrThrow(Registries.PLACED_FEATURE);
        var report = WegenerOreCompatLoader.matchedFeaturesReport(reg);
        int totalFeatures = report.values().stream().mapToInt(java.util.List::size).sum();
        source.sendSuccess(() -> SurveyTextFormatter.tr(
            "command.wegener.compat.header",
            enabled ? "ON" : "OFF",
            activeRules.size(),
            report.size(),
            totalFeatures,
            String.format(java.util.Locale.ROOT, "%.2f", WegenerConfig.modOreCompatBackgroundScale())
        ), false);
        if (report.isEmpty()) {
            source.sendSuccess(() -> SurveyTextFormatter.tr("command.wegener.compat.none"), false);
            return com.mojang.brigadier.Command.SINGLE_SUCCESS;
        }
        for (var entry : report.entrySet()) {
            String ruleId = entry.getKey();
            var features = entry.getValue();
            var ruleOpt = WegenerOreCompatApi.getRule(ruleId);
            Component label = ruleOpt.map(r -> !r.displayNameKey().isEmpty()
                ? SurveyTextFormatter.tr(r.displayNameKey())
                : Component.literal(r.displayName())).orElse(Component.literal(ruleId));
            String sampleIds = features.stream()
                .limit(4)
                .map(ResourceLocation::toString)
                .collect(java.util.stream.Collectors.joining(", "))
                + (features.size() > 4 ? " ..." : "");
            source.sendSuccess(() -> SurveyTextFormatter.tr(
                "command.wegener.compat.entry",
                ruleId, label, features.size(), sampleIds
            ), false);
        }
        return com.mojang.brigadier.Command.SINGLE_SUCCESS;
    }

    private static int querySeason(CommandSourceStack source) {
        ServerLevel level = source.getServer().overworld();
        if (level == null || !(level.getChunkSource().getGenerator() instanceof com.wegener.worldgen.WegenerChunkGenerator)) {
            source.sendFailure(SurveyTextFormatter.tr("command.wegener.not_wegener_world"));
            return 0;
        }
        if (!WegenerSeasonState.isServerActive()) {
            source.sendFailure(SurveyTextFormatter.tr("command.wegener.season.disabled"));
            return 0;
        }
        com.wegener.worldgen.WegenerChunkGenerator.ensureAllBound(level.getSeed());
        int x = (int) Math.floor(source.getPosition().x);
        int y = (int) Math.floor(source.getPosition().y);
        int z = (int) Math.floor(source.getPosition().z);
        sendSeasonSummary(source, x, y, z);
        return com.mojang.brigadier.Command.SINGLE_SUCCESS;
    }

    private static void sendSeasonSummary(CommandSourceStack source, int x, int y, int z) {
        double northFrac = WegenerSeasonState.serverNorthYearFrac();
        int dpy = WegenerSeasonState.serverDaysPerYear();
        boolean north = MacroClimate.isNorthernHemisphere(z);
        double localFrac = WegenerSeasonMath.localYearFrac(northFrac, north);
        int termIdx = WegenerSeasonMath.solarTermIndex(localFrac);
        int seasonIdx = WegenerSeasonMath.seasonIndex(localFrac);
        int localDay = (int) Math.floor(localFrac * dpy) + 1;
        double[] lc = new double[5];
        double[] inst = new double[6];
        MacroClimate.localClimateAt(x, z, y + 0.5, lc);
        MacroClimate.instantClimateAt(x, z, y + 0.5, northFrac, inst);
        String moistId = WegenerSeasonMath.moisturePhaseId(inst[2], lc[3], lc[4]);
        String cropId = WegenerSeasonMath.suitableCropBandId(inst[0]);
        var line = SurveyTextFormatter.tr(
            "command.wegener.season.status",
            SurveyTextFormatter.formatHemisphere(inst[5], north),
            SurveyTextFormatter.formatSeason(seasonIdx),
            SurveyTextFormatter.formatSolarTerm(termIdx),
            localDay, dpy,
            SurveyTextFormatter.formatTempC(inst[0]),
            SurveyTextFormatter.formatTempC(inst[3]),
            SurveyTextFormatter.formatMoisturePhase(moistId),
            SurveyTextFormatter.formatCropBand(cropId)
        );
        source.sendSuccess(() -> line, false);
    }

    private static int setSeason(CommandSourceStack source, String token) {
        ServerLevel level = source.getServer().overworld();
        if (level == null || !(level.getChunkSource().getGenerator() instanceof com.wegener.worldgen.WegenerChunkGenerator)) {
            source.sendFailure(SurveyTextFormatter.tr("command.wegener.not_wegener_world"));
            return 0;
        }
        if (!WegenerSeasonManager.shouldSeasonsBeEnabled()) {
            source.sendFailure(SurveyTextFormatter.tr("command.wegener.season.disabled"));
            return 0;
        }
        int z = (int) Math.floor(source.getPosition().z);
        int termIdx = WegenerSeasonMath.parseTermIndex(token);
        boolean ok;
        if (termIdx >= 0) {
            ok = WegenerSeasonManager.setLocalSolarTerm(level, z, termIdx);
        } else {
            try {
                int day = Integer.parseInt(token);
                ok = WegenerSeasonManager.setLocalDayOfYear(level, z, day);
            } catch (NumberFormatException e) {
                source.sendFailure(SurveyTextFormatter.tr("command.wegener.season.invalid", token));
                return 0;
            }
        }
        if (!ok) {
            source.sendFailure(SurveyTextFormatter.tr("command.wegener.season.disabled"));
            return 0;
        }
        querySeason(source);
        return com.mojang.brigadier.Command.SINGLE_SUCCESS;
    }

    /** 构建只读地质勘探与地貌简报（纯确定性函数，支持指令与离线单测复用）。 */
    public static String buildInfoReport(int x, int z) {
        return com.wegener.erosion.MacroErosion.geologyInfoReport(x, z);
    }

    private static int execute(CommandSourceStack source, int radius, int step, int interval, int cx, int cz) {
        ServerLevel level = source.getServer().overworld();
        if (level == null || !(level.getChunkSource().getGenerator() instanceof com.wegener.worldgen.WegenerChunkGenerator)) {
            source.sendFailure(SurveyTextFormatter.tr("command.wegener.not_wegener_world"));
            return 0;
        }
        com.wegener.worldgen.WegenerChunkGenerator.ensureAllBound(level.getSeed());
        long size = 2L * radius / step + 1L;
        long samples = size * size;
        if (samples > WegenerMapDump.MAX_SAMPLES) {
            source.sendFailure(SurveyTextFormatter.tr("command.wegener.map.too_many_samples", samples, WegenerMapDump.MAX_SAMPLES));
            return 0;
        }
        if (!RUNNING.compareAndSet(false, true)) {
            source.sendFailure(SurveyTextFormatter.tr("command.wegener.map.already_running"));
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
                            source.sendSuccess(() -> SurveyTextFormatter.tr(
                                "command.wegener.map.done", count, WegenerMapDump.outputDirName()), false);
                        } else {
                            source.sendFailure(SurveyTextFormatter.tr("command.wegener.map.aborted"));
                        }
                    });
                }
            } catch (Throwable t) {
                com.mojang.logging.LogUtils.getLogger().error("[Wegener] Map export failed", t);
                String msg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                if (server.isRunning()) {
                    server.execute(() ->
                        source.sendFailure(SurveyTextFormatter.tr("command.wegener.map.failed", msg)));
                }
            } finally {
                RUNNING.set(false);
            }
        }, "wegener-map-dump");
        worker.setDaemon(true);
        worker.start();
        source.sendSuccess(() -> SurveyTextFormatter.tr(
            "command.wegener.map.started",
            radius, step, interval, cx, cz, WegenerMapDump.outputDirName()
        ), false);
        return com.mojang.brigadier.Command.SINGLE_SUCCESS;
    }
}
