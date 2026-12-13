package dev.mccheat.check.mixin;

import dev.mccheat.check.AutoMaceCheck;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observes the real server attack before damage, knockback or another movement packet. */
@Mixin(PlayerEntity.class)
public abstract class AttackObservationMixin {
    @Inject(method = "attack", at = @At("HEAD"))
    private void autoMaceCheck$observeAttack(Entity target, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayerEntity player) AutoMaceCheck.recordAttack(player, target);
    }
}
