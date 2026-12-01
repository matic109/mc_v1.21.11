package dev.mccheat;

import net.minecraft.client.MinecraftClient;

/** AutoWalk: keeps the walk-forward key held while the module is on. */
public final class AutoWalk {
    private static final String ID = "autoWalk";
    private static boolean held;

    private AutoWalk() { }

    public static void tick(MinecraftClient client) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID) || client.options == null || client.player == null) {
            release(client);
            return;
        }
        client.options.forwardKey.setPressed(true);
        held = true;
    }

    /** Only clears the key if this module is the one holding it. */
    private static void release(MinecraftClient client) {
        if (!held) return;
        held = false;
        if (client.options != null) client.options.forwardKey.setPressed(false);
    }
}
