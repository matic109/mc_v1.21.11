package dev.mccheat.check.mixin;

import dev.mccheat.check.AutoMaceCheck;
import net.minecraft.client.network.ClientCommonNetworkHandler;
import net.minecraft.network.packet.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Count at the client boundary so teleport setup and server batching cannot skew tick totals. */
@Mixin(ClientCommonNetworkHandler.class)
public abstract class ClientMovementObservationMixin {
    @Inject(method = "sendPacket", at = @At("HEAD"))
    private void autoMaceCheck$observeMovement(Packet<?> packet, CallbackInfo ci) {
        AutoMaceCheck.recordClientMovement(packet);
    }
}
