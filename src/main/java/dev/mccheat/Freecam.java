package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.Vec3d;

/** Freecam: leaves your body behind while the camera flies freely on its own speeds. */
public final class Freecam {
    private static final String ID = "freecam";

    private static double x;
    private static double y;
    private static double z;
    private static double prevX;
    private static double prevY;
    private static double prevZ;
    private static float yaw;
    private static float pitch;
    private static float lastHealth = -1.0F;
    private static ClientWorld lastWorld;
    private static boolean initialized;

    private Freecam() { }

    public static boolean active() {
        MinecraftClient client = MinecraftClient.getInstance();
        return initialized && client.player != null && AnticheatTestMod.CONFIG.moduleEnabled(ID);
    }

    public static double x() { return x; }
    public static double y() { return y; }
    public static double z() { return z; }
    public static float yaw() { return yaw; }
    public static float pitch() { return pitch; }

    /** Camera position at the given tick delta, so the flight is smooth between ticks. */
    public static Vec3d getCamPos(float partialTicks) {
        return new Vec3d(
                net.minecraft.util.math.MathHelper.lerp(partialTicks, prevX, x),
                net.minecraft.util.math.MathHelper.lerp(partialTicks, prevY, y),
                net.minecraft.util.math.MathHelper.lerp(partialTicks, prevZ, z));
    }

    public static void tick(MinecraftClient client) {
        boolean enabled = AnticheatTestMod.CONFIG.moduleEnabled(ID);
        if (!enabled) {
            if (initialized) {
                initialized = false;
                lastWorld = null;
                reloadChunks(client);
            }
            return;
        }

        if (client.player == null || client.world == null) {
            disable();
            return;
        }
        if (client.world != lastWorld && lastWorld != null) {
            disable();
            return;
        }

        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "autoDisableOnDamage", true)) {
            float health = client.player.getHealth();
            if (lastHealth >= 0.0F && health < lastHealth) {
                disable();
                return;
            }
            lastHealth = health;
        }

        if (!initialized) {
            ClientWorld world = client.world;
            Vec3d eye = client.player.getEyePos();
            Camera camera = client.gameRenderer.getCamera();
            x = eye.x;
            y = eye.y;
            z = eye.z;
            prevX = x;
            prevY = y;
            prevZ = z;
            yaw = camera == null ? client.player.getYaw() : camera.getYaw();
            pitch = camera == null ? client.player.getPitch() : camera.getPitch();
            lastHealth = client.player.getHealth();
            lastWorld = world;
            initialized = true;
            reloadChunks(client);
        }

        prevX = x;
        prevY = y;
        prevZ = z;
        if (client.currentScreen != null) return;

        // Look around with the normal mouse input and fly with WASD / space / shift.
        yaw = client.player.getYaw();
        pitch = client.player.getPitch();

        double left = 0.0;
        double forward = 0.0;
        double up = 0.0;
        if (client.options.leftKey.isPressed()) left += 1;
        if (client.options.rightKey.isPressed()) left -= 1;
        if (client.options.forwardKey.isPressed()) forward += 1;
        if (client.options.backKey.isPressed()) forward -= 1;
        if (client.options.jumpKey.isPressed()) up += 1;
        if (client.options.sneakKey.isPressed()) up -= 1;

        double length = Math.sqrt(left * left + forward * forward);
        if (length > 1.0) {
            left /= length;
            forward /= length;
        }

        double horizontalSpeed = AnticheatTestMod.CONFIG.getModuleSetting(ID, "horizontalSpeed", 1.0);
        double verticalSpeed = AnticheatTestMod.CONFIG.getModuleSetting(ID, "verticalSpeed", 0.5);

        double yawRad = Math.toRadians(yaw);
        double sin = Math.sin(yawRad);
        double cos = Math.cos(yawRad);
        x += (left * cos - forward * sin) * horizontalSpeed;
        z += (left * sin + forward * cos) * horizontalSpeed;
        y += up * verticalSpeed;
    }

    private static void disable() {
        AnticheatTestMod.CONFIG.setModuleEnabled(ID, false);
    }

    private static void reloadChunks(MinecraftClient client) {
        if (client.worldRenderer != null) client.worldRenderer.reload();
    }
}
