package dev.mccheat.check;

import dev.mccheat.AnticheatTestMod;
import dev.mccheat.ModuleCatalog;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.Items;
import org.lwjgl.glfw.GLFW;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import com.google.gson.JsonParser;

/** Exercises the shipped module against a separate loopback Paper server running real Grim. */
public final class PearlAnticheatCheck {
    private static final String ID = "pearlCatch";
    private static final String PLAYER = "PearlCheck";
    private static final float YAW = 32.0F;
    private static final float PITCH = 20.0F;
    private final Path root;
    private final Path output;
    private final Properties settings = new Properties();
    private final List<String> checks = new ArrayList<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor(task -> {
        Thread worker = new Thread(task, "PearlCatch local anticheat probe");
        worker.setDaemon(true);
        return worker;
    });
    private final List<Trial> trials = selectTrials();

    private static List<Trial> selectTrials() {
        List<Trial> basic = List.of(
            new Trial("manual-baseline", 1, "manual", true, 4),
            new Trial("default-delay-1", 1, "hotbar", false, 4),
            new Trial("zero-delay", 0, "hotbar", true, 4),
            new Trial("maximum-delay-6", 6, "hotbar", false, 4),
            new Trial("pearl-offhand", 1, "pearl-offhand", true, 4),
            new Trial("charge-offhand", 1, "charge-offhand", true, 4),
            new Trial("held-use-pearl", 1, "held-pearl", true, 0),
            new Trial("held-use-charge", 1, "held-charge", true, 1));
        if (Boolean.getBoolean("matictf.pearlCheck.legacyTrials")) return basic;
        List<Trial> all = new ArrayList<>();
        all.add(basic.getFirst());
        all.add(basic.get(1));
        all.add(new Trial("manual-baseline-pearl-offhand", 1, "manual-pearl-offhand", true, 1));
        all.add(new Trial("manual-baseline-charge-offhand", 1, "manual-charge-offhand", true, 0));
        for (int delay = 0; delay <= 6; delay++) {
            for (String layout : List.of("hotbar", "pearl-offhand", "charge-offhand", "held-pearl", "held-charge")) {
                all.add(new Trial(layout + "-delay-" + delay, delay, layout, true,
                        layout.equals("held-pearl") ? 0 : layout.equals("held-charge") ? 1 : 4));
            }
        }
        for (String layout : List.of("held-pearl-offhand", "held-charge-offhand", "reactivate",
                "rapid-reactivate", "cancel-early", "cancel-late", "cancel-charge", "missing-pearl",
                "missing-charge", "pearl-cooldown", "charge-cooldown", "late-cooldown", "remove-charge",
                "reconnect-before-pearl", "reconnect-after-pearl", "reconnect-after-charge")) {
            all.add(new Trial(layout, 6, layout, true, 4));
        }
        if (Boolean.getBoolean("matictf.pearlCheck.stress")) {
            for (String condition : List.of("latency", "stall", "low-tps")) {
                for (int delay : List.of(0, 3, 6)) {
                    for (String layout : List.of("manual", "hotbar", "pearl-offhand", "charge-offhand", "held-charge")) {
                        all.add(new Trial(condition + "-" + layout + "-delay-" + delay, delay, layout, true, 4));
                    }
                }
            }
        }
        String requested = System.getProperty("matictf.pearlCheck.trials", "");
        if (requested.isBlank()) return all;
        List<String> names = List.of(requested.split(","));
        List<Trial> selected = all.stream().filter(trial -> names.contains(trial.name)).toList();
        if (selected.size() != names.size()) throw new IllegalArgumentException("Unknown or duplicate trials: " + requested);
        return selected;
    }
    private final long started = System.nanoTime();
    private CompletableFuture<String> operation;
    private int phase;
    private int ticks;
    private int trialIndex;
    private int marker;
    private int packetLogStart;
    private int violations;
    private int baselineViolations;
    private int incompleteThrows;
    private boolean finished;
    private boolean positiveControl;
    private PacketTrace trace;
    private CheckInputIsolation inputIsolation;
    private net.minecraft.client.network.ClientPlayerEntity disconnectedPlayer;
    private boolean reconnecting;
    private boolean restored;
    private PacketTrace.Summary disconnectedTrace;
    private int runLogStart;
    private int controlLogStart = -1;
    private boolean stalled;
    private PacketTrace connectionTrace;
    private net.minecraft.client.network.ClientPlayerEntity tracedPlayer;
    private int connectionIndex;
    private float controlPitch;

    private record Trial(String name, int delay, String layout, boolean straight, int slot) { }

    public PearlAnticheatCheck(Path root) throws IOException {
        this.root = root.toAbsolutePath();
        output = Path.of(System.getProperty("matictf.pearlCheck.output", this.root.resolve("results").toString()));
        try (var input = Files.newInputStream(this.root.resolve("server/server.properties"))) {
            settings.load(input);
        }
        Files.createDirectories(output);
        if (!settings.getProperty("server-ip", "").equals("127.0.0.1")) {
            throw new IOException("Verification server must bind to loopback");
        }
        if (Files.readString(this.root.resolve("server/ops.json")).contains(PLAYER)) {
            throw new IOException("Verification player must not be an operator");
        }
        checks.add("RUN: " + java.time.Instant.now() + ", Java=" + System.getProperty("java.version")
                + ", runtime=" + System.getProperty("matictf.runtime.namespace", "Fabric development"));
        runLogStart = logLines().size();
    }

    public void tick(MinecraftClient client) {
        if (finished) return;
        try {
            if (inputIsolation != null && client.mouse.isCursorLocked()) client.mouse.unlockCursor();
            if (trace != null) trace.tick();
            if (client.player != null && client.getNetworkHandler() != null && client.player != tracedPlayer) {
                saveConnectionTrace();
                connectionTrace = new PacketTrace(client, "pearl-connection-trace");
                connectionTrace.begin();
                tracedPlayer = client.player;
                connectionIndex++;
            }
            if (connectionTrace != null) connectionTrace.tick();
            if (System.nanoTime() - started > java.util.concurrent.TimeUnit.MINUTES.toNanos(30)) {
                throw new AssertionError("Timed out in anticheat phase " + phase);
            }
            if (phase == 0) {
                if (client.getOverlay() != null || client.currentScreen == null) return;
                client.options.pauseOnLostFocus = false;
                client.options.getViewDistance().setValue(3);
                client.options.getMaxFps().setValue(60);
                inputIsolation = new CheckInputIsolation(client);
                checks.add("PASS: Physical keyboard, pointer, buttons and scroll are isolated from the disposable game");
                for (var module : ModuleCatalog.ALL) {
                    AnticheatTestMod.CONFIG.setModuleEnabled(module.id(), false);
                    AnticheatTestMod.CONFIG.setModuleKeybind(module.id(), 0);
                }
                connect(client);
                phase = 1;
                return;
            }
            if (reconnecting) {
                if (client.player == null) {
                    if (++ticks == 8) connect(client);
                    return;
                }
                if (client.player == disconnectedPlayer || ++ticks < 75) return;
                require(!AnticheatTestMod.CONFIG.moduleEnabled(ID), "Reconnect discards pending activation");
                trace = new PacketTrace(client);
                trace.begin();
                reconnecting = false;
                operation = counts("reconnected");
                phase = 7;
                return;
            }
            if (client.player == null || client.world == null || client.interactionManager == null) {
                if (phase >= 2) throw new AssertionError("Unexpected disconnect in anticheat phase " + phase);
                return;
            }
            if (phase == 1) {
                if (++ticks < 100) return;
                trace = new PacketTrace(client);
                require(client.getServer() == null, "Connected over TCP to the separate Paper server");
                operation = commands("version", "version GrimAC",
                        "scoreboard objectives add pcheck_pearl minecraft.used:minecraft.ender_pearl",
                        "scoreboard objectives add pcheck_charge minecraft.used:minecraft.wind_charge");
                phase = 2;
                return;
            }
            if (phase == 2) {
                if (!operation.isDone()) return;
                String result = operation.join();
                checks.add(result);
                require(result.contains("2.3.75-2168f82"), "Pinned Grim build is installed");
                phase = 3;
            }
            if (phase == 3) {
                if (trialIndex >= trials.size()) {
                    operation = commands("pobserve start positive-control", "say PCHECK POSITIVE-CONTROL");
                    phase = 8;
                    ticks = 0;
                    return;
                }
                Trial trial = trials.get(trialIndex);
                stalled = false;
                client.options.useKey.setPressed(false);
                AnticheatTestMod.CONFIG.setModuleEnabled(ID, false);
                AnticheatTestMod.CONFIG.setModuleSetting(ID, "chargeDelay", trial.delay);
                AnticheatTestMod.CONFIG.setModuleBoolSetting(ID, "straightUp", trial.straight);
                AnticheatTestMod.CONFIG.setModuleSetting(ID, "minPitch", 45);
                operation = commandsWithProfile(trial.name.startsWith("latency-")
                                ? "{\"one_way_ms\":100,\"jitter_ms\":25}" : "{\"one_way_ms\":0,\"jitter_ms\":0}",
                        "say PCHECK PREPARE " + trial.name,
                        "tick rate " + (trial.name.startsWith("low-tps-") ? "10" : "20"),
                        "kill @e[type=minecraft:ender_pearl]",
                        "kill @e[type=minecraft:wind_charge]",
                        "gamemode survival " + PLAYER,
                        "tp " + PLAYER + " 0.5 -60 0.5 32 20",
                        "effect give " + PLAYER + " minecraft:resistance 1000 255 true",
                        "effect give " + PLAYER + " minecraft:saturation 1000 10 true",
                        "clear " + PLAYER,
                        "item replace entity " + PLAYER + " hotbar.4 with minecraft:mace",
                        "item replace entity " + PLAYER + " " + (trial.layout.endsWith("pearl-offhand") ? "weapon.offhand" : "hotbar.0") + " with minecraft:ender_pearl 8",
                        "item replace entity " + PLAYER + " " + (trial.layout.endsWith("charge-offhand") ? "weapon.offhand" : "hotbar.1") + " with minecraft:wind_charge 8",
                        trial.layout.equals("missing-pearl") ? "item replace entity " + PLAYER + " hotbar.0 with minecraft:air" : "time set noon",
                        trial.layout.equals("missing-charge") ? "item replace entity " + PLAYER + " hotbar.1 with minecraft:air" : "weather clear",
                        "scoreboard players set " + PLAYER + " pcheck_pearl 0",
                        "scoreboard players set " + PLAYER + " pcheck_charge 0");
                ticks = 0;
                phase = 4;
                return;
            }
            if (phase == 4) {
                if (!operation.isDone()) return;
                operation.join();
                if (++ticks < 45 || !client.player.isOnGround()) return;
                Trial trial = trials.get(trialIndex);
                client.player.getInventory().setSelectedSlot(trial.slot);
                client.player.setYaw(YAW);
                client.player.setPitch(PITCH);
                require(!client.player.getAbilities().creativeMode, trial.name + ": survival player");
                require(trial.layout.equals("missing-pearl") || !client.player.getInventory().getStack(0).isEmpty()
                                || client.player.getOffHandStack().isOf(Items.ENDER_PEARL),
                        trial.name + ": server inventory reached client");
                operation = commands("grim profile " + PLAYER, "pobserve start " + trial.name, "say PCHECK START " + trial.name);
                ticks = 0;
                phase = 5;
                return;
            }
            if (phase == 5) {
                if (!operation.isDone()) return;
                checks.add(operation.join());
                Trial trial = trials.get(trialIndex);
                marker = logLines().size();
                packetLogStart = marker;
                trace.begin();
                disconnectedTrace = null;
                restored = false;
                if (trial.layout.equals("pearl-cooldown") || trial.layout.equals("charge-cooldown")) {
                    client.player.getItemCooldownManager().set((trial.layout.equals("pearl-cooldown")
                            ? Items.ENDER_PEARL : Items.WIND_CHARGE).getDefaultStack(), 100);
                }
                if (trial.layout.startsWith("manual")) {
                    client.player.setPitch(-90.0F);
                    client.player.getInventory().setSelectedSlot(trial.layout.endsWith("pearl-offhand") ? 4 : 0);
                    pressUse(client);
                } else {
                    AnticheatTestMod.CONFIG.setModuleEnabled(ID, true);
                    if (trial.layout.startsWith("held-")) {
                        client.options.useKey.setPressed(true);
                        KeyBinding.onKeyPressed(InputUtil.Type.MOUSE.createFromCode(GLFW.GLFW_MOUSE_BUTTON_RIGHT));
                    }
                }
                phase = 6;
                ticks = 0;
                return;
            }
            if (phase == 6) {
                Trial trial = trials.get(trialIndex);
                ticks++;
                if (trial.layout.startsWith("manual")) {
                    if (ticks == 1) client.options.useKey.setPressed(false);
                    if (ticks == 1 + Math.max(1, trial.delay)) {
                        client.player.getInventory().setSelectedSlot(trial.layout.endsWith("charge-offhand") ? 4 : 1);
                        pressUse(client);
                    }
                    if (ticks == 2 + Math.max(1, trial.delay)) client.options.useKey.setPressed(false);
                }
                if (trial.name.startsWith("stall-") && ticks == (trial.layout.startsWith("manual") ? 1 : 3) && !stalled) {
                    stalled = true;
                    long before = System.nanoTime();
                    Thread.sleep(350);
                    checks.add("EXERCISED: " + trial.name + ": client stall_ms=" + (System.nanoTime() - before) / 1e6);
                }
                if (trial.layout.equals("rapid-reactivate") && ticks >= 4 && ticks <= 10
                        || trial.layout.equals("reactivate") && ticks == 35) {
                    AnticheatTestMod.CONFIG.setModuleEnabled(ID, true);
                }
                if (trial.layout.equals("cancel-early") && ticks == 2
                        || trial.layout.equals("cancel-late") && ticks == 4
                        || trial.layout.equals("cancel-charge") && ticks == 9) {
                    AnticheatTestMod.CONFIG.setModuleEnabled(ID, false);
                }
                if (trial.layout.equals("late-cooldown") && ticks == 4) {
                    client.player.getItemCooldownManager().set(Items.WIND_CHARGE.getDefaultStack(), 100);
                }
                if (trial.layout.equals("remove-charge") && ticks == 4) {
                    client.player.getInventory().setStack(1, net.minecraft.item.ItemStack.EMPTY);
                    operation = commands("item replace entity " + PLAYER + " hotbar.1 with minecraft:air");
                }
                if (trial.layout.startsWith("reconnect-") && ticks == (trial.layout.endsWith("before-pearl")
                        ? 2 : trial.layout.endsWith("after-pearl") ? 4 : 9)) {
                    disconnectedTrace = trace.save(output.resolve(trial.name + "-packets.tsv"));
                    disconnectedPlayer = client.player;
                    client.getNetworkHandler().getConnection().disconnect(net.minecraft.text.Text.literal("PearlCatch reconnect regression"));
                    client.disconnect(new TitleScreen(), false);
                    reconnecting = true;
                    ticks = 0;
                    return;
                }
                if (!trial.layout.startsWith("manual") && ticks >= 12 && !restored) {
                    require(client.player.getInventory().getSelectedSlot() == trial.slot,
                            trial.name + ": original slot restored");
                    require(client.player.getYaw() == YAW && client.player.getPitch() == PITCH,
                            trial.name + ": original view restored");
                    restored = true;
                }
                if (ticks < 80) return;
                client.options.useKey.setPressed(false);
                require(!AnticheatTestMod.CONFIG.moduleEnabled(ID), trial.name + ": one-shot finished");
                if (!trial.layout.startsWith("manual")) {
                    require(client.player.getInventory().getSelectedSlot() == trial.slot
                                    && client.player.getYaw() == YAW && client.player.getPitch() == PITCH,
                            trial.name + ": original slot/view still restored at observation end");
                }
                operation = counts(trial.name);
                phase = 7;
                return;
            }
            if (phase == 7) {
                if (!operation.isDone()) return;
                Trial trial = trials.get(trialIndex);
                String result = operation.join();
                checks.add(trial.name + ": " + result);
                var observerMatch = Pattern.compile("POBSERVER (\\{[^\\r\\n]+\\})").matcher(result);
                require(observerMatch.find(), trial.name + ": server projectile observer responded");
                var observed = JsonParser.parseString(observerMatch.group(1)).getAsJsonObject();
                Files.writeString(output.resolve(trial.name + "-projectiles.json"), observed.toString());
                if (trial.name.startsWith("low-tps-")) {
                    require(observed.get("end_nanos").getAsLong() - observed.get("start_nanos").getAsLong()
                                    > 65_000_000L * (observed.get("end_tick").getAsLong() - observed.get("start_tick").getAsLong()),
                            trial.name + ": reduced server tick rate actually exercised");
                }
                if (trial.name.startsWith("stall-")) require(stalled, trial.name + ": planned client stall exercised");
                if (trial.name.startsWith("latency-")) {
                    require(System.getProperty("matictf.pearlCheck.port", "").equals("25639"),
                            trial.name + ": connection routed through timed loopback relay");
                    checks.add("EXERCISED: " + trial.name + ": ordered relay one_way_ms=100,jitter_ms=25; see network.jsonl");
                }
                int expectedPearls = expectedPearls(trial);
                int expectedCharges = expectedCharges(trial);
                require(observed.get("pearls").getAsInt() == expectedPearls
                                && observed.get("charges").getAsInt() == expectedCharges,
                        trial.name + ": actual server projectile creations=" + observed.get("pearls") + "/" + observed.get("charges"));
                require(!observed.get("op").getAsBoolean() && !observed.get("grim_exempt").getAsBoolean(),
                        trial.name + ": server confirms no operator or Grim exemption");
                boolean pearlUsed = Pattern.compile("has " + expectedPearls + " \\[pcheck_pearl\\]").matcher(result).find();
                boolean chargeUsed = Pattern.compile("has " + expectedCharges + " \\[pcheck_charge\\]").matcher(result).find();
                if (!pearlUsed || !chargeUsed) incompleteThrows++;
                checks.add("OBSERVED: " + trial.name + ": expected server uses=" + expectedPearls + "/" + expectedCharges
                        + ", matched=" + (pearlUsed && chargeUsed));
                List<String> flagged = flagsSince(marker);
                if (trial.layout.startsWith("manual")) baselineViolations += flagged.size();
                else violations += flagged.size();
                checks.add("OBSERVED: " + trial.name + ": " + flagged.size() + " Grim violation line(s)");
                checks.addAll(flagged);
                List<String> serverLog = logLines();
                Files.write(output.resolve(trial.name + "-server.txt"), serverLog.subList(packetLogStart, serverLog.size()));
                var packets = trace.save(output.resolve(trial.name + (trial.layout.startsWith("reconnect-") ? "-reconnected" : "") + "-packets.tsv"));
                if (disconnectedTrace != null) {
                    require(packets.uses() == 0, trial.name + ": no inherited throws after reconnect");
                    packets = disconnectedTrace;
                }
                checks.add("PACKETS: " + trial.name + ": uses=" + packets.uses() + ", slot-after-use="
                        + packets.conflictingSlots() + ", tick-end gap=" + packets.gap());
                // Vanilla tries the main hand before the offhand, even when main-hand use is PASS.
                // Keep those harmless baseline packets; server statistics count accepted throws.
                if (!trial.layout.startsWith("manual")) {
                    require(packets.uses() == expectedPearls + expectedCharges, trial.name + ": exact outgoing use count");
                }
                require(packets.conflictingSlots() == 0, trial.name + ": slot changes precede use within each wire tick");
                if (!trial.layout.startsWith("manual")) {
                    require(!dev.mccheat.PearlCatchModule.ownsActions(client),
                            trial.name + ": action ownership released after sequence/reconnect");
                }
                if (expectedPearls == 1 && expectedCharges == 1 && !trial.layout.startsWith("manual")) {
                    require(packets.gap() == Math.max(1, trial.delay), trial.name + ": exact scheduled wire-tick delay");
                }
                trialIndex++;
                phase = 3;
                return;
            }
            if (phase == 8) {
                if (!operation.isDone()) return;
                operation.join();
                marker = logLines().size();
                controlLogStart = marker;
                trace.begin();
                // Vanilla clamps entity pitch. Change exactly one existing look packet in
                // the test handler, preserving its ordinary location before tick end.
                controlPitch = client.player.getPitch();
                trace.armInvalidPitchControl();
                client.player.setPitch(controlPitch < 0 ? 20.0F : -20.0F);
                ticks = 0;
                phase = 9;
                return;
            }
            if (phase == 9 && ++ticks == 1) client.player.setPitch(controlPitch);
            if (phase == 9 && ticks >= 60) {
                List<String> flags = flagsSince(marker);
                checks.addAll(flags);
                require(trace.controlInjections() == 1, "Positive control changed exactly one existing movement pitch");
                positiveControl = flags.stream().anyMatch(line -> line.contains("BadPacketsD") || line.contains("invalid_pitch"));
                trace.save(output.resolve("positive-control-packets.tsv"));
                var serverLog = logLines();
                Files.write(output.resolve("positive-control-server.txt"), serverLog.subList(marker, serverLog.size()));
                require(positiveControl, "Positive control detected an intentionally invalid pitch");
                require(flags.stream().allMatch(line -> line.contains("BadPacketsD") || line.contains("invalid_pitch")),
                        "Positive control has no unrelated violations");
                operation = commands("say PCHECK CONTROL-END");
                phase = 10;
            }
            if (phase == 10 && operation.isDone()) {
                operation.join();
                finish(client, violations > 0 || baselineViolations > 0 ? "FLAGS_OBSERVED"
                        : incompleteThrows > 0 ? "INCOMPLETE_THROWS" : "NO_MODULE_FLAGS_OBSERVED");
            }
        } catch (Throwable failure) {
            failure.printStackTrace();
            checks.add("ERROR: " + failure);
            checks.add("FAILURE_STATE: phase=" + phase + ", tick=" + ticks + ", trial="
                    + (trialIndex < trials.size() ? trials.get(trialIndex).name : "positive-control")
                    + (client.player == null ? ", player=null" : ", slot=" + client.player.getInventory().getSelectedSlot()
                    + ", yaw=" + client.player.getYaw() + ", pitch=" + client.player.getPitch())
                    + ", expected yaw/pitch=" + YAW + "/" + PITCH);
            if (trace != null) {
                try { trace.save(output.resolve("failure-packets.tsv")); }
                catch (Exception captureFailure) { failure.addSuppressed(captureFailure); }
            }
            finish(client, "ERROR");
        }
    }

    private static void pressUse(MinecraftClient client) {
        client.options.useKey.setPressed(true);
        KeyBinding.onKeyPressed(InputUtil.Type.MOUSE.createFromCode(GLFW.GLFW_MOUSE_BUTTON_RIGHT));
    }

    private void connect(MinecraftClient client) {
        ConnectScreen.connect(new TitleScreen(), client,
                ServerAddress.parse("127.0.0.1:" + System.getProperty("matictf.pearlCheck.port", settings.getProperty("server-port"))),
                new ServerInfo("Local Grim compatibility check", "127.0.0.1", ServerInfo.ServerType.OTHER), false, null);
    }

    private CompletableFuture<String> counts(String label) {
        return commands("scoreboard players get " + PLAYER + " pcheck_pearl",
                "scoreboard players get " + PLAYER + " pcheck_charge", "pobserve summary", "say PCHECK END " + label);
    }

    private static int expectedPearls(Trial trial) {
        return switch (trial.layout) {
            case "cancel-early", "missing-pearl", "missing-charge", "pearl-cooldown", "charge-cooldown",
                    "reconnect-before-pearl" -> 0;
            case "reactivate" -> 2;
            default -> 1;
        };
    }

    private static int expectedCharges(Trial trial) {
        return switch (trial.layout) {
            case "cancel-early", "cancel-late", "missing-pearl", "missing-charge", "pearl-cooldown",
                    "charge-cooldown", "late-cooldown", "remove-charge", "reconnect-before-pearl", "reconnect-after-pearl" -> 0;
            case "reactivate" -> 2;
            default -> 1;
        };
    }

    private List<String> logLines() throws IOException {
        return Files.readAllLines(root.resolve("server/logs/latest.log"));
    }

    private List<String> flagsSince(int start) throws IOException {
        List<String> lines = logLines();
        return lines.subList(Math.min(start, lines.size()), lines.size()).stream()
                .filter(line -> line.contains(PLAYER) && (line.contains("failed") || line.contains("violated")))
                .toList();
    }

    private CompletableFuture<String> commands(String... commands) {
        return commandsWithProfile(null, commands);
    }

    private CompletableFuture<String> commandsWithProfile(String profile, String... commands) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                if (profile != null) networkProfile(profile);
                try (Rcon rcon = new Rcon(Integer.parseInt(settings.getProperty("rcon.port")),
                        settings.getProperty("rcon.password"))) {
                    StringBuilder result = new StringBuilder();
                    for (String command : commands) result.append(command).append(": ").append(rcon.command(command)).append('\n');
                    return result.toString();
                }
            } catch (IOException failure) {
                throw new java.io.UncheckedIOException(failure);
            }
        }, io);
    }

    private void require(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks.add("PASS: " + label);
    }

    private void saveConnectionTrace() throws Exception {
        if (connectionTrace == null) return;
        connectionTrace.save(output.resolve(String.format("connection-%02d-packets.tsv", connectionIndex)));
        connectionTrace = null;
    }

    private void networkProfile(String profile) throws IOException {
        // The relay reads concurrently; a truncated JSON file used to close its stream silently.
        Path destination = root.resolve("network.json");
        if (Files.isRegularFile(destination) && Files.readString(destination).equals(profile)) return;
        Path temporary = root.resolve("network.next.json");
        Files.writeString(temporary, profile);
        for (int attempt = 0; ; attempt++) {
            try {
                Files.move(temporary, destination, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (java.nio.file.AccessDeniedException sharingViolation) {
                // Python's brief open handle can block replacement on Windows. Retry on
                // the I/O executor while the game continues normal ticks and keepalives.
                if (attempt >= 99) throw sharingViolation;
                try { Thread.sleep(5); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted updating relay profile", interrupted);
                }
            }
        }
    }

    private void finish(MinecraftClient client, String status) {
        finished = true;
        client.options.useKey.setPressed(false);
        AnticheatTestMod.CONFIG.setModuleEnabled(ID, false);
        checks.add("Detection result is limited to the pinned local Grim version and configuration.");
        checks.add("TOTAL: module violation lines=" + violations + ", manual-baseline violation lines="
                + baselineViolations + ", incomplete throw trials=" + incompleteThrows + ", positive control=" + positiveControl);
        try {
            try { saveConnectionTrace(); }
            catch (Exception failure) { throw new IOException("Could not retain connection packet trace", failure); }
            List<String> full = logLines();
            List<String> run = full.subList(Math.min(runLogStart, full.size()), full.size());
            Files.write(output.resolve("run-server.log"), run);
            int ordinaryEnd = controlLogStart < 0 ? full.size() : Math.min(controlLogStart, full.size());
            List<String> ordinaryFlags = full.subList(Math.min(runLogStart, ordinaryEnd), ordinaryEnd).stream()
                    .filter(line -> line.contains(PLAYER) && (line.contains("failed") || line.contains("violated"))).toList();
            checks.add("ALL_ORDINARY_FLAGS: " + ordinaryFlags.size() + " (includes setup, cleanup and baseline)");
            checks.addAll(ordinaryFlags);
            if (!ordinaryFlags.isEmpty() && status.equals("NO_MODULE_FLAGS_OBSERVED")) status = "FLAGS_OBSERVED";
            Files.write(output.resolve("checks.txt"), checks);
            Files.writeString(output.resolve("result.txt"), status);
            Files.copy(root.resolve("server/plugins/GrimAC/config.yml"), output.resolve("grim-config.yml"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.copy(root.resolve("server/plugins/GrimAC/punishments.yml"), output.resolve("grim-punishments.yml"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.copy(root.resolve("server/logs/latest.log"), output.resolve("server.log"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.copy(root.resolve("server/ops.json"), output.resolve("ops.json"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.copy(root.resolve("server/permissions.yml"), output.resolve("permissions.yml"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            CompletableFuture.runAsync(() -> {
                try { networkProfile("{\"one_way_ms\":0,\"jitter_ms\":0}"); }
                catch (IOException failure) { failure.printStackTrace(); }
            }, io);
            Files.write(output.resolve("server-properties.txt"), settings.stringPropertyNames().stream()
                    .filter(key -> !key.equals("rcon.password")).sorted().map(key -> key + "=" + settings.getProperty(key)).toList());
        } catch (IOException failure) {
            failure.printStackTrace();
        }
        io.shutdown();
        if (inputIsolation != null) {
            inputIsolation.close();
            inputIsolation = null;
        }
        client.scheduleStop();
    }

    private static final class Rcon implements AutoCloseable {
        private final Socket socket = new Socket();
        private final DataInputStream input;
        private int id;

        Rcon(int port, String password) throws IOException {
            socket.connect(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 3000);
            socket.setSoTimeout(5000);
            input = new DataInputStream(socket.getInputStream());
            exchange(3, password);
        }

        String command(String command) throws IOException { return exchange(2, command); }

        private String exchange(int type, String text) throws IOException {
            byte[] body = text.getBytes(StandardCharsets.UTF_8);
            int request = ++id;
            ByteBuffer packet = ByteBuffer.allocate(body.length + 14).order(ByteOrder.LITTLE_ENDIAN);
            packet.putInt(body.length + 10).putInt(request).putInt(type).put(body).put((byte) 0).put((byte) 0);
            socket.getOutputStream().write(packet.array());
            socket.getOutputStream().flush();
            for (int count = 0; count < 4; count++) {
                int length = Integer.reverseBytes(input.readInt());
                if (length < 10 || length > 1_048_576) throw new IOException("Invalid local RCON frame");
                byte[] payload = input.readNBytes(length);
                if (payload.length != length) throw new IOException("Truncated local RCON frame");
                ByteBuffer response = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN);
                int responseId = response.getInt();
                int responseType = response.getInt();
                if (responseId == -1) throw new IOException("Local RCON authentication rejected");
                if (responseId != request || type == 3 && responseType != 2) continue;
                return new String(payload, 8, length - 10, StandardCharsets.UTF_8);
            }
            throw new IOException("Unexpected local RCON response");
        }

        @Override public void close() throws IOException { socket.close(); }
    }
}
