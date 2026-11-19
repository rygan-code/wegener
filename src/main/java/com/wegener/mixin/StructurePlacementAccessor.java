package com.wegener.mixin;

import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 读取 {@link StructurePlacement#salt} 用于识别村庄随机分布放置器。 */
@Mixin(StructurePlacement.class)
public interface StructurePlacementAccessor {
    @Accessor("salt")
    int wegener$getSalt();
}
