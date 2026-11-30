package com.wegener.mixin;

import com.mojang.serialization.Lifecycle;
import com.wegener.WegenerConfig;
import com.wegener.worldgen.WegenerChunkGenerator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.WorldStem;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.PrimaryLevelData;
import net.minecraft.world.level.storage.WorldData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 仅针对使用 {@link WegenerChunkGenerator} 主世界生成器的存档，取消新建与加载时原版/NeoForge
 * 弹出的“实验性设置”确认对话框；非魏格纳模组或数据包自定义世界保留原版确认警告。
 */
@Mixin(WorldOpenFlows.class)
public abstract class WorldOpenFlowsMixin {

    @Inject(method = "confirmWorldCreation", at = @At("HEAD"), cancellable = true, require = 0)
    private static void wegener$skipExperimentalCreationWarning(
            Minecraft minecraft,
            CreateWorldScreen screen,
            Lifecycle lifecycle,
            Runnable confirmCallback,
            boolean skipWarning,
            CallbackInfo ci) {
        if (!WegenerConfig.suppressExperimentalWorldWarning()) return;
        if (screen == null
                || !(screen.getUiState().getSettings().selectedDimensions().overworld() instanceof WegenerChunkGenerator)) {
            return;
        }
        if (!skipWarning && lifecycle == Lifecycle.experimental()) {
            confirmCallback.run();
            ci.cancel();
        }
    }

    @Inject(method = "openWorldCheckWorldStemCompatibility", at = @At("HEAD"), require = 0)
    private void wegener$autoConfirmExperimentalStemForWegener(
            LevelStorageSource.LevelStorageAccess levelStorage,
            WorldStem worldStem,
            PackRepository packRepository,
            Runnable onCancel,
            CallbackInfo ci) {
        if (!WegenerConfig.suppressExperimentalWorldWarning()) return;
        WorldData wd = worldStem.worldData();
        if (wd.worldGenOptions().isOldCustomizedWorld()
                || wd.worldGenSettingsLifecycle() != Lifecycle.experimental()
                || !(wd instanceof PrimaryLevelData pld)
                || pld.hasConfirmedExperimentalWarning()) {
            return;
        }
        boolean isWegener = worldStem.registries().compositeAccess()
            .registry(Registries.LEVEL_STEM)
            .map(r -> r.get(LevelStem.OVERWORLD))
            .map(s -> s.generator() instanceof WegenerChunkGenerator)
            .orElse(false);
        if (isWegener) {
            pld.withConfirmedWarning(true);
        }
    }
}
