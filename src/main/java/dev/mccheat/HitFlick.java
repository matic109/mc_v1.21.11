package dev.mccheat;

import net.minecraft.client.MinecraftClient;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.util.math.MathHelper;

/**
 * Hit Flick: right before a hit the client silently sends a look packet pointing somewhere other
 * than where the player is aiming, which is the rotation the server uses for knockback. The real
 * rotation is sent back immediately after the hit, so the camera never moves on screen.
 */
public final class HitFlick {
    private static final String ID = "hitFlick";
    /** Fallback mouse delta, used when the sensitivity-derived step is unusable. */
    private static final float FALLBACK_GCD = 0.15F;

    private static int cooldown;
    /** True between the flick packet and the restore packet. */
    private static boolean restorePending;
    /** Ticks the restore has been waiting, in case the attack never reached its tail. */
    private static int restoreWaited;

    private HitFlick() { }

    public static void tick(MinecraftClient client) {
        if (cooldown > 0) cooldown--;
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) {
            cooldown = 0;
            restorePending = false;
            restoreWaited = 0;
            return;
        }
        // The attack mixin can be cancelled further down the chain, so the tail is not guaranteed;
        // never leave the server on the flick rotation for more than a tick.
        if (restorePending && client.player != null && ++restoreWaited > 1) {
            afterAttack(client, client.player);
        }
    }

    /** Called from the attack mixin before the hit is sent. */
    public static void beforeAttack(MinecraftClient client, PlayerEntity player, Entity target) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID) || cooldown > 0) return;
        if (client.currentScreen != null || client.getNetworkHandler() == null) return;

        float[] rotation = computeRotation(client, player, target);
        if (rotation == null) return;

        sendLook(client, player, rotation[0], rotation[1]);
        restorePending = true;
        restoreWaited = 0;
        cooldown = Math.max(1, (int) Math.round(
                AnticheatTestMod.CONFIG.getModuleSetting(ID, "cooldown", 15.0)));
    }

    /** Called from the attack mixin after the hit, putting the server back on the real rotation. */
    public static void afterAttack(MinecraftClient client, PlayerEntity player) {
        if (!restorePending) return;
        restorePending = false;
        restoreWaited = 0;
        if (client.getNetworkHandler() == null) return;
        sendLook(client, player, player.getYaw(), player.getPitch());
    }

    private static float[] computeRotation(MinecraftClient client, PlayerEntity player, Entity target) {
        if (target == null) return null;

        double dx = target.getX() - player.getX();
        double dz = target.getZ() - player.getZ();
        float yawToTarget = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0F);

        String mode = choiceName();
        float yaw;
        float pitch;
        switch (mode) {
            case "Upward" -> {
                yaw = yawToTarget;
                pitch = -70.0F;
            }
            case "Horizontal" -> {
                yaw = yawToTarget + 90.0F;
                pitch = player.getPitch();
            }
            case "Custom" -> {
                yaw = player.getYaw() + (float) AnticheatTestMod.CONFIG.getModuleSetting(ID, "customYaw", 0.0);
                pitch = player.getPitch() + (float) AnticheatTestMod.CONFIG.getModuleSetting(ID, "customPitch", 0.0);
            }
            default -> {
                // Pull: face away from the target so the knockback goes the other way.
                yaw = yawToTarget + 180.0F;
                pitch = player.getPitch();
            }
        }

        // Round to the mouse step so the packet looks like a normal mouse movement.
        float gcd = mouseGcd(client);
        yaw = Math.round(yaw / gcd) * gcd;
        pitch = Math.round(pitch / gcd) * gcd;
        return new float[] {MathHelper.wrapDegrees(yaw), MathHelper.clamp(pitch, -90.0F, 90.0F)};
    }

    private static float mouseGcd(MinecraftClient client) {
        try {
            float sensitivity = client.options.getMouseSensitivity().getValue().floatValue();
            float step = sensitivity * 0.6F + 0.2F;
            float gcd = step * step * step * 1.2F;
            return gcd < 0.001F ? FALLBACK_GCD : gcd;
        } catch (Throwable ignored) {
            return FALLBACK_GCD;
        }
    }

    private static void sendLook(MinecraftClient client, PlayerEntity player, float yaw, float pitch) {
        if (client.getNetworkHandler() == null) return;
        client.getNetworkHandler().sendPacket(new PlayerMoveC2SPacket.LookAndOnGround(
                yaw, pitch, player.isOnGround(), player.horizontalCollision));
    }

    private static String choiceName() {
        ModuleCatalog.Module module = ModuleCatalog.find(ID);
        if (module != null) {
            for (ModuleCatalog.Setting setting : module.settings()) {
                if (setting.isChoice() && setting.key().equals("mode")) {
                    return setting.optionName(AnticheatTestMod.CONFIG.getModuleSetting(ID, "mode", 0.0));
                }
            }
        }
        return "Pull";
    }
}
