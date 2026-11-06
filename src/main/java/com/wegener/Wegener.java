package com.wegener;

import com.mojang.logging.LogUtils;
import com.wegener.debug.WegenerMapCommand;
import com.wegener.worldgen.WegenerWorldGen;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

/**
 * 魏格纳（Wegener）模组入口。
 *
 * <p>W0 香草底盘（决策0027）：注册 {@code wegener:wegener_noise} 生成器，行为等同香草
 * {@code minecraft:noise}；地形链（板块 → 地壳 → 宏观地形 → 边界地貌 → 水系 → 侵蚀 → 落块）
 * 按 ROADMAP W1–W5 在底盘上逐层接管。</p>
 */
@Mod(Wegener.MODID)
public final class Wegener {

    public static final String MODID = "wegener";
    public static final Logger LOGGER = LogUtils.getLogger();

    public Wegener(IEventBus modEventBus) {
        WegenerWorldGen.CHUNK_GENERATORS.register(modEventBus);
        WegenerWorldGen.DENSITY_FUNCTION_TYPES.register(modEventBus);
        WegenerWorldGen.BIOME_SOURCES.register(modEventBus);
        NeoForge.EVENT_BUS.addListener(WegenerMapCommand::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(com.wegener.worldgen.WegenerSpawn::onCreateSpawn);   // 0080t 出生点落在魏格纳陆地上
        LOGGER.info("Wegener (魏格纳) entry loaded — W0-W5 chain (macro terrain → climate → hydro → erosion).");
    }
}
