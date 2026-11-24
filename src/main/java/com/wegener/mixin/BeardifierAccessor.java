package com.wegener.mixin;

import it.unimi.dsi.fastutil.objects.ObjectListIterator;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.structure.pools.JigsawJunction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes Beardifier iterators so WegenerChunkGenerator can check in O(1) whether
 * a chunk intersects any structure adaptation boxes/junctions before using its fast fill path.
 */
@Mixin(Beardifier.class)
public interface BeardifierAccessor {
    @Accessor("pieceIterator")
    ObjectListIterator<Beardifier.Rigid> wegener$getPieceIterator();

    @Accessor("junctionIterator")
    ObjectListIterator<JigsawJunction> wegener$getJunctionIterator();
}
