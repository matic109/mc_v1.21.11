package dev.mccheat.check.mixin;

import dev.mccheat.AutoMaceModule;
import dev.mccheat.check.AutoMaceCheck;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Read-only diagnostics immediately before the production attack predicates. */
@Mixin(value = AutoMaceModule.class, remap = false)
public abstract class DecisionObservationMixin {
    @Inject(method = "tick", at = @At(value = "INVOKE", target =
            "Ldev/mccheat/AutoMaceModule;tickPendingStunSlam(Lnet/minecraft/client/MinecraftClient;Lnet/minecraft/client/network/ClientPlayerEntity;)Z"))
    private static void autoMaceCheck$decision(MinecraftClient client, CallbackInfo ci) {
        AutoMaceCheck.recordOpportunity(client);
    }
}
