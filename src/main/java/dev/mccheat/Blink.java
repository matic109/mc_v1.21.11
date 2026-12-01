package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.packet.Packet;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Blink: outgoing packets are held back and released together, so the server keeps seeing the
 * player where it last heard from them until the queue is flushed.
 *
 * <p>Pulse mode flushes on a random interval between the two delay settings. Hold mode keeps
 * everything queued and only dumps it when the module is switched off.
 */
public final class Blink {
    private static final String ID = "blink";
    private static final int DUMP_GUARD = 1000;

    private static final Queue<Packet<?>> held = new ConcurrentLinkedQueue<>();
    private static volatile boolean active;
    private static boolean releasing;
    private static long lastDumpTime;
    private static long currentPulse = 100L;

    private Blink() { }

    /** Called from the ClientConnection mixin; true when the packet was held instead of sent. */
    public static boolean intercept(Packet<?> packet) {
        if (releasing) return false;
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) {
            flush();
            return false;
        }
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.getNetworkHandler() == null) return false;
        // Keep-alives answer the server's own liveness check; holding them only gets the player
        // disconnected, and they carry nothing about movement or actions.
        if (isKeepAlive(packet)) return false;
        held.add(packet);
        return true;
    }

    public static void tick(MinecraftClient client) {
        boolean enabled = AnticheatTestMod.CONFIG.moduleEnabled(ID);
        if (!enabled || client.player == null || client.getNetworkHandler() == null) {
            if (active) {
                active = false;
                flush();
            }
            lastDumpTime = 0L;
            if (client.getNetworkHandler() == null) held.clear();
            return;
        }

        if (!active) {
            // Freshly enabled: drop anything left over and start a new pulse interval.
            active = true;
            held.clear();
            lastDumpTime = System.currentTimeMillis();
            currentPulse = randomPulse();
            return;
        }

        if (holdMode()) return;

        long now = System.currentTimeMillis();
        if (now - lastDumpTime >= currentPulse) {
            flush();
            lastDumpTime = now;
            currentPulse = randomPulse();
        }
    }

    /** Sends everything that was held, in the order it was produced. */
    public static void flush() {
        if (held.isEmpty()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        ClientConnection connection = client.getNetworkHandler() == null
                ? null
                : client.getNetworkHandler().getConnection();
        if (connection == null) {
            held.clear();
            return;
        }
        releasing = true;
        try {
            int guard = 0;
            Packet<?> packet;
            while (guard++ < DUMP_GUARD && (packet = held.poll()) != null) {
                try {
                    connection.send(packet);
                } catch (Throwable ignored) {
                    // A single packet the server no longer accepts must not strand the queue.
                }
            }
        } finally {
            releasing = false;
        }
    }

    private static boolean holdMode() {
        return Math.round(AnticheatTestMod.CONFIG.getModuleSetting(ID, "mode", 0.0)) == 1;
    }

    private static long randomPulse() {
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
