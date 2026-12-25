package com.wegener.client;

import com.wegener.WegenerConfig;
import net.minecraft.client.renderer.DimensionSpecialEffects;

/**
 * 魏格纳高世界（Y = -64..511）主世界维度渲染特效：
 * 保持原版主世界天空、晨昏与雾效，并将云层高度动态映射至 {@link WegenerConfig#cloudHeight()}（默认 Y = 344），
 * 使常规 150–280 格山脉清晰位于云海之下、360+ 格极高山峰破云而出。
 */
public final class WegenerOverworldEffects extends DimensionSpecialEffects.OverworldEffects {

    @Override
    public float getCloudHeight() {
        return (float) WegenerConfig.cloudHeight();
    }
}
