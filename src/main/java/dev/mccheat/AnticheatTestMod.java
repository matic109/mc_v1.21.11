package dev.mccheat;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.VertexConsumerProvider;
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
        InjectionBridge.initialize(this::initializeFeatures);
    }

    private void initializeFeatures() {
        CONFIG.load();
        // Run before the player's movement packet is sent this tick, so attack/swing packets
        // arrive in vanilla order (actions before movement) instead of on POST.
        ClientTickEvents.START_CLIENT_TICK.register(AnticheatTestMod::tickStart);
        // BAD AC actions run before the movement packet, movement overrides after the player tick.
        ClientTickEvents.END_CLIENT_TICK.register(AnticheatTestMod::tickEnd);
        WorldRenderEvents.AFTER_ENTITIES.register(context -> renderWorld(context.consumers()));
    }

    public static void tickStart(MinecraftClient client) {
        ClientFeatures.tick(client);
        if (!PearlCatchModule.ownsActions(client)) BadAcModules.tickPre(client);
    }

    public static void renderWorld(VertexConsumerProvider consumers) {
        CustomVisuals.render(consumers);
        SkyWorld.render(consumers);
        DonutBlockEsp.renderWorld(consumers);
        BaseFinder.renderWorld(consumers);
    }

    public static void tickEnd(MinecraftClient client) {
        // Also restores the camera if another hook cancels vanilla's movement-packet method.
        AutoMaceModule.endMovement();
        if (!PearlCatchModule.ownsActions(client)) BadAcModules.tickPost(client);
        CustomVisuals.tick(client);
        SkyWorld.tick(client);
        // Raw polling instead of a vanilla key binding: the key can be changed at runtime.
        boolean held = isGuiKeyHeld(client);
        if (held && !guiKeyDown && client.currentScreen == null) {
            // Bypass only lets the press through while the player is aiming at the ground.
            boolean allowed = !Bypass.blocksDirectOpen() || Bypass.lookingDown(client);
            if (allowed) openMenu(client);
        }
        guiKeyDown = held;
        Bypass.tick(client);
    }
}
