package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;

/**
 * Bypass: hides the client's visual overlays and makes the menu harder to stumble into — the open
 * key only counts while the player is looking at the ground.
 */
public final class Bypass {
    private static final String ID = "bypass";
    /** Backup path: holding the menu key this long (ticks) while looking down also opens it. */
    private static final int HOLD_TICKS = 20;
    /** Looking down far enough means the look vector's vertical part is at least this negative. */
    private static final double LOOK_DOWN_Y = -0.45;

    private static int heldTicks;

    private Bypass() { }

    public static boolean isActive() {
        return AnticheatTestMod.CONFIG.moduleEnabled(ID);
    }

    /** True while the visual overlays have to stay hidden. */
    public static boolean hideVisuals() {
        return isActive();
    }

    /**
     * Whether the player is aiming at the floor. Uses the look vector instead of raw pitch so the
     * check does not depend on a pitch sign convention: looking down means a negative Y component.
     */
    public static boolean lookingDown(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        return player != null && player.getRotationVec(1.0F).y <= LOOK_DOWN_Y;
    }

    public static void tick(MinecraftClient client) {
        if (!isActive() || client.player == null) {
            heldTicks = 0;
            return;
        }
        boolean keyDown = AnticheatTestMod.isGuiKeyHeld(client);
        boolean holding = keyDown && client.currentScreen == null && lookingDown(client);

        heldTicks = holding ? heldTicks + 1 : 0;
        if (heldTicks >= HOLD_TICKS) {
            heldTicks = 0;
            System.out.println("[Matictf] bypass hold opened the menu");
            AnticheatTestMod.openMenu(client);
        }
    }

    /** The normal key press is swallowed while Bypass is on unless the player is looking down. */
    public static boolean blocksDirectOpen() {
        return isActive();
    }
}
