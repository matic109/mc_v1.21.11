package dev.mccheat.mixin;

import dev.mccheat.MiscModules;
import net.minecraft.block.BlockState;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.block.BlockRenderManager;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.fluid.FluidState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockRenderView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * X-Ray module: skips drawing the models and fluid meshes the whitelist or the Exposed Only filter
 * rejects. This is the only hook that knows the block position, so it backs the exposure filter.
 */
@Mixin(BlockRenderManager.class)
public abstract class BlockRenderManagerMixin {
    @Inject(method = "renderBlock(Lnet/minecraft/block/BlockState;Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/world/BlockRenderView;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumer;ZLjava/util/List;)V",
            at = @At("HEAD"), cancellable = true)
    private void mccheat$xrayRenderBlock(BlockState state, BlockPos pos, BlockRenderView world, MatrixStack matrices,
                                         VertexConsumer vertexConsumer, boolean cull, List<?> parts,
                                         CallbackInfo ci) {
        if (MiscModules.xrayHiddenAt(state, world, pos)) ci.cancel();
    }

    @Inject(method = "renderFluid(Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/world/BlockRenderView;Lnet/minecraft/client/render/VertexConsumer;Lnet/minecraft/block/BlockState;Lnet/minecraft/fluid/FluidState;)V",
            at = @At("HEAD"), cancellable = true)
    private void mccheat$xrayRenderFluid(BlockPos pos, BlockRenderView world, VertexConsumer vertexConsumer,
                                         BlockState state, FluidState fluidState, CallbackInfo ci) {
        if (MiscModules.xrayHideFluids()) ci.cancel();
    }
}
