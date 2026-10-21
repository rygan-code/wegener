package com.wegener;

import com.mojang.logging.LogUtils;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

/**
 * 魏格纳（Wegener）模组入口。
 *
 * <p>本项目按 docs/ 既有规范从零重构；入口暂只做加载标记，地形链（板块 → 地壳 →
 * 宏观地形 → 边界地貌 → 水系 → 侵蚀 → 落块）逐步重建。</p>
 */
@Mod(Wegener.MODID)
public final class Wegener {

    public static final String MODID = "wegener";
    public static final Logger LOGGER = LogUtils.getLogger();

    public Wegener() {
        LOGGER.info("Wegener (魏格纳) entry loaded — from-scratch rebuild in progress.");
    }
}
