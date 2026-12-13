package dev.mccheat.mixin;

import dev.mccheat.BackTrack;
import dev.mccheat.AutoMaceModule;
import dev.mccheat.Blink;
import dev.mccheat.FakeLag;
import dev.mccheat.SilentAim;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.packet.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Fake Lag buffers movement packets, Blink buffers every outgoing packet. */
@Mixin(ClientConnection.class)
public abstract class ClientConnectionMixin {
    @Inject(method = "sendInternal", at = @At("RETURN"))
    private void mccheat$autoMaceSentPose(Packet<?> packet, io.netty.channel.ChannelFutureListener listener,
                                        boolean flush, CallbackInfo ci) {
        AutoMaceModule.recordMovement((ClientConnection) (Object) this, packet);
    }

    @Inject(method = "send(Lnet/minecraft/network/packet/Packet;)V", at = @At("HEAD"), cancellable = true)
    private void mccheat$silentAim(Packet<?> packet, CallbackInfo ci) {
        if (SilentAim.handle((ClientConnection) (Object) this, packet)) ci.cancel();
    }

    @Inject(method = "send(Lnet/minecraft/network/packet/Packet;)V", at = @At("HEAD"), cancellable = true)
    private void mccheat$blink(Packet<?> packet, CallbackInfo ci) {
        if (Blink.intercept(packet)) ci.cancel();
    }

    @Inject(method = "send(Lnet/minecraft/network/packet/Packet;)V", at = @At("HEAD"), cancellable = true)
    private void mccheat$backTrack(Packet<?> packet, CallbackInfo ci) {
        if (BackTrack.intercept(packet)) ci.cancel();
    }

    @Inject(method = "send(Lnet/minecraft/network/packet/Packet;)V", at = @At("HEAD"), cancellable = true)
    private void mccheat$fakeLag(Packet<?> packet, CallbackInfo ci) {
        if (FakeLag.intercept(packet)) ci.cancel();
    }
}
