package dev.mccheat.check.mixin;

import dev.mccheat.check.AutoMaceCheck;
import net.minecraft.network.packet.c2s.play.ClientTickEndC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe movement and tick boundaries after vanilla has dispatched onto the server thread. */
@Mixin(ServerPlayNetworkHandler.class)
public abstract class MovementObservationMixin {
    @Shadow public ServerPlayerEntity player;

    @Inject(method = "onPlayerMove", at = @At("TAIL"))
    private void autoMaceCheck$observeMovement(PlayerMoveC2SPacket packet, CallbackInfo ci) {
        AutoMaceCheck.recordMovement(player, packet);
    }

    @Inject(method = "onClientTickEnd", at = @At("TAIL"))
    private void autoMaceCheck$observeTickEnd(ClientTickEndC2SPacket packet, CallbackInfo ci) {
        AutoMaceCheck.recordTickEnd();
    }
}
