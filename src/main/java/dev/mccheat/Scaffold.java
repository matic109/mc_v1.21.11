package dev.mccheat;

import net.minecraft.client.MinecraftClient;

/**
 * Scaffold macro: holds back and use for as long as it is enabled and switches Fast Place on for
 * the duration, so bridging runs at full placement speed without touching the keyboard.
 */
public final class Scaffold {
    private static final String ID = "scaffold";

    private static boolean active;
    private static boolean keysHeld;
    /** Key states to hand back when the macro lets go. */
    private static boolean backWasPressed;
    private static boolean useWasPressed;
    /** True when this module is the one that switched Fast Place on. */
    private static boolean fastPlaceEnabledByUs;

    private Scaffold() { }

    public static void tick(MinecraftClient client) {
        boolean enabled = AnticheatTestMod.CONFIG.moduleEnabled(ID);
        if (!enabled) {
            if (active) {
                active = false;
                releaseKeys(client);
                // Only undo Fast Place if we were the ones who turned it on.
                if (fastPlaceEnabledByUs && AnticheatTestMod.CONFIG.moduleEnabled("fastPlace")) {
                    AnticheatTestMod.CONFIG.setModuleEnabled("fastPlace", false);
                    AnticheatTestMod.CONFIG.save();
                }
                fastPlaceEnabledByUs = false;
            }
            return;
        }

        if (!active) {
            active = true;
            if (!AnticheatTestMod.CONFIG.moduleEnabled("fastPlace")) {
                AnticheatTestMod.CONFIG.setModuleEnabled("fastPlace", true);
                AnticheatTestMod.CONFIG.save();
                fastPlaceEnabledByUs = true;
            }
        }

        if (client.player == null || client.currentScreen != null) {
            // Never leave a key held while the player is in a menu.
            releaseKeys(client);
            return;
        }
        holdKeys(client);
    }

    private static void holdKeys(MinecraftClient client) {
        if (!keysHeld) {
            keysHeld = true;
            backWasPressed = client.options.backKey.isPressed();
            useWasPressed = client.options.useKey.isPressed();
        }
        client.options.backKey.setPressed(true);
        client.options.useKey.setPressed(true);
    }

    private static void releaseKeys(MinecraftClient client) {
        if (!keysHeld || client.options == null) return;
        keysHeld = false;
        client.options.backKey.setPressed(backWasPressed);
        client.options.useKey.setPressed(useWasPressed);
    }
}
