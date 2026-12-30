package com.wegener.mixin;

import java.util.List;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePiecesBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 访问 {@link StructurePiecesBuilder#pieces} 列表，用于地表 Jigsaw 外围悬空/入水组件剪枝。 */
@Mixin(StructurePiecesBuilder.class)
public interface StructurePiecesBuilderAccessor {
    @Accessor("pieces")
    List<StructurePiece> wegener$getPieces();
}
