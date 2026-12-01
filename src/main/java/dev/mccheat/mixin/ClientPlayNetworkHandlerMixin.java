package dev.mccheat.mixin;

import dev.mccheat.AnticheatTestMod;
import dev.mccheat.BaseFinder;
import dev.mccheat.TriggerBot;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.BlockBreakingProgressS2CPacket;
import net.minecraft.network.packet.s2c.play.BlockEventS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.PlaySoundFromEntityS2CPacket;
import net.minecraft.network.packet.s2c.play.PlaySoundS2CPacket;
import net.minecraft.network.packet.s2c.play.WorldEventS2CPacket;
import net.minecraft.network.packet.s2c.play.WorldTimeUpdateS2CPacket;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayNetworkHandler.class)
public abstract class ClientPlayNetworkHandlerMixin {
    @Inject(method = "onWorldTimeUpdate", at = @At("HEAD"))
    private void mccheat$triggerBotServerTps(WorldTimeUpdateS2CPacket packet, CallbackInfo ci) {
        TriggerBot.onUpdateTimePacket();
    }

    // Donut Base Finder: every observed sound and block event is re-dispatched onto the client thread.
    @Inject(method = "onPlaySound", at = @At("HEAD"))
    private void mccheat$baseFinderSound(PlaySoundS2CPacket packet, CallbackInfo ci) {
        BaseFinder.capture(packet);
    }

    @Inject(method = "onPlaySoundFromEntity", at = @At("HEAD"))
    private void mccheat$baseFinderEntitySound(PlaySoundFromEntityS2CPacket packet, CallbackInfo ci) {
        BaseFinder.capture(packet);
    }

    @Inject(method = "onBlockEvent", at = @At("HEAD"))
    private void mccheat$baseFinderBlock(BlockEventS2CPacket packet, CallbackInfo ci) {
        BaseFinder.capture(packet);
    }

    @Inject(method = "onWorldEvent", at = @At("HEAD"))
    private void mccheat$baseFinderWorld(WorldEventS2CPacket packet, CallbackInfo ci) {
        BaseFinder.capture(packet);
    }

    @Inject(method = "onBlockBreakingProgress", at = @At("HEAD"))
    private void mccheat$baseFinderMining(BlockBreakingProgressS2CPacket packet, CallbackInfo ci) {
        BaseFinder.capture(packet);
    }

    @Inject(method = "onEntityVelocityUpdate", at = @At("HEAD"), cancellable = true)
    private void mccheat$velocity(EntityVelocityUpdateS2CPacket packet, CallbackInfo ci) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || packet.getEntityId() != client.player.getId()) return;
        if (!AnticheatTestMod.CONFIG.moduleEnabled("velocity")) return;

        double horizontal = MathHelper.clamp(
                AnticheatTestMod.CONFIG.getModuleSetting("velocity", "horizontal", 0.0) / 100.0, 0.0, 1.0);
        double vertical = MathHelper.clamp(
                AnticheatTestMod.CONFIG.getModuleSetting("velocity", "vertical", 0.0) / 100.0, 0.0, 1.0);

        Vec3d velocity = packet.getVelocity();
        client.player.setVelocityClient(new Vec3d(velocity.x * horizontal, velocity.y * vertical, velocity.z * horizontal));
        ci.cancel();
    }
}
