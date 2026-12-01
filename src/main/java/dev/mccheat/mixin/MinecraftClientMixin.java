package dev.mccheat.mixin;

import dev.mccheat.AnticheatTestMod;
import dev.mccheat.CrystalAuraModule;
import dev.mccheat.TriggerBot;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Fast Place module: shortens the client-side item use delay before placing. */
@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
    @Shadow
    private int itemUseCooldown;

    @Inject(method = "doItemUse", at = @At("HEAD"))
    private void mccheat$fastPlace(CallbackInfo ci) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled("fastPlace")) return;
        int delay = (int) Math.round(AnticheatTestMod.CONFIG.getModuleSetting("fastPlace", "placeDelay", 0.0));
        if (itemUseCooldown > delay) itemUseCooldown = delay;
    }

    /** Crystal Aura drives the use action itself, so the vanilla use must not place a second crystal. */
    @Inject(method = "doItemUse", at = @At("HEAD"), cancellable = true)
    private void mccheat$crystalAuraUse(CallbackInfo ci) {
        MinecraftClient client = (MinecraftClient) (Object) this;
        if (CrystalAuraModule.consumesUse(client)) ci.cancel();
    }

    /** Trigger Bot's ignore-first-click gate: the module's own attack replaces the user's click. */
    @Inject(method = "doAttack", at = @At("HEAD"), cancellable = true)
    private void mccheat$triggerBotIgnoreFirstClick(CallbackInfoReturnable<Boolean> cir) {
        if (TriggerBot.shouldCancelManualAttack()) cir.setReturnValue(false);
    }
}
