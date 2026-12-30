package com.wegener.worldgen;

import com.wegener.Wegener;
import com.wegener.api.WegenerContentBridge;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.season.WegenerSeasonManager;
import com.wegener.season.WegenerSeasonState;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.function.Consumer;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * 服务端→客户端气候/地形种子与地质勘探数据同步（零客户端类引用，专服安全）。
 */
public final class WegenerClimateSync {
    private WegenerClimateSync() {}

    private static volatile Consumer<GeologySurveyPayload> clientSurveyHandler;
    private static volatile Consumer<Boolean> clientSeasonRefreshHandler;

    public static void setClientSurveyHandler(Consumer<GeologySurveyPayload> handler) {
        clientSurveyHandler = handler;
    }

    public static void setClientSeasonRefreshHandler(Consumer<Boolean> handler) {
        clientSeasonRefreshHandler = handler;
    }

    public record ClimateSeedPayload(boolean active, long seed) implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<ClimateSeedPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(Wegener.MODID, "climate_seed"));

        public static final StreamCodec<RegistryFriendlyByteBuf, ClimateSeedPayload> STREAM_CODEC =
            StreamCodec.of(
                (buf, payload) -> {
                    buf.writeBoolean(payload.active());
                    buf.writeLong(payload.seed());
                },
                buf -> new ClimateSeedPayload(buf.readBoolean(), buf.readLong())
            );

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record GeologySurveyPayload(
        int x, int z, int surfaceY, int sampleY,
        float temperatureC, float precipitation,
        String tectonicCode,
        String primaryRockCode, String secondaryRockCode, String depthRockCode,
        String oreProvinceCode, String extraOreCodes, byte oreTier, int oreAccentRgb,
        String landformCode, String secondaryLandformCode, String caveCode, String biomeId,
        String compatOres
    ) implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<GeologySurveyPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(Wegener.MODID, "geology_survey"));

        public static final StreamCodec<RegistryFriendlyByteBuf, GeologySurveyPayload> STREAM_CODEC =
            StreamCodec.of(
                (buf, p) -> {
                    buf.writeInt(p.x());
                    buf.writeInt(p.z());
                    buf.writeInt(p.surfaceY());
                    buf.writeInt(p.sampleY());
                    buf.writeFloat(p.temperatureC());
                    buf.writeFloat(p.precipitation());
                    buf.writeUtf(p.tectonicCode());
                    buf.writeUtf(p.primaryRockCode());
                    buf.writeUtf(p.secondaryRockCode());
                    buf.writeUtf(p.depthRockCode());
                    buf.writeUtf(p.oreProvinceCode());
                    buf.writeUtf(p.extraOreCodes());
                    buf.writeByte(p.oreTier());
                    buf.writeInt(p.oreAccentRgb());
                    buf.writeUtf(p.landformCode());
                    buf.writeUtf(p.secondaryLandformCode());
                    buf.writeUtf(p.caveCode());
                    buf.writeUtf(p.biomeId());
                    buf.writeUtf(p.compatOres());
                },
                buf -> new GeologySurveyPayload(
                    buf.readInt(),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readFloat(),
                    buf.readFloat(),
                    buf.readUtf(),
                    buf.readUtf(),
                    buf.readUtf(),
                    buf.readUtf(),
                    buf.readUtf(),
                    buf.readUtf(),
                    buf.readByte(),
                    buf.readInt(),
                    buf.readUtf(),
                    buf.readUtf(),
                    buf.readUtf(),
                    buf.readUtf(),
                    buf.readUtf()
                )
            );

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record SeasonSyncPayload(
        boolean active, int daysPerYear, double northYearFrac, long absoluteDay, boolean forceColorRefresh
    ) implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<SeasonSyncPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(Wegener.MODID, "season_sync"));

        public static final StreamCodec<RegistryFriendlyByteBuf, SeasonSyncPayload> STREAM_CODEC =
            StreamCodec.of(
                (buf, p) -> {
                    buf.writeBoolean(p.active());
                    buf.writeVarInt(p.daysPerYear());
                    buf.writeDouble(p.northYearFrac());
                    buf.writeVarLong(p.absoluteDay());
                    buf.writeBoolean(p.forceColorRefresh());
                },
                buf -> new SeasonSyncPayload(
                    buf.readBoolean(),
                    buf.readVarInt(),
                    buf.readDouble(),
                    buf.readVarLong(),
                    buf.readBoolean()
                )
            );

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("5").optional();
        registrar.playToClient(
            ClimateSeedPayload.TYPE,
            ClimateSeedPayload.STREAM_CODEC,
            WegenerClimateSync::handleClientPayload
        );
        registrar.playToClient(
            GeologySurveyPayload.TYPE,
            GeologySurveyPayload.STREAM_CODEC,
            WegenerClimateSync::handleSurveyPayload
        );
        registrar.playToClient(
            SeasonSyncPayload.TYPE,
            SeasonSyncPayload.STREAM_CODEC,
            WegenerClimateSync::handleSeasonPayload
        );
    }

    private static void handleClientPayload(ClimateSeedPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (payload.active()) {
                if (!MacroTerrain.isBoundTo(payload.seed())) {
                    MacroTerrain.bindSeed(payload.seed());
                }
                if (!MacroClimate.isBound() || MacroClimate.seed() != payload.seed()) {
                    MacroClimate.bindSeed(payload.seed());
                }
            }
            WegenerClimateState.setClientSynced(payload.active());
        });
    }

    private static void handleSurveyPayload(GeologySurveyPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            Consumer<GeologySurveyPayload> h = clientSurveyHandler;
            if (h != null) h.accept(payload);
        });
    }

    private static void handleSeasonPayload(SeasonSyncPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            WegenerSeasonState.setClientState(
                payload.active(), payload.daysPerYear(), payload.northYearFrac(), payload.absoluteDay());
            Consumer<Boolean> h = clientSeasonRefreshHandler;
            if (h != null) h.accept(payload.forceColorRefresh());
        });
    }

    public static void sendSeasonToPlayer(ServerPlayer sp, boolean active, int daysPerYear,
                                          double northYearFrac, long absoluteDay, boolean forceColorRefresh) {
        if (!sp.connection.hasChannel(SeasonSyncPayload.TYPE)) return;
        PacketDistributor.sendToPlayer(sp, new SeasonSyncPayload(
            active, daysPerYear, northYearFrac, absoluteDay, forceColorRefresh));
    }

    public static void broadcastSeasonToAll(ServerLevel overworld, boolean active, int daysPerYear,
                                            double northYearFrac, long absoluteDay, boolean forceColorRefresh) {
        SeasonSyncPayload pkt = new SeasonSyncPayload(active, daysPerYear, northYearFrac, absoluteDay, forceColorRefresh);
        for (ServerPlayer sp : overworld.players()) {
            if (sp.connection.hasChannel(SeasonSyncPayload.TYPE)) {
                PacketDistributor.sendToPlayer(sp, pkt);
            }
        }
    }

    public static void sendSurvey(ServerPlayer sp, MacroErosion.GeologySurvey s) {
        if (!sp.connection.hasChannel(GeologySurveyPayload.TYPE)) return;
        String compatOres = com.wegener.WegenerConfig.enableModOreCompat()
            ? WegenerOreCompatLoader.matchedCompatOresForSurvey(
                sp.serverLevel().registryAccess().registryOrThrow(Registries.PLACED_FEATURE),
                s.oreProvinceCode(), s.extraOreCodes())
            : "";
        PacketDistributor.sendToPlayer(sp, new GeologySurveyPayload(
            s.x(), s.z(), s.surfaceY(), s.sampleY(),
            (float) s.temperatureC(), (float) s.precipitation(),
            s.tectonicCode(),
            s.primaryRockCode(), s.secondaryRockCode(), s.depthRockCode(),
            s.oreProvinceCode(), s.extraOreCodes(), (byte) s.oreTier(), s.oreAccentRgb(),
            s.landformCode(), s.secondaryLandformCode(),
            s.caveCode() != null ? s.caveCode() : "",
            s.biomeId(),
            compatOres
        ));
    }

    public static boolean isClientClimateReady() {
        return WegenerClimateState.isClientReady();
    }

    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            syncToPlayer(sp);
            ServerLevel overworld = sp.server.overworld();
            if (overworld != null && overworld.getChunkSource().getGenerator() instanceof WegenerChunkGenerator) {
                WegenerContentBridge.onPlayerJoinedWegenerWorld(sp);
            }
        }
    }

    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            syncToPlayer(sp);
        }
    }

    public static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            syncToPlayer(sp);
        }
    }

    private static void syncToPlayer(ServerPlayer sp) {
        boolean isWeg = sp.serverLevel().getChunkSource().getGenerator() instanceof WegenerChunkGenerator;
        if (isWeg) {
            WegenerClimateState.setServerActive(true);
            if (sp.connection.hasChannel(ClimateSeedPayload.TYPE)) {
                PacketDistributor.sendToPlayer(sp, new ClimateSeedPayload(true, sp.serverLevel().getSeed()));
            }
        } else if (sp.connection.hasChannel(ClimateSeedPayload.TYPE)) {
            PacketDistributor.sendToPlayer(sp, new ClimateSeedPayload(false, 0L));
        }
        WegenerSeasonManager.syncPlayer(sp);
    }

    public static void setLocalServerRunning(boolean running) {
        WegenerClimateState.setLocalServerRunning(running);
    }

    public static void setServerActive(boolean active) {
        WegenerClimateState.setServerActive(active);
        if (!active) {
            WegenerSeasonState.clearServer();
        }
    }

    public static void onClientLogout(boolean remoteOnly) {
        WegenerSeasonState.clearClient();
        WegenerClimateState.onClientLogout(remoteOnly);
    }

    /** 判别当前群系雨雪查询是否应接入模组气候场（兼顾专服服务端与客户端渲染线程）。 */
    public static boolean isWegenerClimateActiveForBiomeQuery() {
        String name = Thread.currentThread().getName();
        boolean isRender = "Render thread".equals(name);
        boolean isServer = "Server thread".equals(name) || name.startsWith("Worker-");
        return WegenerClimateState.isWegenerClimateActiveForBiomeQuery(
            FMLEnvironment.dist == Dist.CLIENT,
            isRender,
            isServer
        );
    }

    /** 判别当前查询线程是否应采用四季实时温湿（WorldGen 阶段恒返回 false 以保障 P6 静态确定性）。 */
    public static boolean isSeasonsActiveForBiomeQuery() {
        if (WegenerClimateState.isStaticWorldGenSeasonGuard()) return false;
        String name = Thread.currentThread().getName();
        boolean isRender = "Render thread".equals(name);
        boolean isServer = "Server thread".equals(name) || name.startsWith("Worker-");
        return WegenerSeasonState.isActiveForQuery(
            FMLEnvironment.dist == Dist.CLIENT,
            isRender,
            isServer
        );
    }

    /** 返回当前查询线程对应的北半球年相位 ∈ [0, 1)。 */
    public static double northYearFracForBiomeQuery() {
        String name = Thread.currentThread().getName();
        boolean isRender = "Render thread".equals(name);
        boolean isServer = "Server thread".equals(name) || name.startsWith("Worker-");
        return WegenerSeasonState.northYearFracForQuery(
            FMLEnvironment.dist == Dist.CLIENT,
            isRender,
            isServer
        );
    }
}
