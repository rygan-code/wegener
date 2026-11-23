package com.wegener.worldgen;

import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.common.NeoForge;

/** 仅客户端加载的事件绑定，避免在独立专用服务端触碰客户端类。 */
public final class WegenerClientEvents {
    private WegenerClientEvents() {}

    public static void register() {
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) ->
            WegenerClimateSync.onClientLogout(Minecraft.getInstance().getSingleplayerServer() == null));
    }
}
