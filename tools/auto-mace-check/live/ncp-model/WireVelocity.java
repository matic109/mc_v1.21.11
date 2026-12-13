package fr.neatmonster.nocheatplus.checks.moving.velocity;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;

/** Local 1.21.11 candidate: use the server's actual wire codec, with no movement exemptions. */
public final class WireVelocity {
    private WireVelocity() { }

    public static double[] decode(double x, double y, double z) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeLpVec3(new Vec3(x, y, z));
            Vec3 decoded = buffer.readLpVec3();
            return new double[]{decoded.x, decoded.y, decoded.z};
        } finally {
            buffer.release();
        }
    }

    public static double hiddenAirStep(double velocity) {
        return (velocity - .08) * (double) .98f;
    }
}
