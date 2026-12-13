package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Runtime-only hooks; the normal mod continues to use Fabric's callbacks. */
@Mixin(MinecraftClient.class)
public abstract class RuntimeTickMixin {
    @Inject(method = "tick", at = @At("HEAD"))
    private void tickStart(CallbackInfo callback) {
        AnticheatTestMod.tickStart((MinecraftClient) (Object) this);
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void tickEnd(CallbackInfo callback) {
        AnticheatTestMod.tickEnd((MinecraftClient) (Object) this);
    }
}
