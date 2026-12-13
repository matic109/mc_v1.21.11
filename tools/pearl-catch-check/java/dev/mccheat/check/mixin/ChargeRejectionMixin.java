package dev.mccheat.check.mixin;

import dev.mccheat.check.PearlCatchCheck;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.WindChargeItem;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Simulates a server plugin rejecting one trial's charge, after client prediction succeeds. */
@Mixin(WindChargeItem.class)
public abstract class ChargeRejectionMixin {
    @Inject(method = "use", at = @At("HEAD"), cancellable = true)
    private void pearlCheck$rejectCharge(World world, PlayerEntity player, Hand hand,
                                        CallbackInfoReturnable<ActionResult> cir) {
        if (!world.isClient() && PearlCatchCheck.rejectServerCharge()) cir.setReturnValue(ActionResult.FAIL);
    }
}
