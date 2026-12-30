package com.wegener.gameplay;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

/**
 * 魏格纳附加玩法扩展包占位入口（{@code wegener_gameplay}）。
 *
 * <p>强依赖核心包 {@code wegener} 与内容扩展包 {@code wegener_content}，
 * 预留用于后续地质玩法机制、专属系统与生态交互扩展；当前版本为无副作用占位骨架。</p>
 */
@Mod(WegenerGameplayMod.MODID)
public final class WegenerGameplayMod {

    public static final String MODID = "wegener_gameplay";
    public static final Logger LOGGER = LogUtils.getLogger();

    public WegenerGameplayMod(IEventBus modEventBus, ModContainer modContainer) {
        LOGGER.info("Wegener Gameplay (wegener_gameplay) placeholder module loaded.");
    }
}
