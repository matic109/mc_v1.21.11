package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.packet.Packet;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Back Track: holds outgoing packets so the server keeps working from older positions, which keeps
 * hitboxes where they were a moment ago.
 *
 * <p>Latency mode releases each packet once its own delay has passed, so the queue stays in order.
 * Pulse mode holds everything and releases it in one burst on a random interval.
 */
public final class BackTrack {
    private static final String ID = "backTrack";
    private static final int DUMP_GUARD = 1000;

    private record QueuedPacket(Packet<?> packet, long timestamp) { }

    private static final Queue<QueuedPacket> queue = new ConcurrentLinkedQueue<>();
    private static volatile boolean active;
    private static volatile long latencyTimer;
    private static boolean releasing;
    private static long lastPulseTime;
    private static long currentPulse;

    private BackTrack() { }

    /** Called from the ClientConnection mixin; true when the packet was held instead of sent. */
    public static boolean intercept(Packet<?> packet) {
        if (releasing) return false;
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) {
            flushAll();
            return false;
        }
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.getNetworkHandler() == null) return false;
        // Answers to the server's own liveness checks must never be delayed.
        if (isKeepAlive(packet)) return false;
        queue.add(new QueuedPacket(packet, System.currentTimeMillis()));
        return true;
    }

    public static void tick(MinecraftClient client) {
        boolean enabled = AnticheatTestMod.CONFIG.moduleEnabled(ID);
        if (!enabled) {
            if (active) {
                active = false;
                flushAll();
            }
            return;
        }
        if (client.player == null || client.getNetworkHandler() == null) {
            queue.clear();
            return;
        }

        long now = System.currentTimeMillis();
        if (!active) {
            active = true;
            queue.clear();
            latencyTimer = randomDelay();
            currentPulse = randomDelay();
            lastPulseTime = now;
            return;
        }

        if (pulseMode()) {
            if (now - lastPulseTime >= currentPulse) {
                flushAll();
                lastPulseTime = now;
                currentPulse = randomDelay();
            }
            return;
        }

        flushExpired(now);
    }

    /** Releases the packets whose delay has elapsed, oldest first. */
    private static void flushExpired(long now) {
        ClientConnection connection = connection();
        if (connection == null) {
            queue.clear();
            return;
        }
        releasing = true;
        try {
            int guard = 0;
            QueuedPacket head;
            while (guard++ < DUMP_GUARD && (head = queue.peek()) != null) {
                if (head.timestamp() + latencyTimer > now) break;
                QueuedPacket polled = queue.poll();
                if (polled == null) break;
                send(connection, polled.packet());
            }
        } finally {
            releasing = false;
        }
    }

    public static void flushAll() {
        if (queue.isEmpty()) return;
        ClientConnection connection = connection();
        if (connection == null) {
            queue.clear();
            return;
        }
        releasing = true;
        try {
            int guard = 0;
            QueuedPacket polled;
            while (guard++ < DUMP_GUARD && (polled = queue.poll()) != null) {
                send(connection, polled.packet());
            }
        } finally {
            releasing = false;
        }
    }

    private static void send(ClientConnection connection, Packet<?> packet) {
        try {
            connection.send(packet);
        } catch (Throwable ignored) {
            // A packet the connection no longer accepts must not strand the rest of the queue.
        }
    }

    private static ClientConnection connection() {
        MinecraftClient client = MinecraftClient.getInstance();
        return client.getNetworkHandler() == null ? null : client.getNetworkHandler().getConnection();
    }

    private static boolean pulseMode() {
        return Math.round(AnticheatTestMod.CONFIG.getModuleSetting(ID, "mode", 0.0)) == 1;
    }

    /** Random delay between the configured bounds. */
    private static long randomDelay() {
        long min = Math.max(50L, Math.round(AnticheatTestMod.CONFIG.getModuleSetting(ID, "delayMin", 100.0)));
        long max = Math.max(min, Math.round(AnticheatTestMod.CONFIG.getModuleSetting(ID, "delayMax", 500.0)));
        if (max <= min) return min;
        return min + ThreadLocalRandom.current().nextLong(max - min + 1);
    }

    private static boolean isKeepAlive(Packet<?> packet) {
        String name = packet.getClass().getSimpleName();
        return name.contains("KeepAlive") || name.contains("Ping");
    }
}
