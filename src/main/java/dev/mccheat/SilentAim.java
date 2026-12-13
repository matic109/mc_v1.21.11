package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * Silent Aim: picks the target inside the configured range and cone and rewrites the rotation on
 * the outgoing movement packets, so the server sees the player aiming at it while the camera
 * stays exactly where the player put it.
 */
public final class SilentAim {
    private static final String ID = "silentAim";
    /** Minimum time between two target changes, so the aim cannot flicker between targets. */
    private static final long TARGET_COOLDOWN_MS = 100L;
    /** Ticks the spoofed rotation stays valid after the last refresh. */
    private static final int ROTATION_TICKS = 2;

    private static Entity target;
    private static long lastTargetTime;
    private static float spoofYaw;
    private static float spoofPitch;
    private static int rotationTicks;
    /** Set while the rewritten packet is sent, so it is not rewritten a second time. */
    private static boolean rewriting;

    private SilentAim() { }

    public static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID) || AutoMaceModule.ownsRotation()
                || PearlCatchModule.ownsActions(client)) {
            clear();
            return;
        }
        if (player == null || client.world == null || client.currentScreen != null || player.isBlocking()) {
            clear();
            return;
        }
        if (rotationTicks > 0) rotationTicks--;

        chooseTarget(client, player);
        if (target == null) return;

        Vec3d aimPoint = target.getBoundingBox().getCenter();
        Vec3d eyes = player.getEyePos();
        double dx = aimPoint.x - eyes.x;
        double dy = aimPoint.y - eyes.y;
        double dz = aimPoint.z - eyes.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        spoofYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        spoofPitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
        rotationTicks = ROTATION_TICKS;
    }

    /**
     * Called from the connection mixin. When a rotation is being spoofed this sends the move packet
     * again with the target rotation and reports that the original must be dropped.
     */
    public static boolean handle(ClientConnection connection, Packet<?> packet) {
        if (rewriting || rotationTicks <= 0 || AutoMaceModule.ownsRotation()
                || PearlCatchModule.ownsActions(MinecraftClient.getInstance())) return false;
        if (!(packet instanceof PlayerMoveC2SPacket move) || !move.changesLook()) return false;
        ClientPlayerEntity player = MinecraftClient.getInstance().player;
        if (player == null) return false;

        Packet<?> rotated;
        if (move.changesPosition()) {
            rotated = new PlayerMoveC2SPacket.Full(player.getX(), player.getY(), player.getZ(),
                    spoofYaw, spoofPitch, move.isOnGround(), move.horizontalCollision());
        } else {
            rotated = new PlayerMoveC2SPacket.LookAndOnGround(
                    spoofYaw, spoofPitch, move.isOnGround(), move.horizontalCollision());
        }

        rewriting = true;
        try {
            connection.send(rotated);
        } finally {
            rewriting = false;
        }
        return true;
    }

    private static void chooseTarget(MinecraftClient client, ClientPlayerEntity player) {
        if (System.currentTimeMillis() - lastTargetTime < TARGET_COOLDOWN_MS) return;

        double range = Math.max(1.0, AnticheatTestMod.CONFIG.getModuleSetting(ID, "range", 4.5));
        double maxFov = MathHelper.clamp(AnticheatTestMod.CONFIG.getModuleSetting(ID, "fov", 120.0), 1.0, 360.0);

        Entity best = null;
        double bestAngle = maxFov * 0.5;
        Vec3d look = player.getRotationVector();
        Vec3d eyes = player.getEyePos();
        Box search = player.getBoundingBox().expand(range);

        for (LivingEntity candidate : client.world.getEntitiesByClass(LivingEntity.class, search,
                entity -> entity != player && entity.isAlive() && !entity.isSpectator()
                        && !(entity instanceof ArmorStandEntity) && isValidTarget(entity))) {
            if (player.distanceTo(candidate) > range) continue;
            Vec3d diff = candidate.getBoundingBox().getCenter().subtract(eyes);
            if (diff.lengthSquared() < 1.0E-6) continue;
            double dot = MathHelper.clamp(look.dotProduct(diff.normalize()), -1.0, 1.0);
            double angle = Math.toDegrees(Math.acos(dot));
            if (angle <= bestAngle) {
                bestAngle = angle;
                best = candidate;
            }
        }

        if (best != target) {
            target = best;
            lastTargetTime = System.currentTimeMillis();
        }
    }

    private static boolean isValidTarget(Entity entity) {
        if (entity instanceof PlayerEntity) {
            return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "players", true);
        }
        if (entity instanceof Monster) {
            return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "hostileMobs", true);
        }
        return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "passiveMobs", false);
    }

    private static void clear() {
        target = null;
        rotationTicks = 0;
        lastTargetTime = 0L;
    }
}
