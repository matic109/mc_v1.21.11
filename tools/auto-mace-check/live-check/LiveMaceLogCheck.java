package dev.mccheat.check;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;

/** Built by Olivia — https://discord.gg/TuYdwURgMH
 * Four independent producers must retain every record through orderly shutdown.
 */
public final class LiveMaceLogCheck {
    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        Files.createDirectories(root);
        Path target = root.resolve("concurrent.tsv");
        var log = new LiveMaceLog(root);
        Thread[] producers = new Thread[4];
        Throwable[] failures = new Throwable[4];
        for (int i = 0; i < producers.length; i++) {
            final int producer = i;
            producers[i] = new Thread(() -> {
                try {
                    for (int line = 0; line < 1000; line++) log.append(target, producer + "\t" + line + "\n");
                } catch (Throwable failure) { failures[producer] = failure; }
            });
            producers[i].start();
        }
        for (Thread producer : producers) producer.join();
        for (Throwable failure : failures) if (failure != null) throw new AssertionError("Producer failed", failure);
        log.snapshot("{\"final\":true}");
        log.close();
        var lines = Files.readAllLines(target);
        if (lines.size() != 4000 || new HashSet<>(lines).size() != 4000) throw new AssertionError("Lost or duplicated observations");
        int[] previous = {-1, -1, -1, -1};
        for (String line : lines) {
            String[] fields = line.split("\t");
            int producer = Integer.parseInt(fields[0]), ordinal = Integer.parseInt(fields[1]);
            if (ordinal != ++previous[producer]) throw new AssertionError("Reordered producer " + producer);
        }
        if (!Files.readString(root.resolve("state.json")).equals("{\"final\":true}")) throw new AssertionError("Missing final snapshot");
        if (!Files.readString(root.resolve("passive-log.json")).contains("\"complete\":true")) throw new AssertionError("Missing drain receipt");
        System.out.println("PASS: 4 concurrent producers, 4000 exact records, final atomic snapshot and drained shutdown");
    }
}
