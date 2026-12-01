package dev.mccheat.mixin;

import dev.mccheat.AnticheatTestMod;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Velocity module: scales the knockback handled locally before it moves the player. */
@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin {
    @Inject(method = "takeKnockback", at = @At("HEAD"), cancellable = true)
    private void mccheat$velocity(double strength, double x, double z, CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (self != MinecraftClient.getInstance().player) return;
        if (!AnticheatTestMod.CONFIG.moduleEnabled("velocity")) return;

        double horizontal = MathHelper.clamp(
                AnticheatTestMod.CONFIG.getModuleSetting("velocity", "horizontal", 0.0) / 100.0, 0.0, 1.0);
        double vertical = MathHelper.clamp(
                AnticheatTestMod.CONFIG.getModuleSetting("velocity", "vertical", 0.0) / 100.0, 0.0, 1.0);

        Vec3d velocity = self.getVelocity();
        double newX = velocity.x / 2.0 - x * strength;
        double newY = self.isOnGround() ? Math.min(0.4, velocity.y / 2.0 + strength) : velocity.y;
        double newZ = velocity.z / 2.0 - z * strength;
        self.setVelocity(newX * horizontal, newY * vertical, newZ * horizontal);
        ci.cancel();
    }
}
