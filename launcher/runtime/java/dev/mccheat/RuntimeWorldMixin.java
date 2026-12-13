package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.WorldRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WorldRenderer.class)
public abstract class RuntimeWorldMixin {
    @Inject(method = "renderBlockEntities", at = @At("TAIL"))
    private void renderWorld(CallbackInfo callback) {
        AnticheatTestMod.renderWorld(MinecraftClient.getInstance().getBufferBuilders().getEntityVertexConsumers());
    }
}
