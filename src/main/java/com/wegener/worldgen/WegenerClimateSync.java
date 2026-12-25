package com.wegener.worldgen;

import com.wegener.Wegener;
import com.wegener.WegenerConfig;
import com.wegener.block.WegenerBlocks;
import com.wegener.climate.MacroClimate;
import com.wegener.erosion.MacroErosion;
import com.wegener.terrain.macro.MacroTerrain;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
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

    public static void setClientSurveyHandler(Consumer<GeologySurveyPayload> handler) {
        clientSurveyHandler = handler;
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
        String landformCode, String secondaryLandformCode, String caveCode, String biomeId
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
                    buf.readUtf()
                )
            );

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("3").optional();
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

    public static void sendSurvey(ServerPlayer sp, MacroErosion.GeologySurvey s) {
        if (!sp.connection.hasChannel(GeologySurveyPayload.TYPE)) return;
        PacketDistributor.sendToPlayer(sp, new GeologySurveyPayload(
            s.x(), s.z(), s.surfaceY(), s.sampleY(),
            (float) s.temperatureC(), (float) s.precipitation(),
            s.tectonicCode(),
            s.primaryRockCode(), s.secondaryRockCode(), s.depthRockCode(),
            s.oreProvinceCode(), s.extraOreCodes(), (byte) s.oreTier(), s.oreAccentRgb(),
            s.landformCode(), s.secondaryLandformCode(),
            s.caveCode() != null ? s.caveCode() : "",
            s.biomeId()
        ));
    }

    public static boolean isClientClimateReady() {
        return WegenerClimateState.isClientReady();
    }

    private static final String STARTER_HANDBOOK_KEY = "wegener_starter_handbook";

    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            syncToPlayer(sp);
            maybeGrantStarterHandbook(sp);
        }
    }

    private static void maybeGrantStarterHandbook(ServerPlayer sp) {
        if (!WegenerConfig.giveStarterHandbook()) return;
        ServerLevel overworld = sp.server.overworld();
        if (overworld == null || !(overworld.getChunkSource().getGenerator() instanceof WegenerChunkGenerator)) {
            return;
        }
        CompoundTag root = sp.getPersistentData();
        CompoundTag persisted = root.getCompound(Player.PERSISTED_NBT_TAG);
        if (persisted.getBoolean(STARTER_HANDBOOK_KEY)) {
            return;
        }
        persisted.putBoolean(STARTER_HANDBOOK_KEY, true);
        root.put(Player.PERSISTED_NBT_TAG, persisted);
        ItemStack handbook = new ItemStack(WegenerBlocks.GEOLOGY_HANDBOOK.get());
        if (!sp.getInventory().add(handbook)) {
            sp.drop(handbook, false);
        }
        sp.displayClientMessage(
            Component.translatable("message.wegener.starter_handbook").withStyle(ChatFormatting.GOLD),
            true
        );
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
    }

    public static void setLocalServerRunning(boolean running) {
        WegenerClimateState.setLocalServerRunning(running);
    }

    public static void setServerActive(boolean active) {
        WegenerClimateState.setServerActive(active);
    }

    public static void onClientLogout(boolean remoteOnly) {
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
}
