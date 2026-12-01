package dev.mccheat;

import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;

import java.util.ArrayList;
import java.util.List;

/**
 * Sky &amp; World: an extra visual layer that dresses up the world the way a shader pack would,
 * but built from the same camera-relative translucent quads the rain already uses.
 *
 * <p>It provides the custom night sky (stars, a milky way band and drifting aurora curtains), soft
 * white clouds during the day, warm glowing halos around light emitting blocks, and wind blown
 * leaves drifting through the air around the player.</p>
 */
public final class SkyWorld {
    // --- sky ----------------------------------------------------------------
    private static final double SKY_RADIUS = 90.0;
    private static final int STARS = 340;
    private static final int MILKY_WAY_POINTS = 70;
    private static final int AURORA_SEGMENTS = 36;
    private static final int CLOUD_CLUSTERS = 16;
    private static final int CLOUD_PUFFS = 5;
    private static final int LEAVES = 80;

    // --- light blocks -------------------------------------------------------
    private static final int LIGHT_SCAN_RADIUS = 16;
    private static final int LIGHT_SCAN_UP = 9;
    private static final int LIGHT_SCAN_DOWN = 9;
    private static final int LIGHT_SCAN_BUDGET = 800;
    private static final int MAX_GLOWS = 80;
    private static final int MAX_RENDERED_GLOWS = 48;
    private static final double GLOW_RANGE = 30.0;

    private record Glow(double x, double y, double z, int level, double groundY) { }
    /** A soft shadow patch: under a tree canopy or any overhang, laid on the ground. */
    private record Shade(double x, double y, double z, double radius) { }

    private static volatile List<Glow> glows = List.of();
    private static volatile List<Shade> shades = List.of();
    private static final List<Glow> pending = new ArrayList<>();
    private static BlockPos scanOrigin;
    private static int scanCursor;
    private static long scanTick;

    private static double camX;
    private static double camY;
    private static double camZ;

    private SkyWorld() { }

    private static boolean enabled() {
        return AnticheatTestMod.CONFIG.moduleEnabled("customVisuals")
                && AnticheatTestMod.CONFIG.moduleBoolSetting("customVisuals", "skyWorld", true);
    }

    // --- state --------------------------------------------------------------

    public static void tick(MinecraftClient client) {
        if (client.world == null || client.player == null || !enabled()) {
            reset();
            return;
        }
        scanLights(client);
    }

    private static void reset() {
        glows = List.of();
        pending.clear();
        scanOrigin = null;
        scanCursor = 0;
        scanTick = 0L;
    }

    /**
     * Finds light emitting blocks around the player a slice at a time, so the glow layer never
     * stalls a frame. The result is published as an immutable snapshot for the render thread.
     */
    private static void scanLights(MinecraftClient client) {
        long tick = client.world.getTime();
        BlockPos playerPos = client.player.getBlockPos();
        int side = LIGHT_SCAN_RADIUS * 2 + 1;
        int levels = LIGHT_SCAN_UP + LIGHT_SCAN_DOWN + 1;
        int total = side * side * levels;

        if (scanOrigin == null) {
            if (tick - scanTick < 30) return;
            scanOrigin = playerPos;
            scanCursor = 0;
            scanTick = tick;
            pending.clear();
        } else if (scanOrigin.getSquaredDistance(playerPos) > 64) {
            scanOrigin = playerPos;
            scanCursor = 0;
            pending.clear();
        }

        int processed = Math.min(LIGHT_SCAN_BUDGET, total - scanCursor);
        for (int i = 0; i < processed; i++) {
            int index = scanCursor + i;
            int dx = index % side - LIGHT_SCAN_RADIUS;
            int dz = (index / side) % side - LIGHT_SCAN_RADIUS;
            int dy = index / (side * side) - LIGHT_SCAN_DOWN;
            if (dx * dx + dz * dz > LIGHT_SCAN_RADIUS * LIGHT_SCAN_RADIUS) continue;

            BlockPos pos = new BlockPos(scanOrigin.getX() + dx, scanOrigin.getY() + dy, scanOrigin.getZ() + dz);
            BlockState state = client.world.getBlockState(pos);
            if (!state.getFluidState().isEmpty()) continue;
            int level = state.getLuminance();
            if (level < 7) continue;
            if (pending.size() >= MAX_GLOWS) continue;
            pending.add(new Glow(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, level,
                    groundBelow(client, pos)));
        }

        scanCursor += processed;
        if (scanCursor < total) return;
        scanCursor = 0;
        scanOrigin = null;
        glows = List.copyOf(pending);
        pending.clear();
        buildShades(client);
    }

    /** Top face of the first solid block below a light source, used for its light pool. */
    private static double groundBelow(MinecraftClient client, BlockPos pos) {
        for (int step = 1; step <= 8; step++) {
            BlockPos below = pos.down(step);
            BlockState state = client.world.getBlockState(below);
            if (state.isOpaqueFullCube()) return below.getY() + 1.0;
        }
        return pos.getY();
    }

    /**
     * Soft shade patches wherever something hangs over the ground (tree canopy, roof, overhang),
     * found from the heightmaps so it costs a few dozen lookups instead of scanning blocks.
     */
    private static void buildShades(MinecraftClient client) {
        BlockPos center = client.player.getBlockPos();
        List<Shade> result = new ArrayList<>();
        for (int dx = -22; dx <= 22; dx += 2) {
            for (int dz = -22; dz <= 22; dz += 2) {
                if (dx * dx + dz * dz > 484) continue;
                int x = center.getX() + dx;
                int z = center.getZ() + dz;
                int covered = client.world.getTopY(Heightmap.Type.MOTION_BLOCKING, x, z);
                int open = client.world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, x, z);
                if (covered - open < 2) continue;
                double radius = 1.5 + Math.min(6, covered - open) * 0.12;
                result.add(new Shade(x + 0.5, open + 0.02, z + 0.5, radius));
                if (result.size() >= 260) break;
            }
        }
        shades = List.copyOf(result);
    }

    // --- rendering ----------------------------------------------------------

    public static void render(WorldRenderContext context) {
        if (!enabled()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null || client.player == null) return;
        var consumers = context.consumers();
        if (consumers == null) return;
        var camera = client.gameRenderer.getCamera();
        if (camera == null || !camera.isReady()) return;

        Vec3d cam = camera.getCameraPos();
        camX = cam.x;
        camY = cam.y;
        camZ = cam.z;
        float tickProgress = client.getRenderTickCounter().getTickProgress(false);
        double time = (client.world.getTime() + tickProgress) / 20.0;

        VertexConsumer quads = consumers.getBuffer(RenderLayers.debugFilledBox());
        if (quads == null) return;

        double day = dayFactor(client, tickProgress);
        renderSky(client, quads, cam, time, tickProgress);
        renderHorizonGlow(client, quads, cam, time, tickProgress);
        renderTreeShade(quads, day);
        renderLightPools(quads, day);
        renderEntityShadows(client, quads, cam, day);
        renderGlows(quads, cam, day);
        renderLeaves(client, quads, cam, camera.getYaw(), time);

        if (consumers instanceof VertexConsumerProvider.Immediate immediate) {
            immediate.draw(RenderLayers.debugFilledBox());
        }
    }

    // --- sky ----------------------------------------------------------------

    private static void renderSky(MinecraftClient client, VertexConsumer quads, Vec3d cam,
                                  double time, float tickProgress) {
        var world = client.world;
        float rain = world.getRainGradient(1.0f);
        double day = dayFactor(client, tickProgress);
        double night = 1.0 - day;
        double nightAlpha = night * (1.0 - rain * 0.75);
        if (nightAlpha > 0.03) {
            renderStars(quads, cam, time, nightAlpha);
            renderMilkyWay(quads, cam, nightAlpha);
            renderAurora(quads, cam, time, nightAlpha);
        }
        if (day > 0.15 && rain < 0.5f) {
            renderClouds(quads, cam, time, day * (1.0 - rain));
        }
    }

    /** 0 = full night, 1 = full day, following the sun's own elevation curve. */
    private static double dayFactor(MinecraftClient client, float tickProgress) {
        long tod = Math.floorMod(client.world.getTimeOfDay(), 24000L);
        double t = (tod + tickProgress) / 24000.0;
        double elevation = Math.sin(t * Math.PI * 2.0);
        return Math.max(0.0, Math.min(1.0, elevation * 2.6 + 0.18));
    }

    private static void renderStars(VertexConsumer quads, Vec3d cam, double time, double night) {
        for (int i = 0; i < STARS; i++) {
            double azimuth = hash01(i, 3, 11) * Math.PI * 2.0;
            double height = 0.04 + 0.96 * hash01(i, 7, 5);
            double ring = Math.sqrt(Math.max(0.0, 1.0 - height * height));
            double dirX = Math.cos(azimuth) * ring;
            double dirY = height;
            double dirZ = Math.sin(azimuth) * ring;

            double twinkle = 0.65 + 0.35 * Math.sin(time * (1.2 + hash01(i, 13, 3) * 2.0) + i);
            int alpha = (int) (210.0 * night * twinkle * (0.45 + 0.55 * hash01(i, 17, 7)));
            if (alpha < 6) continue;
            double size = 0.22 + 0.32 * hash01(i, 19, 13);
            billboard(quads, cam.x + dirX * SKY_RADIUS, cam.y + dirY * SKY_RADIUS, cam.z + dirZ * SKY_RADIUS,
                    dirX, dirY, dirZ, size, 0xF2, 0xF6, 0xFF, alpha);
        }
    }

    /** A soft, slightly tilted band of starlight across the sky. */
    private static void renderMilkyWay(VertexConsumer quads, Vec3d cam, double night) {
        // Plane normal of the band, normalised.
        double nx = 0.42, ny = 0.78, nz = 0.46;
        double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
        nx /= length;
        ny /= length;
        nz /= length;
        // Two vectors spanning the plane.
        double ux = nz, uy = 0.0, uz = -nx;
        double uLen = Math.hypot(ux, uz);
        if (uLen < 1.0E-4) {
            ux = 1.0;
            uz = 0.0;
            uLen = 1.0;
        }
        ux /= uLen;
        uz /= uLen;
        double vx = ny * uz - nz * uy;
        double vy = nz * ux - nx * uz;
        double vz = nx * uy - ny * ux;

        for (int i = 0; i < MILKY_WAY_POINTS; i++) {
            double angle = i / (double) MILKY_WAY_POINTS * Math.PI * 2.0;
            double ca = Math.cos(angle);
            double sa = Math.sin(angle);
            double dirX = ux * ca + vx * sa;
            double dirY = uy * ca + vy * sa;
            double dirZ = uz * ca + vz * sa;
            if (dirY < 0.05) continue;

            int alpha = (int) (22.0 * night);
            if (alpha < 3) continue;
            double size = 5.5 + 3.0 * hash01(i, 23, 2);
            billboard(quads, cam.x + dirX * SKY_RADIUS, cam.y + dirY * SKY_RADIUS, cam.z + dirZ * SKY_RADIUS,
                    dirX, dirY, dirZ, size, 0xDC, 0xE6, 0xFF, alpha);
        }
    }

    /** Curtains of green-cyan light hanging low over the horizon. */
    private static void renderAurora(VertexConsumer quads, Vec3d cam, double time, double night) {
        double radius = 78.0;
        double baseY = cam.y + 5.0;
        for (int pass = 0; pass < 2; pass++) {
            double heightScale = pass == 0 ? 1.0 : 1.7;
            int baseAlpha = pass == 0 ? 52 : 22;
            for (int i = 0; i < AURORA_SEGMENTS; i++) {
                double t0 = i / (double) AURORA_SEGMENTS;
                double t1 = (i + 1) / (double) AURORA_SEGMENTS;
                double a0 = Math.toRadians(-78.0 + t0 * 156.0);
                double a1 = Math.toRadians(-78.0 + t1 * 156.0);
                double edge = Math.sin((t0 + 0.5 * (t1 - t0)) * Math.PI);
                double wave = 0.55 + 0.45 * Math.sin(time * 0.8 + i * 0.55 + pass * 1.3);
                double height = (14.0 + 13.0 * wave) * heightScale;
                int alpha = (int) (baseAlpha * edge * edge * night * (0.6 + 0.4 * wave));
                if (alpha < 2) continue;

                double x0 = cam.x + Math.sin(a0) * radius;
                double z0 = cam.z + Math.cos(a0) * radius;
                double x1 = cam.x + Math.sin(a1) * radius;
                double z1 = cam.z + Math.cos(a1) * radius;

                int r = 118;
                int g = (int) (226 + 20 * Math.sin(i * 0.7 + time));
                int b = (int) (196 + 30 * Math.sin(i * 0.4 - time * 0.6));
                if (pass == 1) {
                    r = 168;
                    g = 150;
                    b = 235;
                }
                curtainQuad(quads, x0, baseY, z0, x1, baseY, z1, height, r, g, b, alpha);
            }
        }
    }

    /** One vertical curtain strip: opaque at the horizon and fading out towards the top. */
    private static void curtainQuad(VertexConsumer quads, double x0, double y, double z0,
                                    double x1, double y1, double z1, double height,
                                    int r, int g, int b, int alpha) {
        float fy = (float) (y - camY);
        float fyTop = (float) (y + height - camY);
        float fx0 = (float) (x0 - camX);
        float fz0 = (float) (z0 - camZ);
        float fx1 = (float) (x1 - camX);
        float fz1 = (float) (z1 - camZ);
        quads.vertex(fx0, fy, fz0).color(r, g, b, alpha);
        quads.vertex(fx0, fyTop, fz0).color(r, g, b, 0);
        quads.vertex(fx1, fyTop, fz1).color(r, g, b, 0);
        quads.vertex(fx1, fy, fz1).color(r, g, b, alpha);
    }

    /** Soft, slowly drifting cloud puffs high above the player. */
    private static void renderClouds(VertexConsumer quads, Vec3d cam, double time, double day) {
        for (int i = 0; i < CLOUD_CLUSTERS; i++) {
            double angle = hash01(i, 31, 5) * Math.PI * 2.0;
            double radius = 26.0 + hash01(i, 37, 9) * 58.0;
            double drift = time * (1.1 + hash01(i, 41, 3) * 0.6);
            double cx = cam.x + Math.cos(angle) * radius + drift;
            double cz = cam.z + Math.sin(angle) * radius;
            double cy = cam.y + 46.0 + hash01(i, 43, 7) * 20.0;
            for (int puff = 0; puff < CLOUD_PUFFS; puff++) {
                double offX = (hash01(i, puff * 7 + 1, 11) - 0.5) * 22.0;
                double offZ = (hash01(i, puff * 7 + 2, 13) - 0.5) * 22.0;
                double puffRadius = 7.0 + hash01(i, puff * 7 + 3, 17) * 9.0;
                int alpha = (int) ((11.0 + 7.0 * hash01(i, puff * 7 + 4, 19)) * day);
                if (alpha < 2) continue;
                cloudDisc(quads, cx + offX, cy, cz + offZ, puffRadius, alpha);
            }
        }
    }

    /** A downward facing disc so it is visible from underneath. */
    private static void cloudDisc(VertexConsumer quads, double cx, double y, double cz,
                                  double radius, int alpha) {
        float fy = (float) (y - camY);
        float fcx = (float) (cx - camX);
        float fcz = (float) (cz - camZ);
        float fr = (float) radius;
        for (int segment = 0; segment < 8; segment++) {
            double a0 = segment * (Math.PI * 2.0 / 8.0);
            double a1 = (segment + 1) * (Math.PI * 2.0 / 8.0);
            float x0 = fcx + (float) Math.cos(a0) * fr;
            float z0 = fcz + (float) Math.sin(a0) * fr;
            float x1 = fcx + (float) Math.cos(a1) * fr;
            float z1 = fcz + (float) Math.sin(a1) * fr;
            // Reversed winding so the face points down towards the player.
            quads.vertex(fcx, fy, fcz).color(0xEE, 0xF3, 0xFA, alpha);
            quads.vertex(x0, fy, z0).color(0xEE, 0xF3, 0xFA, alpha);
            quads.vertex(x1, fy, z1).color(0xEE, 0xF3, 0xFA, alpha);
            quads.vertex(fcx, fy, fcz).color(0xEE, 0xF3, 0xFA, alpha);
        }
    }

    // --- bloom, light pools and shadows -------------------------------------

    /** Warm band around the horizon at sunrise and sunset, plus a cold haze at night. */
    private static void renderHorizonGlow(MinecraftClient client, VertexConsumer quads, Vec3d cam,
                                          double time, float tickProgress) {
        long tod = Math.floorMod(client.world.getTimeOfDay(), 24000L);
        double t = tod / 24000.0;
        double sunset = Math.min(1.0,
                Math.max(0.0, 1.0 - Math.abs(t - 0.5) / 0.07)
                        + Math.max(0.0, 1.0 - Math.abs(t) / 0.06)
                        + Math.max(0.0, 1.0 - Math.abs(t - 1.0) / 0.06));
        double night = 1.0 - dayFactor(client, tickProgress);
        if (sunset < 0.02 && night < 0.2) return;

        double radius = 86.0;
        int segments = 40;
        for (int i = 0; i < segments; i++) {
            double a0 = i * (Math.PI * 2.0 / segments);
            double a1 = (i + 1) * (Math.PI * 2.0 / segments);
            double x0 = cam.x + Math.sin(a0) * radius;
            double z0 = cam.z + Math.cos(a0) * radius;
            double x1 = cam.x + Math.sin(a1) * radius;
            double z1 = cam.z + Math.cos(a1) * radius;
            if (sunset > 0.02) {
                curtainQuad(quads, x0, cam.y + 0.5, z0, x1, cam.y + 0.5, z1, 13.0,
                        0xFF, 0x9A, 0x5C, (int) (46.0 * sunset));
            }
            if (night > 0.2) {
                curtainQuad(quads, x0, cam.y + 0.5, z0, x1, cam.y + 0.5, z1, 7.0,
                        0x6C, 0x8C, 0xC8, (int) (16.0 * night));
            }
        }
    }

    /** Soft shade under canopies, roofs and overhangs. */
    private static void renderTreeShade(VertexConsumer quads, double day) {
        int alpha = (int) (34.0 * (0.35 + 0.65 * day));
        for (Shade shade : shades) {
            disc(quads, shade.x(), shade.y(), shade.z(), shade.radius(), 0x0C, 0x14, 0x0E, alpha, true);
        }
    }

    /** Warm pools of light on the ground beneath lamps, torches and other light blocks. */
    private static void renderLightPools(VertexConsumer quads, double day) {
        for (Glow glow : glows) {
            double strength = Math.min(1.0, glow.level() / 15.0) * (0.55 + 0.45 * (1.0 - day));
            int alpha = (int) (32.0 * strength);
            if (alpha < 2) continue;
            double radius = 0.8 + glow.level() * 0.09;
            disc(quads, glow.x(), glow.groundY() + 0.02, glow.z(), radius, 0xFF, 0xB4, 0x62, alpha, true);
        }
    }

    /** Contact shadows under living entities while the sun is up. */
    private static void renderEntityShadows(MinecraftClient client, VertexConsumer quads, Vec3d cam, double day) {
        if (day < 0.15) return;
        int alpha = (int) (46.0 * day);
        for (Entity entity : client.world.getEntities()) {
            if (!(entity instanceof LivingEntity living) || !living.isOnGround()) continue;
            double dx = living.getX() - cam.x;
            double dz = living.getZ() - cam.z;
            if (dx * dx + dz * dz > 1600.0) continue;
            double radius = Math.max(0.35, living.getWidth() * 1.05);
            disc(quads, living.getX(), living.getY() + 0.02, living.getZ(), radius,
                    0x0A, 0x11, 0x1A, alpha, true);
        }
    }

    private static void disc(VertexConsumer quads, double cx, double y, double cz, double radius,
                             int r, int g, int b, int alpha, boolean up) {
        if (alpha < 1) return;
        float fy = (float) (y - camY);
        float fcx = (float) (cx - camX);
        float fcz = (float) (cz - camZ);
        float fr = (float) radius;
        for (int segment = 0; segment < 10; segment++) {
            double a0 = segment * (Math.PI * 2.0 / 10.0);
            double a1 = (segment + 1) * (Math.PI * 2.0 / 10.0);
            float x0 = fcx + (float) Math.cos(a0) * fr;
            float z0 = fcz + (float) Math.sin(a0) * fr;
            float x1 = fcx + (float) Math.cos(a1) * fr;
            float z1 = fcz + (float) Math.sin(a1) * fr;
            quads.vertex(fcx, fy, fcz).color(r, g, b, alpha);
            if (up) {
                quads.vertex(x1, fy, z1).color(r, g, b, alpha);
                quads.vertex(x0, fy, z0).color(r, g, b, alpha);
            } else {
                quads.vertex(x0, fy, z0).color(r, g, b, alpha);
                quads.vertex(x1, fy, z1).color(r, g, b, alpha);
            }
            quads.vertex(fcx, fy, fcz).color(r, g, b, alpha);
        }
    }

    // --- glowing light blocks ----------------------------------------------

    private static void renderGlows(VertexConsumer quads, Vec3d cam, double day) {
        int rendered = 0;
        for (Glow glow : glows) {
            if (rendered >= MAX_RENDERED_GLOWS) return;
            double dx = glow.x() - cam.x;
            double dy = glow.y() - cam.y;
            double dz = glow.z() - cam.z;
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (distance > GLOW_RANGE || distance < 0.2) continue;
            rendered++;
            double strength = Math.min(1.0, (glow.level() / 15.0)) * (1.0 - distance / (GLOW_RANGE + 2.0))
                    * (0.7 + 0.3 * (1.0 - day));
            if (strength <= 0.02) continue;
            glowHalo(quads, glow.x(), glow.y(), glow.z(), dx / distance, dy / distance, dz / distance, strength);
        }
    }

    /** Concentric soft rings facing the camera: a warm halo around a light source. */
    private static void glowHalo(VertexConsumer quads, double x, double y, double z,
                                 double dirX, double dirY, double dirZ, double strength) {
        // Camera facing basis whose quad normal points back at the camera.
        double rx = -dirZ;
        double rz = dirX;
        double rLen = Math.hypot(rx, rz);
        if (rLen < 1.0E-4) {
            rx = 1.0;
            rz = 0.0;
            rLen = 1.0;
        }
        rx /= rLen;
        rz /= rLen;
        double ux = dirY * rz - dirZ * 0.0;
        double uy = dirZ * rx - dirX * rz;
        double uz = dirX * 0.0 - dirY * rx;
        double uLen = Math.sqrt(ux * ux + uy * uy + uz * uz);
        if (uLen < 1.0E-4) {
            ux = 0.0;
            uy = 1.0;
            uz = 0.0;
        } else {
            ux /= uLen;
            uy /= uLen;
            uz /= uLen;
        }

        float fcx = (float) (x - camX);
        float fcy = (float) (y - camY);
        float fcz = (float) (z - camZ);
        for (int ring = 0; ring < 3; ring++) {
            double inner = 0.14 + ring * 0.42;
            double outer = inner + 0.42 + ring * 0.22;
            int alpha = (int) ((58.0 - ring * 17.0) * strength);
            if (alpha < 2) continue;
            int a = Math.max(0, Math.min(255, alpha));
            for (int segment = 0; segment < 8; segment++) {
                double a0 = segment * (Math.PI * 2.0 / 8.0);
                double a1 = (segment + 1) * (Math.PI * 2.0 / 8.0);
                float ix0 = (float) (fcx + (rx * Math.cos(a0) + ux * Math.sin(a0)) * inner);
                float iy0 = (float) (fcy + (uy * Math.sin(a0)) * inner);
                float iz0 = (float) (fcz + (rz * Math.cos(a0) + uz * Math.sin(a0)) * inner);
                float ix1 = (float) (fcx + (rx * Math.cos(a1) + ux * Math.sin(a1)) * inner);
                float iy1 = (float) (fcy + (uy * Math.sin(a1)) * inner);
                float iz1 = (float) (fcz + (rz * Math.cos(a1) + uz * Math.sin(a1)) * inner);
                float ox0 = (float) (fcx + (rx * Math.cos(a0) + ux * Math.sin(a0)) * outer);
                float oy0 = (float) (fcy + (uy * Math.sin(a0)) * outer);
                float oz0 = (float) (fcz + (rz * Math.cos(a0) + uz * Math.sin(a0)) * outer);
                float ox1 = (float) (fcx + (rx * Math.cos(a1) + ux * Math.sin(a1)) * outer);
                float oy1 = (float) (fcy + (uy * Math.sin(a1)) * outer);
                float oz1 = (float) (fcz + (rz * Math.cos(a1) + uz * Math.sin(a1)) * outer);

                // Wound so the face points back at the camera; the halo fades to nothing outwards.
                quads.vertex(ix0, iy0, iz0).color(0xFF, 0xC7, 0x7A, a);
                quads.vertex(ix1, iy1, iz1).color(0xFF, 0xC7, 0x7A, a);
                quads.vertex(ox1, oy1, oz1).color(0xFF, 0xC7, 0x7A, 0);
                quads.vertex(ox0, oy0, oz0).color(0xFF, 0xC7, 0x7A, 0);
            }
        }
    }

    // --- wind blown leaves --------------------------------------------------

    private static void renderLeaves(MinecraftClient client, VertexConsumer quads, Vec3d cam,
                                     float cameraYaw, double time) {
        double yaw = Math.toRadians(cameraYaw);
        double rightX = Math.cos(yaw);
        double rightZ = Math.sin(yaw);
        double windX = 0.55;
        double windZ = 0.22;
        double span = 26.0;
        Vec3d player = client.player.getLerpedPos(client.getRenderTickCounter().getTickProgress(false));

        for (int i = 0; i < LEAVES; i++) {
            double seedX = hash01(i, 2, 3) * span;
            double seedZ = hash01(i, 5, 7) * span;
            double drift = time * (1.3 + hash01(i, 11, 13) * 0.9);
            double x = player.x + Math.floorMod((long) (seedX + drift * windX * 4.0), (long) span) - span / 2.0;
            double z = player.z + Math.floorMod((long) (seedZ + drift * windZ * 4.0), (long) span) - span / 2.0;
            double bob = Math.sin(time * (1.6 + hash01(i, 17, 5) * 1.4) + i * 0.9);
            double y = player.y + 0.15 + bob * 1.4 + hash01(i, 19, 9) * 0.6;
            // Nothing close to the eye: a leaf a few centimetres from the camera would fill the
            // screen with a green square, which is exactly what used to happen.
            double nearX = x - cam.x;
            double nearZ = z - cam.z;
            double nearDistance = Math.hypot(nearX, nearZ);
            if (nearDistance < 3.2) continue;
            double visibility = Math.min(1.0, (nearDistance - 3.2) / 2.5);
            double size = 0.055 + hash01(i, 23, 3) * 0.06;
            int alpha = (int) ((85.0 + 55.0 * hash01(i, 29, 7)) * visibility);
            int green = 104 + (int) (hash01(i, 31, 11) * 50);

            float fx = (float) (x - camX);
            float fy = (float) (y - camY);
            float fz = (float) (z - camZ);
            float hx = (float) (rightX * size);
            float hz = (float) (rightZ * size);
            float hy = (float) size;
            quads.vertex(fx - hx, fy - hy, fz - hz).color(0x6E, green, 0x4A, alpha);
            quads.vertex(fx - hx, fy + hy, fz - hz).color(0x8A, green + 20, 0x5C, alpha);
            quads.vertex(fx + hx, fy + hy, fz + hz).color(0x8A, green + 20, 0x5C, alpha);
            quads.vertex(fx + hx, fy - hy, fz + hz).color(0x6E, green, 0x4A, alpha);
        }
    }

    // --- helpers ------------------------------------------------------------

    /** Camera facing square of half-size {@code half} with its normal pointing at the camera. */
    private static void billboard(VertexConsumer quads, double x, double y, double z,
                                  double dirX, double dirY, double dirZ, double half,
                                  int r, int g, int b, int a) {
        double rx = -dirZ;
        double rz = dirX;
        double rLen = Math.hypot(rx, rz);
        if (rLen < 1.0E-4) {
            rx = 1.0;
            rz = 0.0;
            rLen = 1.0;
        }
        rx /= rLen;
        rz /= rLen;
        double ux = dirY * rz;
        double uy = dirZ * rx - dirX * rz;
        double uz = -dirY * rx;
        double uLen = Math.sqrt(ux * ux + uy * uy + uz * uz);
        if (uLen < 1.0E-4) {
            ux = 0.0;
            uy = 1.0;
            uz = 0.0;
        } else {
            ux /= uLen;
            uy /= uLen;
            uz /= uLen;
        }

        float fx = (float) (x - camX);
        float fy = (float) (y - camY);
        float fz = (float) (z - camZ);
        float h = (float) half;
        float rxh = (float) (rx * h);
        float rzh = (float) (rz * h);
        float uxh = (float) (ux * h);
        float uyh = (float) (uy * h);
        float uzh = (float) (uz * h);
        // Order chosen so the face normal points back at the camera.
        quads.vertex(fx - rxh - uxh, fy - uyh, fz - rzh - uzh).color(r, g, b, a);
        quads.vertex(fx - rxh + uxh, fy + uyh, fz - rzh + uzh).color(r, g, b, a);
        quads.vertex(fx + rxh + uxh, fy + uyh, fz + rzh + uzh).color(r, g, b, a);
        quads.vertex(fx + rxh - uxh, fy - uyh, fz + rzh - uzh).color(r, g, b, a);
    }

    private static double hash01(int x, int z, int salt) {
        int h = x * 374761393 + z * 668265263 + salt * 1442695041;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0x7FFFFFFF) / (double) 0x7FFFFFFF;
    }
}
