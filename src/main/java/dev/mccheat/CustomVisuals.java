package dev.mccheat;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;

import java.util.ArrayList;
import java.util.List;

/**
 * Custom Visuals: one Rain feature that covers the finer white rain, the puddles that form on
 * exposed surfaces, the ripples the rain makes in them, and the player's reflection in the water.
 * Everything is driven by the module's master toggle plus its single Rain toggle, and every effect
 * is drawn from the buffered world render pass with a fixed budget so the frame cost stays flat.
 */
public final class CustomVisuals {
    // --- tuning -------------------------------------------------------------
    private static final int SCAN_RADIUS = 40;
    /** Columns examined per tick; a full sweep of the area takes a handful of ticks. */
    private static final int SCAN_BUDGET = 700;
    private static final int MAX_PUDDLES = 6000;
    private static final int RAIN_STREAKS = 420;
    private static final int MAX_RIPPLES = 30;
    private static final double RENDER_RANGE = 60.0;
    private static final int RIPPLE_SEGMENTS = 10;
    private static final float FADE_IN = 0.012f;
    private static final float FADE_OUT = 0.0028f;
    /** Water is fully wet inside this radius and disappears smoothly over {@link #FADE_WIDTH}. */
    private static final double FADE_START = 30.0;
    private static final double FADE_WIDTH = 5.0;
    /** Ticks a footstep or landing splash keeps rippling. */
    private static final int SPLASH_LIFETIME = 30;

    /**
     * The water is one sheet rather than tiles: every cell shares its corner vertices with its
     * neighbours and takes its shade from smooth world-space functions, so no border is visible
     * inside a puddle.
     */
    private static final int WATER_R = 0x9C;
    private static final int WATER_G = 0xD4;
    private static final int WATER_B = 0xE2;
    /** Sky tint the surface picks up at grazing angles, which is what makes it read as water. */
    private static final int SKY_R = 0xF4;
    private static final int SKY_G = 0xFC;
    private static final int SKY_B = 0xFF;
    /**
     * Crystal-clear water: pale, almost white cyan that still lets the ground read through it,
     * with the wave highlights doing the work of making the surface obvious.
     */
    private static final double WATER_ALPHA = 170.0;
    /** Height of the water plane above the puddle block's top face, so the water sits deeper. */
    private static final double WATER_HEIGHT = 1.03;

    private record Cell(int x, int y, int z) { }

    /** A ripple event caused by the player walking or landing on water. */
    private record Splash(double x, double y, double z, long tick, float size) { }

    // Written by the client tick, read by the separate render thread: only ever replaced with
    // immutable snapshots (never mutated in place) and published through volatile fields.
    /** Current wetness of the world, 0 = dry, 1 = full rain. */
    private static volatile float wetness;
    private static volatile List<Cell> puddles = List.of();
    private static volatile LongSet puddleCells = new LongOpenHashSet();
    private static volatile List<Splash> splashes = List.of();

    // Incremental scan state.
    private static final LongSet sweep = new LongOpenHashSet();
    private static BlockPos sweepOrigin;
    private static int sweepCursor;
    private static long lastTick;
    private static long lastSweepTick;
    private static BlockPos lastSweepOrigin;

    // Player reaction state.
    private static boolean wasOnGround;
    private static double lastSplashX;
    private static double lastSplashZ;

    // The world renderer buffers vertices relative to the camera, so every coordinate handed to
    // the buffers is offset by the camera position first (absolute coordinates end up misplaced).
    private static double camX;
    private static double camY;
    private static double camZ;
    /** Wake left behind a moving player, used to animate the surface around their feet. */
    private static double wakeX;
    private static double wakeZ;
    private static double wakeStrength;

    private CustomVisuals() { }

    // --- state --------------------------------------------------------------

    private static boolean active() {
        ModConfig config = AnticheatTestMod.CONFIG;
        return config.moduleEnabled("customVisuals") && config.moduleBoolSetting("customVisuals", "rain", true);
    }

    public static void tick(MinecraftClient client) {
        if (client.world == null || client.player == null) {
            reset();
            return;
        }
        if (!active()) {
            reset();
            return;
        }

        long tick = client.world.getTime();
        if (tick == lastTick) return;
        lastTick = tick;

        boolean raining = client.world.isRaining() && client.world.getRainGradient(1.0f) > 0.05f;
        if (raining) {
            wetness = Math.min(1.0f, wetness + FADE_IN * Math.max(0.35f, client.world.getRainGradient(1.0f)));
            scan(client);
        } else {
            // Puddles stay behind for a while and dry up slowly once the weather clears.
            wetness = Math.max(0.0f, wetness - FADE_OUT);
            if (wetness <= 0.001f) {
                puddles = List.of();
                puddleCells = new LongOpenHashSet();
                sweep.clear();
                sweepOrigin = null;
                sweepCursor = 0;
            }
        }
        updateSplashes(client);
    }

    private static void reset() {
        wetness = 0.0f;
        puddles = List.of();
        puddleCells = new LongOpenHashSet();
        splashes = List.of();
        sweep.clear();
        sweepOrigin = null;
        sweepCursor = 0;
        lastTick = 0L;
        lastSweepTick = 0L;
        lastSweepOrigin = null;
        wasOnGround = false;
        lastSplashX = 0.0;
        lastSplashZ = 0.0;
    }

    // --- puddle placement ---------------------------------------------------

    /**
     * Walks the local area a slice at a time and keeps every exposed flat surface where rain
     * actually lands. Coverage is therefore uniform and stable: the same blocks are wet on every
     * sweep, and the noise field only decides how deep the water looks, not whether it exists.
     */
    private static void scan(MinecraftClient client) {
        BlockPos playerPos = client.player.getBlockPos();
        if (sweepOrigin == null) {
            // Only re-walk the area when the puddles are missing, the player has moved on, or the
            // set has aged; otherwise a finished sweep costs nothing at all until it matters.
            long tick = client.world.getTime();
            boolean stale = lastSweepOrigin == null
                    || lastSweepOrigin.getSquaredDistance(playerPos) > 9
                    || tick - lastSweepTick >= 40
                    || (puddles.isEmpty() && tick - lastSweepTick >= 20);
            if (!stale) return;
            sweep.clear();
            sweepOrigin = playerPos;
            sweepCursor = 0;
            lastSweepTick = tick;
            lastSweepOrigin = playerPos;
        } else if (sweepOrigin.getSquaredDistance(playerPos) > 16) {
            // The player left the area mid-sweep: start over around the new position.
            sweep.clear();
            sweepOrigin = playerPos;
            sweepCursor = 0;
            lastSweepTick = client.world.getTime();
            lastSweepOrigin = playerPos;
        }

        int side = SCAN_RADIUS * 2 + 1;
        int total = side * side;
        int processed = Math.min(SCAN_BUDGET, total - sweepCursor);

        for (int i = 0; i < processed; i++) {
            int index = sweepCursor + i;
            int dx = index % side - SCAN_RADIUS;
            int dz = index / side - SCAN_RADIUS;
            if (dx * dx + dz * dz > SCAN_RADIUS * SCAN_RADIUS) continue;

            int x = sweepOrigin.getX() + dx;
            int z = sweepOrigin.getZ() + dz;
            // Start at the column's own surface instead of the player's height, so slopes, pits
            // and hills get wet too instead of only the ground level around the player.
            int topY = client.world.getTopY(Heightmap.Type.MOTION_BLOCKING, x, z);
            for (int dy = 1; dy <= 6; dy++) {
                BlockPos pos = new BlockPos(x, topY - dy, z);
                BlockState state = client.world.getBlockState(pos);
                if (!state.getFluidState().isEmpty()) break;
                if (!state.isOpaqueFullCube()) {
                    // Plants, slabs, fences, panes, glass and other see-through shapes are not the
                    // ground, so keep looking below them for the block the rain actually hits.
                    if (state.isAir()) break;
                    continue;
                }
                if (!rainReaches(client, pos.up())) break;
                sweep.add(pos.asLong());
                break;
            }
        }

        sweepCursor += processed;
        if (sweepCursor < total) return;

        sweepCursor = 0;
        sweepOrigin = null;
        rebuildPuddles();
    }

    /** Publishes the freshly found cells as one immutable snapshot for the render thread. */
    private static void rebuildPuddles() {
        List<Cell> cells = new ArrayList<>(Math.min(sweep.size(), MAX_PUDDLES));
        LongSet keys = new LongOpenHashSet(Math.max(16, sweep.size()));
        var iterator = sweep.iterator();
        while (iterator.hasNext() && cells.size() < MAX_PUDDLES) {
            long key = iterator.nextLong();
            BlockPos pos = BlockPos.fromLong(key);
            cells.add(new Cell(pos.getX(), pos.getY(), pos.getZ()));
            keys.add(key);
        }
        sweep.clear();
        puddleCells = keys;
        puddles = List.copyOf(cells);
    }

    // --- player interaction -------------------------------------------------

    /** Footstep ripples while walking on water and a larger splash on landing. */
    private static void updateSplashes(MinecraftClient client) {
        long tick = client.world.getTime();
        List<Splash> kept = new ArrayList<>(splashes.size() + 2);
        for (Splash splash : splashes) {
            if (tick - splash.tick() <= SPLASH_LIFETIME) kept.add(splash);
        }

        PlayerEntity player = client.player;
        BlockPos feet = player.getBlockPos();
        boolean overWater = puddleCells.contains(BlockPos.asLong(feet.getX(), feet.getY() - 1, feet.getZ()));
        boolean onGround = player.isOnGround();

        if (overWater) {
            if (onGround && !wasOnGround) {
                kept.add(new Splash(player.getX(), feet.getY() + 0.05, player.getZ(), tick, 1.9f));
                lastSplashX = player.getX();
                lastSplashZ = player.getZ();
            } else if (onGround) {
                double dx = player.getX() - lastSplashX;
                double dz = player.getZ() - lastSplashZ;
                if (dx * dx + dz * dz > 0.64) {
                    kept.add(new Splash(player.getX(), feet.getY() + 0.05, player.getZ(), tick, 0.8f));
                    lastSplashX = player.getX();
                    lastSplashZ = player.getZ();
                }
            }
        }
        wasOnGround = onGround;

        if (kept.size() > 24) kept = new ArrayList<>(kept.subList(kept.size() - 24, kept.size()));
        splashes = List.copyOf(kept);
    }

    // --- rendering ----------------------------------------------------------

    public static void render(WorldRenderContext context) {
        if (!active() || wetness <= 0.02f) return;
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

        Vec3d playerPos = client.player.getLerpedPos(tickProgress);
        Vec3d velocity = client.player.getVelocity();
        wakeX = playerPos.x;
        wakeZ = playerPos.z;
        wakeStrength = Math.min(1.0, Math.hypot(velocity.x, velocity.z) * 4.0);

        // Everything is emitted through one buffer layer: a VertexConsumerProvider.Immediate
        // closes the previous builder when another layer is requested, so a single layer keeps
        // the water, reflections, ripples and rain together and guarantees they are drawn.
        VertexConsumer quads = consumers.getBuffer(RenderLayers.debugFilledBox());
        if (quads == null) return;
        renderPuddles(quads, cam, time);
        renderRipples(quads, cam, time);
        renderSplashes(quads, time);
        renderRain(client, quads, cam, playerPos, time);

        // The world renderer does not submit this debug layer on its own; without an explicit
        // flush the water and rain stay in the buffer and never reach the screen.
        if (consumers instanceof VertexConsumerProvider.Immediate immediate) {
            immediate.draw(RenderLayers.debugFilledBox());
        }
    }

    /**
     * Thin white rain, drawn as camera-facing slivers instead of GL lines so the width is real
     * and the streaks stay fine at every distance. The top of each sliver is transparent, which
     * makes the falling end fade out instead of stopping abruptly.
     */
    private static void renderRain(MinecraftClient client, VertexConsumer quads, Vec3d cam,
                                   Vec3d playerPos, double time) {
        BlockPos camPos = BlockPos.ofFloored(cam.x, cam.y, cam.z);
        if (!rainAt(client, camPos)) return;

        double fx = playerPos.x - cam.x;
        double fz = playerPos.z - cam.z;
        double forward = Math.hypot(fx, fz);
        if (forward < 0.01) {
            fx = 0.0;
            fz = -1.0;
        } else {
            fx /= forward;
            fz /= forward;
        }
        // Screen-right on the ground plane, so every streak faces the camera.
        double rightX = -fz;
        double rightZ = fx;

        for (int i = 0; i < RAIN_STREAKS; i++) {
            double a = hash01(i, 17, 3);
            double b = hash01(i, 41, 7);
            double c = hash01(i, 73, 11);
            double angle = a * Math.PI * 2.0;
            // Spread the streaks over a much wider area so the rain reaches as far as the puddles do.
            double radius = 0.9 + b * 26.0;
            double height = 18.0;
            double x = cam.x + Math.cos(angle) * radius;
            double z = cam.z + Math.sin(angle) * radius;
            double fall = (time * (11.0 + c * 7.0) + a * 57.0) % height;
            double y = cam.y + height - 3.0 - fall;
            double fade = 1.0 - Math.min(1.0, radius / 27.0) * 0.45;
            int alpha = (int) (88.0 * wetness * fade);
            if (alpha <= 4) continue;
            // Widen slightly with distance so a far streak stays a couple of pixels instead of
            // collapsing into nothing, while the near rain keeps its thin look.
            rainStreak(quads, x, y, z, rightX, rightZ, 0.0075 + radius * 0.0009,
                    0.55 + c * 0.45, alpha);
        }
    }

    private static void rainStreak(VertexConsumer quads, double x, double y, double z,
                                   double rightX, double rightZ, double halfWidth,
                                   double length, int alpha) {
        double windX = 0.045;
        double windZ = 0.022;
        float bottomY = (float) (y - camY);
        float topY = (float) (y + length - camY);
        int topAlpha = alpha / 14;

        float bx1 = (float) (x - rightX * halfWidth - camX);
        float bz1 = (float) (z - rightZ * halfWidth - camZ);
        float bx2 = (float) (x + rightX * halfWidth - camX);
        float bz2 = (float) (z + rightZ * halfWidth - camZ);
        float tx1 = (float) (x + windX - rightX * halfWidth - camX);
        float tz1 = (float) (z + windZ - rightZ * halfWidth - camZ);
        float tx2 = (float) (x + windX + rightX * halfWidth - camX);
        float tz2 = (float) (z + windZ + rightZ * halfWidth - camZ);

        quads.vertex(bx1, bottomY, bz1).color(0xF2, 0xF7, 0xFC, alpha);
        quads.vertex(bx2, bottomY, bz2).color(0xF2, 0xF7, 0xFC, alpha);
        quads.vertex(tx2, topY, tz2).color(0xF2, 0xF7, 0xFC, topAlpha);
        quads.vertex(tx1, topY, tz1).color(0xF2, 0xF7, 0xFC, topAlpha);
    }

    private static void renderPuddles(VertexConsumer quads, Vec3d cam, double time) {
        LongSet cells = puddleCells;
        double baseAlpha = WATER_ALPHA * wetness;
        for (Cell cell : puddles) {
            double centerX = cell.x() + 0.5;
            double centerZ = cell.z() + 0.5;
            if (Math.hypot(centerX - cam.x, centerZ - cam.z) > RENDER_RANGE) continue;
            waterCell(quads, cells, cell, cell.y() + WATER_HEIGHT, baseAlpha, time);
        }
    }

    /**
     * One cell of the sheet. Its four corner alphas come from the puddle's own coverage, and
     * neighbouring cells see the same values at the shared corners, so the cells join into a
     * single surface with a soft shoreline and no seams.
     */
    private static void waterCell(VertexConsumer quads, LongSet cells, Cell cell,
                                  double surface, double baseAlpha, double time) {
        double x0 = cell.x();
        double x1 = x0 + 1.0;
        double z0 = cell.z();
        double z1 = z0 + 1.0;
        int a00 = waterAlpha(cells, cell.y(), x0, z0, baseAlpha);
        int a01 = waterAlpha(cells, cell.y(), x0, z1, baseAlpha);
        int a11 = waterAlpha(cells, cell.y(), x1, z1, baseAlpha);
        int a10 = waterAlpha(cells, cell.y(), x1, z0, baseAlpha);
        if (a00 + a01 + a10 + a11 <= 0) return;

        float y = (float) (surface - camY);
        float fx0 = (float) (x0 - camX);
        float fx1 = (float) (x1 - camX);
        float fz0 = (float) (z0 - camZ);
        float fz1 = (float) (z1 - camZ);
        quads.vertex(fx0, y, fz0).color(waterArgb(x0, surface, z0, a00, time));
        quads.vertex(fx0, y, fz1).color(waterArgb(x0, surface, z1, a01, time));
        quads.vertex(fx1, y, fz1).color(waterArgb(x1, surface, z1, a11, time));
        quads.vertex(fx1, y, fz0).color(waterArgb(x1, surface, z0, a10, time));
    }

    /**
     * Water shade at one corner: dark cold water, a sky tint that grows towards grazing angles
     * (Fresnel), two crossing wave trains, drifting cloud light, and a wake around a moving
     * player so the surface visibly reacts to walking.
     */
    private static int waterArgb(double vx, double surface, double vz, int alpha, double time) {
        double dx = vx - camX;
        double dy = surface - camY;
        double dz = vz - camZ;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double facing = Math.abs(dy) / Math.max(1.0E-4, length);
        double glancing = 1.0 - facing;
        double fresnel = glancing * glancing * 0.70;

        // Two crossing wave trains plus a finer ripple on top: small waves that shimmer across
        // the whole sheet, which is what makes it read as clear water rather than a flat tint.
        double waveA = Math.sin(vx * 2.30 + vz * 0.95 + time * 2.1);
        double waveB = Math.sin(vx * -1.15 + vz * 2.55 - time * 1.7);
        double fine = Math.sin((vx + vz) * 4.60 + time * 3.2);
        double glint = 0.16 * (0.5 + 0.5 * waveA) * (0.5 + 0.5 * waveB) + 0.05 * fine;

        // Wake: ripples spreading out from the player's feet and travelling with them, so the
        // surface visibly reacts to walking, running and landing instead of staying still.
        double wake = 0.0;
        if (wakeStrength > 0.0) {
            double wakeDist = Math.hypot(vx - wakeX, vz - wakeZ);
            if (wakeDist < 9.0) {
                double falloff = 1.0 / (1.0 + wakeDist * wakeDist * 0.35);
                wake = 0.22 * wakeStrength * falloff * Math.sin(wakeDist * 4.6 - time * 10.0);
            }
        }

        double mix = Math.max(0.0, Math.min(0.97, 0.22 + fresnel + glint + wake));
        int r = (int) (WATER_R + (SKY_R - WATER_R) * mix);
        int g = (int) (WATER_G + (SKY_G - WATER_G) * mix);
        int b = (int) (WATER_B + (SKY_B - WATER_B) * mix);
        return (alpha << 24) | (r << 16) | (g << 8) | b;
    }

    private static int waterAlpha(LongSet cells, int cellY, double vx, double vz, double baseAlpha) {
        int bx = (int) Math.floor(vx);
        int bz = (int) Math.floor(vz);
        int around = 0;
        if (cells.contains(BlockPos.asLong(bx - 1, cellY, bz - 1))) around++;
        if (cells.contains(BlockPos.asLong(bx, cellY, bz - 1))) around++;
        if (cells.contains(BlockPos.asLong(bx - 1, cellY, bz))) around++;
        if (cells.contains(BlockPos.asLong(bx, cellY, bz))) around++;

        // Fully surrounded corners are opaque; corners on the shoreline fade towards the ground.
        double shoreline = switch (around) {
            case 4 -> 1.0;
            case 3 -> 0.90;
            case 2 -> 0.74;
            default -> 0.50;
        };
        // Fade relative to the camera so the edge never jumps when the puddle set is rebuilt.
        double edgeFade = Math.max(0.0, Math.min(1.0,
                (FADE_START + FADE_WIDTH - Math.hypot(vx - camX, vz - camZ)) / FADE_WIDTH));
        return (int) Math.min(255.0, baseAlpha * shoreline * edgeFade);
    }

    /** Rain rings, drawn after the reflection so the water surface never paints over them. */
    private static void renderRipples(VertexConsumer quads, Vec3d cam, double time) {
        int ripples = 0;
        for (Cell cell : puddles) {
            if (ripples >= MAX_RIPPLES) return;
            double cx = cell.x() + 0.5;
            double cz = cell.z() + 0.5;
            if (Math.hypot(cx - cam.x, cz - cam.z) > 24.0) continue;
            ripples++;
            double jitterX = (hash01(cell.x(), cell.z(), 13) - 0.5) * 0.42;
            double jitterZ = (hash01(cell.x(), cell.z(), 21) - 0.5) * 0.42;
            drawRipple(quads, cx + jitterX, cell.y() + WATER_HEIGHT + 0.006, cz + jitterZ, time,
                    hash01(cell.x(), cell.z(), 29));
        }
    }

    private static void drawRipple(VertexConsumer quads, double cx, double y, double cz,
                                   double time, double phase) {
        for (int ring = 0; ring < 2; ring++) {
            double progress = (time * 1.15 + phase + ring * 0.5) % 1.0;
            double radius = 0.05 + progress * 0.40;
            int alpha = (int) ((1.0 - progress) * (1.0 - progress) * 150.0 * wetness);
            if (alpha <= 5) continue;
            ringQuad(quads, cx, y, cz, radius, 0.012 + progress * 0.010, 0xEC, 0xF4, 0xFB, alpha);
        }
    }

    /** Footstep and landing splashes: expanding rings in the water where the player touched it. */
    private static void renderSplashes(VertexConsumer quads, double time) {
        double ticks = time * 20.0;
        for (Splash splash : splashes) {
            double age = ticks - splash.tick();
            if (age < 0.0 || age > SPLASH_LIFETIME) continue;
            double progress = age / SPLASH_LIFETIME;
            for (int ring = 0; ring < 2; ring++) {
                double ringProgress = progress - ring * 0.22;
                if (ringProgress <= 0.0 || ringProgress >= 1.0) continue;
                double radius = splash.size() * (0.12 + ringProgress);
                int alpha = (int) (170.0 * (1.0 - ringProgress) * (1.0 - ringProgress) * wetness);
                if (alpha <= 5) continue;
                ringQuad(quads, splash.x(), splash.y(), splash.z(), radius,
                        0.02 + 0.025 * ringProgress, 0xF4, 0xFA, 0xFF, alpha);
            }
        }
    }

    private static void ringQuad(VertexConsumer quads, double cx, double y, double cz,
                                 double radius, double width, int r, int g, int b, int alpha) {
        float fy = (float) (y - camY);
        for (int segment = 0; segment < RIPPLE_SEGMENTS; segment++) {
            double a0 = segment * (Math.PI * 2.0 / RIPPLE_SEGMENTS);
            double a1 = (segment + 1) * (Math.PI * 2.0 / RIPPLE_SEGMENTS);
            double c0 = Math.cos(a0), s0 = Math.sin(a0);
            double c1 = Math.cos(a1), s1 = Math.sin(a1);
            float ix0 = (float) (cx + c0 * radius - camX);
            float iz0 = (float) (cz + s0 * radius - camZ);
            float ix1 = (float) (cx + c1 * radius - camX);
            float iz1 = (float) (cz + s1 * radius - camZ);
            float ox0 = (float) (cx + c0 * (radius + width) - camX);
            float oz0 = (float) (cz + s0 * (radius + width) - camZ);
            float ox1 = (float) (cx + c1 * (radius + width) - camX);
            float oz1 = (float) (cz + s1 * (radius + width) - camZ);
            quads.vertex(ix0, fy, iz0).color(r, g, b, alpha);
            quads.vertex(ix1, fy, iz1).color(r, g, b, alpha);
            quads.vertex(ox1, fy, oz1).color(r, g, b, alpha);
            quads.vertex(ox0, fy, oz0).color(r, g, b, alpha);
        }
    }

    // --- geometry helpers ---------------------------------------------------

    /** Rain actually reaching this block: precipitation in the biome *and* an open sky above. */
    private static boolean rainAt(MinecraftClient client, BlockPos pos) {
        return client.world.hasRain(pos) && client.world.isSkyVisibleAllowingSea(pos);
    }

    /**
     * Whether rain lands at a position above a puddle bed. Only a solid opaque block is a roof;
     * glass, leaves, slabs, fences, panes, torches and plants all let the rain through, so the
     * ground under them still gets wet instead of staying permanently dry.
     */
    private static boolean rainReaches(MinecraftClient client, BlockPos pos) {
        if (client.world.getBlockState(pos).isOpaqueFullCube()) return false;
        return rainAt(client, pos);
    }

    // --- deterministic noise ------------------------------------------------

    private static double hash01(int x, int z, int salt) {
        int h = x * 374761393 + z * 668265263 + salt * 1442695041;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0x7FFFFFFF) / (double) 0x7FFFFFFF;
    }
}
