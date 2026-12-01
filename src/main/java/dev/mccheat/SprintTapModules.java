package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;

/**
 * Movement taps scheduled from a hit.
 *
 * <p>S-Tap holds S (and drops W) after every hit, W-Tap releases W after every hit. Both run for
 * the delay configured on their module. The tap is applied on the same tick as the hit, because
 * the client still has to send that tick's movement packet and the sprint flag it carries.
 */
public final class SprintTapModules {
    private enum Phase { NONE, W_TAP, S_TAP }

    private static Phase phase = Phase.NONE;
    private static long tapUntilNanos;
    private static boolean restoreForwardPressed;
    private static boolean restoreBackPressed;

    private SprintTapModules() { }

    public static void onAttack(MinecraftClient client, PlayerEntity attacker, Entity target) {
        if (attacker != client.player) return;
        if (client.player == null || client.world == null || client.currentScreen != null) return;
        if (!client.player.isAlive()) return;

        boolean sTap = AnticheatTestMod.CONFIG.moduleEnabled("sTap");
        boolean wTap = AnticheatTestMod.CONFIG.moduleEnabled("wTap");
        if (!sTap && !wTap) return;

        long now = System.nanoTime();
        long duration;
        Phase next;
        if (sTap) {
            next = Phase.S_TAP; // S-Tap drops W and moves backward for its own delay.
            duration = durationNanos("sTap", 100.0);
        } else {
            next = Phase.W_TAP;
            duration = durationNanos("wTap", 80.0);
        }
        if (duration <= 0L) return;

        // Only capture the player's real key state when a tap starts; a tap restarted by a
        // follow-up hit must not save the already-overridden state as "held".
        if (phase == Phase.NONE) {
            restoreForwardPressed = client.options.forwardKey.isPressed();
            restoreBackPressed = client.options.backKey.isPressed();
        }
        phase = next;
        tapUntilNanos = now + duration;
        // Same tick as the hit, never deferred to the next tick.
        apply(client);
    }

    /** Keeps the tap applied for its whole duration and restores the keys once it ends. */
    public static void tick(MinecraftClient client) {
        if (phase == Phase.NONE) return;
        if (client.player == null || client.currentScreen != null
                || (!AnticheatTestMod.CONFIG.moduleEnabled("wTap")
                && !AnticheatTestMod.CONFIG.moduleEnabled("sTap"))) {
            restorePhysicalKeys(client);
            phase = Phase.NONE;
            return;
        }

        if (System.nanoTime() >= tapUntilNanos) {
            restorePhysicalKeys(client);
            phase = Phase.NONE;
            return;
        }
        apply(client);
    }

    private static void apply(MinecraftClient client) {
        KeyBinding forward = client.options.forwardKey;
        KeyBinding back = client.options.backKey;
        switch (phase) {
            case W_TAP -> forward.setPressed(false);
            case S_TAP -> {
                forward.setPressed(false);
                back.setPressed(true);
            }
            case NONE -> { }
        }
    }

    private static long durationNanos(String moduleId, double fallbackMs) {
        double delayMs = AnticheatTestMod.CONFIG.getModuleSetting(moduleId, "delay", fallbackMs);
        long clampedMs = Math.max(0L, Math.min(500L, Math.round(delayMs)));
        return clampedMs * 1_000_000L;
    }

    private static void restorePhysicalKeys(MinecraftClient client) {
        client.options.forwardKey.setPressed(restoreForwardPressed);
        client.options.backKey.setPressed(restoreBackPressed);
        restoreForwardPressed = false;
        restoreBackPressed = false;
    }
}
