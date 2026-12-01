package dev.mccheat;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.minecraft.block.AbstractFurnaceBlock;
import net.minecraft.block.BarrelBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.DispenserBlock;
import net.minecraft.block.EnderChestBlock;
import net.minecraft.block.HopperBlock;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.RenderSetup;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.network.packet.s2c.play.BlockBreakingProgressS2CPacket;
import net.minecraft.network.packet.s2c.play.BlockEventS2CPacket;
import net.minecraft.network.packet.s2c.play.PlaySoundFromEntityS2CPacket;
import net.minecraft.network.packet.s2c.play.PlaySoundS2CPacket;
import net.minecraft.network.packet.s2c.play.WorldEventS2CPacket;
import net.minecraft.registry.Registries;
import net.minecraft.sound.SoundEvent;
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
 * Donut Base Finder: finds player-made structures from the blocks and sounds the client receives.
 *
 * <p>Amethyst clusters (and budding amethyst) only exist at grown farms or natural geodes, and
 * chests, ender chests, barrels, shulker boxes, hoppers and furnaces only exist where someone built
 * them, so either one is a strong base signal. Block scanning uses the same chunk cache, background
 * sweep, instant probe and hot rotation as BlockESP; sound detection turns container, door,
 * workstation and redstone sounds into located alerts with a distance and a world marker.</p>
 */
public final class BaseFinder {
    private static final String ID = "baseFinder";

    private static final int SCAN_PER_TICK = 6;
    private static final int PASS_PERIOD_TICKS = 8;
    private static final int HOT_RADIUS = 2;
    private static final int PROBE_RADIUS = 5;
    private static final int PROBE_HEIGHT = 6;
    /** Falling or climbing this many blocks restarts the sweep at the new depth. */
    private static final int DIG_STEP = 3;
    private static final int DIG_COOLDOWN_TICKS = 4;

    private static final int MAX_BLOCKS = 400;
    private static final int MAX_QUADS = 7000;
    private static final double EDGE = 0.02;
    private static final double MAX_RENDER_DISTANCE = 128.0;
    private static final double EDGE_DISTANCE = 40.0;

    private static final long SOUND_LIFETIME_MS = 25_000L;
    private static final int MAX_SOUND_ALERTS = 12;

    private enum Kind {
        AMETHYST("amethyst", "Amethyst Cluster", 0xC46BFF),
        BUDDING("budding", "Budding Amethyst", 0x7B4BD6),
        CHEST("chest", "Chest", 0xF0B65C),
        ENDER_CHEST("enderChest", "Ender Chest", 0x6FD3FF),
        BARREL("barrel", "Barrel", 0xC48A5A),
        SHULKER("shulker", "Shulker Box", 0xFF7BD6),
        SPAWNER("spawner", "Spawner", 0xFF8C42),
        STORAGE("storage", "Other Storage", 0xB8C4D8);

        final String key;
        final String label;
        final int color;

        Kind(String key, String label, int color) {
            this.key = key;
            this.label = label;
            this.color = color;
        }
    }

    private record Marker(BlockPos pos, Kind kind) { }

    private static final class SoundAlert {
        final String label;
        final double x;
        final double y;
        final double z;
        long time;
        int count;

        SoundAlert(String label, double x, double y, double z, long time) {
            this.label = label;
            this.x = x;
            this.y = y;
            this.z = z;
            this.time = time;
            this.count = 1;
        }
    }

    private static final Map<Long, List<Marker>> chunks = new HashMap<>();
    private static final List<ChunkPos> queue = new ArrayList<>();
    private static List<Marker> markers = List.of();
    private static final List<SoundAlert> soundAlerts = new ArrayList<>();
    /** Raw block-state id to kind; 0 = not looked up yet, 255 = known to be nothing we want. */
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
    private static long lastChime;

    private BaseFinder() { }

    // ------------------------------------------------------------------ settings

    private static boolean flag(String key, boolean fallback) {
        return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, key, fallback);
    }

    private static double number(String key, double fallback) {
        return AnticheatTestMod.CONFIG.getModuleSetting(ID, key, fallback);
    }

    private static boolean on() {
        return AnticheatTestMod.CONFIG.moduleEnabled(ID);
    }

    // ------------------------------------------------------------------ block scanning

    public static void tick(MinecraftClient client) {
        pruneSoundAlerts();
        if (!on() || client.player == null || client.world == null) {
            reset();
            return;
        }
        int wanted = (int) Math.round(number("range", 64.0));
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
                else extendQueue();
                passTimer = PASS_PERIOD_TICKS;
                changed = true;
            }
        }

        // Digging down changes the data the server sends more than walking does: restart the sweep
        // from the player so anything revealed around the new depth is read first.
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

        BlockPos near = probe(client);
        if (near != null) {
            scan(client, new ChunkPos(near.getX() >> 4, near.getZ() >> 4));
            changed = true;
        } else if (refreshHot(client, center)) {
            changed = true;
        }

        if (changed) markers = publish(client);
    }

    private static void reset() {
        chunks.clear();
        queue.clear();
        markers = List.of();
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

    private static void refreshQueue() {
        pruneOutOfRange();
        queue.clear();
        addRange(true);
        queueCursor = 0;
    }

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
        queue.sort(Comparator.comparingInt(pos -> {
            int dx = pos.x - centerX;
            int dz = pos.z - centerZ;
            return dx * dx + dz * dz;
        }));
    }

    private static Kind kindOf(BlockState state) {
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

    private static Kind resolve(BlockState state) {
        if (state.isOf(Blocks.AMETHYST_CLUSTER)) return Kind.AMETHYST;
        if (state.isOf(Blocks.BUDDING_AMETHYST)) return Kind.BUDDING;
        Block block = state.getBlock();
        if (block instanceof EnderChestBlock) return Kind.ENDER_CHEST;
        if (block instanceof ChestBlock) return Kind.CHEST;
        if (block instanceof BarrelBlock) return Kind.BARREL;
        if (block instanceof ShulkerBoxBlock) return Kind.SHULKER;
        if (state.isOf(Blocks.SPAWNER) || state.isOf(Blocks.TRIAL_SPAWNER)) return Kind.SPAWNER;
        if (block instanceof HopperBlock || block instanceof DispenserBlock || block instanceof AbstractFurnaceBlock) {
            return Kind.STORAGE;
        }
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
        chunks.put(pos.toLong(), found == null ? List.of() : List.copyOf(found));
    }

    private static List<Marker> publish(MinecraftClient client) {
        if (client.player == null) return List.of();
        boolean[] enabled = new boolean[KINDS.length];
        boolean any = false;
        for (Kind kind : KINDS) {
            enabled[kind.ordinal()] = flag(kind.key, defaultOn(kind));
            any |= enabled[kind.ordinal()];
        }
        if (!any || chunks.isEmpty()) return List.of();
        double range = number("range", 64.0);
        double maxSquared = (range + 2.0) * (range + 2.0);
        Vec3d player = client.player.getEntityPos();
        List<Marker> result = new ArrayList<>();
        for (List<Marker> list : chunks.values()) {
            for (Marker marker : list) {
                if (!enabled[marker.kind().ordinal()]) continue;
                BlockPos pos = marker.pos();
                double dx = pos.getX() + 0.5 - player.x;
                double dy = pos.getY() + 0.5 - player.y;
                double dz = pos.getZ() + 0.5 - player.z;
                if (dx * dx + dy * dy + dz * dz > maxSquared) continue;
                result.add(marker);
            }
        }
        result.sort(Comparator.comparingDouble(marker -> {
            BlockPos pos = marker.pos();
            double dx = pos.getX() + 0.5 - player.x;
            double dy = pos.getY() + 0.5 - player.y;
            double dz = pos.getZ() + 0.5 - player.z;
            return dx * dx + dy * dy + dz * dz;
        }));
        return List.copyOf(result);
    }

    private static boolean defaultOn(Kind kind) {
        return kind != Kind.STORAGE;
    }

    /** Nearest interesting block the cache does not know about yet, around the player. */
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

    // ------------------------------------------------------------------ sound detection

    public static void capture(PlaySoundS2CPacket packet) {
        SoundEvent sound = packet.getSound().value();
        double x = packet.getX();
        double y = packet.getY();
        double z = packet.getZ();
        MinecraftClient.getInstance().execute(() -> handleSound(sound, x, y, z));
    }

    public static void capture(PlaySoundFromEntityS2CPacket packet) {
        SoundEvent sound = packet.getSound().value();
        int entityId = packet.getEntityId();
        MinecraftClient.getInstance().execute(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.world == null) return;
            var entity = client.world.getEntityById(entityId);
            if (entity == null) return;
            Vec3d pos = entity.getEntityPos();
            handleSound(sound, pos.x, pos.y, pos.z);
        });
    }

    /** Chests, doors and other blocks report their state change through a block event packet. */
    public static void capture(BlockEventS2CPacket packet) {
        Block block = packet.getBlock();
        int type = packet.getType();
        int data = packet.getData();
        Vec3d pos = packet.getPos().toCenterPos();
        MinecraftClient.getInstance().execute(() -> {
            if (!on() || !flag("sound", true)) return;
            String label = null;
            if ((block instanceof ChestBlock || block instanceof EnderChestBlock || block instanceof ShulkerBoxBlock
                    || block instanceof BarrelBlock) && type == 1) {
                label = data > 0 ? "Container opened" : "Container closed";
            } else if (block instanceof net.minecraft.block.PistonBlock && type <= 2) {
                label = type == 0 ? "Piston extended" : "Piston retracted";
            }
            if (label != null) addSoundAlert(label, pos.x, pos.y, pos.z);
        });
    }

    public static void capture(WorldEventS2CPacket packet) {
        int code = packet.getEventId();
        boolean global = packet.isGlobal();
        Vec3d pos = packet.getPos().toCenterPos();
        MinecraftClient.getInstance().execute(() -> {
            if (!on() || !flag("sound", true) || global) return;
            String label = switch (code) {
                case 1000, 1001, 1002 -> "Dispenser";
                case 1030 -> "Anvil used";
                case 1038 -> "Grindstone used";
                case 1039 -> "Smithing table used";
                case 1500 -> "Composter filled";
                case 1010, 1011 -> "Jukebox";
                default -> null;
            };
            if (label != null) addSoundAlert(label, pos.x, pos.y, pos.z);
        });
    }

    /** Someone else breaking a block, at the spot they are breaking it. */
    public static void capture(BlockBreakingProgressS2CPacket packet) {
        BlockPos pos = packet.getPos();
        int progress = packet.getProgress();
        int entityId = packet.getEntityId();
        MinecraftClient.getInstance().execute(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            if (!on() || !flag("sound", true) || client.player == null) return;
            if (entityId == client.player.getId()) return;
            if (progress != 0 && progress != 9) return;
            addSoundAlert(progress == 0 ? "Block breaking" : "Block broken",
                    pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        });
    }

    private static void handleSound(SoundEvent sound, double x, double y, double z) {
        if (!on() || !flag("sound", true)) return;
        Identifier id = Registries.SOUND_EVENT.getId(sound);
        if (id == null) return;
        String label = classifySound(id.getPath());
        if (label == null) return;
        addSoundAlert(label, x, y, z);
    }

    /** Only the sounds that mean someone is living or working somewhere. */
    private static String classifySound(String path) {
        if (path.contains("chest") || path.contains("barrel") || path.contains("shulker_box")) {
            if (path.endsWith(".open")) return "Container opened";
            if (path.endsWith(".close")) return "Container closed";
        }
        if (path.endsWith("door.open") || path.endsWith("trapdoor.open") || path.endsWith("fence_gate.open")) {
            return "Door opened";
        }
        if (path.endsWith("door.close") || path.endsWith("trapdoor.close") || path.endsWith("fence_gate.close")) {
            return "Door closed";
        }
        if (path.startsWith("block.note_block")) return "Note block";
        if (path.contains("piston")) return "Piston";
        if (path.contains("anvil")) return "Anvil";
        if (path.contains("grindstone") || path.contains("smithing_table") || path.contains("enchantment_table")
                || path.contains("stonecutter") || path.contains("loom") || path.contains("cartography_table")) {
            return "Workstation used";
        }
        if (path.contains("brewing_stand")) return "Brewing stand";
        if (path.contains("dispenser") || path.contains("dropper") || path.contains("crafter")) return "Dispenser";
        if (path.contains("lever") || path.contains("button") || path.contains("pressure_plate")) return "Switch";
        if (path.startsWith("entity.villager.")) return "Villager";
        if (path.contains("amethyst")) return "Amethyst";
        if (path.contains("jukebox") || path.contains("music_disc") || path.startsWith("music.")) return "Jukebox";
        if (path.contains("beacon")) return "Beacon";
        if (path.contains("explode")) return "Explosion";
        if (path.contains("respawn_anchor")) return "Respawn anchor";
        return null;
    }

    private static void addSoundAlert(String label, double x, double y, double z) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null) return;
        double range = number("soundRange", 96.0);
        if (client.player.getEntityPos().squaredDistanceTo(x, y, z) > range * range) return;

        long now = System.currentTimeMillis();
        for (SoundAlert alert : soundAlerts) {
            if (!alert.label.equals(label)) continue;
            if (now - alert.time > 600) continue;
            if ((alert.x - x) * (alert.x - x) + (alert.y - y) * (alert.y - y) + (alert.z - z) * (alert.z - z) > 16.0) continue;
            alert.time = now;
            alert.count++;
            return;
        }
        soundAlerts.add(0, new SoundAlert(label, x, y, z, now));
        while (soundAlerts.size() > MAX_SOUND_ALERTS) soundAlerts.remove(soundAlerts.size() - 1);
        if (flag("soundChime", true) && now - lastChime > 1500) {
            lastChime = now;
            playChime();
        }
    }

    private static void pruneSoundAlerts() {
        long now = System.currentTimeMillis();
        soundAlerts.removeIf(alert -> now - alert.time > SOUND_LIFETIME_MS);
    }

    private static void playChime() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.getSoundManager() == null) return;
        SoundEvent sound = Registries.SOUND_EVENT.get(Identifier.of("minecraft:block.note_block.pling"));
        if (sound == null) return;
        client.getSoundManager().play(PositionedSoundInstance.ui(sound, 1.6f, 0.4f));
    }

    // ------------------------------------------------------------------ world rendering

    private static RenderLayer seeThroughLayer;

    private static RenderLayer seeThroughLayer() {
        if (seeThroughLayer != null) return seeThroughLayer;
        try {
            RenderPipeline pipeline = RenderPipeline.builder(RenderPipelines.POSITION_COLOR_SNIPPET)
                    .withLocation(Identifier.of("anticheat_test", "base_finder_through_walls"))
                    .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
                    .withDepthWrite(false)
                    .withBlend(BlendFunction.TRANSLUCENT)
                    .build();
            seeThroughLayer = RenderLayer.of("anticheat_test_base_finder",
                    RenderSetup.builder(pipeline).translucent().build());
        } catch (RuntimeException error) {
            seeThroughLayer = RenderLayers.debugFilledBox();
        }
        return seeThroughLayer;
    }

    public static void renderWorld(WorldRenderContext context) {
        if (!on()) return;
        if (Bypass.hideVisuals()) return;
        if (markers.isEmpty() && soundAlerts.isEmpty()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null) return;
        VertexConsumerProvider consumers = context.consumers();
        if (consumers == null) return;
        Camera camera = client.gameRenderer.getCamera();
        if (camera == null || !camera.isReady()) return;
        RenderLayer layer = seeThroughLayer();
        VertexConsumer quads = consumers.getBuffer(layer);
        if (quads == null) return;

        boolean outline = flag("outline", true);
        boolean fill = flag("fill", true);
        int alpha = clampAlpha(number("opacity", 190.0));

        Quaternionf rotation = camera.getRotation();
        Vector3f forward = new Vector3f(0.0f, 0.0f, -1.0f).rotate(rotation);
        Vector3f right = new Vector3f(1.0f, 0.0f, 0.0f).rotate(rotation);
        Vector3f up = new Vector3f(0.0f, 1.0f, 0.0f).rotate(rotation);

        Vec3d cam = camera.getCameraPos();
        double maxSquared = MAX_RENDER_DISTANCE * MAX_RENDER_DISTANCE;
        int budget = MAX_QUADS;
        int drawn = 0;
        for (Marker marker : markers) {
            if (drawn >= MAX_BLOCKS || budget <= 0) break;
            BlockPos pos = marker.pos();
            double dx = pos.getX() + 0.5 - cam.x;
            double dy = pos.getY() + 0.5 - cam.y;
            double dz = pos.getZ() + 0.5 - cam.z;
            double distanceSquared = dx * dx + dy * dy + dz * dz;
            if (distanceSquared > maxSquared) break;
            if (!visible(dx, dy, dz, forward, right, up)) continue;

            drawn++;
            boolean edges = outline && distanceSquared <= EDGE_DISTANCE * EDGE_DISTANCE;
            budget -= (fill ? 6 : 0) + (edges ? 24 : 0);
            drawBox(quads, pos.getX() + 0.004, pos.getY() + 0.004, pos.getZ() + 0.004,
                    pos.getX() + 0.996, pos.getY() + 0.996, pos.getZ() + 0.996,
                    marker.kind().color, alpha, fill, edges, cam);
        }

        if (budget > 600) {
            long now = System.currentTimeMillis();
            for (SoundAlert alert : soundAlerts) {
                if (budget <= 0) break;
                long age = now - alert.time;
                if (age > SOUND_LIFETIME_MS) continue;
                double dx = alert.x - cam.x;
                double dy = alert.y - cam.y;
                double dz = alert.z - cam.z;
                double distanceSquared = dx * dx + dy * dy + dz * dz;
                if (distanceSquared > maxSquared) continue;
                if (!visible(dx, dy, dz, forward, right, up)) continue;
                float fade = 1.0f - (float) age / (float) SOUND_LIFETIME_MS;
                int soundAlpha = Math.max(60, (int) (alpha * (0.35f + 0.65f * fade)));
                budget -= 30;
                drawBox(quads, alert.x - 0.35, alert.y - 0.35, alert.z - 0.35,
                        alert.x + 0.35, alert.y + 0.35, alert.z + 0.35,
                        0xFF7A3C, soundAlpha, true, true, cam);
            }
        }

        if (consumers instanceof VertexConsumerProvider.Immediate immediate) {
            immediate.draw(layer);
        }
    }

    private static int clampAlpha(double value) {
        return Math.max(0, Math.min(255, (int) Math.round(value)));
    }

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

    private static void drawBox(VertexConsumer quads, double x0, double y0, double z0,
                                double x1, double y1, double z1, int rgb, int alpha,
                                boolean fill, boolean edges, Vec3d cam) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        if (fill) cube(quads, x0, y0, z0, x1, y1, z1, r, g, b, Math.max(12, alpha / 4), cam);
        if (!edges) return;
        int edgeAlpha = Math.max(60, alpha);
        double t = EDGE / 2.0;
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

    private static void edgeY(VertexConsumer v, double x, double z, double y0, double y1, double t,
                              int r, int g, int b, int a, Vec3d cam) {
        quad(v, x - t, y0, z, x - t, y1, z, x + t, y1, z, x + t, y0, z, r, g, b, a, cam);
        quad(v, x, y0, z - t, x, y1, z - t, x, y1, z + t, x, y0, z + t, r, g, b, a, cam);
    }

    private static void edgeX(VertexConsumer v, double x0, double x1, double y, double z, double t,
                              int r, int g, int b, int a, Vec3d cam) {
        quad(v, x0, y - t, z, x1, y - t, z, x1, y + t, z, x0, y + t, z, r, g, b, a, cam);
        quad(v, x0, y, z - t, x1, y, z - t, x1, y, z + t, x0, y, z + t, r, g, b, a, cam);
    }

    private static void edgeZ(VertexConsumer v, double z0, double z1, double y, double x, double t,
                              int r, int g, int b, int a, Vec3d cam) {
        quad(v, x, y - t, z0, x, y - t, z1, x, y + t, z1, x, y + t, z0, r, g, b, a, cam);
        quad(v, x - t, y, z0, x - t, y, z1, x + t, y, z1, x + t, y, z0, r, g, b, a, cam);
    }

    private static void cube(VertexConsumer v, double x0, double y0, double z0,
                             double x1, double y1, double z1, int r, int g, int b, int a, Vec3d cam) {
        quad(v, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, a, cam);
        quad(v, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, r, g, b, a, cam);
        quad(v, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, r, g, b, a, cam);
        quad(v, x1, y0, z1, x1, y1, z1, x0, y1, z1, x0, y0, z1, r, g, b, a, cam);
        quad(v, x0, y0, z1, x0, y1, z1, x0, y1, z0, x0, y0, z0, r, g, b, a, cam);
        quad(v, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, r, g, b, a, cam);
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

    // ------------------------------------------------------------------ HUD

    public static void render(DrawContext ctx, MinecraftClient client) {
        if (!on() || client.player == null || client.world == null) return;
        if (Bypass.hideVisuals()) return;
        if (flag("tracers", false)) renderTracers(ctx, client);
        if (flag("showHud", true)) renderHud(ctx, client);
    }

    private static void renderTracers(DrawContext ctx, MinecraftClient client) {
        int alpha = clampAlpha(number("opacity", 190.0));
        int screenW = ctx.getScaledWindowWidth();
        int screenH = ctx.getScaledWindowHeight();
        int drawn = 0;
        for (Marker marker : markers) {
            if (drawn >= MAX_BLOCKS) break;
            drawn++;
            double[] rect = Render2D.projectBox(client, new Box(marker.pos()).expand(0.002));
            if (rect == null) continue;
            if (rect[2] < 0 || rect[0] > screenW || rect[3] < 0 || rect[1] > screenH) continue;
            Render2D.line(ctx, screenW / 2.0, screenH, (rect[0] + rect[2]) / 2.0, (rect[1] + rect[3]) / 2.0,
                    Render2D.withAlpha(marker.kind().color, Math.max(60, alpha)), 1);
        }
    }

    private static void renderHud(DrawContext ctx, MinecraftClient client) {
        if (client.player == null) return;
        Map<Kind, Integer> counts = new EnumMap<>(Kind.class);
        for (Marker marker : markers) counts.merge(marker.kind(), 1, Integer::sum);

        List<String> text = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        int found = markers.size();
        text.add("Base Finder");
        colors.add(0xFFE5EFF9);
        text.add(found == 0
                ? "Nothing found in " + chunks.size() + " chunks"
                : found + " signals in " + chunks.size() + " chunks");
        colors.add(0xFFB3C3D3);

        List<Kind> shown = new ArrayList<>(counts.keySet());
        shown.sort(Comparator.comparingInt((Kind kind) -> -counts.get(kind)));
        for (int i = 0; i < Math.min(3, shown.size()); i++) {
            Kind kind = shown.get(i);
            text.add(kind.label + ": " + counts.get(kind) + nearestMarker(client, kind));
            colors.add(0xFF000000 | kind.color);
        }
        for (int i = 0; i < Math.min(3, soundAlerts.size()); i++) {
            SoundAlert alert = soundAlerts.get(i);
            double distance = client.player.getEntityPos().squaredDistanceTo(alert.x, alert.y, alert.z);
            text.add(alert.label + (alert.count > 1 ? " x" + alert.count : "")
                    + " | " + Math.round(Math.sqrt(distance)) + "m");
            colors.add(0xFFFFB07A);
        }

        int width = 0;
        for (String line : text) width = Math.max(width, client.textRenderer.getWidth(line));
        width += 16;
        int height = text.size() * 11 + 10;
        int x = ctx.getScaledWindowWidth() - width - 8;
        int y = ctx.getScaledWindowHeight() - height - 8;
        ctx.fill(x, y, x + width, y + height, 0xC0141C27);
        ctx.fill(x, y, x + width, y + 1, 0xFF3A4150);
        for (int i = 0; i < text.size(); i++) {
            ctx.drawTextWithShadow(client.textRenderer, Text.literal(text.get(i)), x + 8, y + 6 + i * 11, colors.get(i));
        }
    }

    private static String nearestMarker(MinecraftClient client, Kind kind) {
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
