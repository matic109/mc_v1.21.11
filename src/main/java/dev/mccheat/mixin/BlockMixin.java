package dev.mccheat.mixin;

import dev.mccheat.MiscModules;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * X-Ray module: with hidden blocks no longer rendered, every face has to be baked or the
 * remaining ores would still be culled by the blocks around them.
 */
@Mixin(Block.class)
public abstract class BlockMixin {
    @Inject(method = "shouldDrawSide", at = @At("HEAD"), cancellable = true)
    private static void mccheat$xrayFaces(BlockState state, BlockState otherState, Direction side, CallbackInfoReturnable<Boolean> cir) {
        if (MiscModules.xrayEnabled() && !MiscModules.xrayCheckingExposed()) cir.setReturnValue(true);
    }
}
