package dev.mccheat.mixin;

import dev.mccheat.AnticheatTestMod;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** HurtCAM module: removes the camera shake that plays when the player is damaged. */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Inject(method = "tiltViewWhenHurt", at = @At("HEAD"), cancellable = true)
    private void mccheat$hurtCam(MatrixStack matrices, float tickDelta, CallbackInfo ci) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled("hurtCam")) return;
        if (AnticheatTestMod.CONFIG.moduleBoolSetting("hurtCam", "removeShake", true)) ci.cancel();
    }
}
