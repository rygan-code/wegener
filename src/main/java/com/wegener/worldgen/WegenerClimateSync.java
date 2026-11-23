package com.wegener.worldgen;

import com.wegener.Wegener;
import com.wegener.climate.MacroClimate;
import com.wegener.terrain.macro.MacroTerrain;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * 服务端→客户端气候/地形种子轻量同步：确保单人、局域网与独立专用服上的客户端天气降雪粒子
 * 与服务端积雪/结冰共用同一套模组物理气温与雪线阈值。
 */
public final class WegenerClimateSync {
    private WegenerClimateSync() {}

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

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToClient(
            ClimateSeedPayload.TYPE,
            ClimateSeedPayload.STREAM_CODEC,
            WegenerClimateSync::handleClientPayload
        );
    }

    private static void handleClientPayload(ClimateSeedPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            WegenerClimateState.setClientSynced(payload.active());
            if (payload.active()) {
                if (!MacroTerrain.isBoundTo(payload.seed())) {
                    MacroTerrain.bindSeed(payload.seed());
                }
                if (!MacroClimate.isBound() || MacroClimate.seed() != payload.seed()) {
                    MacroClimate.bindSeed(payload.seed());
                }
            }
        });
    }

    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            syncToPlayer(sp);
        }
    }

    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            syncToPlayer(sp);
        }
    }

    private static void syncToPlayer(ServerPlayer sp) {
        boolean isWeg = sp.serverLevel().getChunkSource().getGenerator() instanceof WegenerChunkGenerator;
        if (isWeg) {
            WegenerClimateState.setServerActive(true);
            PacketDistributor.sendToPlayer(sp, new ClimateSeedPayload(true, sp.serverLevel().getSeed()));
        } else {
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
        return WegenerClimateState.isWegenerClimateActiveForBiomeQuery(
            FMLEnvironment.dist == Dist.CLIENT,
            "Render thread".equals(Thread.currentThread().getName())
        );
    }
}
