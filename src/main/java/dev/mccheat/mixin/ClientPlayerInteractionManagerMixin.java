package dev.mccheat.mixin;

import dev.mccheat.AnticheatTestMod;
import dev.mccheat.AutoMaceModule;
import dev.mccheat.BreachSwapModule;
import dev.mccheat.AutoShieldBreaker;
import dev.mccheat.HitFlick;
import dev.mccheat.SpearMaceDTap;
import dev.mccheat.SprintTapModules;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Detects entity attacks from both manual input and client combat modules, and fakes the fall the
 * server needs to see before it counts an attack as critical.
 */
@Mixin(ClientPlayerInteractionManager.class)
public abstract class ClientPlayerInteractionManagerMixin {
    @Inject(method = "attackEntity", at = @At("HEAD"))
    private void mccheat$criticals(PlayerEntity player, Entity target, CallbackInfo ci) {
        if (AutoMaceModule.isAttacking()) return;
        if (!AnticheatTestMod.CONFIG.moduleEnabled("criticals")) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player != player || client.getNetworkHandler() == null) return;
        if (player.getAbilities().flying || player.isGliding() || player.hasVehicle() || player.isTouchingWater()) return;

        boolean always = AnticheatTestMod.CONFIG.moduleBoolSetting("criticals", "always", true);
        if (!always && player.getVelocity().y >= 0.0) return;
        if (always && player.isOnGround()) {
            // A tiny rise and fall makes the server register a short fall; on the ground the
            // fall distance would otherwise be zero and the hit would never crit.
        } else if (player.fallDistance > 0.0F) {
            return; // already falling: the server will award the critical itself
        }

        double offset = AnticheatTestMod.CONFIG.getModuleSetting("criticals", "packetOffset", 0.0625);
        if (offset <= 0.0) offset = 0.0625;
        client.getNetworkHandler().sendPacket(new PlayerMoveC2SPacket.PositionAndOnGround(
                player.getX(), player.getY() + offset, player.getZ(), false, false));
        client.getNetworkHandler().sendPacket(new PlayerMoveC2SPacket.PositionAndOnGround(
                player.getX(), player.getY(), player.getZ(), false, false));
    }

    /** AutoShieldBreaker: selects an axe before a hit that lands on a raised shield. */
    @Inject(method = "attackEntity", at = @At("HEAD"))
    private void mccheat$autoShieldBreaker(PlayerEntity player, Entity target, CallbackInfo ci) {
        if (AutoMaceModule.isAttacking()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player != player) return;
        AutoShieldBreaker.onAttack(client, player, target);
    }

    /** Hit Flick: sends the displaced rotation just before the hit. */
    @Inject(method = "attackEntity", at = @At("HEAD"))
    private void mccheat$hitFlick(PlayerEntity player, Entity target, CallbackInfo ci) {
        if (AutoMaceModule.isAttacking()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player != player) return;
        HitFlick.beforeAttack(client, player, target);
    }

    /** Hit Flick: restores the real rotation right after the hit. */
    @Inject(method = "attackEntity", at = @At("TAIL"))
    private void mccheat$hitFlickRestore(PlayerEntity player, Entity target, CallbackInfo ci) {
        if (AutoMaceModule.isAttacking()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player != player) return;
        HitFlick.afterAttack(client, player);
    }

    /** SpearMaceDTap's On Attack mode: queues the mace follow-up behind the user's spear hit. */
    @Inject(method = "attackEntity", at = @At("HEAD"))
    private void mccheat$spearMaceDTap(PlayerEntity player, Entity target, CallbackInfo ci) {
        if (AutoMaceModule.isAttacking()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player != player) return;
        SpearMaceDTap.onManualAttack(client, player, target);
    }

    @Inject(method = "attackEntity", at = @At("HEAD"), cancellable = true)
    private void mccheat$breachSwap(PlayerEntity player, Entity target, CallbackInfo ci) {
        if (AutoMaceModule.isAttacking()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (!BreachSwapModule.onAttack(client, player, target)) return;
        // The silent attack was already sent, so the vanilla packet must not follow it.
        SprintTapModules.onAttack(client, player, target);
        ci.cancel();
    }

    @Inject(method = "attackEntity", at = @At("TAIL"))
    private void mccheat$scheduleSprintTap(PlayerEntity player, Entity target, CallbackInfo ci) {
        SprintTapModules.onAttack(MinecraftClient.getInstance(), player, target);
    }

}
