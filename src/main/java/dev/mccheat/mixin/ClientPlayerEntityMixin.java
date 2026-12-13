package dev.mccheat.mixin;

import dev.mccheat.AnticheatTestMod;
import dev.mccheat.AutoMaceModule;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.util.math.Vec2f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** AutoMace packet rotations and NoSlow's item-use/sneaking movement factors. */
@Mixin(ClientPlayerEntity.class)
public abstract class ClientPlayerEntityMixin {
    @Inject(method = "sendMovementPackets", at = @At("HEAD"))
    private void mccheat$autoMaceLook(CallbackInfo ci) {
        AutoMaceModule.beginMovement((ClientPlayerEntity) (Object) this);
    }

    @Inject(method = "sendMovementPackets", at = @At("RETURN"))
    private void mccheat$autoMaceRestoreLook(CallbackInfo ci) {
        AutoMaceModule.endMovement();
    }

    @Inject(method = "getActiveItemSpeedMultiplier", at = @At("RETURN"), cancellable = true)
    private void mccheat$noSlowItemUse(CallbackInfoReturnable<Float> cir) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled("noSlow")) return;
        if (!AnticheatTestMod.CONFIG.moduleBoolSetting("noSlow", "items", true)) return;
        cir.setReturnValue(1.0F);
    }

    @Inject(method = "applyMovementSpeedFactors", at = @At("RETURN"), cancellable = true)
    private void mccheat$noSlowSneaking(Vec2f input, CallbackInfoReturnable<Vec2f> cir) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled("noSlow")) return;
        if (!AnticheatTestMod.CONFIG.moduleBoolSetting("noSlow", "sneaking", false)) return;
        ClientPlayerEntity self = (ClientPlayerEntity) (Object) this;
        if (!self.isSneaking()) return;
        double sneakingSpeed = self.getAttributeValue(EntityAttributes.SNEAKING_SPEED);
        if (sneakingSpeed <= 0.0 || sneakingSpeed >= 1.0) return;
        cir.setReturnValue(cir.getReturnValue().multiply((float) (1.0 / sneakingSpeed)));
    }
}
