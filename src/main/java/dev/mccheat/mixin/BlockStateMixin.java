package dev.mccheat.mixin;

import dev.mccheat.MiscModules;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * X-Ray module: hidden blocks stop rendering entirely, stop counting as solid occlusion for the
 * section meshes around them, and stop culling the faces of the blocks worth seeing.
 */
@Mixin(AbstractBlock.AbstractBlockState.class)
public abstract class BlockStateMixin {
    @Inject(method = "getRenderType", at = @At("HEAD"), cancellable = true)
    private void mccheat$xray(CallbackInfoReturnable<BlockRenderType> cir) {
        if (MiscModules.xrayHidden((BlockState) (Object) this)) {
            cir.setReturnValue(BlockRenderType.INVISIBLE);
        }
    }

    @Inject(method = "isOpaqueFullCube", at = @At("HEAD"), cancellable = true)
    private void mccheat$xrayOcclusion(CallbackInfoReturnable<Boolean> cir) {
        if (MiscModules.xrayHidden((BlockState) (Object) this)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "getCullingShape", at = @At("HEAD"), cancellable = true)
    private void mccheat$xrayCullingShape(CallbackInfoReturnable<VoxelShape> cir) {
        if (MiscModules.xrayHidden((BlockState) (Object) this)) {
            cir.setReturnValue(VoxelShapes.empty());
        }
    }
}
