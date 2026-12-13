package dev.mccheat.check.mixin;

import dev.mccheat.check.PearlCatchCheck;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.util.hit.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ProjectileEntity.class)
public abstract class ProjectileCollisionObservationMixin {
    @Inject(method = "onCollision", at = @At("HEAD"))
    private void pearlCheck$observeCollision(HitResult hit, CallbackInfo ci) {
        PearlCatchCheck.recordCollision((Entity) (Object) this, hit);
    }
}
