package dev.mccheat.check;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Built by Olivia — https://discord.gg/TuYdwURgMH
 * Keep passive disk observations off the game and network threads. Overflow invalidates the run.
 */
final class LiveMaceLog implements AutoCloseable {
    private record Entry(Path path, String text, boolean snapshot) { }
    private final Path output;
    private final ArrayBlockingQueue<Entry> queue = new ArrayBlockingQueue<>(8192);
    private final AtomicInteger skippedSnapshots = new AtomicInteger();
    private final Thread worker;
    private volatile boolean closing;
    private volatile Throwable failure;
    private long submitted;
    private long written;
    private int highWater;

    LiveMaceLog(Path output) {
        this.output = output;
        worker = new Thread(this::run, "mace-passive-log");
        worker.setDaemon(true);
        worker.start();
    }

    synchronized void append(Path path, String text) { enqueue(new Entry(path, text, false)); }
    synchronized void snapshot(String text) { enqueue(new Entry(output.resolve("state.json"), text, true)); }
    int skippedSnapshots() { return skippedSnapshots.get(); }

    private void enqueue(Entry entry) {
        check();
        if (closing || !queue.offer(entry)) {
            failure = new IllegalStateException(closing ? "Passive log is closed" : "Passive observation queue overflow");
            throw new IllegalStateException("Incomplete passive evidence", failure);
        }
        submitted++;
        highWater = Math.max(highWater, queue.size());
    }

    void check() {
        if (failure != null) throw new IllegalStateException("Passive writer failed", failure);
    }

    private void run() {
        Map<Path, BufferedWriter> logs = new LinkedHashMap<>();
        long lastFlush = System.nanoTime();
        try {
            while (!closing || !queue.isEmpty()) {
                Entry entry = queue.poll(100, TimeUnit.MILLISECONDS);
                if (entry != null) {
                    if (entry.snapshot) {
                        Path temp = output.resolve("state.tmp");
                        Files.writeString(temp, entry.text);
                        try { Files.move(temp, entry.path, StandardCopyOption.REPLACE_EXISTING); }
                        catch (java.nio.file.FileSystemException lockedByReader) { skippedSnapshots.incrementAndGet(); }
                    } else {
                        BufferedWriter log = logs.get(entry.path);
                        if (log == null) {
                            log = Files.newBufferedWriter(entry.path);
                            logs.put(entry.path, log);
                        }
                        log.write(entry.text);
                    }
                    written++;
                }
                if (System.nanoTime() - lastFlush >= 100_000_000L) {
                    for (BufferedWriter log : logs.values()) log.flush();
                    lastFlush = System.nanoTime();
                }
            }
        } catch (Throwable problem) {
            failure = problem;
            try { Files.writeString(output.resolve("error.txt"), "Passive evidence writer: " + problem); }
            catch (IOException ignored) { }
        } finally {
            for (BufferedWriter log : logs.values()) {
                try { log.close(); }
                catch (IOException problem) { failure = problem; }
            }
        }
    }

    @Override public void close() throws IOException {
        closing = true;
        try { worker.join(10_000); }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while draining passive evidence", interrupted);
        }
        if (worker.isAlive()) throw new IOException("Passive evidence writer did not drain");
        check();
        if (submitted != written) throw new IOException("Passive observations missing: " + submitted + "/" + written);
        Files.writeString(output.resolve("passive-log.json"), "{\"submitted\":" + submitted
                + ",\"written\":" + written + ",\"queue_high_water\":" + highWater
                + ",\"skipped_snapshots\":" + skippedSnapshots + ",\"complete\":true}");
    }
}
