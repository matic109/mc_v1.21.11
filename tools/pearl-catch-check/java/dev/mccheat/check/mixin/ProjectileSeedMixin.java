package dev.mccheat.check.mixin;

import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.entity.projectile.WindChargeEntity;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Controls spread for paired regression shots without changing vanilla projectile physics. */
@Mixin(ProjectileEntity.class)
public abstract class ProjectileSeedMixin {
    @Inject(method = "setVelocity(DDDFF)V", at = @At("HEAD"))
    private void pearlCheck$seed(double x, double y, double z, float power, float spread, CallbackInfo ci) {
        if (!Boolean.getBoolean("matictf.pearlCheck.seeded")) return;
        Entity entity = (Entity) (Object) this;
        if (entity.getEntityWorld().isClient()) return;
        if (entity instanceof EnderPearlEntity) entity.getRandom().setSeed(12345L);
        if (entity instanceof WindChargeEntity) entity.getRandom().setSeed(67890L);
    }
}
