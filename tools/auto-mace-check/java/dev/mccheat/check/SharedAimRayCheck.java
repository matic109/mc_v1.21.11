package dev.mccheat.check;

import dev.mccheat.SharedAimRay;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

/** Built by Olivia — https://discord.gg/TuYdwURgMH
 * Independent counterexamples for common rays through separated moving hitboxes.
 */
public final class SharedAimRayCheck {
    private static int assertions;
    private SharedAimRayCheck() { }

    public static void main(String[] args) {
        Vec3d eye = new Vec3d(.5, -58, .5);
        Box received = new Box(-.94, -59.95, 1.76, -.46, -58.25, 2.24);
        Box projected = received.offset(-.686, 0, 0);
        require(!received.intersects(projected), "fixture boxes share no volume");
        for (int axis = 0; axis < 3; axis++) {
            for (int sign : new int[]{-1, 1}) {
                Vec3d origin = transform(eye, axis, sign);
                Box first = transform(received, axis, sign), second = transform(projected, axis, sign);
                Vec3d point = SharedAimRay.find(origin, first, second, 3);
                require(point != null, "separated silhouettes share a ray on axis " + axis + " sign " + sign);
                require(first.raycast(origin, point).isPresent(), "ray intersects first strict box");
                require(second.raycast(origin, point).isPresent(), "ray intersects second strict box");
                require(origin.distanceTo(point) <= 3 + 1e-9, "reach is bounded");
                require(SharedAimRay.find(origin, first, second, 1) == null, "short reach rejects the same silhouettes");
            }
        }
        require(SharedAimRay.find(eye, received, received.offset(8, 0, 0), 20) == null, "disjoint silhouettes reject");
        require(SharedAimRay.find(eye, received, received.offset(0, 0, -6), 20) == null, "opposing directions reject");
        require(SharedAimRay.find(eye, received, received, 3) != null, "identical boxes remain supported");
        require(SharedAimRay.find(eye, received, received.offset(.2, 0, 0), 3) != null, "spatial overlap remains supported");
        // Actual zero-RTT silent-strafing-right failure: a replicated displacement
        // across two client ticks projected the target beyond the received ray.
        Vec3d strafeEye = new Vec3d(.5, -56.93414115810663, .5);
        Box strafeReceived = new Box(-.3468163967132568, -59.95, 2.040000009536743,
                .3731835842132568, -58.650000023841855, 2.759999990463257);
        Box strafeProjected = strafeReceived.offset(-.8646240234375, 0, 0);
        double yaw = Math.toRadians(29.099998), pitch = Math.toRadians(41.850006);
        Vec3d failedEnd = strafeEye.add(new Vec3d(-Math.sin(yaw) * Math.cos(pitch),
                -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch)).multiply(3));
        require(strafeReceived.raycast(strafeEye, failedEnd).isEmpty(), "captured zero-RTT look misses received box");
        require(strafeProjected.raycast(strafeEye, failedEnd).isPresent(), "captured zero-RTT look hits projected box");
        Vec3d strafeCommon = SharedAimRay.find(strafeEye, strafeReceived, strafeProjected, 3);
        require(strafeCommon != null, "captured zero-RTT boxes admit a common ray within ordinary reach");
        require(strafeReceived.raycast(strafeEye, strafeCommon).isPresent(), "zero-RTT common ray hits received box");
        require(strafeProjected.raycast(strafeEye, strafeCommon).isPresent(), "zero-RTT common ray hits projected box");
        // Captured Grim latency-strafe, age 6155: this tick's received box has
        // no common silhouette with the future box. The next regular movement
        // actually follows another replication update (age 6156, x=.32666).
        Vec3d nextEye = new Vec3d(.681989918573312, -58.06838878805902, .605064174312152);
        Box staleReceived = new Box(.5156152248382568, -59.95, 1.7599999904632568,
                .9956152439117432, -58.25000004768371, 2.240000009536743);
        Box nextProjected = staleReceived.offset(-1.06734375, 0, 0);
        require(SharedAimRay.find(nextEye, staleReceived, nextProjected, 3) == null,
                "captured delayed look cannot share the stale received silhouette");
        Box anticipatedReceived = staleReceived.offset(-.421875, 0, 0);
        Vec3d nextCommon = SharedAimRay.find(nextEye, anticipatedReceived, nextProjected, 3);
        require(nextCommon != null, "look delivery geometry has a common bounded ray");
        Box actualReceived = staleReceived.offset(.32666015625 - .755615234375, 0, 0);
        Box actualProjected = actualReceived.offset(-.65630126953125, 0, 0);
        require(actualReceived.raycast(nextEye, nextCommon).isPresent(),
                "anticipated look intersects the captured next received box");
        require(actualProjected.raycast(nextEye, nextCommon).isPresent(),
                "anticipated look intersects the captured next projected box");
        require(SharedAimRay.find(eye, received, projected, 0) == null, "zero reach rejects");
        require(SharedAimRay.find(eye, received, projected, -1) == null, "negative reach rejects");
        require(SharedAimRay.find(eye, received, projected, Double.NaN) == null, "NaN reach rejects");
        require(SharedAimRay.find(eye, received, projected, Double.POSITIVE_INFINITY) == null, "infinite reach rejects");
        require(SharedAimRay.find(new Vec3d(Double.NaN, 0, 0), received, projected, 3) == null, "invalid origin rejects");
        require(SharedAimRay.find(eye, new Box(0, 0, 0, 0, 0, 0), projected, 3) == null, "empty box rejects");
        require(SharedAimRay.find(null, received, projected, 3) == null, "missing origin rejects");
        require(SharedAimRay.find(eye, null, projected, 3) == null, "missing first box rejects");
        require(SharedAimRay.find(eye, received, null, 3) == null, "missing second box rejects");
        Box surrounding = new Box(-1, -1, -1, 1, 1, 1);
        require(SharedAimRay.find(Vec3d.ZERO, surrounding, surrounding, 3) != null,
                "origin inside both boxes has an ordinary bounded ray");
        Box nearby = new Box(1.2, -.2, -.2, 1.8, .2, .2);
        Vec3d insideRay = SharedAimRay.find(Vec3d.ZERO, surrounding, nearby, 3);
        require(insideRay != null && nearby.raycast(Vec3d.ZERO, insideRay).isPresent(),
                "origin inside one box still reaches the other box");
        require(SharedAimRay.find(Vec3d.ZERO, nearby, surrounding, 3) != null,
                "inside-origin geometry is symmetric");
        require(SharedAimRay.find(Vec3d.ZERO, surrounding, nearby, 1) == null,
                "inside-origin geometry cannot extend short reach");
        Vec3d capturedEye = new Vec3d(.7101399846457831, -55.72627037764303, .5);
        Box capturedReceived = new Box(-.20801758766174316, -59.95, 1.7599999904632568,
                .27198243141174316, -58.25000004768371, 2.240000009536743);
        require(SharedAimRay.find(capturedEye, capturedReceived, capturedReceived.offset(.672352294921875, 0, 0), 3) == null,
                "captured Grim required attack admits no strict dual ray; a silent window is not functionality");
        System.out.println("PASS: Shared aim ray geometry; " + assertions + " independent assertions");
    }

    private static Vec3d transform(Vec3d point, int axis, int sign) {
        double[] result = new double[3];
        result[axis] = sign * point.z;
        result[(axis + 1) % 3] = point.x;
        result[(axis + 2) % 3] = point.y;
        return new Vec3d(result[0], result[1], result[2]);
    }

    private static Box transform(Box box, int axis, int sign) {
        return new Box(transform(new Vec3d(box.minX, box.minY, box.minZ), axis, sign),
                transform(new Vec3d(box.maxX, box.maxY, box.maxZ), axis, sign));
    }

    private static void require(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
        assertions++;
    }
}
