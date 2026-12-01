package dev.mccheat.mixin;

import dev.mccheat.Chams;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Lets chams use Minecraft's normal outline shader, limited to eligible player targets. */
@Mixin(Entity.class)
public abstract class EntityMixin {
    @Inject(method = "isGlowing", at = @At("HEAD"), cancellable = true)
    private void mccheat$chamsGlow(CallbackInfoReturnable<Boolean> cir) {
        if (mccheat$isChamsTarget()) cir.setReturnValue(true);
    }

    @Inject(method = "getTeamColorValue", at = @At("HEAD"), cancellable = true)
    private void mccheat$chamsColor(CallbackInfoReturnable<Integer> cir) {
        if (mccheat$isChamsTarget()) cir.setReturnValue(Chams.getGlowColor((Entity) (Object) this));
    }

    private boolean mccheat$isChamsTarget() {
        Entity entity = (Entity) (Object) this;
        return entity.isAlive() && Chams.shouldGlow(entity);
    }
}
