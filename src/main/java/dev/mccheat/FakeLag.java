package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.ChatMessageC2SPacket;
import net.minecraft.network.packet.c2s.play.ClickSlotC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractBlockC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractEntityC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.Vec3d;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Fake Lag: holds outgoing packets and releases them on the schedule of one of four modes.
 *
 * <ul>
 *   <li><b>Latency</b> holds every packet for the configured delay and sends it in order.</li>
 *   <li><b>Pulse</b> holds movement packets and releases them in one burst per interval.</li>
 *   <li><b>Repel</b> holds a hit until the target is no longer in hurt time, so its animation
 *       cannot show the hit coming.</li>
 *   <li><b>Dynamic</b> spaces packets out one transmission offset apart, drops touches and
 *       placements into the same paced queue, and only when a fight is going on.</li>
 * </ul>
 */
public final class FakeLag {
    private static final String ID = "fakeLag";
    private static final long RANDOM_MIN = 100L;
    private static final long RANDOM_SPREAD = 100L;
    /** Positions are never held further apart than this in Dynamic mode. */
    private static final long MAX_POSITION_GAP_MS = 90L;

    private static final class TimedPacket {
        final Packet<?> packet;
        final long timestamp;

        TimedPacket(Packet<?> packet, long timestamp) {
            this.packet = packet;
            this.timestamp = timestamp;
        }
    }

    private static final class DelayedPacket {
        final Packet<?> packet;
        boolean offsetApplied;

        DelayedPacket(Packet<?> packet) {
            this.packet = packet;
        }
    }

    private static final Queue<TimedPacket> latencyQueue = new ConcurrentLinkedQueue<>();
    private static final Queue<Packet<?>> pulseQueue = new ConcurrentLinkedQueue<>();
    private static final Queue<Packet<?>> repelQueue = new ConcurrentLinkedQueue<>();
    private static final Map<DelayedPacket, Long> dynamicPackets = new LinkedHashMap<>();
    private static final ReentrantReadWriteLock dynamicLock = new ReentrantReadWriteLock();
    private static final ThreadLocal<Boolean> dispatching = ThreadLocal.withInitial(() -> false);
    private static final AtomicBoolean flushing = new AtomicBoolean(false);

    private static volatile boolean active;
    private static volatile long lastDumpTime;
    private static volatile long currentPulseDelay = 150L;
    private static volatile long repelFlushDeadline;
    private static volatile Entity repelTarget;
    private static volatile Entity dynamicTarget;
    private static volatile long lastDynamicAttackTime;
    private static volatile long lastBlockPlaceTime;
    private static volatile long blockPlaceCooldownUntil;

    private FakeLag() { }

    /** Called from the ClientConnection mixin; true when the packet was held instead of sent. */
    public static boolean intercept(Packet<?> packet) {
        return shouldCancelOutgoing(packet);
    }

    public static boolean shouldCancelOutgoing(Packet<?> packet) {
        if (!active || packet == null) return false;
        if (dispatching.get() || isExcludedPacket(packet)) return false;

        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null || client.getNetworkHandler() == null) {
            flushAll(true);
            return false;
        }

        String mode = mode();
        return switch (mode) {
            case "Latency" -> handleLatency(packet);
            case "Repel" -> handleRepel(packet, client);
            case "Pulse" -> handlePulse(packet);
            default -> handleDynamic(packet, client);
        };
    }

    public static void tick(MinecraftClient client) {
        boolean enabled = AnticheatTestMod.CONFIG.moduleEnabled(ID);
        if (!enabled) {
            if (active) {
                active = false;
                flushAll(true);
            }
            return;
        }
        if (!active) {
            active = true;
            clearAllQueues();
            lastDumpTime = System.currentTimeMillis();
            currentPulseDelay = randomPulseDelay();
            repelFlushDeadline = 0L;
            repelTarget = null;
            dynamicTarget = null;
            lastDynamicAttackTime = 0L;
            lastBlockPlaceTime = 0L;
            blockPlaceCooldownUntil = 0L;
            return;
        }
        if (client.player == null || client.world == null || client.getNetworkHandler() == null) {
            clearAllQueues();
            return;
        }

        switch (mode()) {
            case "Latency" -> flushLatency(false);
            case "Repel" -> tickRepel();
            case "Pulse" -> tickPulse();
            default -> {
                dynamicTarget = findTarget(client);
                flushDynamicExpired();
            }
        }
    }

    // ------------------------------------------------------------------ modes

    private static boolean handleLatency(Packet<?> packet) {
        if (flushing.get()) return false;
        if (flushOnAttack() && isAttackPacket(packet)) {
            Entity target = attackedEntity(packet);
            if (target instanceof LivingEntity living && living.hurtTime <= 1) {
                flushLatency(true);
                return false;
            }
        }
        flushLatency(false);
        latencyQueue.add(new TimedPacket(packet, System.currentTimeMillis()));
        return true;
    }

    private static boolean handlePulse(Packet<?> packet) {
        if (flushing.get()) return false;
        if (flushOnAttack() && isAttackPacket(packet)) {
            flushPulse();
            return false;
        }
        if (packet instanceof PlayerMoveC2SPacket) {
            pulseQueue.offer(packet);
            return true;
        }
        return false;
    }

    private static boolean handleRepel(Packet<?> packet, MinecraftClient client) {
        if (flushing.get()) return false;
        long now = System.currentTimeMillis();

        if (!repelQueue.isEmpty()) {
            boolean shouldFlush = now >= repelFlushDeadline;
            if (isAttackPacket(packet) || packet instanceof ChatMessageC2SPacket) shouldFlush = true;
            repelQueue.add(packet);
            if (shouldFlush) flushRepel();
            return true;
        }

        if (isAttackPacket(packet)) {
            Entity attacked = attackedEntity(packet);
            if (attacked instanceof LivingEntity living) {
                repelTarget = living;
                long delay = configuredDelayMs();
                // A held hit only makes sense while the target is still showing hurt time.
                int maxHurtTicks = (int) Math.ceil(delay / 50.0);
                if (living.hurtTime > 0 && living.hurtTime <= maxHurtTicks) {
                    repelQueue.add(packet);
                    repelFlushDeadline = now + delay;
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean handleDynamic(Packet<?> packet, MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null) return false;
        long now = System.currentTimeMillis();

        if (isAttackPacket(packet)) {
            Entity attacked = attackedEntity(packet);
            if (attacked instanceof LivingEntity living && living.hurtTime <= 1) {
                if (now - lastDynamicAttackTime > 250L) {
                    flushDynamicAll();
                    return false;
                }
                lastDynamicAttackTime = now;
            }
        } else if (isActionOrUiPacket(packet)) {
            return delaySendDynamic(packet);
        } else if (isPlacementOrUsePacket(packet)) {
            ItemStack held = player.getMainHandStack();
            if (!held.isEmpty()) {
                if (!isSwordItem(held)) {
                    boolean queued = delaySendDynamic(packet);
                    blockPlaceCooldownUntil = now + 500L;
                    return queued;
                }
                if (now - lastBlockPlaceTime >= 500L) {
                    boolean queued = delaySendDynamic(packet);
                    lastBlockPlaceTime = now;
                    return queued;
                }
            }
        } else {
            boolean usingNonBlocking = player.isUsingItem() && !player.isBlocking();
            boolean fallingFar = !player.isOnGround() && player.fallDistance > 3.0F;
            if (blockPlaceCooldownUntil > now || usingNonBlocking || fallingFar) {
                return delaySendDynamic(packet);
            }
        }

        Entity current = dynamicTarget;
        if (current instanceof LivingEntity living && living.isAlive()) {
            long sendTime = now + configuredDelayMs();
            if (packet instanceof PlayerMoveC2SPacket move && move.changesPosition()) {
                // Positions are paced against the last one queued so the server never sees a
                // long gap followed by a jump.
                long lastPositionTime = now;
                dynamicLock.readLock().lock();
                try {
                    for (Map.Entry<DelayedPacket, Long> entry : dynamicPackets.entrySet()) {
                        if (entry.getKey().packet instanceof PlayerMoveC2SPacket queued
                                && queued.changesPosition()) {
                            lastPositionTime = entry.getValue();
                        }
                    }
                } finally {
                    dynamicLock.readLock().unlock();
                }
                sendTime = Math.min(lastPositionTime + MAX_POSITION_GAP_MS, sendTime);
            }
            dynamicLock.writeLock().lock();
            try {
                dynamicPackets.put(new DelayedPacket(packet), sendTime);
            } finally {
                dynamicLock.writeLock().unlock();
            }
            return true;
        }

        return delaySendDynamic(packet);
    }

    private static boolean delaySendDynamic(Packet<?> packet) {
        dynamicLock.writeLock().lock();
        try {
            long offset = transmissionOffsetMs();
            long now = System.currentTimeMillis();
            if (offset > 0L) {
                long accumulated = 0L;
                for (Map.Entry<DelayedPacket, Long> entry : dynamicPackets.entrySet()) {
                    DelayedPacket delayed = entry.getKey();
                    accumulated += offset;
                    if (!delayed.offsetApplied) {
                        entry.setValue(now + accumulated);
                        delayed.offsetApplied = true;
                    }
                }
                dynamicPackets.put(new DelayedPacket(packet), now + accumulated + offset);
                return true;
            }
            flushDynamicUnlocked();
            return false;
        } finally {
            dynamicLock.writeLock().unlock();
        }
    }

    // ------------------------------------------------------------------ flushing

    private static void tickRepel() {
        if (repelQueue.isEmpty()) return;
        long now = System.currentTimeMillis();
        if (now >= repelFlushDeadline) {
            flushRepel();
            return;
        }
        if (repelTarget instanceof LivingEntity living && living.hurtTime > 0 && living.hurtTime <= 1) {
            flushRepel();
        }
    }

    private static void tickPulse() {
        long now = System.currentTimeMillis();
        if (now - lastDumpTime >= configuredDelayMs()) {
            flushPulse();
            lastDumpTime = now;
            currentPulseDelay = randomPulseDelay();
        }
    }

    private static void flushLatency(boolean force) {
        if (!flushing.compareAndSet(false, true)) return;
        try {
            long delay = configuredDelayMs();
            long now = System.currentTimeMillis();
            TimedPacket head;
            while ((head = latencyQueue.peek()) != null) {
                if (!force && now - head.timestamp <= delay) break;
                TimedPacket polled = latencyQueue.poll();
                if (polled != null) dispatch(polled.packet);
            }
        } finally {
            flushing.set(false);
        }
    }

    private static void flushPulse() {
        if (!flushing.compareAndSet(false, true)) return;
        try {
            Packet<?> packet;
            while ((packet = pulseQueue.poll()) != null) dispatch(packet);
        } finally {
            flushing.set(false);
        }
    }

    private static void flushRepel() {
        if (repelQueue.isEmpty()) return;
        if (!flushing.compareAndSet(false, true)) return;
        try {
            Packet<?> packet;
            while ((packet = repelQueue.poll()) != null) dispatch(packet);
        } finally {
            flushing.set(false);
        }
    }

    private static void flushDynamicAll() {
        dynamicLock.writeLock().lock();
        try {
            flushDynamicUnlocked();
        } finally {
            dynamicLock.writeLock().unlock();
        }
    }

    private static void flushDynamicUnlocked() {
        Iterator<Map.Entry<DelayedPacket, Long>> iterator = dynamicPackets.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<DelayedPacket, Long> entry = iterator.next();
            DelayedPacket key = entry.getKey();
            iterator.remove();
            if (key != null) dispatch(key.packet);
        }
    }

    private static void flushDynamicExpired() {
        dynamicLock.writeLock().lock();
        try {
            if (dynamicPackets.isEmpty()) return;
            long now = System.currentTimeMillis();
            Iterator<Map.Entry<DelayedPacket, Long>> iterator = dynamicPackets.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<DelayedPacket, Long> entry = iterator.next();
                Long scheduled = entry.getValue();
                if (scheduled == null || now < scheduled) break;
                DelayedPacket key = entry.getKey();
                iterator.remove();
                if (key != null) dispatch(key.packet);
            }
        } finally {
            dynamicLock.writeLock().unlock();
        }
    }

    public static void flushAll(boolean force) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.getNetworkHandler() == null) {
            clearAllQueues();
            return;
        }
        flushLatency(force);
        if (force) {
            flushDynamicAll();
            flushRepel();
            flushPulse();
        } else {
            flushDynamicExpired();
        }
    }

    private static void dispatch(Packet<?> packet) {
        if (packet == null) return;
        MinecraftClient client = MinecraftClient.getInstance();
        ClientConnection connection = client.getNetworkHandler() == null
                ? null
                : client.getNetworkHandler().getConnection();
        if (connection == null) return;
        dispatching.set(true);
        try {
            connection.send(packet);
        } catch (Exception ignored) {
            // A packet the connection no longer accepts must not strand the queue.
        } finally {
            dispatching.set(false);
        }
    }

    private static void clearAllQueues() {
        latencyQueue.clear();
        pulseQueue.clear();
        repelQueue.clear();
        dynamicLock.writeLock().lock();
        try {
            dynamicPackets.clear();
        } finally {
            dynamicLock.writeLock().unlock();
        }
    }

    // ------------------------------------------------------------------ helpers

    private static Entity findTarget(MinecraftClient client) {
        if (!(client.crosshairTarget instanceof EntityHitResult hit)) return null;
        Entity entity = hit.getEntity();
        if (!(entity instanceof LivingEntity living) || !living.isAlive() || living.isSpectator()) return null;
        if (entity == client.player) return null;
        if (client.player.distanceTo(entity) > 6.5) return null;
        return entity;
    }

    /** The packet carries only the entity id, so the attacked entity comes from the crosshair. */
    private static Entity attackedEntity(Packet<?> packet) {
        if (!(packet instanceof PlayerInteractEntityC2SPacket)) return null;
        return findTarget(MinecraftClient.getInstance());
    }

    private static boolean isAttackPacket(Packet<?> packet) {
        if (!(packet instanceof PlayerInteractEntityC2SPacket interact)) return false;
        AttackProbe handler = probe.get();
        handler.attack = false;
        interact.handle(handler);
        return handler.attack;
    }

    private static final ThreadLocal<AttackProbe> probe = ThreadLocal.withInitial(AttackProbe::new);

    /** Tells an attack packet apart from an interact packet without relying on packet internals. */
    private static final class AttackProbe implements PlayerInteractEntityC2SPacket.Handler {
        boolean attack;

        @Override
        public void attack() {
            attack = true;
        }

        @Override
        public void interact(Hand hand) { }

        @Override
        public void interactAt(Hand hand, Vec3d pos) { }
    }

    /** Keep-alives, pongs, payloads and sign text must never be held back. */
    private static boolean isExcludedPacket(Packet<?> packet) {
        String name = packet.getClass().getSimpleName();
        return name.contains("KeepAlive") || name.contains("Ping") || name.contains("CustomPayload")
                || name.contains("SignUpdate") || name.contains("ConfigurationAcknowledged");
    }

    private static boolean isActionOrUiPacket(Packet<?> packet) {
        return packet instanceof ClickSlotC2SPacket
                || packet instanceof ChatMessageC2SPacket
                || packet instanceof PlayerActionC2SPacket;
    }

    private static boolean isPlacementOrUsePacket(Packet<?> packet) {
        return packet instanceof PlayerInteractBlockC2SPacket
                || packet instanceof PlayerInteractItemC2SPacket;
    }

    private static boolean isSwordItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (stack.isIn(ItemTags.SWORDS)) return true;
        return stack.getItem().toString().toLowerCase().contains("sword");
    }

    private static String mode() {
        ModuleCatalog.Module module = ModuleCatalog.find(ID);
        if (module != null) {
            for (ModuleCatalog.Setting setting : module.settings()) {
                if (setting.isChoice() && setting.key().equals("mode")) {
                    return setting.optionName(AnticheatTestMod.CONFIG.getModuleSetting(ID, "mode", 0.0));
                }
            }
        }
        return "Dynamic";
    }

    private static long configuredDelayMs() {
        // Randomize only drives the pulse interval, like the reference module.
        if ("Pulse".equals(mode()) && AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "randomize", false)) {
            return currentPulseDelay;
        }
        return Math.max(1L, (long) AnticheatTestMod.CONFIG.getModuleSetting(ID, "delay", 100.0));
    }

    private static long transmissionOffsetMs() {
        return Math.max(0L, (long) AnticheatTestMod.CONFIG.getModuleSetting(ID, "transmissionOffset", 5.0));
    }

    private static boolean flushOnAttack() {
        return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "flushOnAttack", true);
    }

    private static long randomPulseDelay() {
        return RANDOM_MIN + ThreadLocalRandom.current().nextLong(RANDOM_SPREAD);
    }
}
