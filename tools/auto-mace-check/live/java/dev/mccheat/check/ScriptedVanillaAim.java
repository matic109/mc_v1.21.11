package dev.mccheat.check;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

/** Built by Olivia — https://discord.gg/TuYdwURgMH
 * Independent camera/input fixture; never calls AutoMace or sends a movement packet.
 */
final class ScriptedVanillaAim {
    private Entity target;
    private Vec3d previous;
    private Vec3d motion = Vec3d.ZERO;
    private int movedAt;
    private volatile Pose pose;
    private String reason = "NO_TARGET";
    private record Pose(ClientPlayerEntity player, Vec3d position, float yaw, float pitch,
                        boolean positionKnown, boolean lookKnown) { }

    void reset() {
        target = null;
        previous = null;
        motion = Vec3d.ZERO;
        movedAt = 0;
        reason = "NO_TARGET";
    }

    void recordMovement(ClientPlayerEntity player, PlayerMoveC2SPacket move) {
        Pose old = pose;
        if (old != null && old.player != player) old = null;
        Vec3d position = old == null ? player.getEntityPos() : old.position;
        position = new Vec3d(move.getX(position.x), move.getY(position.y), move.getZ(position.z));
        pose = new Pose(player, position, move.getYaw(old == null ? player.getYaw() : old.yaw),
                move.getPitch(old == null ? player.getPitch() : old.pitch),
                move.changesPosition() || old != null && old.positionKnown,
                move.changesLook() || old != null && old.lookKnown);
    }

    void track(MinecraftClient client) {
        var player = client.player;
        if (player == null || client.world == null) { reset(); return; }
        Entity next = client.world.getPlayers().stream().filter(other -> other != player).findFirst().orElse(null);
        if (next == null) { reset(); return; }
        Vec3d received = received(next);
        if (target != next || previous == null) {
            motion = Vec3d.ZERO;
            movedAt = player.age;
        } else if (received.squaredDistanceTo(previous) > 1e-8) {
            Vec3d displacement = received.subtract(previous);
            motion = displacement.lengthSquared() > 4 ? Vec3d.ZERO
                    : displacement.multiply(1.0 / Math.max(1, player.age - movedAt));
            movedAt = player.age;
        } else if (player.age - movedAt > 6) {
            motion = Vec3d.ZERO;
        }
        target = next;
        previous = received;
        if (player.fallDistance <= 2) return;
        Box box = receivedBox().offset(motion.multiply(2 + age(player) + latency(player)));
        Vec3d position = player.getEntityPos(), nextPosition = position.add(player.getVelocity());
        if (player.getVelocity().y < 0) {
            var floor = client.world.raycast(new RaycastContext(position,
                    new Vec3d(position.x, nextPosition.y, position.z), RaycastContext.ShapeType.COLLIDER,
                    RaycastContext.FluidHandling.NONE, player));
            if (floor.getType() != HitResult.Type.MISS) nextPosition = new Vec3d(nextPosition.x, floor.getPos().y, nextPosition.z);
        }
        Vec3d eye = nextPosition.add(0, player.getEyePos().y - player.getY(), 0);
        Vec3d point = new Vec3d(box.getCenter().x, box.minY + box.getLengthY() * .8, box.getCenter().z);
        Vec3d delta = point.subtract(eye);
        player.setYaw((float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90));
        player.setPitch((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalLength())));
    }

    boolean ready(MinecraftClient client) {
        var player = client.player;
        Pose sent = pose;
        if (player == null || target == null || sent == null || sent.player != player
                || !sent.positionKnown || !sent.lookKnown
                || sent.position.squaredDistanceTo(player.getEntityPos()) > 1e-6) { reason = "NO_MATCHING_DISPATCH"; return false; }
        Vec3d eye = sent.position.add(0, player.getEyePos().y - player.getY(), 0);
        Vec3d end = eye.add(player.getRotationVector(sent.pitch, sent.yaw).multiply(Math.min(3, player.getEntityInteractionRange())));
        Box received = receivedBox();
        var hit = received.raycast(eye, end);
        if (hit.isEmpty()) { reason = "RECEIVED_RAY_MISS"; return false; }
        if (received.offset(motion.multiply(1 + age(player) + latency(player))).raycast(eye, end).isEmpty()) {
            reason = "PROJECTED_RAY_MISS"; return false;
        }
        boolean visible = client.world.raycast(new RaycastContext(eye, hit.get(), RaycastContext.ShapeType.COLLIDER,
                RaycastContext.FluidHandling.NONE, player)).getType() == HitResult.Type.MISS;
        reason = visible ? "READY" : "OBSTRUCTED";
        return visible;
    }

    String reason() { return reason; }

    void holdDispatchedLook(ClientPlayerEntity player) {
        Pose sent = pose;
        if (sent == null || sent.player != player) return;
        player.setYaw(sent.yaw);
        player.setPitch(sent.pitch);
    }

    private double latency(ClientPlayerEntity player) {
        var network = MinecraftClient.getInstance().getNetworkHandler();
        var entry = network == null ? null : network.getPlayerListEntry(player.getUuid());
        return entry == null ? 0 : MathHelper.clamp(entry.getLatency(), 0, 200) / 50.0;
    }

    private int age(ClientPlayerEntity player) { return MathHelper.clamp(player.age - movedAt, 0, 3); }
    private static Vec3d received(Entity entity) {
        return entity.getInterpolator() == null ? entity.getEntityPos() : entity.getInterpolator().getLerpedPos();
    }
    private Box receivedBox() { return target.getBoundingBox().offset(received(target).subtract(target.getEntityPos())); }
}
