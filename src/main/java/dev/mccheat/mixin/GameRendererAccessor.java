package dev.mccheat.mixin;

import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.util.math.MatrixStack;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Exposes Minecraft's frame projection so screen markers use the same field of view as the scene. */
@Mixin(GameRenderer.class)
public interface GameRendererAccessor {
    @Invoker("getProjectionMatrix")
    Matrix4f mccheat$getProjectionMatrix(float tickProgress);

    @Invoker("bobView")
    void mccheat$bobView(MatrixStack matrices, float tickProgress);
}
