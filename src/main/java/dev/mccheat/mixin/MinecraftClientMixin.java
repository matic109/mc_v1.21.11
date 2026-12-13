package dev.mccheat.mixin;

import dev.mccheat.CrystalAuraModule;
import dev.mccheat.PearlCatchModule;
import dev.mccheat.TriggerBot;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Intercepts manual combat/item actions that are replaced by a module. */
@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
    /** Automated item use consumes the manual press so vanilla cannot send a duplicate use. */
    @Inject(method = "doItemUse", at = @At("HEAD"), cancellable = true)
    private void mccheat$crystalAuraUse(CallbackInfo ci) {
        MinecraftClient client = (MinecraftClient) (Object) this;
        if (PearlCatchModule.consumesUse(client) || CrystalAuraModule.consumesUse(client)) ci.cancel();
    }

    /** Trigger Bot's ignore-first-click gate: the module's own attack replaces the user's click. */
    @Inject(method = "doAttack", at = @At("HEAD"), cancellable = true)
    private void mccheat$triggerBotIgnoreFirstClick(CallbackInfoReturnable<Boolean> cir) {
        if (PearlCatchModule.ownsActions((MinecraftClient) (Object) this)
                || TriggerBot.shouldCancelManualAttack()) cir.setReturnValue(false);
    }
}
