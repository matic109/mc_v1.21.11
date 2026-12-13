package dev.mccheat.check;

import dev.mccheat.AnticheatTestMod;
import dev.mccheat.AutoMaceModule;
import dev.mccheat.InjectionBridge;
import dev.mccheat.ModuleCatalog;
import dev.mccheat.PearlCatchModule;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.world.CreateWorldScreen;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.entity.projectile.WindChargeEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Difficulty;
import net.minecraft.world.GameMode;
import net.minecraft.world.gen.WorldPresets;
import org.lwjgl.glfw.GLFW;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/** Runs real client/server item interactions without connecting to an external server. */
public final class PearlCatchCheck implements ClientModInitializer {
    private static PearlCatchCheck instance;
    private static final String ID = "pearlCatch";
    private static final float YAW = 32.0F;
    private static final float PITCH = 20.0F;
    private final Path output = Path.of(System.getProperty("matictf.pearlCheck.output"));
    private final List<String> checks = new ArrayList<>();
    private final boolean seeded = Boolean.getBoolean("matictf.pearlCheck.seeded");
    private final List<Trial> trials = selectTrials(regressionTrials());

    private static List<Trial> regressionTrials() {
        List<Trial> all = new ArrayList<>(List.of(
            new Trial("reference-delay-0", true, 0, true, "hotbar", 1, 1),
            new Trial("updated-delay-0", false, 0, true, "hotbar", 1, 1),
            new Trial("reference-delay-1", true, 1, true, "hotbar", 1, 1),
            new Trial("updated-delay-1", false, 1, true, "hotbar", 1, 1),
            new Trial("reference-delay-6", true, 6, false, "hotbar", 1, 1),
            new Trial("updated-delay-6", false, 6, false, "hotbar", 1, 1),
            new Trial("pearl-offhand", false, 1, true, "pearl-offhand", 1, 1),
            new Trial("charge-offhand", false, 1, true, "charge-offhand", 1, 1),
            new Trial("missing-pearl", false, 1, true, "missing-pearl", 0, 0),
            new Trial("missing-charge", false, 1, true, "missing-charge", 0, 0),
            new Trial("pearl-cooldown", false, 1, true, "pearl-cooldown", 0, 0),
            new Trial("charge-cooldown", false, 1, true, "charge-cooldown", 0, 0),
            new Trial("cancel-before-pearl", false, 6, true, "cancel-early", 0, 0),
            new Trial("cancel-after-pearl", false, 6, true, "cancel-late", 1, 0),
            new Trial("charge-removed-after-pearl", false, 6, true, "remove-charge", 1, 0),
            new Trial("charge-cooldown-after-pearl", false, 6, true, "late-cooldown", 1, 0),
            new Trial("invalid-settings", false, Double.NaN, false, "invalid-settings", 1, 1),
            new Trial("held-use-pearl-selected", false, 1, true, "held-pearl", 1, 1),
            new Trial("held-use-charge-selected", false, 1, true, "held-charge", 1, 1),
            new Trial("held-use-pearl-offhand", false, 1, true, "held-pearl-offhand", 1, 1),
            new Trial("held-use-charge-offhand", false, 6, true, "held-charge-offhand", 1, 1),
            new Trial("held-use-zero-delay", false, 0, true, "held-charge", 1, 1),
            new Trial("manual-use-after-release", false, 1, true, "release-charge", 1, 2),
            new Trial("no-cooldown-no-restart", false, 1, true, "no-cooldown", 1, 1),
            new Trial("second-explicit-activation", false, 1, true, "reactivate", 2, 2),
            new Trial("rapid-reactivation", false, 6, true, "rapid-reactivate", 1, 1),
            new Trial("cancel-after-charge", false, 6, true, "cancel-charge", 1, 1),
            new Trial("screen-before-activation", false, 6, true, "screen-start", 0, 0),
            new Trial("screen-before-pearl", false, 6, true, "screen-early", 0, 0),
            new Trial("screen-after-pearl", false, 6, true, "screen-late", 1, 0),
            new Trial("screen-after-charge", false, 1, true, "screen-charge", 1, 1),
            new Trial("pearl-removed-before-use", false, 1, true, "remove-pearl", 0, 0),
            new Trial("falling-with-auto-mace", false, 1, true, "concurrent", 1, 1),
            new Trial("falling-with-silent-aim", false, 1, true, "concurrent-silent", 1, 1),
            new Trial("verified-projectile-collision", false, 1, true, "collision", 1, 1),
            new Trial("overhead-obstruction", false, 1, true, "ceiling", 1, 1),
             new Trial("server-rejects-charge", false, 6, true, "server-reject", 1, 0)));
        all.add(new Trial("duplicate-start-callback", false, 6, true, "duplicate-callback", 1, 1));
        for (int delay = 0; delay <= 6; delay++) {
            for (String layout : List.of("hotbar", "pearl-offhand", "charge-offhand", "held-pearl",
                    "held-charge", "held-pearl-offhand", "held-charge-offhand")) {
                all.add(new Trial("matrix-" + layout + "-delay-" + delay, false, delay, true, layout, 1, 1));
            }
        }
        return all;
    }
    private int phase;
    private int ticks;
    private int trialIndex;
    private int trialTicks;
    private int referenceStage = -1;
    private int referenceWait;
    private boolean finished;
    private CompletableFuture<Void> preparation;
    private CompletableFuture<Sample> observation;
    private volatile Sample sample;
    private Sample referenceSample;
    private PacketTrace trace;
    private final long startedAt = System.currentTimeMillis();
    private int guardedTicks;

    private record Trial(String name, boolean reference, double delay, boolean straight,
                         String layout, int pearls, int charges) { }

    private static List<Trial> selectTrials(List<Trial> all) {
        String requested = System.getProperty("matictf.pearlCheck.trials", "");
        if (requested.isBlank()) return all;
        List<String> names = List.of(requested.split(","));
        List<Trial> selected = all.stream().filter(trial -> names.contains(trial.name)).toList();
        if (selected.size() != names.size()) throw new IllegalArgumentException("Unknown or duplicate trial: " + requested);
        return selected;
    }

    private static int originalSlot(Trial trial) {
        return switch (trial.layout) {
            case "held-pearl" -> 0;
            case "held-charge", "release-charge" -> 1;
            default -> 4;
        };
    }

    private static boolean holdsUse(Trial trial) {
        return trial.layout.startsWith("held-") || trial.layout.equals("release-charge");
    }

    /** Mutated only by the integrated server thread; read after a submitted barrier completes. */
    private static final class Sample {
        int initialPearls;
        int initialCharges;
        int pearls;
        int charges;
        int pearlTick = -1;
        int chargeTick = -1;
        double maxHeight;
        double maxUpwardVelocity;
        Vec3d pearlLaunch;
        Vec3d chargeLaunch;
        LivingEntity target;
        float initialTargetHealth;
        float targetHealth;
        int pearlChargeCollisions;
        int pearlBlockCollisions;
        double largestPearlUpwardBoost;
        double previousPearlVertical;
        int previousPearlId = -1;
        final List<String> collisions = new ArrayList<>();
        boolean rejectCharge;
        int rejectedCharges;
    }

    @Override
    public void onInitializeClient() {
        instance = this;
        String anticheatRoot = System.getProperty("matictf.pearlCheck.anticheatRoot");
        if (anticheatRoot != null) {
            try {
                ClientTickEvents.END_CLIENT_TICK.register(new PearlAnticheatCheck(Path.of(anticheatRoot))::tick);
            } catch (java.io.IOException failure) {
                throw new java.io.UncheckedIOException(failure);
            }
            return;
        }
        ClientTickEvents.START_CLIENT_TICK.register(this::referenceTick);
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            if (phase == 5 && trials.get(trialIndex).layout.equals("duplicate-callback")) {
                PearlCatchModule.tick(client);
                PearlCatchModule.tick(client);
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ServerTickEvents.END_SERVER_TICK.register(this::observe);
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            Sample current = sample;
            if (current == null) return;
            if (entity instanceof EnderPearlEntity) current.pearlLaunch = entity.getVelocity();
            if (entity instanceof WindChargeEntity) current.chargeLaunch = entity.getVelocity();
        });
        checks.add(seeded ? "MODE: Fixed vanilla spread seeds for paired trajectory comparisons"
                : "MODE: Unmodified vanilla projectile spread");
    }

    private void tick(MinecraftClient client) {
        if (finished) return;
        try {
            if (trace != null) trace.tick();
            if (System.currentTimeMillis() - startedAt > 600_000) {
                throw new AssertionError("Timed out in phase " + phase + ", trial " + trialIndex);
            }
            if (phase == 0) {
                if (client.currentScreen == null || client.getOverlay() != null) return;
                if (!InjectionBridge.isActive()) {
                    String build = System.getProperty("matictf.injectable.build");
                    if (build == null || !InjectionBridge.attach(build).startsWith("OK|ACTIVE|")) {
                        throw new AssertionError("Deferred client activation failed");
                    }
                }
                Files.createDirectories(output);
                client.options.pauseOnLostFocus = false;
                client.options.getViewDistance().setValue(3);
                client.options.getMaxFps().setValue(60);
                if (Files.exists(client.runDirectory.toPath().resolve("saves/PearlCatch Check/level.dat"))) {
                    client.createIntegratedServerLoader().start("PearlCatch Check", () -> {});
                    phase = 2;
                } else {
                    CreateWorldScreen.show(client, () -> {});
                    phase = 1;
                }
                return;
            }
            if (phase == 1) {
                if (!(client.currentScreen instanceof CreateWorldScreen screen)) return;
                WorldCreator creator = screen.getWorldCreator();
                creator.setWorldName("PearlCatch Check");
                creator.setGameMode(WorldCreator.Mode.CREATIVE);
                creator.setCheatsEnabled(true);
                creator.setDifficulty(Difficulty.PEACEFUL);
                creator.setGenerateStructures(false);
                creator.setSeed("0");
                creator.getNormalWorldTypes().stream()
                        .filter(type -> type.preset().matchesKey(WorldPresets.FLAT))
                        .findFirst().ifPresent(creator::setWorldType);
                Method create = CreateWorldScreen.class.getDeclaredMethod("createLevel");
                create.setAccessible(true);
                phase = 2;
                create.invoke(screen);
                return;
            }
            if (client.player == null || client.world == null || client.getServer() == null) return;
            if (phase == 2) {
                if (++ticks < 60) return;
                for (ModuleCatalog.Module module : ModuleCatalog.ALL) {
                    AnticheatTestMod.CONFIG.setModuleEnabled(module.id(), false);
                    AnticheatTestMod.CONFIG.setModuleKeybind(module.id(), 0);
                }
                AnticheatTestMod.CONFIG.guiKey = 0;
                client.setScreen(null);
                trace = new PacketTrace(client);
                phase = 3;
            }
            if (phase == 3) {
                if (trialIndex == trials.size()) {
                    finish(client, false);
                    return;
                }
                prepare(client, trials.get(trialIndex));
                ticks = 0;
                phase = 4;
                return;
            }
            if (phase == 4) {
                if (!preparation.isDone()) return;
                preparation.join();
                if (++ticks < 12) return;
                Trial trial = trials.get(trialIndex);
                client.setScreen(null);
                require(client.player.isAlive(), trial.name + ": player alive before activation");
                client.player.getInventory().setSelectedSlot(originalSlot(trial));
                client.player.setYaw(YAW);
                client.player.setPitch(PITCH);
                trialTicks = 0;
                trace.begin();
                if (trial.reference) referenceStage = 0;
                else AnticheatTestMod.CONFIG.setModuleEnabled(ID, true);
                if (trial.layout.startsWith("concurrent")) {
                    client.player.setPosition(0.5, -40.0, 0.5);
                    client.player.setVelocity(0.0, -0.5, 0.0);
                    client.player.setOnGround(false);
                    client.player.fallDistance = 4.0;
                    AnticheatTestMod.CONFIG.setModuleEnabled("autoMace", true);
                    AnticheatTestMod.CONFIG.setModuleBoolSetting("autoMace", "targetMobs", true);
                    AnticheatTestMod.CONFIG.setModuleBoolSetting("autoMace", "silentAim", true);
                    AnticheatTestMod.CONFIG.setModuleEnabled("silentAim", trial.layout.equals("concurrent-silent"));
                    AnticheatTestMod.CONFIG.setModuleBoolSetting("silentAim", "passiveMobs", true);
                    AnticheatTestMod.CONFIG.setModuleSetting("silentAim", "range", 20.0);
                }
                if (trial.layout.equals("screen-start")) client.setScreen(new InventoryScreen(client.player));
                guardedTicks = 0;
                if (holdsUse(trial)) {
                    client.options.useKey.setPressed(true);
                    KeyBinding.onKeyPressed(InputUtil.Type.MOUSE.createFromCode(GLFW.GLFW_MOUSE_BUTTON_RIGHT));
                }
                phase = 5;
                return;
            }
            if (phase == 5) {
                Trial trial = trials.get(trialIndex);
                trialTicks++;
                if (trial.layout.startsWith("concurrent")) {
                    if (PearlCatchModule.ownsActions(client)) {
                        require(!AutoMaceModule.ownsRotation(), trial.name + ": AutoMace yields throw and cleanup tick");
                        if (PearlCatchModule.lastOutcome() == PearlCatchModule.Outcome.RUNNING && trialTicks >= 2) {
                            require(client.player.getYaw() == YAW && client.player.getPitch() == -90.0F,
                                    trial.name + ": throw angle retained during fall");
                        }
                        guardedTicks++;
                    } else {
                        AnticheatTestMod.CONFIG.setModuleEnabled("autoMace", false);
                        AnticheatTestMod.CONFIG.setModuleEnabled("silentAim", false);
                    }
                }
                if (trial.layout.equals("screen-early") && trialTicks == 2
                        || trial.layout.equals("screen-late") && trialTicks == 4
                        || trial.layout.equals("screen-charge") && trialTicks == 5) {
                    client.setScreen(new InventoryScreen(client.player));
                }
                if (trial.layout.equals("remove-pearl") && trialTicks == 2) {
                    client.player.getInventory().setStack(0, ItemStack.EMPTY);
                    client.getServer().execute(() -> serverPlayer(client.getServer())
                            .getInventory().setStack(0, ItemStack.EMPTY));
                }
                if (trial.layout.equals("release-charge")) {
                    if (trialTicks == 30) client.options.useKey.setPressed(false);
                    if (trialTicks == 32) {
                        client.options.useKey.setPressed(true);
                        KeyBinding.onKeyPressed(InputUtil.Type.MOUSE.createFromCode(GLFW.GLFW_MOUSE_BUTTON_RIGHT));
                    }
                    if (trialTicks == 33) client.options.useKey.setPressed(false);
                }
                if (trial.layout.equals("reactivate") && trialTicks == 30) {
                    AnticheatTestMod.CONFIG.setModuleEnabled(ID, true);
                }
                if (trial.layout.equals("rapid-reactivate") && trialTicks >= 4 && trialTicks <= 10) {
                    AnticheatTestMod.CONFIG.setModuleEnabled(ID, true);
                }
                if (trial.layout.equals("no-cooldown")) {
                    clearCooldowns(client.player.getItemCooldownManager());
                    client.getServer().execute(() -> clearCooldowns(serverPlayer(client.getServer()).getItemCooldownManager()));
                }
                if (trial.layout.equals("cancel-early") && trialTicks == 2
                        || trial.layout.equals("cancel-late") && trialTicks == 4
                        || trial.layout.equals("cancel-charge") && trialTicks == 9) {
                    AnticheatTestMod.CONFIG.setModuleEnabled(ID, false);
                }
                if (trial.layout.equals("remove-charge") && trialTicks == 4) {
                    client.player.getInventory().setStack(1, ItemStack.EMPTY);
                    client.getServer().execute(() -> serverPlayer(client.getServer())
                            .getInventory().setStack(1, ItemStack.EMPTY));
                }
                if (trial.layout.equals("late-cooldown") && trialTicks == 4) {
                    client.player.getItemCooldownManager().set(Items.WIND_CHARGE.getDefaultStack(), 100);
                }
                if (trialTicks < 45) return;
                client.setScreen(null);
                client.options.useKey.setPressed(false);
                require(!AnticheatTestMod.CONFIG.moduleEnabled(ID), trial.name + ": one activation switches off");
                require(client.player.getInventory().getSelectedSlot() == originalSlot(trial), trial.name + ": original slot restored");
                require(client.player.getYaw() == YAW && client.player.getPitch() == PITCH,
                        trial.name + ": original view restored");
                if (!trial.reference) {
                    PearlCatchModule.Outcome expected = expectedOutcome(trial);
                    require(PearlCatchModule.lastOutcome() == expected,
                            trial.name + ": client outcome=" + PearlCatchModule.lastOutcome() + ", expected=" + expected);
                    require(!PearlCatchModule.ownsActions(client), trial.name + ": action ownership released");
                }
                if (trial.layout.startsWith("concurrent")) require(guardedTicks >= 4, trial.name + ": guarded full throw sequence");
                var packets = trace.save(output.resolve(trial.name + "-packets.tsv"));
                checks.add("STATE: " + trial.name + ": alive=" + client.player.isAlive() + ", screen=" + client.currentScreen
                        + ", usingItem=" + client.player.isUsingItem() + ", outgoingUses=" + packets.uses());
                int expectedUses = trial.layout.equals("server-reject") ? 2 : trial.pearls + trial.charges;
                require(packets.uses() == expectedUses, trial.name + ": exact outgoing use count");
                require(packets.conflictingSlots() == 0, trial.name + ": no slot change after use in one wire tick");
                if (expectedUses == 2) {
                    int expected = Double.isFinite(trial.delay) ? Math.max(1, (int) Math.round(trial.delay)) : 1;
                    require(packets.gap() == expected, trial.name + ": exact outgoing tick-end gap=" + packets.gap());
                }
                observation = client.getServer().submit(() -> {
                    Sample result = sample;
                    sample = null;
                    return result;
                });
                phase = 6;
                return;
            }
            if (phase == 6) {
                if (!observation.isDone()) return;
                Sample result = observation.join();
                Trial trial = trials.get(trialIndex);
                require(result.pearls == trial.pearls && result.charges == trial.charges,
                        trial.name + ": server accepted " + result.pearls + " pearl(s), " + result.charges + " charge(s)");
                if (trial.pearls > 0) require(result.pearlLaunch != null, trial.name + ": pearl spawned on server");
                if (trial.charges > 0) require(result.chargeLaunch != null, trial.name + ": wind charge spawned on server");
                checks.add(String.format(Locale.ROOT, "MEASURE: %s: server use gap=%d ticks, max pearl rise=%.3f, max upward speed=%.3f",
                        trial.name, result.chargeTick >= 0 && result.pearlTick >= 0 ? result.chargeTick - result.pearlTick : -1,
                        result.maxHeight, result.maxUpwardVelocity));
                checks.add(String.format(Locale.ROOT, "COLLISION: %s: pearl/charge=%d, pearl/block=%d, largest upward velocity increase=%.6f, events=%s",
                        trial.name, result.pearlChargeCollisions, result.pearlBlockCollisions,
                        result.largestPearlUpwardBoost, result.collisions));
                if (trial.layout.equals("collision")) {
                    require(result.pearlChargeCollisions > 0,
                            trial.name + ": intended projectile pair collision observed on server");
                    checks.add("TRAJECTORY: " + trial.name + ": collision observed; upward boost="
                            + (result.largestPearlUpwardBoost > 0.01) + "; collision does not by itself establish a height boost");
                }
                if (trial.layout.equals("ceiling")) require(result.pearlBlockCollisions > 0 && result.pearlChargeCollisions == 0,
                        trial.name + ": overhead block prevents intended projectile collision despite accepted throws");
                if (trial.layout.equals("server-reject")) require(result.chargeLaunch == null && result.rejectedCharges == 1,
                        trial.name + ": client acceptance does not imply a server charge spawn");
                if (trial.layout.startsWith("concurrent")) {
                    require(result.targetHealth == result.initialTargetHealth,
                            trial.name + ": no AutoMace damage during throw sequence");
                }
                if (trial.reference) referenceSample = result;
                if (seeded && trial.name.startsWith("updated-")) {
                    require(result.pearlLaunch.squaredDistanceTo(referenceSample.pearlLaunch) < 1.0E-12,
                            trial.name + ": pearl launch velocity matches original");
                    require(result.chargeLaunch.squaredDistanceTo(referenceSample.chargeLaunch) < 1.0E-12,
                            trial.name + ": charge launch velocity matches original");
                    // Server scheduling can batch adjacent client ticks differently. Wire delay
                    // is asserted above; compare trajectories only for equal server arrival gaps.
                    if (result.chargeTick - result.pearlTick == referenceSample.chargeTick - referenceSample.pearlTick) {
                        require(Math.abs(result.maxHeight - referenceSample.maxHeight) < 0.25,
                                trial.name + ": equal-gap pearl trajectory matches reference within 0.25 blocks");
                    } else {
                        checks.add("NOT_COMPARED: " + trial.name + ": trajectory pair has different server arrival gaps; outgoing delay and launch velocities verified");
                    }
                }
                trialIndex++;
                phase = 3;
            }
        } catch (Throwable failure) {
            failure.printStackTrace();
            checks.add("FAIL: " + failure);
            finish(client, true);
        }
    }

    private void prepare(MinecraftClient client, Trial trial) {
        client.options.useKey.setPressed(false);
        AnticheatTestMod.CONFIG.setModuleEnabled(ID, false);
        AnticheatTestMod.CONFIG.setModuleEnabled("autoMace", false);
        AnticheatTestMod.CONFIG.setModuleEnabled("silentAim", false);
        client.setScreen(null);
        AnticheatTestMod.CONFIG.setModuleSetting(ID, "chargeDelay", trial.delay);
        AnticheatTestMod.CONFIG.setModuleBoolSetting(ID, "straightUp", trial.straight);
        AnticheatTestMod.CONFIG.setModuleSetting(ID, "minPitch",
                trial.layout.equals("invalid-settings") ? Double.NaN : 45.0);
        preparation = client.getServer().submit(() -> {
            MinecraftServer server = client.getServer();
            ServerPlayerEntity player = serverPlayer(server);
            sample = null;
            List<Entity> projectiles = new ArrayList<>();
            for (Entity entity : server.getOverworld().iterateEntities()) {
                if (entity instanceof net.minecraft.entity.projectile.ProjectileEntity
                        || entity.getCommandTags().contains("pearl_catch_target")) projectiles.add(entity);
            }
            projectiles.forEach(Entity::discard);
            player.changeGameMode(GameMode.SURVIVAL);
            // Keep setup and deliberate ceiling/falling trials independent of player damage.
            player.setInvulnerable(true);
            player.setHealth(player.getMaxHealth());
            player.getHungerManager().setFoodLevel(20);
            server.getCommandManager().parseAndExecute(server.getCommandSource(), "time set noon");
            server.getCommandManager().parseAndExecute(server.getCommandSource(), "weather clear");
            server.getCommandManager().parseAndExecute(server.getCommandSource(), "fill -4 -58 -4 4 -55 4 air");
            if (trial.layout.equals("ceiling")) server.getCommandManager().parseAndExecute(server.getCommandSource(),
                    "fill -4 -58 -4 4 -58 4 stone");
            player.requestTeleport(0.5, trial.layout.startsWith("concurrent") ? -40.0 : -60.0, 0.5);
            player.setVelocity(Vec3d.ZERO);
            player.getInventory().clear();
            player.getInventory().setStack(4, Items.MACE.getDefaultStack());
            if (!trial.layout.equals("missing-pearl")) {
                player.getInventory().setStack(trial.layout.endsWith("pearl-offhand") ? 40 : 0,
                        new ItemStack(Items.ENDER_PEARL, 8));
            }
            if (!trial.layout.equals("missing-charge")) {
                player.getInventory().setStack(trial.layout.endsWith("charge-offhand") ? 40 : 1,
                        new ItemStack(Items.WIND_CHARGE, 8));
            }
            player.getInventory().setSelectedSlot(originalSlot(trial));
            var cooldowns = player.getItemCooldownManager();
            cooldowns.remove(cooldowns.getGroup(Items.ENDER_PEARL.getDefaultStack()));
            cooldowns.remove(cooldowns.getGroup(Items.WIND_CHARGE.getDefaultStack()));
            if (trial.layout.equals("pearl-cooldown")) cooldowns.set(Items.ENDER_PEARL.getDefaultStack(), 100);
            if (trial.layout.equals("charge-cooldown")) cooldowns.set(Items.WIND_CHARGE.getDefaultStack(), 100);
            player.currentScreenHandler.sendContentUpdates();
            Sample next = new Sample();
            next.rejectCharge = trial.layout.equals("server-reject");
            if (trial.layout.startsWith("concurrent")) {
                server.getCommandManager().parseAndExecute(server.getCommandSource(),
                        "summon minecraft:cow 0.5 -43 2.4 {NoAI:1b,NoGravity:1b,Silent:1b,Tags:[\"pearl_catch_target\"]}");
                for (Entity entity : server.getOverworld().iterateEntities()) {
                    if (entity instanceof LivingEntity living && entity.getCommandTags().contains("pearl_catch_target")) {
                        next.target = living;
                        next.initialTargetHealth = living.getHealth();
                        next.targetHealth = living.getHealth();
                    }
                }
                if (next.target == null) throw new AssertionError("Missing concurrent AutoMace target");
            }
            next.initialPearls = player.getStatHandler().getStat(Stats.USED, Items.ENDER_PEARL);
            next.initialCharges = player.getStatHandler().getStat(Stats.USED, Items.WIND_CHARGE);
            sample = next;
        });
    }

    private static ServerPlayerEntity serverPlayer(MinecraftServer server) {
        return server.getPlayerManager().getPlayerList().getFirst();
    }

    private static void clearCooldowns(net.minecraft.entity.player.ItemCooldownManager cooldowns) {
        cooldowns.remove(cooldowns.getGroup(Items.ENDER_PEARL.getDefaultStack()));
        cooldowns.remove(cooldowns.getGroup(Items.WIND_CHARGE.getDefaultStack()));
    }

    private static PearlCatchModule.Outcome expectedOutcome(Trial trial) {
        return switch (trial.layout) {
            case "missing-pearl", "missing-charge", "pearl-cooldown", "charge-cooldown", "rapid-reactivate" -> PearlCatchModule.Outcome.UNAVAILABLE;
            case "cancel-early", "cancel-late", "screen-start", "screen-early", "screen-late" -> PearlCatchModule.Outcome.CANCELLED;
            case "remove-pearl" -> PearlCatchModule.Outcome.PEARL_FAILED;
            case "remove-charge", "late-cooldown" -> PearlCatchModule.Outcome.CHARGE_FAILED;
            default -> PearlCatchModule.Outcome.THROWS_ACCEPTED;
        };
    }

    private void observe(MinecraftServer server) {
        Sample current = sample;
        if (current == null || server.getPlayerManager().getPlayerList().isEmpty()) return;
        ServerPlayerEntity player = serverPlayer(server);
        if (current.target != null) current.targetHealth = Math.min(current.targetHealth, current.target.getHealth());
        current.pearls = player.getStatHandler().getStat(Stats.USED, Items.ENDER_PEARL) - current.initialPearls;
        current.charges = player.getStatHandler().getStat(Stats.USED, Items.WIND_CHARGE) - current.initialCharges;
        if (current.pearls > 0 && current.pearlTick < 0) current.pearlTick = server.getTicks();
        if (current.charges > 0 && current.chargeTick < 0) current.chargeTick = server.getTicks();
        for (Entity entity : server.getOverworld().iterateEntities()) {
            if (entity instanceof EnderPearlEntity) {
                current.maxHeight = Math.max(current.maxHeight, entity.getY() + 60.0);
                current.maxUpwardVelocity = Math.max(current.maxUpwardVelocity, entity.getVelocity().y);
                if (current.previousPearlId == entity.getId()) current.largestPearlUpwardBoost = Math.max(
                        current.largestPearlUpwardBoost, entity.getVelocity().y - current.previousPearlVertical);
                current.previousPearlId = entity.getId();
                current.previousPearlVertical = entity.getVelocity().y;
            }
        }
    }

    /** Test-only observation of vanilla collision dispatch; never changes projectile behavior. */
    public static void recordCollision(Entity projectile, HitResult hit) {
        Sample current = instance == null ? null : instance.sample;
        if (current == null || projectile.getEntityWorld().isClient()
                || !(projectile instanceof EnderPearlEntity || projectile instanceof WindChargeEntity)) return;
        Entity other = hit instanceof EntityHitResult entityHit ? entityHit.getEntity() : null;
        current.collisions.add(projectile.getType().toString() + " -> "
                + (other == null ? hit.getType() : other.getType()) + " at " + hit.getPos());
        if (projectile instanceof EnderPearlEntity && other instanceof WindChargeEntity
                || projectile instanceof WindChargeEntity && other instanceof EnderPearlEntity) current.pearlChargeCollisions++;
        if (projectile instanceof EnderPearlEntity && hit.getType() == HitResult.Type.BLOCK) current.pearlBlockCollisions++;
    }

    public static boolean rejectServerCharge() {
        Sample current = instance == null ? null : instance.sample;
        if (current == null || !current.rejectCharge) return false;
        current.rejectedCharges++;
        return true;
    }

    /** Reference launch physics with the minimum one-tick scheduling contract. */
    private void referenceTick(MinecraftClient client) {
        if (referenceStage < 0 || client.player == null || client.interactionManager == null) return;
        Trial trial = trials.get(trialIndex);
        var player = client.player;
        if (referenceStage == 4) {
            player.getInventory().setSelectedSlot(4);
            player.setYaw(YAW);
            player.setPitch(PITCH);
            referenceStage = -1;
            return;
        }
        if (referenceStage == 0) {
            referenceStage = 1;
            return;
        }
        player.setYaw(YAW);
        player.setPitch(trial.straight ? -90.0F : -45.0F);
        if (referenceStage == 1) {
            referenceStage = 2;
            return;
        }
        if (referenceStage == 2) {
            referenceThrow(client, Items.ENDER_PEARL, 0);
            referenceWait = Math.max(1, (int) Math.round(trial.delay));
            referenceStage = 3;
            if (referenceWait > 0) return;
        } else if (--referenceWait > 0) return;
        referenceThrow(client, Items.WIND_CHARGE, 1);
        referenceStage = 4;
    }

    private static void referenceThrow(MinecraftClient client, Item item, int slot) {
        Hand hand = client.player.getOffHandStack().isOf(item) ? Hand.OFF_HAND : Hand.MAIN_HAND;
        if (hand == Hand.MAIN_HAND) client.player.getInventory().setSelectedSlot(slot);
        client.interactionManager.interactItem(client.player, hand);
        client.player.swingHand(hand);
    }

    private void require(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
        checks.add("PASS: " + description);
    }

    private void finish(MinecraftClient client, boolean failed) {
        finished = true;
        client.options.useKey.setPressed(false);
        referenceStage = -1;
        AnticheatTestMod.CONFIG.setModuleEnabled(ID, false);
        try {
            Files.createDirectories(output);
            Files.write(output.resolve("checks.txt"), checks);
            Files.writeString(output.resolve("result.txt"), failed ? "FAIL" : "PASS");
        } catch (Exception failure) {
            failure.printStackTrace();
        }
        client.scheduleStop();
    }
}
