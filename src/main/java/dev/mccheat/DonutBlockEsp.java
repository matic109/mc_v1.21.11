package dev.mccheat;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.RenderSetup;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Donut BlockESP: scans the chunk data the server actually sends and marks the ores in it.
 *
 * <p>The reference implementation predicted ores from the world seed by running a full embedded
 * vanilla server; DonutSMP has since changed its generation and hides buried ores in packets, so a
 * seed reconstruction no longer matches. What a client can still see is every ore the server does
 * send: exposed veins, veins the player has dug into, and everything above the anti-Xray cut-off.
 * This scanner reads those from the loaded chunks, palette-filtered per section.</p>
 *
 * <p>Cost is bounded on both sides: chunk scanning is spread over several ticks instead of one
 * long stall, and the overlay culls off-screen markers and stops emitting past a fixed quad
 * budget, so a dense ore field cannot tank the frame.</p>
 */
public final class DonutBlockEsp {
    private static final String ID = "donutBlockEsp";
    /** Chunks scanned per tick; a full range sweep finishes in under a second without a spike. */
    private static final int SCAN_PER_TICK = 6;
    /** Idle ticks between two full sweeps: every chunk in range is re-read twice a second. */
    private static final int PASS_PERIOD_TICKS = 8;
    /** The 5x5 chunks around the player refresh in rotation, one per tick. */
    private static final int HOT_RADIUS = 2;
    /**
     * Box probed around the player every tick, so blocks the server reveals as you dig show up on
     * the next frame instead of waiting for the sweep. This is deliberately a little wider than the
     * few blocks a survival server exposes at once.
     */
    private static final int PROBE_RADIUS = 5;
    private static final int PROBE_HEIGHT = 6;
    /** Falling or climbing this many blocks restarts the sweep at the new depth. */
    private static final int DIG_STEP = 3;
    private static final int DIG_COOLDOWN_TICKS = 4;
    private static final int MAX_HUD_KINDS = 4;
    /** Ore markers handed to the Auto Ore Miner are capped so the list stays cheap to walk. */
    private static final int MAX_FEED = 192;

    enum Kind {
        EMERALD("emerald", "Emerald", 0x55EE88),
        DIAMOND("diamond", "Diamond", 0x4AEDD9),
        GOLD("gold", "Gold", 0xFCEE4B),
        COAL("coal", "Coal", 0xA7B7CB),
        IRON("iron", "Iron", 0xD8AF93),
        REDSTONE("redstone", "Redstone", 0xFF4B4B),
        LAPIS("lapis", "Lapis", 0x4166F5),
        COPPER("copper", "Copper", 0xE77C56),
        QUARTZ("quartz", "Quartz", 0xEFE6DC),
        DEBRIS("debris", "Ancient Debris", 0x8A5A44);

        final String key;
        final String label;
        final int color;

        Kind(String key, String label, int color) {
            this.key = key;
            this.label = label;
            this.color = color;
        }
    }

    record Marker(BlockPos pos, Kind kind) { }

    private static final Map<Long, List<Marker>> chunks = new HashMap<>();
    private static final List<ChunkPos> queue = new ArrayList<>();
    private static List<Marker> markers = List.of();
    /** Markers for the Auto Ore Miner: the kinds it selected, inside its own scan range. */
    private static List<Marker> feed = List.of();
    private static boolean lastEspOn;
    private static boolean lastMining;
    /** Raw block-state id to ore kind; 0 = not looked up yet, 255 = known not to be an ore. */
    private static byte[] kindCache = new byte[0];
    private static final Kind[] KINDS = Kind.values();
    private static int queueCursor;
    private static int passTimer;
    private static int hotCursor;
    private static int radius = -1;
    private static int centerX;
    private static int centerZ;
    private static int lastBlockY;
    private static int digCooldown;
    private static boolean enabledLastTick;

    private DonutBlockEsp() { }

    /** Ore markers the Auto Ore Miner may target; empty while that module is off. */
    static List<Marker> feed() {
        return feed;
    }

    // ------------------------------------------------------------------ scanning

    public static void tick(MinecraftClient client) {
        boolean espOn = AnticheatTestMod.CONFIG.moduleEnabled(ID);
        // The miner needs the same chunk data, so the cache keeps filling while only it is on.
        boolean mining = AutoOreMiner.needsScan();
        if ((!espOn && !mining) || client.player == null || client.world == null) {
            reset();
            return;
        }
        int wanted = (int) Math.round(Math.max(
                espOn ? AnticheatTestMod.CONFIG.getModuleSetting(ID, "range", 48.0) : 0.0,
                mining ? AutoOreMiner.scanRange() : 0.0));
        boolean filtersChanged = espOn != lastEspOn || mining != lastMining;
        lastEspOn = espOn;
        lastMining = mining;
        int wantedRadius = Math.max(1, Math.min(8, (wanted + 15) / 16));
        ChunkPos center = client.player.getChunkPos();
        boolean justEnabled = !enabledLastTick;
        enabledLastTick = true;
        boolean changed = false;

        if (justEnabled) {
            reset();
            enabledLastTick = true;
            radius = wantedRadius;
            centerX = center.x;
            centerZ = center.z;
            rebuildQueue();
            passTimer = PASS_PERIOD_TICKS;
            changed = true;
        } else {
            boolean rangeChanged = wantedRadius != radius;
            boolean moved = center.x != centerX || center.z != centerZ;
            if (rangeChanged || moved) {
                radius = wantedRadius;
                centerX = center.x;
                centerZ = center.z;
                if (rangeChanged) refreshQueue();
                // Walking only needs the ring that came into range; keep every chunk already scanned.
                else extendQueue();
                passTimer = PASS_PERIOD_TICKS;
                changed = true;
            }
        }

        // Digging down changes the data the server sends far more than walking does: restart the
        // sweep from the player so the freshly revealed blocks around the new depth are read first.
        int blockY = client.player.getBlockPos().getY();
        if (justEnabled) {
            lastBlockY = blockY;
        } else {
            int drop = Math.abs(blockY - lastBlockY);
            lastBlockY = blockY;
            if (drop >= DIG_STEP && digCooldown <= 0) {
                digCooldown = DIG_COOLDOWN_TICKS;
                requeue();
                passTimer = PASS_PERIOD_TICKS;
                changed = true;
            }
        }
        if (digCooldown > 0) digCooldown--;

        // The sweep timer keeps running while walking, so chunks you dug through are never
        // skipped just because movement kept refilling the queue.
        if (--passTimer <= 0) {
            passTimer = PASS_PERIOD_TICKS;
            if (queueCursor >= queue.size()) requeue();
        }

        if (queueCursor < queue.size()) {
            int budget = SCAN_PER_TICK;
            while (budget > 0 && queueCursor < queue.size()) {
                ChunkPos pos = queue.get(queueCursor++);
                if (!client.world.isChunkLoaded(pos.x, pos.z)) continue;
                budget--;
                scan(client, pos);
            }
            changed = true;
        }

        // Nearest-first detection: anything freshly revealed next to the player is read at once.
        BlockPos near = probe(client);
        if (near != null) {
            scan(client, new ChunkPos(near.getX() >> 4, near.getZ() >> 4));
            changed = true;
        } else if (refreshHot(client, center)) {
            changed = true;
        }

        if (changed || filtersChanged) publish(client);
    }

    private static void reset() {
        chunks.clear();
        queue.clear();
        markers = List.of();
        feed = List.of();
        radius = -1;
        queueCursor = 0;
        passTimer = 0;
        hotCursor = 0;
        lastBlockY = 0;
        digCooldown = 0;
        enabledLastTick = false;
    }

    private static void rebuildQueue() {
        chunks.clear();
        queue.clear();
        addRange(true);
        queueCursor = 0;
    }

    /** Rescan every chunk in range without dropping the markers already found. */
    private static void refreshQueue() {
        pruneOutOfRange();
        queue.clear();
        addRange(true);
        queueCursor = 0;
    }

    /** Chunks already scanned stay cached; only the ones outside the cached map are queued. */
    private static void extendQueue() {
        pruneOutOfRange();
        queue.clear();
        addRange(false);
        queueCursor = 0;
    }

    private static void requeue() {
        queue.clear();
        addRange(true);
        queueCursor = 0;
    }

    private static void pruneOutOfRange() {
        chunks.keySet().removeIf(key -> {
            ChunkPos pos = new ChunkPos(key);
            return Math.abs(pos.x - centerX) > radius || Math.abs(pos.z - centerZ) > radius;
        });
    }

    private static void addRange(boolean includeCached) {
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                ChunkPos pos = new ChunkPos(centerX + dx, centerZ + dz);
                if (!includeCached && chunks.containsKey(pos.toLong())) continue;
                queue.add(pos);
            }
        }
        // Nearest first, so the chunks the player is looking at resolve immediately.
        queue.sort(Comparator.comparingInt(pos -> {
            int dx = pos.x - centerX;
            int dz = pos.z - centerZ;
            return dx * dx + dz * dz;
        }));
    }

    static Kind kindOf(BlockState state) {
        int raw = Block.STATE_IDS.getRawId(state);
        if (raw < 0) return resolve(state);
        byte[] table = kindCache;
        if (raw >= table.length) {
            byte[] grown = new byte[Math.max(raw + 1, table.length * 2)];
            System.arraycopy(table, 0, grown, 0, table.length);
            kindCache = grown;
            table = grown;
        }
        byte cached = table[raw];
        if (cached != 0) return cached == (byte) 255 ? null : KINDS[cached - 1];
        Kind kind = resolve(state);
        table[raw] = (byte) (kind == null ? 255 : kind.ordinal() + 1);
        return kind;
    }

    static Kind resolve(BlockState state) {
        if (state.isOf(Blocks.DEEPSLATE_EMERALD_ORE) || state.isOf(Blocks.EMERALD_ORE)) return Kind.EMERALD;
        if (state.isOf(Blocks.DEEPSLATE_DIAMOND_ORE) || state.isOf(Blocks.DIAMOND_ORE)) return Kind.DIAMOND;
        if (state.isOf(Blocks.DEEPSLATE_GOLD_ORE) || state.isOf(Blocks.GOLD_ORE)
                || state.isOf(Blocks.NETHER_GOLD_ORE)) return Kind.GOLD;
        if (state.isOf(Blocks.DEEPSLATE_COAL_ORE) || state.isOf(Blocks.COAL_ORE)) return Kind.COAL;
        if (state.isOf(Blocks.DEEPSLATE_IRON_ORE) || state.isOf(Blocks.IRON_ORE)) return Kind.IRON;
        if (state.isOf(Blocks.DEEPSLATE_REDSTONE_ORE) || state.isOf(Blocks.REDSTONE_ORE)) return Kind.REDSTONE;
        if (state.isOf(Blocks.DEEPSLATE_LAPIS_ORE) || state.isOf(Blocks.LAPIS_ORE)) return Kind.LAPIS;
        if (state.isOf(Blocks.DEEPSLATE_COPPER_ORE) || state.isOf(Blocks.COPPER_ORE)) return Kind.COPPER;
        if (state.isOf(Blocks.NETHER_QUARTZ_ORE)) return Kind.QUARTZ;
        if (state.isOf(Blocks.ANCIENT_DEBRIS)) return Kind.DEBRIS;
        return null;
    }

    private static void scan(MinecraftClient client, ChunkPos pos) {
        if (client.world == null) return;
        Chunk chunk = client.world.getChunk(pos.x, pos.z);
        if (!(chunk instanceof WorldChunk)) return;
        ChunkSection[] sections = chunk.getSectionArray();
        List<Marker> found = null;
        for (int index = 0; index < sections.length; index++) {
            ChunkSection section = sections[index];
            if (section.isEmpty() || !section.hasAny(state -> kindOf(state) != null)) continue;
            if (found == null) found = new ArrayList<>();
            int bottom = chunk.getBottomY() + index * 16;
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        Kind kind = kindOf(section.getBlockState(x, y, z));
                        if (kind == null) continue;
                        found.add(new Marker(new BlockPos(pos.getStartX() + x, bottom + y, pos.getStartZ() + z), kind));
                    }
                }
            }
        }
        // Keep the empty result cached: it stops the sweep from re-queuing the same chunk forever.
        chunks.put(pos.toLong(), found == null ? List.of() : List.copyOf(found));
    }

    /** Nearest ore the cache does not know about yet, inside a small box around the player. */
    private static BlockPos probe(MinecraftClient client) {
        if (client.player == null || client.world == null) return null;
        BlockPos origin = client.player.getBlockPos();
        BlockPos.Mutable cursor = new BlockPos.Mutable();
        for (int dy = -PROBE_HEIGHT; dy <= PROBE_HEIGHT; dy++) {
            for (int dz = -PROBE_RADIUS; dz <= PROBE_RADIUS; dz++) {
                for (int dx = -PROBE_RADIUS; dx <= PROBE_RADIUS; dx++) {
                    cursor.set(origin.getX() + dx, origin.getY() + dy, origin.getZ() + dz);
                    if (kindOf(client.world.getBlockState(cursor)) == null) continue;
                    if (isKnown(cursor)) continue;
                    return cursor.toImmutable();
                }
            }
        }
        return null;
    }

    private static boolean isKnown(BlockPos pos) {
        List<Marker> list = chunks.get(new ChunkPos(pos.getX() >> 4, pos.getZ() >> 4).toLong());
        if (list == null || list.isEmpty()) return false;
        for (Marker marker : list) {
            if (marker.pos().equals(pos)) return true;
        }
        return false;
    }

    /** Force-rescans one chunk of the player's neighbourhood per tick, newest data every 9 ticks. */
    private static boolean refreshHot(MinecraftClient client, ChunkPos center) {
        int span = HOT_RADIUS * 2 + 1;
        int count = span * span;
        hotCursor = (hotCursor + 1) % count;
        ChunkPos pos = new ChunkPos(center.x + hotCursor % span - HOT_RADIUS,
                center.z + hotCursor / span - HOT_RADIUS);
        if (!client.world.isChunkLoaded(pos.x, pos.z)) return false;
        scan(client, pos);
        return true;
    }

    /** Rebuilds the ESP markers and the miner feed from the same single pass over the cache. */
    private static void publish(MinecraftClient client) {
        if (client.player == null) {
            markers = List.of();
            feed = List.of();
            return;
        }
        boolean espOn = AnticheatTestMod.CONFIG.moduleEnabled(ID);
        boolean mining = AutoOreMiner.needsScan();
        boolean[] espKinds = new boolean[KINDS.length];
        boolean espAny = false;
        for (Kind kind : KINDS) {
            espKinds[kind.ordinal()] = espOn && AnticheatTestMod.CONFIG.moduleBoolSetting(ID, kind.key, defaultOn(kind));
            espAny |= espKinds[kind.ordinal()];
        }
        boolean[] mineKinds = new boolean[KINDS.length];
        boolean mineAny = false;
        for (Kind kind : KINDS) {
            mineKinds[kind.ordinal()] = mining && AutoOreMiner.mines(kind);
            mineAny |= mineKinds[kind.ordinal()];
        }
        if ((!espAny && !mineAny) || chunks.isEmpty()) {
            markers = List.of();
            feed = List.of();
            return;
        }
        double espRange = espOn ? AnticheatTestMod.CONFIG.getModuleSetting(ID, "range", 48.0) : 0.0;
        double mineRange = mining ? AutoOreMiner.scanRange() : 0.0;
        double espMax = (espRange + 2.0) * (espRange + 2.0);
        double mineMax = (mineRange + 2.0) * (mineRange + 2.0);
        Vec3d player = client.player.getEntityPos();
        List<Marker> visible = new ArrayList<>();
        List<Marker> mined = new ArrayList<>();
        for (List<Marker> list : chunks.values()) {
            for (Marker marker : list) {
                BlockPos pos = marker.pos();
                double dx = pos.getX() + 0.5 - player.x;
                double dy = pos.getY() + 0.5 - player.y;
                double dz = pos.getZ() + 0.5 - player.z;
                double squared = dx * dx + dy * dy + dz * dz;
                if (espAny && espKinds[marker.kind().ordinal()] && squared <= espMax) visible.add(marker);
                if (mineAny && mineKinds[marker.kind().ordinal()] && squared <= mineMax) mined.add(marker);
            }
        }
        Comparator<Marker> nearestFirst = Comparator.comparingDouble(marker -> squaredTo(marker.pos(), player));
        visible.sort(nearestFirst);
        markers = List.copyOf(visible);
        if (mined.size() > MAX_FEED) {
            mined.sort(nearestFirst);
            mined = new ArrayList<>(mined.subList(0, MAX_FEED));
        }
        feed = List.copyOf(mined);
    }

    private static double squaredTo(BlockPos pos, Vec3d point) {
        double dx = pos.getX() + 0.5 - point.x;
        double dy = pos.getY() + 0.5 - point.y;
        double dz = pos.getZ() + 0.5 - point.z;
        return dx * dx + dy * dy + dz * dz;
    }

    private static boolean defaultOn(Kind kind) {
        return kind == Kind.EMERALD || kind == Kind.DIAMOND || kind == Kind.GOLD || kind == Kind.COAL;
    }

    // ------------------------------------------------------------------ rendering

    /** Blocks drawn per frame; the rest are skipped, nearest first, so the cost stays flat. */
    private static final int MAX_WORLD_BLOCKS = 220;
    /** Quad budget: one filled block costs 6, its 12 edges add 24 more. */
    private static final int MAX_QUADS = 9000;
    private static final double EDGE = 0.02;
    private static final double MAX_RENDER_DISTANCE = 128.0;
    /** Past this distance the edges are dropped and only the (cheap) fill cube is drawn. */
    private static final double EDGE_DISTANCE = 40.0;

    /** Same position/colour shader as the vanilla debug box, but with the depth test switched off. */
    private static RenderLayer seeThroughLayer;

    private static RenderLayer seeThroughLayer() {
        if (seeThroughLayer != null) return seeThroughLayer;
        try {
            RenderPipeline pipeline = RenderPipeline.builder(RenderPipelines.POSITION_COLOR_SNIPPET)
                    .withLocation(Identifier.of("anticheat_test", "block_overlay_through_walls"))
                    .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
                    .withDepthWrite(false)
                    .withBlend(BlendFunction.TRANSLUCENT)
                    .build();
            seeThroughLayer = RenderLayer.of("anticheat_test_block_overlay",
                    RenderSetup.builder(pipeline).translucent().build());
        } catch (RuntimeException error) {
            // Never lose the overlay entirely: fall back to the depth-tested vanilla debug layer.
            seeThroughLayer = RenderLayers.debugFilledBox();
        }
        return seeThroughLayer;
    }

    /**
     * World-space overlay: the block cube is filled and edged with the vanilla debug box shader, so
     * every marker sits exactly on its block instead of drifting with the projected HUD.
     */
    public static void renderWorld(WorldRenderContext context) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID) || markers.isEmpty()) return;
        if (Bypass.hideVisuals()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null) return;
        VertexConsumerProvider consumers = context.consumers();
        if (consumers == null) return;
        Camera camera = client.gameRenderer.getCamera();
        if (camera == null || !camera.isReady()) return;
        RenderLayer layer = seeThroughLayer();
        VertexConsumer quads = consumers.getBuffer(layer);
        if (quads == null) return;

        boolean outline = AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "outline", true);
        boolean fill = AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "fill", true);
        int alpha = (int) Math.round(AnticheatTestMod.CONFIG.getModuleSetting(ID, "opacity", 200.0));
        alpha = Math.max(0, Math.min(255, alpha));

        // Camera basis, so markers behind or well outside the view are skipped before any vertex work.
        Quaternionf rotation = camera.getRotation();
        Vector3f forward = new Vector3f(0.0f, 0.0f, -1.0f).rotate(rotation);
        Vector3f right = new Vector3f(1.0f, 0.0f, 0.0f).rotate(rotation);
        Vector3f up = new Vector3f(0.0f, 1.0f, 0.0f).rotate(rotation);

        Vec3d cam = camera.getCameraPos();
        double maxSquared = MAX_RENDER_DISTANCE * MAX_RENDER_DISTANCE;
        int budget = MAX_QUADS;
        int drawn = 0;
        for (Marker marker : markers) {
            if (drawn >= MAX_WORLD_BLOCKS || budget <= 0) break;
            BlockPos pos = marker.pos();
            double cx = pos.getX() + 0.5;
            double cy = pos.getY() + 0.5;
            double cz = pos.getZ() + 0.5;
            double dx = cx - cam.x;
            double dy = cy - cam.y;
            double dz = cz - cam.z;
            double distanceSquared = dx * dx + dy * dy + dz * dz;
            if (distanceSquared > maxSquared) break;
            if (!visible(dx, dy, dz, forward, right, up)) continue;

            drawn++;
            boolean drawEdges = outline && distanceSquared <= EDGE_DISTANCE * EDGE_DISTANCE;
            int cost = (fill ? 6 : 0) + (drawEdges ? 24 : 0);
            budget -= cost;
            drawBlock(quads, marker, fill, drawEdges, alpha, cam);
        }
        if (consumers instanceof VertexConsumerProvider.Immediate immediate) {
            immediate.draw(layer);
        }
    }

    /** Cheap frustum test: in front of the camera, and inside a generous view cone. */
    private static boolean visible(double dx, double dy, double dz,
                                   Vector3f forward, Vector3f right, Vector3f up) {
        double depth = dx * forward.x + dy * forward.y + dz * forward.z;
        if (depth < -2.0) return false;
        double halfWidth = Math.abs(depth) * 1.5 + 2.0;
        double acrossX = dx * right.x + dy * right.y + dz * right.z;
        if (acrossX > halfWidth || acrossX < -halfWidth) return false;
        double acrossY = dx * up.x + dy * up.y + dz * up.z;
        double halfHeight = Math.abs(depth) * 1.3 + 2.0;
        return acrossY <= halfHeight && acrossY >= -halfHeight;
    }

    private static void drawBlock(VertexConsumer quads, Marker marker, boolean fill, boolean outline,
                                  int alpha, Vec3d cam) {
        int rgb = marker.kind().color;
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        BlockPos pos = marker.pos();
        double x0 = pos.getX() + 0.003;
        double y0 = pos.getY() + 0.003;
        double z0 = pos.getZ() + 0.003;
        double x1 = pos.getX() + 0.997;
        double y1 = pos.getY() + 0.997;
        double z1 = pos.getZ() + 0.997;
        if (fill) cube(quads, x0, y0, z0, x1, y1, z1, r, g, b, Math.max(12, alpha / 4), cam);
        if (!outline) return;
        int edgeAlpha = Math.max(60, alpha);
        double t = EDGE / 2.0;
        // Each edge is two crossed quads instead of a six-sided bar: same crisp line, a third of the geometry.
        edgeY(quads, x0, z0, y0, y1, t, r, g, b, edgeAlpha, cam);
        edgeY(quads, x1, z0, y0, y1, t, r, g, b, edgeAlpha, cam);
        edgeY(quads, x0, z1, y0, y1, t, r, g, b, edgeAlpha, cam);
        edgeY(quads, x1, z1, y0, y1, t, r, g, b, edgeAlpha, cam);
        edgeX(quads, x0, x1, y0, z0, t, r, g, b, edgeAlpha, cam);
        edgeX(quads, x0, x1, y0, z1, t, r, g, b, edgeAlpha, cam);
        edgeX(quads, x0, x1, y1, z0, t, r, g, b, edgeAlpha, cam);
        edgeX(quads, x0, x1, y1, z1, t, r, g, b, edgeAlpha, cam);
        edgeZ(quads, z0, z1, y0, x0, t, r, g, b, edgeAlpha, cam);
        edgeZ(quads, z0, z1, y0, x1, t, r, g, b, edgeAlpha, cam);
        edgeZ(quads, z0, z1, y1, x0, t, r, g, b, edgeAlpha, cam);
        edgeZ(quads, z0, z1, y1, x1, t, r, g, b, edgeAlpha, cam);
    }

    /** Vertical edge at (x, z): one quad facing ±Z, one facing ±X. */
    private static void edgeY(VertexConsumer v, double x, double z, double y0, double y1, double t,
                              int r, int g, int b, int a, Vec3d cam) {
        quad(v, x - t, y0, z, x - t, y1, z, x + t, y1, z, x + t, y0, z, r, g, b, a, cam);
        quad(v, x, y0, z - t, x, y1, z - t, x, y1, z + t, x, y0, z + t, r, g, b, a, cam);
    }

    /** Edge along X at (y, z): one quad facing ±Z, one facing ±Y. */
    private static void edgeX(VertexConsumer v, double x0, double x1, double y, double z, double t,
                              int r, int g, int b, int a, Vec3d cam) {
        quad(v, x0, y - t, z, x1, y - t, z, x1, y + t, z, x0, y + t, z, r, g, b, a, cam);
        quad(v, x0, y, z - t, x1, y, z - t, x1, y, z + t, x0, y, z + t, r, g, b, a, cam);
    }

    /** Edge along Z at (y, x): one quad facing ±X, one facing ±Y. */
    private static void edgeZ(VertexConsumer v, double z0, double z1, double y, double x, double t,
                              int r, int g, int b, int a, Vec3d cam) {
        quad(v, x, y - t, z0, x, y - t, z1, x, y + t, z1, x, y + t, z0, r, g, b, a, cam);
        quad(v, x - t, y, z0, x - t, y, z1, x + t, y, z1, x + t, y, z0, r, g, b, a, cam);
    }

    private static void cube(VertexConsumer v, double x0, double y0, double z0,
                             double x1, double y1, double z1, int r, int g, int b, int a, Vec3d cam) {
        float ax0 = (float) (x0 - cam.x);
        float ax1 = (float) (x1 - cam.x);
        float ay0 = (float) (y0 - cam.y);
        float ay1 = (float) (y1 - cam.y);
        float az0 = (float) (z0 - cam.z);
        float az1 = (float) (z1 - cam.z);
        relativeQuad(v, ax0, ay0, az0, ax1, ay0, az0, ax1, ay0, az1, ax0, ay0, az1, r, g, b, a);
        relativeQuad(v, ax0, ay1, az1, ax1, ay1, az1, ax1, ay1, az0, ax0, ay1, az0, r, g, b, a);
        relativeQuad(v, ax0, ay0, az0, ax0, ay1, az0, ax1, ay1, az0, ax1, ay0, az0, r, g, b, a);
        relativeQuad(v, ax1, ay0, az1, ax1, ay1, az1, ax0, ay1, az1, ax0, ay0, az1, r, g, b, a);
        relativeQuad(v, ax0, ay0, az1, ax0, ay1, az1, ax0, ay1, az0, ax0, ay0, az0, r, g, b, a);
        relativeQuad(v, ax1, ay0, az0, ax1, ay1, az0, ax1, ay1, az1, ax1, ay0, az1, r, g, b, a);
    }

    private static void quad(VertexConsumer v,
                             double x1, double y1, double z1, double x2, double y2, double z2,
                             double x3, double y3, double z3, double x4, double y4, double z4,
                             int r, int g, int b, int a, Vec3d cam) {
        v.vertex((float) (x1 - cam.x), (float) (y1 - cam.y), (float) (z1 - cam.z)).color(r, g, b, a);
        v.vertex((float) (x2 - cam.x), (float) (y2 - cam.y), (float) (z2 - cam.z)).color(r, g, b, a);
        v.vertex((float) (x3 - cam.x), (float) (y3 - cam.y), (float) (z3 - cam.z)).color(r, g, b, a);
        v.vertex((float) (x4 - cam.x), (float) (y4 - cam.y), (float) (z4 - cam.z)).color(r, g, b, a);
    }

    private static void relativeQuad(VertexConsumer v,
                             float x1, float y1, float z1, float x2, float y2, float z2,
                             float x3, float y3, float z3, float x4, float y4, float z4,
                             int r, int g, int b, int a) {
        v.vertex(x1, y1, z1).color(r, g, b, a);
        v.vertex(x2, y2, z2).color(r, g, b, a);
        v.vertex(x3, y3, z3).color(r, g, b, a);
        v.vertex(x4, y4, z4).color(r, g, b, a);
    }

    private static void quad(VertexConsumer v,
                             float x1, float y1, float z1, float x2, float y2, float z2,
                             float x3, float y3, float z3, float x4, float y4, float z4,
                             int r, int g, int b, int a) {
        v.vertex(x1, y1, z1).color(r, g, b, a);
        v.vertex(x2, y2, z2).color(r, g, b, a);
        v.vertex(x3, y3, z3).color(r, g, b, a);
        v.vertex(x4, y4, z4).color(r, g, b, a);
    }

    /** HUD pass: counters plus the optional 2D tracers, which have no world-space equivalent. */
    public static void render(DrawContext ctx, MinecraftClient client) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) return;
        if (Bypass.hideVisuals()) return;
        if (client.player == null || client.world == null) return;
        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "tracers", false)) renderTracers(ctx, client);
        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "showHud", true)) renderHud(ctx, client);
    }

    private static void renderTracers(DrawContext ctx, MinecraftClient client) {
        int alpha = (int) Math.round(AnticheatTestMod.CONFIG.getModuleSetting(ID, "opacity", 200.0));
        alpha = Math.max(0, Math.min(255, alpha));
        int screenW = ctx.getScaledWindowWidth();
        int screenH = ctx.getScaledWindowHeight();
        int drawn = 0;
        for (Marker marker : markers) {
            if (drawn >= MAX_WORLD_BLOCKS) break;
            drawn++;
            double[] rect = Render2D.projectBox(client, new Box(marker.pos()).expand(0.002));
            if (rect == null) continue;
            if (rect[2] < 0 || rect[0] > screenW || rect[3] < 0 || rect[1] > screenH) continue;
            Render2D.line(ctx, screenW / 2.0, screenH, (rect[0] + rect[2]) / 2.0, (rect[1] + rect[3]) / 2.0,
                    Render2D.withAlpha(marker.kind().color, Math.max(60, alpha)), 1);
        }
    }

    private static void renderHud(DrawContext ctx, MinecraftClient client) {
        Map<Kind, Integer> counts = new EnumMap<>(Kind.class);
        for (Marker marker : markers) counts.merge(marker.kind(), 1, Integer::sum);

        List<String> text = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        text.add("BlockESP | Loaded chunks");
        colors.add(0xFFE5EFF9);
        int total = (radius * 2 + 1) * (radius * 2 + 1);
        text.add(markers.isEmpty()
                ? "No ores seen in " + chunks.size() + "/" + total + " chunks"
                : "Found " + markers.size() + " ores in " + chunks.size() + "/" + total + " chunks");
        colors.add(0xFFB3C3D3);

        List<Kind> shown = new ArrayList<>(counts.keySet());
        shown.sort(Comparator.comparingInt((Kind kind) -> -counts.get(kind)));
        for (int i = 0; i < Math.min(MAX_HUD_KINDS, shown.size()); i++) {
            Kind kind = shown.get(i);
            text.add(kind.label + ": " + counts.get(kind) + nearest(client, kind));
            colors.add(0xFF000000 | kind.color);
        }

        int width = 0;
        for (String line : text) width = Math.max(width, client.textRenderer.getWidth(line));
        width += 16;
        int height = text.size() * 11 + 10;
        int x = 8;
        int y = ctx.getScaledWindowHeight() - height - 8;
        ctx.fill(x, y, x + width, y + height, 0xC0141C27);
        ctx.fill(x, y, x + width, y + 1, 0xFF3A4150);
        for (int i = 0; i < text.size(); i++) {
            ctx.drawTextWithShadow(client.textRenderer, Text.literal(text.get(i)), x + 8, y + 6 + i * 11, colors.get(i));
        }
    }

    private static String nearest(MinecraftClient client, Kind kind) {
        if (client.player == null) return "";
        Marker best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Marker marker : markers) {
            if (marker.kind() != kind) continue;
            double distance = client.player.getEntityPos().squaredDistanceTo(marker.pos().toCenterPos());
            if (distance < bestDistance) {
                bestDistance = distance;
                best = marker;
            }
        }
        if (best == null) return "";
        BlockPos pos = best.pos();
        return " | " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ()
                + " | " + Math.round(Math.sqrt(bestDistance)) + "m";
    }
}
