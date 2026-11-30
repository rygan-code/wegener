package com.wegener.mixin;

import com.mojang.serialization.Lifecycle;
import com.wegener.WegenerConfig;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.visitors.CollectFields;
import net.minecraft.nbt.visitors.FieldSelector;
import net.minecraft.world.level.storage.LevelSummary;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 仅隐藏单人游戏存档选择列表中魏格纳生成世界（{@code wegener:wegener_noise}）的实验性生命周期警告三角图标。
 */
@Mixin(WorldSelectionList.WorldListEntry.class)
public abstract class WorldSelectionListEntryMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    @Final
    LevelSummary summary;

    @Unique
    private volatile Boolean wegener$result;

    @Unique
    private final AtomicBoolean wegener$inFlight = new AtomicBoolean(false);

    @Unique
    private volatile long wegener$retryAfterMs;

    @Unique
    private final AtomicInteger wegener$ioFailures = new AtomicInteger(0);

    @Inject(method = "renderExperimentalWarning", at = @At("HEAD"), cancellable = true, require = 0)
    private void wegener$hideExperimentalListWarning(
            GuiGraphics guiGraphics,
            int mouseX,
            int mouseY,
            int top,
            int left,
            CallbackInfo ci) {
        if (!WegenerConfig.suppressExperimentalWorldWarning()) {
            return;
        }
        var settings = this.summary.getSettings();
        if (settings == null || !Lifecycle.experimental().equals(settings.getLifecycle())) {
            return;
        }
        if (wegener$isWegenerSave()) {
            ci.cancel();
        }
    }

    @Unique
    private boolean wegener$isWegenerSave() {
        Boolean cached = wegener$result;
        if (cached != null) return cached;
        if (wegener$inFlight.get() || System.currentTimeMillis() < wegener$retryAfterMs) {
            return false;
        }

        final Path levelDat;
        try {
            levelDat = this.minecraft.getLevelSource().getLevelPath(this.summary.getLevelId()).resolve("level.dat");
        } catch (InvalidPathException badPath) {
            wegener$result = Boolean.FALSE;
            return false;
        }
        if (!wegener$inFlight.compareAndSet(false, true)) {
            return false;
        }
        try {
            Util.ioPool().execute(() -> {
                try {
                    if (!Files.isRegularFile(levelDat)) {
                        wegener$result = Boolean.FALSE;
                        return;
                    }
                    FieldSelector selector = new FieldSelector(
                        List.of("Data", "WorldGenSettings", "dimensions", "minecraft:overworld", "generator"),
                        StringTag.TYPE, "type");
                    CollectFields collector = new CollectFields(selector);
                    NbtIo.parseCompressed(levelDat, collector, NbtAccounter.create(4L * 1024L * 1024L));
                    boolean isWegener = false;
                    if (collector.getResult() instanceof CompoundTag root) {
                        String genType = root.getCompound("Data")
                            .getCompound("WorldGenSettings")
                            .getCompound("dimensions")
                            .getCompound("minecraft:overworld")
                            .getCompound("generator")
                            .getString("type");
                        isWegener = "wegener:wegener_noise".equals(genType);
                    }
                    wegener$result = isWegener;
                } catch (IOException ioEx) {
                    if (wegener$ioFailures.incrementAndGet() >= 3) {
                        wegener$result = Boolean.FALSE;
                    } else {
                        wegener$retryAfterMs = System.currentTimeMillis() + 1000L;
                    }
                } catch (Exception parseEx) {
                    wegener$result = Boolean.FALSE;
                } finally {
                    wegener$inFlight.set(false);
                }
            });
        } catch (RuntimeException execRejected) {
            wegener$retryAfterMs = System.currentTimeMillis() + 1000L;
            wegener$inFlight.set(false);
        }
        return false;
    }
}
