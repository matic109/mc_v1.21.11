package dev.mccheat.mixin;

import dev.mccheat.AnticheatTestMod;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.tick.TickManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Timer module: shrinks the time each tick waits, so more ticks pass per second. */
@Mixin(TickManager.class)
public abstract class TickManagerMixin {
    @Inject(method = "getMillisPerTick", at = @At("RETURN"), cancellable = true)
    private void mccheat$timerMillis(CallbackInfoReturnable<Float> cir) {
        float speed = mccheat$timerSpeed();
        if (speed != 1.0F) cir.setReturnValue(cir.getReturnValue() / speed);
    }

    @Inject(method = "getNanosPerTick", at = @At("RETURN"), cancellable = true)
    private void mccheat$timerNanos(CallbackInfoReturnable<Long> cir) {
        float speed = mccheat$timerSpeed();
        if (speed != 1.0F) cir.setReturnValue((long) (cir.getReturnValue() / speed));
    }

    private static float mccheat$timerSpeed() {
        if (!AnticheatTestMod.CONFIG.moduleEnabled("timer")) return 1.0F;
        if (AnticheatTestMod.CONFIG.moduleBoolSetting("timer", "onlyWhileMoving", false)) {
            var client = net.minecraft.client.MinecraftClient.getInstance();
            if (client == null || client.options == null) {
                return 1.0F;
            }
            if (!(client.options.forwardKey.isPressed()
                    || client.options.backKey.isPressed()
                    || client.options.leftKey.isPressed()
                    || client.options.rightKey.isPressed())) {
                return 1.0F;
            }
        }
        return MathHelper.clamp(
                (float) AnticheatTestMod.CONFIG.getModuleSetting("timer", "speed", 1.2), 0.5F, 3.0F);
    }
}
