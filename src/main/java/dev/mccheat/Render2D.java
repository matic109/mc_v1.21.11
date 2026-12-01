package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.Camera;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import dev.mccheat.mixin.GameRendererAccessor;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.joml.Quaternionf;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Projects world positions onto the HUD so ESP-style modules can draw over the world. */
public final class Render2D {
    public record Projected(double x, double y, double depth) { }

    private Render2D() { }

    public static Projected project(MinecraftClient client, Vec3d pos) {
        Camera camera = client.gameRenderer.getCamera();
        if (camera == null || !camera.isReady()) return null;
        Projection projection = projection(client);
        if (projection == null) return null;
        Vec3d cam = camera.getCameraPos();
        Vector3f view = new Vector3f((float) (pos.x - cam.x), (float) (pos.y - cam.y), (float) (pos.z - cam.z));
        view.rotate(new Quaternionf(camera.getRotation()).conjugate());
        double depth = -view.z;
        if (depth <= 0.08) return null;
        return projectView(projection, view);
    }

    /** Anything closer than this counts as "at the camera" and gets clipped to the near plane. */
    private static final double NEAR_PLANE = 0.05;

    private record Projection(double halfWidth, double halfHeight, Matrix4f viewEffect, Matrix4f matrix) { }

    private static Projection projection(MinecraftClient client) {
        double halfHeight = client.getWindow().getScaledHeight() / 2.0;
        double halfWidth = client.getWindow().getScaledWidth() / 2.0;
        if (halfHeight <= 0 || halfWidth <= 0) return null;
        float tickProgress = client.getRenderTickCounter().getTickProgress(false);
        GameRendererAccessor renderer = (GameRendererAccessor) client.gameRenderer;
        MatrixStack effects = new MatrixStack();
        renderer.mccheat$bobView(effects, tickProgress);
        Matrix4f viewEffect = new Matrix4f(effects.peek().getPositionMatrix());
        Matrix4f matrix = renderer.mccheat$getProjectionMatrix(tickProgress);
        return new Projection(halfWidth, halfHeight, viewEffect, matrix);
    }

    private static Projected projectView(Projection projection, Vector3f view) {
        double depth = -view.z;
        Vector4f clip = new Vector4f(view.x, view.y, view.z, 1.0f)
                .mul(projection.viewEffect).mul(projection.matrix);
        if (clip.w <= 0.0f) return null;
        double ndcX = clip.x / clip.w;
        double ndcY = clip.y / clip.w;
        return new Projected(projection.halfWidth * (ndcX + 1.0),
                projection.halfHeight * (1.0 - ndcY), depth);
    }

    /** Projects an entity's interpolated render bounds instead of its last tick position. */
    public static double[] projectEntityBox(MinecraftClient client, Entity entity, float tickProgress, double padding) {
        Vec3d pos = entity.getLerpedPos(tickProgress);
        double half = entity.getWidth() / 2.0;
        Box box = new Box(pos.x - half, pos.y, pos.z - half,
                pos.x + half, pos.y + entity.getHeight(), pos.z + half).expand(padding);
        return projectBox(client, box);
    }

    /**
     * Screen rectangle of a world box. Box edges that cross the near plane are clipped instead of
     * dropped, so a target standing next to or beside the camera still gets a box instead of
     * disappearing as soon as one of its eight corners falls behind the view.
     */
    public static double[] projectBox(MinecraftClient client, Box box) {
        Camera camera = client.gameRenderer.getCamera();
        if (camera == null || !camera.isReady()) return null;
        Projection projection = projection(client);
        if (projection == null) return null;

        Vec3d cam = camera.getCameraPos();
        Quaternionf inverse = new Quaternionf(camera.getRotation()).conjugate();
        Vector3f[] corners = new Vector3f[8];
        for (int i = 0; i < 8; i++) {
            double x = (i & 1) == 0 ? box.minX : box.maxX;
            double y = (i & 2) == 0 ? box.minY : box.maxY;
            double z = (i & 4) == 0 ? box.minZ : box.maxZ;
            corners[i] = new Vector3f((float) (x - cam.x), (float) (y - cam.y), (float) (z - cam.z)).rotate(inverse);
        }

        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        boolean visible = false;
        for (int i = 0; i < 8; i++) {
            for (int axis = 0; axis < 3; axis++) {
                if ((i & (1 << axis)) != 0) continue;
                Vector3f a = new Vector3f(corners[i]);
                Vector3f b = new Vector3f(corners[i | (1 << axis)]);
                double depthA = -a.z;
                double depthB = -b.z;
                if (depthA < NEAR_PLANE && depthB < NEAR_PLANE) continue;
                if (depthA < NEAR_PLANE) a.lerp(b, (float) ((NEAR_PLANE - depthA) / (depthB - depthA)));
                else if (depthB < NEAR_PLANE) b.lerp(a, (float) ((NEAR_PLANE - depthB) / (depthA - depthB)));
                Projected pa = projectView(projection, a);
                Projected pb = projectView(projection, b);
                // A corner can still land behind the projection plane after clipping; drop the edge.
                if (pa == null || pb == null) continue;
                minX = Math.min(minX, Math.min(pa.x(), pb.x()));
                minY = Math.min(minY, Math.min(pa.y(), pb.y()));
                maxX = Math.max(maxX, Math.max(pa.x(), pb.x()));
                maxY = Math.max(maxY, Math.max(pa.y(), pb.y()));
                visible = true;
            }
        }
        if (!visible) return null;
        return new double[] { minX, minY, maxX, maxY };
    }

    /**
     * Draws a straight line as a single rotated quad. Drawing it as a chain of 1px fills
     * (one per pixel of length) meant up to ~1200 quads per line per frame, which is what
     * made Tracers drop the framerate on long lines.
     */
    public static void line(DrawContext ctx, double x1, double y1, double x2, double y2, int color, int thickness) {
        double dx = x2 - x1;
        double dy = y2 - y1;
        double length = Math.sqrt(dx * dx + dy * dy);
        int size = Math.max(1, thickness);
        int half = size / 2;
        if (length < 0.75) {
            ctx.fill((int) Math.round(x1), (int) Math.round(y1),
                    (int) Math.round(x1) + size, (int) Math.round(y1) + size, color);
            return;
        }
        float angle = (float) Math.atan2(dy, dx);
        int len = Math.max(1, (int) Math.round(length));

        ctx.getMatrices().pushMatrix();
        ctx.getMatrices().translate((float) x1, (float) y1);
        ctx.getMatrices().rotate(angle);
        ctx.fill(0, -half, len, size - half, color);
        ctx.getMatrices().popMatrix();
    }

    public static void outline(DrawContext ctx, double[] r, int color, int thickness) {
        int x1 = (int) Math.round(r[0]);
        int y1 = (int) Math.round(r[1]);
        int x2 = (int) Math.round(r[2]);
        int y2 = (int) Math.round(r[3]);
        if (x2 - x1 < 1 || y2 - y1 < 1) return;
        ctx.fill(x1, y1, x2, y1 + thickness, color);
        ctx.fill(x1, y2 - thickness, x2, y2, color);
        ctx.fill(x1, y1, x1 + thickness, y2, color);
        ctx.fill(x2 - thickness, y1, x2, y2, color);
    }

    public static void rect(DrawContext ctx, double[] r, int color) {
        int x1 = (int) Math.round(r[0]);
        int y1 = (int) Math.round(r[1]);
        int x2 = (int) Math.round(r[2]);
        int y2 = (int) Math.round(r[3]);
        ctx.fill(x1, y1, x2, y2, color);
    }

    public static int withAlpha(int rgb, int alpha) {
        return ((alpha & 0xFF) << 24) | (rgb & 0x00FFFFFF);
    }
}
