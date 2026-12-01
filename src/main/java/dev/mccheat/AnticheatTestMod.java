package dev.mccheat;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

public final class AnticheatTestMod implements ClientModInitializer {
    public static final ModConfig CONFIG = new ModConfig();
    /** Last raw state of the menu key, so one press opens the menu exactly once. */
    private static boolean guiKeyDown;

    /** Opens the client menu; shared by the menu key and the Bypass hold gesture. */
    public static void openMenu(MinecraftClient client) {
        client.setScreen(new ModScreen());
    }

    /** True while the configured menu key is held; any keyboard key works. */
    public static boolean isGuiKeyHeld(MinecraftClient client) {
        int code = CONFIG.guiKey;
        return code > 0 && code <= GLFW.GLFW_KEY_LAST && InputUtil.isKeyPressed(client.getWindow(), code);
    }

    @Override
    public void onInitializeClient() {
        CONFIG.load();
        // Run before the player's movement packet is sent this tick, so attack/swing packets
        // arrive in vanilla order (actions before movement) instead of on POST.
        ClientTickEvents.START_CLIENT_TICK.register(ClientFeatures::tick);
        // BAD AC actions run before the movement packet, movement overrides after the player tick.
        ClientTickEvents.START_CLIENT_TICK.register(BadAcModules::tickPre);
        ClientTickEvents.END_CLIENT_TICK.register(BadAcModules::tickPost);
        ClientTickEvents.END_CLIENT_TICK.register(CustomVisuals::tick);
        ClientTickEvents.END_CLIENT_TICK.register(SkyWorld::tick);
        WorldRenderEvents.AFTER_ENTITIES.register(CustomVisuals::render);
        WorldRenderEvents.AFTER_ENTITIES.register(SkyWorld::render);
        WorldRenderEvents.AFTER_ENTITIES.register(DonutBlockEsp::renderWorld);
        WorldRenderEvents.AFTER_ENTITIES.register(BaseFinder::renderWorld);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            // Raw polling instead of a vanilla key binding: the key can be changed at runtime.
            boolean held = isGuiKeyHeld(client);
            if (held && !guiKeyDown && client.currentScreen == null) {
                // Bypass only lets the press through while the player is aiming at the ground.
                boolean allowed = !Bypass.blocksDirectOpen() || Bypass.lookingDown(client);
                if (allowed) openMenu(client);
            }
            guiKeyDown = held;
            Bypass.tick(client);
        });
    }
}
