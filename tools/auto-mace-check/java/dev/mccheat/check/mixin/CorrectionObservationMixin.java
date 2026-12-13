package dev.mccheat.check.mixin;

import dev.mccheat.check.AutoMaceCheck;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe vanilla's completed game-thread teleport setup without changing it. */
@Mixin(ClientPlayNetworkHandler.class)
public abstract class CorrectionObservationMixin {
    @Inject(method = "onPlayerPositionLook", at = @At("RETURN"))
    private void autoMaceCheck$appliedCorrection(PlayerPositionLookS2CPacket packet, CallbackInfo ci) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.isOnThread()) AutoMaceCheck.recordCorrectionApplied(client);
    }
}
