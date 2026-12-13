package dev.mccheat.check;

import dev.mccheat.AnticheatTestMod;
import dev.mccheat.AutoMaceModule;
import dev.mccheat.InjectionBridge;
import dev.mccheat.ModuleCatalog;
import dev.mccheat.ModScreen;
import com.mojang.authlib.GameProfile;
import com.google.gson.Gson;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.client.gui.screen.world.CreateWorldScreen;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.NetworkSide;
import net.minecraft.item.Items;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractEntityC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.network.packet.c2s.play.ClientTickEndC2SPacket;
import net.minecraft.network.packet.c2s.common.SyncedClientOptions;
import net.minecraft.network.packet.s2c.play.PlayerListS2CPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ConnectedClientData;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.Hand;
import net.minecraft.world.Difficulty;
import net.minecraft.world.GameMode;
import net.minecraft.world.gen.WorldPresets;

import java.lang.reflect.Method;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Verifies the production tick path against real entities and server damage in Minecraft. */
public final class AutoMaceCheck implements ClientModInitializer {
    private static AutoMaceCheck instance;
    private static final String ID = "autoMace";
    private static final float START_YAW = 90.0F;
    private static final boolean MANUAL_AIM = Boolean.getBoolean("matictf.autoMaceCheck.manualAim");
    private final Path output = Path.of(System.getProperty("matictf.autoMaceCheck.output"));
    private final Path profile = Path.of(System.getProperty("matictf.autoMaceCheck.profile"));
    private final List<String> checks = new ArrayList<>();
    private final List<Trial> trials = List.of(
            new Trial("stationary-off-crosshair", true),
            new Trial("directly-below", true),
            new Trial("strafing-right", true),
            new Trial("strafing-left", true),
            new Trial("moving-target-stops", true),
            new Trial("moving-target-client-stall", true),
            new Trial("vertical-motion", true),
            new Trial("slow-acquisition", true),
            new Trial("stay-on-mace", true),
            new Trial("invalid-settings", true),
            new Trial("direct-response", true),
            new Trial("profile-stationary", true),
            new Trial("profile-strafing-right", true),
            new Trial("profile-strafing-left", true),
            new Trial("profile-vertical-motion", true),
            new Trial("profile-directly-below", true),
            new Trial("profile-short-drop", true),
            new Trial("yaw-wrap", true),
            new Trial("silent-stationary", true),
            new Trial("silent-strafing-right", true),
            new Trial("silent-strafing-left", true),
            new Trial("silent-vertical-motion", true),
            new Trial("silent-directly-below", true),
            new Trial("silent-profile-short-drop", true),
            new Trial("silent-camera-input", true),
            new Trial("silent-yaw-wrap", true),
            new Trial("silent-camera-revolution", true),
            new Trial("silent-aim-priority", true),
            new Trial("silent-aim-disabled-mid-drop", false),
            new Trial("silent-module-disabled-mid-drop", false),
            new Trial("blocked-by-wall", false),
            new Trial("outside-reach", false),
            new Trial("fov-limited", false),
            new Trial("range-limited", false),
            new Trial("mobs-disabled", false),
            new Trial("aim-disabled", false),
            new Trial("no-mace", false),
            new Trial("shield-stun-separated", true),
            new Trial("shield-stun-legacy", true),
            new Trial("shield-stun-cooldown", false),
            new Trial("shield-stun-delay", false),
            new Trial("shield-stun-initial-cooldown", false),
            new Trial("shield-stun-target-lost", false),
            new Trial("shield-stun-hooks", true),
            new Trial("module-disabled", false)).stream().filter(trial -> {
                String selected = System.getProperty("matictf.autoMaceCheck.trials", "");
                return selected.isBlank() || List.of(selected.split(",")).contains(trial.name);
            }).toList();
    private final List<String> trace = new ArrayList<>();
    private int phase;
    private int ticks;
    private int trialIndex;
    private boolean finished;
    private CompletableFuture<Void> preparation;
    private CompletableFuture<Sample> observation;
    private volatile Sample sample;
    private final long startedAt = System.currentTimeMillis();
    private float previousYaw;
    private float previousPitch;
    private double previousTurn;
    private double maxTurn;
    private double maxTurnIncrease;
    private int turnSamples;
    private boolean crossedYawBoundary;
    private float expectedCameraYaw;
    private float expectedCameraPitch;
    private int clientMovesThisTick;
    private int maxClientMovesPerTick;
    private boolean cameraInputApplied;
    private OtherClientPlayerEntity shieldTarget;
    private int attacksThisClientTick;
    private int maxAttacksPerClientTick;
    private int slotsAfterAttack;
    private boolean removedShieldTarget;
    private boolean recordedClientLook;
    private float previousClientLookYaw;
    private float previousClientLookPitch;
    private int duplicateClientLooks;
    private volatile boolean observedMovingTarget;
    private boolean observedMotionUncertainty;
    private boolean observedMotionRecovery;
    private boolean clientStallApplied;
    private boolean teleportAcknowledged;
    private int teleportAcknowledgedAge;
    private final ConcurrentLinkedQueue<MovementKey> activeMovementPackets = new ConcurrentLinkedQueue<>();
    private final Gson diagnosticsJson = new Gson();
    private LiveMaceLog diagnosticLog;
    private volatile Exception diagnosticError;

    private record MovementKey(boolean position, boolean look, double x, double y, double z,
                               float yaw, float pitch, boolean ground, boolean collision) {
        static MovementKey of(PlayerMoveC2SPacket packet) {
            return new MovementKey(packet.changesPosition(), packet.changesLook(),
                    packet.getX(0.0), packet.getY(0.0), packet.getZ(0.0),
                    packet.getYaw(0.0F), packet.getPitch(0.0F), packet.isOnGround(), packet.horizontalCollision());
        }
    }

    private record Trial(String name, boolean expectDamage) {
        boolean silent() { return name.startsWith("silent-"); }
        boolean profile() { return name.startsWith("profile-") || name.startsWith("silent-profile-"); }
        boolean shield() { return name.startsWith("shield-stun-"); }
        int expectedAttacks() {
            if (name.equals("shield-stun-initial-cooldown")) return 0;
            if (shield()) return expectDamage ? 2 : 1;
            return expectDamage ? 1 : 0;
        }
    }

    /** Written on the server thread and read only after a server-task barrier. */
    private static final class Sample {
        LivingEntity target;
        int damageBefore;
        int damage;
        int hitTicks;
        int attacks;
        int swings;
        int startTick;
        int targetStopTick = -1;
        float healthBefore;
        float lowestHealth;
        double yawErrorAtHit = Double.NaN;
        int attacksAlignedAtReceipt;
        int attacksAlignedWithFollowingMovement;
        int attacksAlignedAtFollowingPose;
        int attacksWithFollowingMovement;
        double fallAtHit;
        float lastHealth;
        Trial trial;
        Vec3d attackEye;
        Box attackBox;
        double attackReach;
        boolean awaitingAttackLook;
        int movesThisTick;
        int observedClientTicks;
        boolean attackAfterMovement;
        volatile boolean observeRotations;
        float previousServerYaw;
        float previousServerPitch;
        double previousServerTurn;
        double maxServerTurn;
        double maxServerAcceleration;
        double maxRawServerYawStep;
        int duplicateLooks;
        int activeMovementSamples;
        int unmatchedActiveMovementSamples;
        double setupInclusiveMaxTurn;
        double setupInclusiveMaxAcceleration;
        double previousSetupInclusiveTurn;
        final List<String> weapons = new ArrayList<>();
        boolean firstAttackBlocked;
        int firstAttackClientTick = -1;
        int lastAttackClientTick = -1;
    }

    @Override
    public void onInitializeClient() {
        instance = this;
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ServerTickEvents.START_SERVER_TICK.register(this::moveTarget);
        ServerTickEvents.END_SERVER_TICK.register(this::observe);
    }

    private void tick(MinecraftClient client) {
        if (finished) return;
        try {
            if (diagnosticError != null) throw new IllegalStateException("Incomplete regression observations", diagnosticError);
            if (phase == 6) {
                maxClientMovesPerTick = Math.max(maxClientMovesPerTick, clientMovesThisTick);
                clientMovesThisTick = 0;
            }
            if (System.currentTimeMillis() - startedAt > 360_000) {
                throw new AssertionError("Timeout: phase=" + phase + ", trial=" + trialIndex);
            }
            if (phase == 0) {
                if (trials.isEmpty()) throw new AssertionError("No matching trials selected");
                if (client.currentScreen == null || client.getOverlay() != null) return;
                if (!InjectionBridge.isActive()) {
                    String build = System.getProperty("matictf.injectable.build");
                    if (build == null || !InjectionBridge.attach(build).startsWith("OK|ACTIVE|")) {
                        throw new AssertionError("Deferred client activation failed");
                    }
                }
                Files.createDirectories(output);
                diagnosticLog = new LiveMaceLog(output);
                client.options.pauseOnLostFocus = false;
                client.options.getViewDistance().setValue(3);
                client.options.getMaxFps().setValue(60);
                if (Files.exists(client.runDirectory.toPath().resolve("saves/AutoMace Check/level.dat"))) {
                    client.createIntegratedServerLoader().start("AutoMace Check", () -> {});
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
                creator.setWorldName("AutoMace Check");
                creator.setGameMode(WorldCreator.Mode.CREATIVE);
                creator.setCheatsEnabled(true);
                creator.setDifficulty(Difficulty.NORMAL);
                creator.setGenerateStructures(false);
                creator.setSeed("0");
                creator.getNormalWorldTypes().stream().filter(type -> type.preset().matchesKey(WorldPresets.FLAT))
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
                }
                if (MANUAL_AIM) verifyManualSettings();
                else {
                verifyProfile();
                verifySettingsVisibility(client);
                verifyReceivedMotion();
                verifyMotionSampleTiming(client);
                verifyCorrectionReset(client);
                verifyPreparedRay(client);
                verifyLifecycle(client);
                }
                client.setScreen(null);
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
                if (++ticks < 30) return;
                if (trial().shield()) installShieldTarget(client);
                require(client.player.isOnGround(), trial().name + ": starts on the ground");
                client.player.getInventory().setSelectedSlot(4);
                setStartRotation(client);
                client.gameRenderer.updateCrosshairTarget(1.0F);
                require(!(client.crosshairTarget instanceof net.minecraft.util.hit.EntityHitResult),
                        trial().name + ": target starts outside the crosshair");
                teleportAcknowledged = false;
                preparation = client.getServer().submit(() -> {
                    ServerPlayerEntity player = serverPlayer(client.getServer());
                    player.fallDistance = 0.0;
                    player.requestTeleport(0.5, trial().name.endsWith("short-drop") || trial().shield() ? -54.0 : -44.0, 0.5);
                    player.setVelocity(Vec3d.ZERO);
                    if (trial().name.endsWith("directly-below")) {
                        sample.target.setPosition(0.5, -60.0, 0.5);
                        sample.target.setVelocity(Vec3d.ZERO);
                    }
                    sample.startTick = client.getServer().getTicks();
                });
                ticks = 0;
                phase = 5;
                return;
            }
            if (phase == 5) {
                if (!preparation.isDone()) return;
                preparation.join();
                if (!teleportAcknowledged || client.player.age <= teleportAcknowledgedAge) return;
                require(teleportAcknowledged, trial().name + ": teleport acknowledged before airborne activation");
                double dropThreshold = trial().name.endsWith("short-drop") || trial().shield() ? -56.0 : -50.0;
                if (client.player.getY() < dropThreshold && ++ticks < 20) return;
                require(client.player.getY() > dropThreshold, trial().name + ": real drop started");
                setStartRotation(client);
                client.gameRenderer.updateCrosshairTarget(1.0F);
                require(!(client.crosshairTarget instanceof net.minecraft.util.hit.EntityHitResult),
                        trial().name + ": airborne activation starts without an entity crosshair target");
                AnticheatTestMod.CONFIG.setModuleEnabled(ID, !trial().name.equals("module-disabled"));
                if (trial().name.equals("shield-stun-initial-cooldown")) client.player.resetTicksSinceLastAttack();
                previousYaw = client.player.getYaw();
                previousPitch = client.player.getPitch();
                previousTurn = 0.0;
                expectedCameraYaw = previousYaw;
                expectedCameraPitch = previousPitch;
                sample.observeRotations = true;
                clientMovesThisTick = 0;
                maxClientMovesPerTick = 0;
                attacksThisClientTick = 0;
                maxAttacksPerClientTick = 0;
                slotsAfterAttack = 0;
                removedShieldTarget = false;
                recordedClientLook = false;
                duplicateClientLooks = 0;
                observedMovingTarget = false;
                observedMotionUncertainty = false;
                observedMotionRecovery = false;
                clientStallApplied = false;
                activeMovementPackets.clear();
                cameraInputApplied = false;
                maxTurn = 0.0;
                maxTurnIncrease = 0.0;
                turnSamples = 0;
                crossedYawBoundary = false;
                ticks = 0;
                phase = 6;
                return;
            }
            if (phase == 6) {
                if (MANUAL_AIM) {
                    require(!AutoMaceModule.ownsRotation(), trial().name + ": AutoMace never owns rotation");
                    require(client.player.getYaw() == expectedCameraYaw && client.player.getPitch() == expectedCameraPitch,
                            trial().name + ": AutoMace preserves supplied manual aim");
                }
                if (!clientStallApplied && observedMovingTarget && trial().name.equals("moving-target-client-stall")) {
                    clientStallApplied = true;
                    Thread.sleep(350);
                }
                if (trial().name.equals("shield-stun-initial-cooldown")) client.player.resetTicksSinceLastAttack();
                if (trial().name.equals("shield-stun-target-lost") && !removedShieldTarget
                        && client.player.getAttackCooldownProgress(0.5F) < 0.5F) {
                    client.world.removeEntity(shieldTarget.getId(), Entity.RemovalReason.DISCARDED);
                    removedShieldTarget = true;
                }
                if (trial().name.equals("silent-aim-priority")) {
                    AnticheatTestMod.CONFIG.setModuleEnabled("silentAim", AutoMaceModule.ownsRotation());
                }
                if (ticks == 2 && trial().name.equals("silent-aim-disabled-mid-drop")) {
                    AnticheatTestMod.CONFIG.setModuleBoolSetting(ID, "aimAssist", false);
                }
                if (ticks == 2 && trial().name.equals("silent-module-disabled-mid-drop")) {
                    AnticheatTestMod.CONFIG.setModuleEnabled(ID, false);
                }
                if (!cameraInputApplied && AutoMaceModule.ownsRotation()
                        && trial().name.equals("silent-camera-input")) {
                    expectedCameraYaw += 7.5F;
                    expectedCameraPitch -= 4.5F;
                    client.player.setYaw(expectedCameraYaw);
                    client.player.setPitch(expectedCameraPitch);
                    cameraInputApplied = true;
                }
                if (!cameraInputApplied && AutoMaceModule.ownsRotation()
                        && trial().name.equals("silent-camera-revolution")) {
                    expectedCameraYaw += 360.0F;
                    client.player.setYaw(expectedCameraYaw);
                    cameraInputApplied = true;
                }
                if (trial().silent()) {
                    require(Math.abs(MathHelper.wrapDegrees(client.player.getYaw() - expectedCameraYaw)) < 0.001
                                    && Math.abs(client.player.getPitch() - expectedCameraPitch) < 0.001,
                             trial().name + ": camera preserves manual look at tick " + ticks
                                     + " observed=" + client.player.getYaw() + "," + client.player.getPitch()
                                     + " expected=" + expectedCameraYaw + "," + expectedCameraPitch);
                }
                if (trial().name.contains("strafing") && ticks < 30 && client.player.fallDistance > 8.0) {
                    Entity target = client.world.getEntityById(sample.target.getId());
                    Vec3d received = target.getInterpolator() == null ? target.getEntityPos() : target.getInterpolator().getLerpedPos();
                    trace.add(String.format(Locale.ROOT, "TRACE: %s age=%d eye=%s yaw=%.3f pitch=%.3f received=%s",
                            trial().name, client.player.age, client.player.getEyePos(), client.player.getYaw(),
                            client.player.getPitch(), received));
                }
                float currentYaw = client.player.getYaw();
                crossedYawBoundary |= (previousYaw <= 180.0F && currentYaw > 180.0F)
                        || (previousYaw >= -180.0F && currentYaw < -180.0F)
                        || Math.abs(currentYaw - previousYaw) > 180.0F;
                double turn = Math.hypot(MathHelper.wrapDegrees(client.player.getYaw() - previousYaw),
                        client.player.getPitch() - previousPitch);
                maxTurn = Math.max(maxTurn, turn);
                maxTurnIncrease = Math.max(maxTurnIncrease, turn - previousTurn);
                previousYaw = client.player.getYaw();
                previousPitch = client.player.getPitch();
                previousTurn = turn;
                turnSamples++;
                if (++ticks < 55) {
                    if (MANUAL_AIM) supplyManualAim(client);
                    return;
                }
                Trial trial = trial();
                if (trial.name.equals("moving-target-stops")) {
                    require(observedMovingTarget, trial.name + ": moving target was observed before its stop");
                }
                if (trial.name.equals("moving-target-client-stall")) {
                    require(clientStallApplied, trial.name + ": client stalled after observed target movement");
                    require(observedMotionUncertainty, trial.name + ": delayed motion was rejected after the stall");
                    require(observedMotionRecovery, trial.name + ": fresh target updates recovered ordinary tracking");
                }
                if (trial.name.equals("silent-camera-input") || trial.name.equals("silent-camera-revolution")) {
                    require(cameraInputApplied, trial.name + ": manual look input applied during active assisted aiming");
                }
                require(Float.isFinite(client.player.getYaw()) && Float.isFinite(client.player.getPitch()),
                        trial.name + ": view remains finite");
                require(turnSamples >= 55, trial.name + ": full drop observed for turn limits");
                if (!MANUAL_AIM) {
                require(maxTurn <= configuredLimit("aimSpeed") + 0.001,
                        trial.name + ": combined yaw/pitch obeys configured speed");
                require(maxTurnIncrease <= configuredLimit("aimAcceleration") + 0.001,
                         trial.name + ": turn speed increase obeys configured acceleration");
                }
                checks.add(String.format(Locale.ROOT, "MEASURE: %s maxTurn=%.4f maxIncrease=%.4f samples=%d",
                        trial.name, maxTurn, maxTurnIncrease, turnSamples));
                if (trial.name.equals("yaw-wrap")) {
                    require(crossedYawBoundary, "yaw-wrap: rotation crosses the 180-degree boundary");
                    require(Math.abs(MathHelper.wrapDegrees(client.player.getYaw() - 179.0F)) < 5.0,
                            "yaw-wrap: takes the short turn across the boundary");
                }
                boolean stay = trial.name.equals("stay-on-mace");
                require(client.player.getInventory().getSelectedSlot() == (stay ? 0 : 4),
                        trial.name + ": " + (stay ? "stays on mace" : "original slot restored"));
                if (!MANUAL_AIM && !trial.expectDamage && !trial.name.equals("outside-reach") && !trial.shield()) {
                    require(Math.abs(MathHelper.wrapDegrees(client.player.getYaw() - START_YAW)) < 0.001,
                            trial.name + ": camera left alone");
                }
                AnticheatTestMod.CONFIG.setModuleEnabled(ID, false);
                observation = client.getServer().submit(() -> {
                    Sample result = sample;
                    sample = null;
                    return result;
                });
                phase = 7;
                return;
            }
            if (phase == 7) {
                if (!observation.isDone()) return;
                Sample result = observation.join();
                Trial trial = trial();
                checks.add(String.format(Locale.ROOT,
                        "MEASURE: %s damage=%.1f health=%.1f->%.1f hitTicks=%d yawError=%.3f attackReceiptAligned=%d/%d followingMovementFromAttackEyeAligned=%d/%d followingPoseAligned=%d/%d fall=%.3f",
                          trial.name, result.damage / 10.0, result.healthBefore, result.lowestHealth,
                          result.hitTicks, result.yawErrorAtHit, result.attacksAlignedAtReceipt, result.attacks,
                          result.attacksAlignedWithFollowingMovement, result.attacksWithFollowingMovement,
                          result.attacksAlignedAtFollowingPose, result.attacksWithFollowingMovement, result.fallAtHit));
                if (trial.shield()) checks.add("WEAPONS: " + trial.name + ": " + result.weapons
                        + ", raisedShieldAtFirstAttack=" + result.firstAttackBlocked);
                if (trial.shield()) checks.addAll(trace);
                if (!trial.shield() && (result.attacksAlignedAtReceipt != result.attacks
                        || (result.damage > 0) != trial.expectDamage)) checks.addAll(trace);
                if (!trial.shield() || trial.expectDamage || trial.expectedAttacks() == 0) {
                    require((result.damage > 0) == trial.expectDamage, trial.name + ": server damage=" + result.damage);
                    require((result.lowestHealth < result.healthBefore) == trial.expectDamage,
                            trial.name + ": server target health confirms result");
                }
                require(result.attacks == trial.expectedAttacks(),
                         trial.name + ": server receives the expected number of attacks");
                require(result.swings == result.attacks,
                        trial.name + ": exactly one main-hand swing per attack reaches server");
                require(!result.attackAfterMovement, trial.name + ": attack precedes movement in its client tick");
                require(maxClientMovesPerTick <= 1,
                        trial.name + ": no extra movement packets added (max=" + maxClientMovesPerTick + ")");
                require(result.activeMovementSamples > 0,
                        trial.name + ": server rotation samples match movement packets emitted during the active trial");
                require(result.unmatchedActiveMovementSamples == 0,
                        trial.name + ": no unmatched movement packets inside the active server observation");
                checks.add("LOOKS: " + trial.name + ": client duplicates=" + duplicateClientLooks
                        + ", server duplicates=" + result.duplicateLooks);
                require(duplicateClientLooks == 0, trial.name + ": no duplicate outgoing look updates");
                require(maxAttacksPerClientTick <= 1, trial.name + ": at most one attack in each client tick");
                require(slotsAfterAttack == 0, trial.name + ": no slot packet after an attack in the same client tick");
                require(result.attacksWithFollowingMovement == result.attacks,
                        trial.name + ": each attack has a separately observed following movement");
                require(result.attacksAlignedAtFollowingPose == result.attacks,
                        trial.name + ": following movement alignment measured at its own received position");
                if (result.attacks > 0) {
                    require(result.attacksAlignedAtReceipt == result.attacks,
                            trial.name + ": server look intersects target at attack receipt");
                    checks.add("ATTACK_RECEIPT: " + trial.name + ": " + result.attacksAlignedAtReceipt + "/"
                            + result.attacks + " intersect before following movement; later looks cannot change this count");
                }
                if (trial.shield()) {
                    require(shieldTarget != null, trial.name + ": shield-bearing player target exercised");
                    require(result.weapons.equals(trial.expectedAttacks() == 0 ? List.of()
                                    : trial.expectedAttacks() == 1 ? List.of("axe") : List.of("axe", "mace")),
                            trial.name + ": expected server weapon sequence=" + result.weapons);
                    if (result.attacks > 0) require(result.firstAttackBlocked, trial.name + ": first axe attack reaches raised shield");
                    if (result.attacks == 2) require(result.lastAttackClientTick > result.firstAttackClientTick,
                            trial.name + ": axe and mace separated by a client tick boundary");
                    if (trial.name.equals("shield-stun-target-lost")) require(removedShieldTarget,
                            trial.name + ": pending follow-up cancelled when target disappears");
                    client.world.removeEntity(shieldTarget.getId(), Entity.RemovalReason.DISCARDED);
                    shieldTarget = null;
                }
                if (trial.silent() && trial.expectDamage) {
                    checks.add(String.format(Locale.ROOT,
                            "MEASURE: %s serverTurn=%.4f serverIncrease=%.4f rawYaw=%.4f finalLook=%.4f,%.4f expected=%.4f,%.4f activePacketSamples=%d setupInclusiveTurn=%.4f setupInclusiveIncrease=%.4f",
                             trial.name, result.maxServerTurn, result.maxServerAcceleration,
                             result.maxRawServerYawStep, result.previousServerYaw, result.previousServerPitch,
                             expectedCameraYaw, expectedCameraPitch, result.activeMovementSamples,
                             result.setupInclusiveMaxTurn, result.setupInclusiveMaxAcceleration));
                    require(result.maxServerTurn <= configuredLimit("aimSpeed") + 0.001,
                            trial.name + ": server rotation obeys speed limit");
                    require(result.maxServerAcceleration <= configuredLimit("aimAcceleration") + 0.001,
                            trial.name + ": server rotation obeys acceleration limit");
                    require(result.maxRawServerYawStep <= configuredLimit("aimSpeed") + 0.001,
                            trial.name + ": unwrapped yaw returns without a modulo snap");
                    require(Math.abs(MathHelper.wrapDegrees(result.previousServerYaw - expectedCameraYaw)) < 0.001
                                    && Math.abs(result.previousServerPitch - expectedCameraPitch) < 0.001,
                            trial.name + ": server returns to manual look while stationary after landing");
                }
                if (trial.expectDamage) {
                    require(trial.shield() ? result.hitTicks >= 1 && result.hitTicks <= result.attacks : result.hitTicks == 1,
                            trial.name + ": damage observations match the allowed attack sequence");
                    require(result.fallAtHit >= 3.0, trial.name + ": hit qualified as a mace smash");
                }
                trialIndex++;
                phase = 3;
            }
        } catch (Throwable failure) {
            failure.printStackTrace();
            checks.addAll(trace);
            checks.add("FAIL: " + failure);
            finish(client, true);
        }
    }

    private Trial trial() {
        return trials.get(trialIndex);
    }

    private void verifyManualSettings() throws Exception {
        var module = ModuleCatalog.find(ID);
        require(module.settings().stream().noneMatch(setting -> setting.key().startsWith("aim")
                || setting.key().equals("silentAim")), "manual: removed aiming settings are absent");
        var before = java.util.Map.ofEntries(
                java.util.Map.entry("minFall", 3.0), java.util.Map.entry("attackDelay", 100.0),
                java.util.Map.entry("densityThreshold", 7.0), java.util.Map.entry("targetPlayers", 1.0),
                java.util.Map.entry("targetMobs", 0.0), java.util.Map.entry("stunSlam", 0.0),
                java.util.Map.entry("twoTickStunSlam", 1.0), java.util.Map.entry("axeShowTicks", 1.0),
                java.util.Map.entry("onlyAxe", 0.0), java.util.Map.entry("chainSlams", 1.0),
                java.util.Map.entry("slamMinFall", 1.5), java.util.Map.entry("autoSwitchMace", 1.0),
                java.util.Map.entry("detectMace", 1.0), java.util.Map.entry("requireFullCooldown", 1.0),
                java.util.Map.entry("stayOnMace", 0.0));
        require(module.settings().size() == before.size(), "manual: every non-aim setting retained");
        for (var setting : module.settings()) {
            require(before.containsKey(setting.key()) && before.get(setting.key()) == setting.initial(),
                    "manual: retained setting unchanged: " + setting.key());
        }
        AnticheatTestMod.CONFIG.setModuleSetting(ID, "attackDelay", 237);
        AnticheatTestMod.CONFIG.saveProfile("manual-aim-roundtrip");
        AnticheatTestMod.CONFIG.setModuleSetting(ID, "attackDelay", 0);
        AnticheatTestMod.CONFIG.loadProfile("manual-aim-roundtrip");
        require(AnticheatTestMod.CONFIG.getModuleSetting(ID, "attackDelay", -1) == 237,
                "manual: remaining settings persist across profile save/load");
        // Old profiles must not restore removed rotation behavior.
        AnticheatTestMod.CONFIG.setModuleBoolSetting(ID, "aimAssist", true);
        AnticheatTestMod.CONFIG.setModuleBoolSetting(ID, "silentAim", true);
        require(!AutoMaceModule.ownsRotation(), "manual: legacy aiming flags cannot restore rotation ownership");
    }

    private void supplyManualAim(MinecraftClient client) {
        if (trial().name.equals("aim-disabled") || sample == null) return;
        Entity target = client.world.getEntityById(sample.target.getId());
        if (target == null) return;
        Vec3d received = target.getInterpolator() == null ? target.getEntityPos() : target.getInterpolator().getLerpedPos();
        Box box = target.getBoundingBox().offset(received.subtract(target.getEntityPos()));
        Vec3d position = client.player.getEntityPos();
        Vec3d next = position.add(client.player.getVelocity());
        if (next.y < -60) next = new Vec3d(next.x, -60, next.z);
        Vec3d eye = next.add(0, client.player.getEyePos().y - position.y, 0);
        Vec3d delta = new Vec3d(box.getCenter().x, box.minY + box.getLengthY() * .65, box.getCenter().z).subtract(eye);
        client.player.setYaw((float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90));
        client.player.setPitch((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalLength())));
        expectedCameraYaw = client.player.getYaw();
        expectedCameraPitch = client.player.getPitch();
        client.gameRenderer.updateCrosshairTarget(1);
    }

    private void verifyReceivedMotion() throws Exception {
        Method estimate = AutoMaceModule.class.getDeclaredMethod("receivedMotion", Vec3d.class,
                int.class, Vec3d.class, int.class);
        estimate.setAccessible(true);
        // Captured NCP latency-strafe: unequal server batches arrived two client
        // ticks apart each. The old estimate fell to .1023 while the target's
        // actual server speed remained above .20 blocks/tick.
        Vec3d motion = (Vec3d) estimate.invoke(null, new Vec3d(.20458984375, 0, 0), 2,
                new Vec3d(.517822265625, 0, 0), 2);
        require(Math.abs(motion.x - .18060302734375) < 1e-12,
                "received motion: uneven captured batches retain their combined displacement and duration");
        motion = (Vec3d) estimate.invoke(null, new Vec3d(-.2, 0, 0), 1, new Vec3d(.4, 0, 0), 2);
        require(Math.abs(motion.x + .2) < 1e-12,
                "received motion: a reversal does not retain the prior direction");
        motion = (Vec3d) estimate.invoke(null, new Vec3d(.4, 0, 0), 2, Vec3d.ZERO, 0);
        require(Math.abs(motion.x - .2) < 1e-12,
                "received motion: first measured update uses its own duration");
        motion = (Vec3d) estimate.invoke(null, new Vec3d(.4, 0, 0), 2, new Vec3d(4, 0, 0), 9);
        require(Math.abs(motion.x - .2) < 1e-12,
                "received motion: old history cannot contaminate a fresh update");
    }

    private void verifyMotionSampleTiming(MinecraftClient client) throws Exception {
        Method timing = AutoMaceModule.class.getDeclaredMethod("motionSampleTicks", int.class, long.class);
        timing.setAccessible(true);
        require((int) timing.invoke(null, 2, 100_000_000L) == 2,
                "motion timing: ordinary two-tick sample retains its duration");
        require((int) timing.invoke(null, 1, 200_000_000L) == 4,
                "motion timing: delayed delivery cannot compress four real ticks into one");
        require((int) timing.invoke(null, 2, 100_000L) == 0,
                "motion timing: catch-up samples accumulate rather than inventing speed");
        require((int) timing.invoke(null, 1, 5_511_000_000L) == -1,
                "motion timing: captured client pause invalidates the motion sample");
        require((int) timing.invoke(null, 9, 67_892_700L) == -1,
                "motion timing: captured nine-tick-old target cannot establish a new sample");
        require((int) timing.invoke(null, 1, -1L) == -1,
                "motion timing: invalid monotonic interval rejects");
        var confirmed = new OtherClientPlayerEntity(client.world, new GameProfile(UUID.randomUUID(), "StoppedTarget"));
        confirmed.setPosition(.5, -60, 2.4);
        for (var entry : java.util.Map.<String, Object>of(
                "activePlayer", client.player, "aimTarget", confirmed, "previousTargetPos", confirmed.getEntityPos(),
                "targetWasMoving", true, "targetMotionUncertain", true, "targetMotion", new Vec3d(.2, 0, 0)).entrySet()) {
            Field field = AutoMaceModule.class.getDeclaredField(entry.getKey());
            field.setAccessible(true);
            field.set(null, entry.getValue());
        }
        AutoMaceModule.confirmTargetStationary(client.player);
        require((boolean) maceField("targetMotionUncertain"),
                "motion recovery: another entity cannot confirm the selected target stopped");
        confirmed.setPosition(.6, -60, 2.4);
        AutoMaceModule.confirmTargetStationary(confirmed);
        require((boolean) maceField("targetMotionUncertain"),
                "motion recovery: changed position cannot confirm a stale stationary position");
        confirmed.setPosition(.5, -60, 2.4);
        AutoMaceModule.confirmTargetStationary(confirmed);
        require(!(boolean) maceField("targetMotionUncertain") && !(boolean) maceField("targetWasMoving")
                        && ((Vec3d) maceField("targetMotion")).lengthSquared() == 0,
                "motion recovery: explicit unchanged position restores stationary targeting");
    }

    private void verifyCorrectionReset(MinecraftClient client) throws Exception {
        for (var entry : java.util.Map.<String, Object>of(
                "activePlayer", client.player, "falling", true, "fallStartY", client.player.getY() + 8.0,
                "pendingStunTargetId", 123, "pendingStunMaceSlot", 0,
                "pendingStunWaitTicks", 2, "hasViewRotation", true,
                "nextAttackAtNanos", System.nanoTime() + 1_000_000_000L).entrySet()) {
            Field field = AutoMaceModule.class.getDeclaredField(entry.getKey());
            field.setAccessible(true);
            field.set(null, entry.getValue());
        }
        Field interval = AutoMaceModule.class.getDeclaredField("nextAttackAtNanos");
        interval.setAccessible(true);
        long before = interval.getLong(null);
        AutoMaceModule.onServerCorrection(client);
        for (String name : List.of("falling", "hasViewRotation")) {
            Field field = AutoMaceModule.class.getDeclaredField(name);
            field.setAccessible(true);
            require(!field.getBoolean(null), "correction: clears " + name);
        }
        for (String name : List.of("pendingStunTargetId", "pendingStunMaceSlot", "savedSlot")) {
            Field field = AutoMaceModule.class.getDeclaredField(name);
            field.setAccessible(true);
            require(field.getInt(null) == -1, "correction: clears " + name);
        }
        Field sent = AutoMaceModule.class.getDeclaredField("sentPose");
        sent.setAccessible(true);
        require(sent.get(null) == null, "correction: invalidates the dispatched pose");
        require(interval.getLong(null) == before, "correction: retains monotonic attack interval");
        Method distance = AutoMaceModule.class.getDeclaredMethod("currentFallDistance", net.minecraft.client.network.ClientPlayerEntity.class);
        distance.setAccessible(true);
        double originalDistance = client.player.fallDistance;
        try {
            client.player.fallDistance = 8.0;
            require((double) distance.invoke(null, client.player) == 0.0,
                    "correction: stale vanilla fall distance cannot qualify a new drop");
        } finally { client.player.fallDistance = originalDistance; }
        AutoMaceModule.tick(client);
    }

    private void verifyPreparedRay(MinecraftClient client) throws Exception {
        // The captured zero-RTT look hit the projected box but missed the received box.
        var target = new OtherClientPlayerEntity(client.world, new GameProfile(UUID.randomUUID(), "PreparedRay"));
        Vec3d eye = new Vec3d(.5, -56.93414115810663, .5);
        Box first = new Box(-.3468163967132568, -59.95, 2.040000009536743,
                .3731835842132568, -58.650000023841855, 2.759999990463257);
        Box second = first.offset(-.8646240234375, 0, 0);
        Class<?> snapshotType = java.util.Arrays.stream(AutoMaceModule.class.getDeclaredClasses())
                .filter(type -> type.getSimpleName().equals("TargetSnapshot")).findFirst().orElseThrow();
        var constructor = snapshotType.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Method align = AutoMaceModule.class.getDeclaredMethod("alignPreparedRay", net.minecraft.client.network.ClientPlayerEntity.class, snapshotType);
        align.setAccessible(true);
        var saved = new LinkedHashMap<String, Object>();
        for (String name : List.of("viewYaw", "viewPitch", "silentRotation", "aimTurnSpeed",
                "turnOriginYaw", "turnOriginPitch", "turnBudget", "aimTarget", "targetSnapshot", "sentPose")) saved.put(name, maceField(name));
        try {
            for (var entry : java.util.Map.<String, Object>of("viewYaw", 29.099998f, "viewPitch", 41.850006f,
                    "silentRotation", true, "aimTurnSpeed", 0.0, "turnOriginYaw", 29.099998,
                    "turnOriginPitch", 41.850006, "turnBudget", 30.0).entrySet()) setMaceField(entry.getKey(), entry.getValue());
            Object snapshot = constructor.newInstance(client.player, target, client.player.age, System.nanoTime(),
                    first, Vec3d.ZERO, Vec3d.ZERO, false, eye, first, second);
            align.invoke(null, client.player, snapshot);
            float yaw = (float) maceField("viewYaw"), pitch = (float) maceField("viewPitch");
            Vec3d end = eye.add(client.player.getRotationVector(pitch, yaw).multiply(3));
            require(first.raycast(eye, end).isPresent() && second.raycast(eye, end).isPresent(),
                    "prepared ray: captured miss becomes a sensitivity-aligned strict common ray");
            require((double) maceField("aimTurnSpeed") <= 30 + 1e-6,
                    "prepared ray: recovery stays inside the original combined turn budget");
            setMaceField("viewYaw", 29.099998f); setMaceField("viewPitch", 41.850006f);
            setMaceField("turnBudget", 0.0);
            align.invoke(null, client.player, snapshot);
            require((float) maceField("viewYaw") == 29.099998f && (float) maceField("viewPitch") == 41.850006f,
                    "prepared ray: exhausted turn budget cannot create a second turn");
            setMaceField("turnBudget", 30.0);
            snapshot = constructor.newInstance(client.player, target, client.player.age, System.nanoTime(),
                    first, Vec3d.ZERO, Vec3d.ZERO, true, eye, first, second);
            align.invoke(null, client.player, snapshot);
            require((float) maceField("viewYaw") == 29.099998f && (float) maceField("viewPitch") == 41.850006f,
                    "prepared ray: uncertain target motion cannot force a correction");
            Class<?> poseType = java.util.Arrays.stream(AutoMaceModule.class.getDeclaredClasses())
                    .filter(type -> type.getSimpleName().equals("SentPose")).findFirst().orElseThrow();
            var poseConstructor = poseType.getDeclaredConstructors()[0];
            poseConstructor.setAccessible(true);
            setMaceField("aimTarget", target);
            setMaceField("targetSnapshot", constructor.newInstance(client.player, target, client.player.age,
                    System.nanoTime(), first, Vec3d.ZERO, Vec3d.ZERO, false, eye, first, second));
            setMaceField("sentPose", poseConstructor.newInstance(client.player, client.player.getEntityPos(), 0f, 0f,
                    true, true, client.player.age - 2, System.nanoTime()));
            require(maceCall("hitDecision", client, client.player, target).toString().equals("STALE_SENT_POSE"),
                    "decision snapshot: an older dispatched pose cannot validate a new attack");
            setMaceField("targetSnapshot", constructor.newInstance(client.player, target, client.player.age - 1,
                    System.nanoTime(), first, Vec3d.ZERO, Vec3d.ZERO, false, eye, first, second));
            require(maceCall("hitDecision", client, client.player, target).toString().equals("STALE_TARGET"),
                    "decision snapshot: a prior tick's target snapshot cannot validate a new attack");
            setMaceField("targetSnapshot", constructor.newInstance(client.player, target, client.player.age,
                    System.nanoTime(), first, Vec3d.ZERO, Vec3d.ZERO, false, eye, first, second));
            setMaceField("sentPose", poseConstructor.newInstance(client.player, client.player.getEntityPos().add(.1, 0, 0),
                    0f, 0f, true, true, client.player.age, System.nanoTime()));
            require(maceCall("hitDecision", client, client.player, target).toString().equals("POSITION_CHANGED"),
                    "decision snapshot: a dispatched position mismatch cannot validate a new attack");
        } finally {
            for (var entry : saved.entrySet()) setMaceField(entry.getKey(), entry.getValue());
        }
    }

    private static void setMaceField(String name, Object value) throws ReflectiveOperationException {
        Field field = AutoMaceModule.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }

    private void verifyLifecycle(MinecraftClient client) throws Exception {
        var saved = new LinkedHashMap<String, Object>();
        for (Field field : AutoMaceModule.class.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isFinal(field.getModifiers())) continue;
            field.setAccessible(true);
            saved.put(field.getName(), field.get(null));
        }
        boolean enabled = AnticheatTestMod.CONFIG.moduleEnabled(ID);
        try {
            AnticheatTestMod.CONFIG.setModuleEnabled(ID, true);
            setMaceField("activePlayer", client.player);
            setMaceField("activeWorld", client.world);
            setMaceField("tickPlayer", client.player);
            setMaceField("tickWorld", client.world);
            setMaceField("tickAge", client.player.age);
            setMaceField("pendingStunWaitTicks", 3);
            AutoMaceModule.tick(client);
            require((int) maceField("pendingStunWaitTicks") == 3,
                    "lifecycle: repeated callback cannot consume an axe hold tick");
            long interval = System.nanoTime() + 1_000_000_000L;
            setMaceField("nextAttackAtNanos", interval);
            AnticheatTestMod.CONFIG.setModuleEnabled(ID, false);
            AutoMaceModule.tick(client);
            require((long) maceField("nextAttackAtNanos") == interval,
                    "lifecycle: disabling cannot shorten a committed attack interval");
            setMaceField("activePlayer", client.player);
            setMaceField("activeWorld", null);
            setMaceField("hasViewRotation", true);
            setMaceField("rotationAge", client.player.age);
            AnticheatTestMod.CONFIG.setModuleEnabled(ID, true);
            require(!AutoMaceModule.ownsRotation(),
                    "lifecycle: a rotation from a different world cannot own the current view");
            Method estimate = AutoMaceModule.class.getDeclaredMethod("receivedMotion", Vec3d.class,
                    int.class, Vec3d.class, int.class);
            estimate.setAccessible(true);
            Vec3d motion = (Vec3d) estimate.invoke(null, new Vec3d(.02, 0, .2), 1, new Vec3d(.4, 0, 0), 2);
            require(motion.squaredDistanceTo(new Vec3d(.02, 0, .2)) < 1e-12,
                    "received motion: a sharp direction change discards the old heading");
        } finally {
            for (var entry : saved.entrySet()) setMaceField(entry.getKey(), entry.getValue());
            AnticheatTestMod.CONFIG.setModuleEnabled(ID, enabled);
        }
    }

    private void setStartRotation(MinecraftClient client) {
        boolean slow = trial().name.equals("slow-acquisition") || trial().name.endsWith("short-drop") || trial().shield();
        client.player.setYaw(trial().name.endsWith("yaw-wrap") ? 179.0F : slow ? 30.0F
                : trial().profile() ? 45.0F : START_YAW);
        client.player.setPitch(slow ? 45.0F : 0.0F);
    }

    private double configuredLimit(String key) {
        ModuleCatalog.Setting setting = ModuleCatalog.find(ID).settings().stream()
                .filter(candidate -> candidate.key().equals(key)).findFirst().orElseThrow();
        double value = AnticheatTestMod.CONFIG.getModuleSetting(ID, key, setting.initial());
        return Double.isFinite(value) ? MathHelper.clamp(value, setting.min(), setting.max()) : setting.initial();
    }

    private void verifyProfile() throws Exception {
        Path directory = FabricLoader.getInstance().getConfigDir().resolve("matictf/profiles");
        Files.createDirectories(directory);
        Files.copy(profile, directory.resolve("auto-mace-smooth.properties"), StandardCopyOption.REPLACE_EXISTING);
        AnticheatTestMod.CONFIG.loadProfile("auto-mace-smooth");
        require(AnticheatTestMod.CONFIG.activeProfile.equals("auto-mace-smooth"), "profile: loads using production loader");
        require(!AnticheatTestMod.CONFIG.moduleEnabled(ID), "profile: module is off until explicitly enabled");
        require(configuredLimit("aimSpeed") == 18.0 && configuredLimit("aimAcceleration") == 6.0,
                "profile: camera turn limits loaded");
        require(AnticheatTestMod.CONFIG.getModuleSetting(ID, "aimSmoothness", -1.0) == 2.5
                && AnticheatTestMod.CONFIG.getModuleSetting(ID, "aimDeadzone", -1.0) == 0.15,
                "profile: smoothness and deadzone loaded");
        AnticheatTestMod.CONFIG.saveProfile("auto-mace-roundtrip");
        AnticheatTestMod.CONFIG.setModuleSetting(ID, "aimSpeed", 180.0);
        AnticheatTestMod.CONFIG.setModuleSetting(ID, "aimAcceleration", 180.0);
        AnticheatTestMod.CONFIG.setModuleSetting(ID, "aimSmoothness", 1.0);
        AnticheatTestMod.CONFIG.setModuleSetting(ID, "aimDeadzone", 0.0);
        AnticheatTestMod.CONFIG.loadProfile("auto-mace-roundtrip");
        require(configuredLimit("aimSpeed") == 18.0 && configuredLimit("aimAcceleration") == 6.0
                && AnticheatTestMod.CONFIG.getModuleSetting(ID, "aimSmoothness", -1.0) == 2.5
                && AnticheatTestMod.CONFIG.getModuleSetting(ID, "aimDeadzone", -1.0) == 0.15,
                "profile: all new settings survive save and reload");
    }

    private void prepare(MinecraftClient client, Trial trial) {
        observedMovingTarget = false;
        observedMotionUncertainty = false;
        observedMotionRecovery = false;
        clientStallApplied = false;
        trace.clear();
        AnticheatTestMod.CONFIG.setModuleEnabled(ID, false);
        for (ModuleCatalog.Setting setting : ModuleCatalog.find(ID).settings()) {
            AnticheatTestMod.CONFIG.setModuleSetting(ID, setting.key(), setting.initial());
        }
        if (trial.profile()) AnticheatTestMod.CONFIG.loadProfile("auto-mace-smooth");
        AnticheatTestMod.CONFIG.setModuleBoolSetting(ID, "silentAim", trial.silent());
        if (trial.name.startsWith("moving-target-")) AnticheatTestMod.CONFIG.setModuleSetting(ID, "aimRange", 20.0);
        AnticheatTestMod.CONFIG.setModuleEnabled("silentAim", false);
        AnticheatTestMod.CONFIG.setModuleBoolSetting("silentAim", "passiveMobs", true);
        AnticheatTestMod.CONFIG.setModuleSetting("silentAim", "range", 20.0);
        if (trial.name.equals("silent-aim-priority")) {
            AnticheatTestMod.CONFIG.setModuleSetting(ID, "aimSpeed", 18.0);
            AnticheatTestMod.CONFIG.setModuleSetting(ID, "aimAcceleration", 6.0);
        }
        AnticheatTestMod.CONFIG.setModuleBoolSetting(ID, "targetMobs", !trial.name.equals("mobs-disabled"));
        AnticheatTestMod.CONFIG.setModuleBoolSetting(ID, "aimAssist", !trial.name.equals("aim-disabled"));
        AnticheatTestMod.CONFIG.setModuleBoolSetting(ID, "stayOnMace", trial.name.equals("stay-on-mace"));
        for (String module : List.of("criticals", "hitFlick", "breachSwap", "autoShieldBreaker", "spearMaceDTap")) {
            AnticheatTestMod.CONFIG.setModuleEnabled(module, trial.name.equals("shield-stun-hooks"));
        }
        if (trial.shield()) {
            AnticheatTestMod.CONFIG.setModuleBoolSetting(ID, "stunSlam", true);
            AnticheatTestMod.CONFIG.setModuleBoolSetting(ID, "twoTickStunSlam", !trial.name.equals("shield-stun-legacy"));
            AnticheatTestMod.CONFIG.setModuleBoolSetting(ID, "requireFullCooldown",
                    trial.name.equals("shield-stun-cooldown") || trial.name.equals("shield-stun-initial-cooldown"));
            AnticheatTestMod.CONFIG.setModuleSetting(ID, "attackDelay", trial.name.equals("shield-stun-delay") ? 500.0 : 0.0);
            if (trial.name.equals("shield-stun-target-lost")) AnticheatTestMod.CONFIG.setModuleSetting(ID, "axeShowTicks", 4.0);
        }
        if (trial.name.equals("slow-acquisition")) AnticheatTestMod.CONFIG.setModuleSetting(ID, "aimSpeed", 5.0);
        if (trial.name.equals("direct-response")) {
            AnticheatTestMod.CONFIG.setModuleSetting(ID, "aimSmoothness", 1.0);
            AnticheatTestMod.CONFIG.setModuleSetting(ID, "aimAcceleration", 180.0);
            AnticheatTestMod.CONFIG.setModuleSetting(ID, "aimDeadzone", 0.0);
        }
        if (trial.name.equals("fov-limited")) AnticheatTestMod.CONFIG.setModuleSetting(ID, "aimFov", 30.0);
        if (trial.name.equals("range-limited")) AnticheatTestMod.CONFIG.setModuleSetting(ID, "aimRange", 3.0);
        if (trial.name.equals("invalid-settings")) {
            for (String key : List.of("aimRange", "aimFov", "aimSpeed", "aimSmoothness", "aimAcceleration",
                    "aimDeadzone", "aimPrediction", "minFall", "attackDelay")) {
                AnticheatTestMod.CONFIG.setModuleSetting(ID, key, Double.NaN);
            }
        }
        preparation = client.getServer().submit(() -> {
            MinecraftServer server = client.getServer();
            sample = null;
            List<Entity> old = new ArrayList<>();
            for (Entity entity : server.getOverworld().iterateEntities()) {
                if (entity.getCommandTags().contains("auto_mace_check")) old.add(entity);
            }
            old.forEach(Entity::discard);
            ServerPlayerEntity player = serverPlayer(server);
            player.changeGameMode(GameMode.SURVIVAL);
            player.setHealth(player.getMaxHealth());
            player.getHungerManager().setFoodLevel(20);
            command(server, "time set noon");
            command(server, "weather clear");
            command(server, "gamerule minecraft:spawn_mobs false");
            command(server, "fill -8 -60 -8 8 -40 12 air");
            command(server, "fill -8 -61 -8 8 -61 12 stone");
            player.requestTeleport(0.5, -60.0, 0.5);
            player.setVelocity(Vec3d.ZERO);
            player.getInventory().clear();
            if (!trial.name.equals("no-mace")) player.getInventory().setStack(0, Items.MACE.getDefaultStack());
            if (trial.name.equals("shield-stun-hooks")) player.getInventory().getStack(0).addEnchantment(
                    server.getRegistryManager().getOrThrow(RegistryKeys.ENCHANTMENT).getOrThrow(Enchantments.BREACH), 4);
            player.getInventory().setStack(4, Items.DIAMOND_SWORD.getDefaultStack());
            if (trial.shield()) player.getInventory().setStack(1, Items.DIAMOND_AXE.getDefaultStack());
            player.getInventory().setSelectedSlot(4);
            player.currentScreenHandler.sendContentUpdates();
            double targetZ = trial.name.equals("outside-reach") || trial.name.equals("range-limited") ? 8.0
                    : trial.name.endsWith("directly-below") ? 0.5 : trial.name.endsWith("yaw-wrap") ? -1.4 : 2.4;
            double targetX = trial.name.endsWith("yaw-wrap") ? 0.53 : 0.5;
            if (!trial.shield()) command(server, "summon minecraft:cow " + targetX + " -60 " + targetZ
                    + " {NoAI:1b,NoGravity:1b,Silent:1b,PersistenceRequired:1b,Tags:[\"auto_mace_check\"],"
                    + "attributes:[{id:\"minecraft:max_health\",base:1024.0}],Health:1024.0f}");
            if (trial.name.equals("blocked-by-wall")) command(server, "fill -3 -60 1 3 -40 1 stone");
            Sample next = new Sample();
            if (trial.shield()) {
                GameProfile identity = new GameProfile(UUID.randomUUID(), "ShieldTarget");
                ServerPlayerEntity target = new ServerPlayerEntity(server, server.getOverworld(), identity,
                        SyncedClientOptions.createDefault());
                target.networkHandler = new ServerPlayNetworkHandler(server, new ClientConnection(NetworkSide.SERVERBOUND),
                        target, ConnectedClientData.createDefault(identity, false)) {
                    @Override public boolean canInteractWithGame() { return true; }
                };
                target.changeGameMode(GameMode.SURVIVAL);
                target.setInvulnerable(false);
                target.setPosition(targetX, -60.0, targetZ);
                target.setYaw(180.0F);
                target.setNoGravity(true);
                target.addCommandTag("auto_mace_check");
                target.getAttributeInstance(EntityAttributes.MAX_HEALTH).setBaseValue(1024.0);
                target.getAttributeInstance(EntityAttributes.KNOCKBACK_RESISTANCE).setBaseValue(1.0);
                target.setHealth(1024.0F);
                target.setStackInHand(Hand.MAIN_HAND, Items.SHIELD.getDefaultStack());
                target.setCurrentHand(Hand.MAIN_HAND);
                // The simulated player has no inbound movement loop to advance its item-use timer.
                try {
                    Field remainingUse = LivingEntity.class.getDeclaredField("itemUseTimeLeft");
                    remainingUse.setAccessible(true);
                    remainingUse.setInt(target, target.getActiveItem().getMaxUseTime(target) - 10);
                } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
                if (!target.isBlocking()) throw new AssertionError("Server target shield was not raised");
                player.networkHandler.sendPacket(PlayerListS2CPacket.entryFromPlayer(List.of(target)));
                server.getOverworld().onPlayerConnected(target);
                next.target = target;
            }
            for (Entity entity : server.getOverworld().iterateEntities()) {
                if (entity instanceof LivingEntity living && entity.getCommandTags().contains("auto_mace_check")) {
                    next.target = living;
                    break;
                }
            }
            if (next.target == null) throw new AssertionError("No server target");
            next.healthBefore = next.target.getHealth();
            next.lowestHealth = next.healthBefore;
            next.lastHealth = next.healthBefore;
            next.damageBefore = player.getStatHandler().getStat(Stats.CUSTOM, Stats.DAMAGE_DEALT);
            next.trial = trial;
            sample = next;
        });
    }

    private void moveTarget(MinecraftServer server) {
        Sample current = sample;
        if (current == null || current.startTick == 0 || !current.target.isAlive()) return;
        int tick = server.getTicks() - current.startTick;
        double x = 0.5;
        double y = -60.0;
        double z = 2.4;
        if (current.trial.name.equals("moving-target-stops")) {
            if (phase == 6 && observedMovingTarget && current.targetStopTick < 0) current.targetStopTick = tick;
            x += Math.sin((current.targetStopTick < 0 ? tick : current.targetStopTick) * .18) * .7;
        } else if (current.trial.name.equals("moving-target-client-stall")) {
            x += Math.sin(tick * .18) * .7;
        } else if (current.trial.name.contains("strafing")) {
            double direction = current.trial.name.endsWith("right") ? 1.0 : -1.0;
            x += direction * Math.sin(tick * 0.18) * 1.1;
        } else if (current.trial.name.endsWith("vertical-motion")) {
            y += (Math.sin(tick * 0.2) + 1.0) * 0.35;
        } else return;
        current.target.setPosition(x, y, z);
    }

    private void installShieldTarget(MinecraftClient client) {
        ServerPlayerEntity target = (ServerPlayerEntity) sample.target;
        Entity received = client.world.getEntityById(target.getId());
        require(received instanceof OtherClientPlayerEntity, trial().name + ": server player spawn received by client");
        shieldTarget = (OtherClientPlayerEntity) received;
        require(shieldTarget.isBlocking(), trial().name + ": client received raised shield state");
    }

    private void observe(MinecraftServer server) {
        Sample current = sample;
        if (current == null || server.getPlayerManager().getPlayerList().isEmpty()) return;
        ServerPlayerEntity player = serverPlayer(server);
        current.damage = player.getStatHandler().getStat(Stats.CUSTOM, Stats.DAMAGE_DEALT) - current.damageBefore;
        float health = current.target.getHealth();
        current.lowestHealth = Math.min(current.lowestHealth, health);
        if (health < current.lastHealth) {
            current.hitTicks++;
        }
        current.lastHealth = health;
    }

    public static void recordAttack(ServerPlayerEntity player, Entity target) {
        Sample current = instance == null ? null : instance.sample;
        if (current == null || target != current.target) return;
        current.attacks++;
        if (current.trial.shield() && target instanceof ServerPlayerEntity shield) {
            instance.trace.add("SHIELD_ATTACK: weapon=" + player.getMainHandStack() + ", blocking=" + shield.isBlocking()
                    + ", mode=" + shield.getGameMode() + ", canDamage=" + shield.shouldDamagePlayer(player)
                    + ", invulnerable=" + shield.isInvulnerableTo(player.getEntityWorld(), player.getDamageSources().playerAttack(player))
                    + ", fall=" + player.fallDistance + ", cooldown=" + player.getAttackCooldownProgress(0.5F));
        }
        current.weapons.add(player.getMainHandStack().isOf(Items.MACE) ? "mace"
                : player.getMainHandStack().isOf(Items.DIAMOND_AXE) ? "axe" : "other");
        if (current.attacks == 1) {
            current.firstAttackBlocked = target instanceof LivingEntity living && living.isBlocking();
            current.firstAttackClientTick = current.observedClientTicks;
        }
        current.lastAttackClientTick = current.observedClientTicks;
        current.attackAfterMovement |= current.movesThisTick > 0;
        Vec3d eye = player.getEyePos();
        current.attackEye = eye;
        current.attackBox = target.getBoundingBox();
        current.attackReach = player.getEntityInteractionRange();
        current.awaitingAttackLook = true;
        instance.trace.add("ATTACK_POSE: " + current.trial.name + " eye=" + eye
                + ", yaw=" + player.getYaw() + ", pitch=" + player.getPitch()
                + ", target=" + current.attackBox);
        Vec3d delta = target.getBoundingBox().getCenter().subtract(eye);
        double yaw = Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0;
        current.yawErrorAtHit = Math.abs(MathHelper.wrapDegrees(yaw - player.getYaw()));
        if (target.getBoundingBox().contains(eye) || target.getBoundingBox()
                .raycast(eye, eye.add(player.getRotationVector().multiply(player.getEntityInteractionRange()))).isPresent()) {
            current.attacksAlignedAtReceipt++;
        }
        current.fallAtHit = player.fallDistance;
    }

    public static void recordMovement(ServerPlayerEntity player, PlayerMoveC2SPacket packet) {
        Sample current = instance == null ? null : instance.sample;
        if (current == null) return;
        current.movesThisTick++;
        float yaw = packet.getYaw(current.previousServerYaw);
        float pitch = packet.getPitch(current.previousServerPitch);
        double turn = Math.hypot(MathHelper.wrapDegrees(yaw - current.previousServerYaw),
                pitch - current.previousServerPitch);
        MovementKey firstActive = instance.activeMovementPackets.peek();
        boolean activePacket = firstActive != null && firstActive.equals(MovementKey.of(packet));
        if (activePacket) instance.activeMovementPackets.poll();
        else if (firstActive != null && current.activeMovementSamples > 0) current.unmatchedActiveMovementSamples++;
        if (current.observeRotations) {
            current.setupInclusiveMaxTurn = Math.max(current.setupInclusiveMaxTurn, turn);
            current.setupInclusiveMaxAcceleration = Math.max(current.setupInclusiveMaxAcceleration,
                    turn - current.previousSetupInclusiveTurn);
            if (activePacket) {
                if (current.activeMovementSamples++ == 0) current.previousServerTurn = 0.0;
                current.maxServerTurn = Math.max(current.maxServerTurn, turn);
                current.maxServerAcceleration = Math.max(current.maxServerAcceleration, turn - current.previousServerTurn);
                current.maxRawServerYawStep = Math.max(current.maxRawServerYawStep, Math.abs(yaw - current.previousServerYaw));
            }
            if (Math.abs(yaw - current.previousServerYaw) > 90.001) {
                instance.trace.add("YAW: " + current.trial.name + " from=" + current.previousServerYaw + " to=" + yaw
                        + " y=" + packet.getY(player.getY()) + " clientTicks=" + current.observedClientTicks
                        + " type=" + packet.getClass().getSimpleName());
            }
            if (packet.changesLook() && yaw == current.previousServerYaw && pitch == current.previousServerPitch) {
                current.duplicateLooks++;
                instance.trace.add("DUPLICATE_LOOK: trial=" + current.trial.name + ", tick=" + current.observedClientTicks
                        + ", yaw=" + yaw + ", pitch=" + pitch + ", type=" + packet.getClass().getSimpleName());
            }
        }
        current.previousServerYaw = yaw;
        current.previousServerPitch = pitch;
        current.previousServerTurn = turn;
        current.previousSetupInclusiveTurn = turn;
        if (current.awaitingAttackLook) {
            // This is a distinct observation and must never amend the attack-receipt result.
            current.attacksWithFollowingMovement++;
            if (current.attackBox.contains(current.attackEye) || current.attackBox.raycast(
                     current.attackEye, current.attackEye.add(player.getRotationVector(
                             packet.getPitch(player.getPitch()), packet.getYaw(player.getYaw()))
                             .multiply(current.attackReach))).isPresent()) current.attacksAlignedWithFollowingMovement++;
            Vec3d followingEye = player.getEyePos();
            Box followingBox = current.target.getBoundingBox();
            if (followingBox.contains(followingEye) || followingBox.raycast(followingEye,
                    followingEye.add(player.getRotationVector().multiply(current.attackReach))).isPresent()) {
                current.attacksAlignedAtFollowingPose++;
            }
            current.awaitingAttackLook = false;
        }
    }

    public static void recordTickEnd() {
        Sample current = instance == null ? null : instance.sample;
        if (current == null) return;
        if (current.movesThisTick == 0) current.previousServerTurn = 0.0;
        current.awaitingAttackLook = false;
        current.movesThisTick = 0;
        if (current.observeRotations) current.observedClientTicks++;
    }

    public static void recordCorrectionApplied(MinecraftClient client) {
        if (instance != null && instance.phase == 5 && client.player != null) {
            instance.teleportAcknowledged = true;
            instance.teleportAcknowledgedAge = client.player.age;
        }
    }

    public static void recordClientMovement(Packet<?> packet) {
        if (instance == null || instance.phase != 6) return;
        try {
            var row = new LinkedHashMap<String, Object>();
            row.put("nanos", System.nanoTime()); row.put("trial", instance.trial().name);
            row.put("age", MinecraftClient.getInstance().player.age); row.put("type", packet.getClass().getSimpleName());
            row.put("details", packet.toString());
            if (packet instanceof PlayerMoveC2SPacket move) {
                row.put("x", move.getX(Double.NaN)); row.put("y", move.getY(Double.NaN)); row.put("z", move.getZ(Double.NaN));
                row.put("yaw", move.getYaw(Float.NaN)); row.put("pitch", move.getPitch(Float.NaN));
                // Missing packet components are absent rather than non-JSON NaN values.
                row.values().removeIf(value -> value instanceof Number number && !Double.isFinite(number.doubleValue()));
            }
            instance.diagnosticLog.append(instance.output.resolve("client-packets.jsonl"), instance.diagnosticsJson.toJson(row) + "\n");
        } catch (Exception failure) { instance.diagnosticFailure(failure); }
        if (packet instanceof PlayerMoveC2SPacket move) {
            instance.activeMovementPackets.add(MovementKey.of(move));
            instance.clientMovesThisTick++;
            if (move.changesLook()) {
                float yaw = move.getYaw(Float.NaN);
                float pitch = move.getPitch(Float.NaN);
                if (instance.recordedClientLook && yaw == instance.previousClientLookYaw
                        && pitch == instance.previousClientLookPitch) instance.duplicateClientLooks++;
                instance.previousClientLookYaw = yaw;
                instance.previousClientLookPitch = pitch;
                instance.recordedClientLook = true;
            }
        }
        if (packet instanceof PlayerInteractEntityC2SPacket) {
            instance.attacksThisClientTick++;
            instance.maxAttacksPerClientTick = Math.max(instance.maxAttacksPerClientTick, instance.attacksThisClientTick);
        }
        if (packet instanceof UpdateSelectedSlotC2SPacket && instance.attacksThisClientTick > 0) instance.slotsAfterAttack++;
        if (packet instanceof ClientTickEndC2SPacket) instance.attacksThisClientTick = 0;
    }

    private static Object maceField(String name) throws Exception {
        Field field = AutoMaceModule.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }

    private static Object maceCall(String name, Object... arguments) throws Exception {
        for (Method method : AutoMaceModule.class.getDeclaredMethods()) {
            if (!method.getName().equals(name)) continue;
            method.setAccessible(true);
            return method.invoke(null, arguments);
        }
        throw new NoSuchMethodException(name);
    }

    public static void recordOpportunity(MinecraftClient client) {
        if (instance == null || instance.phase != 6 || client.player == null) return;
        if (MANUAL_AIM) {
            try {
                Entity target = (Entity) maceCall("aimedTarget", client, client.player);
                instance.diagnosticLog.append(instance.output.resolve("opportunities.jsonl"),
                        "{\"age\":" + client.player.age + ",\"fall\":" + client.player.fallDistance
                        + ",\"crosshair\":\"" + client.crosshairTarget + "\",\"canSmash\":" + maceCall("canSmash", client.player)
                        + ",\"canHit\":" + maceCall("canHit", client, client.player, target) + "}\n");
            } catch (Exception failure) { instance.diagnosticFailure(failure); }
            return;
        }
        try {
            var player = client.player;
            var row = new LinkedHashMap<String, Object>();
            row.put("nanos", System.nanoTime()); row.put("trial", instance.trial().name); row.put("age", player.age);
            row.put("position", player.getEntityPos().toString()); row.put("eye", player.getEyePos().toString());
            row.put("cameraYaw", player.getYaw()); row.put("cameraPitch", player.getPitch());
            row.put("velocity", player.getVelocity().toString()); row.put("ground", player.isOnGround());
            row.put("fall", player.fallDistance); row.put("canSmash", maceCall("canSmash", player));
            row.put("cooldown", player.getAttackCooldownProgress(.5f));
            for (String name : List.of("maceHit", "lastTargetMoveTick", "viewYaw", "viewPitch", "aimTurnSpeed")) row.put(name, maceField(name));
            for (String name : List.of("lastTargetMoveNanos", "lastAimTickNanos", "targetWasMoving", "targetMotionUncertain")) row.put(name, maceField(name));
            instance.observedMovingTarget |= (boolean) maceField("targetWasMoving");
            boolean uncertain = (boolean) maceField("targetMotionUncertain");
            if (!uncertain && instance.observedMotionUncertainty && maceField("aimTarget") != null) instance.observedMotionRecovery = true;
            instance.observedMotionUncertainty |= uncertain;
            row.put("targetMotion", maceField("targetMotion").toString());
            Vec3d lead = (Vec3d) maceCall("targetLead", player);
            row.put("lead", lead.toString()); row.put("latencyTicks", maceCall("targetLatencyTicks", player));
            Entity target = (Entity) maceField("aimTarget");
            row.put("canHit", maceCall("canHit", client, player, target));
            row.put("decision", String.valueOf(maceCall("attackDecision", client, player, target)));
            Object sent = maceField("sentPose");
            var pose = new LinkedHashMap<String, Object>();
            if (sent != null) for (var component : sent.getClass().getRecordComponents()) {
                var accessor = component.getAccessor(); accessor.setAccessible(true);
                Object value = accessor.invoke(sent);
                pose.put(component.getName(), value instanceof Vec3d ? value.toString()
                        : component.getName().equals("player") ? value == player : value);
            }
            row.put("sentPose", pose);
            if (target != null) {
                Box inner = (Box) maceCall("attackBox", maceCall("targetBox", target));
                row.put("received", maceCall("targetPosition", target).toString()); row.put("innerBox", inner.toString());
                row.put("projectedBox", inner.offset(lead).toString());
                if (sent != null) {
                    var accessor = sent.getClass().getDeclaredMethod("position"); accessor.setAccessible(true);
                    Vec3d position = (Vec3d) accessor.invoke(sent);
                    Vec3d eye = position.add(0, player.getEyePos().y - player.getY(), 0);
                    Vec3d end = eye.add(player.getRotationVector(((Number) pose.get("pitch")).floatValue(),
                            ((Number) pose.get("yaw")).floatValue()).multiply((double) maceCall("attackReach", player)));
                    row.put("sentPositionMatches", position.squaredDistanceTo(player.getEntityPos()) <= 1e-6);
                    row.put("receivedRay", inner.raycast(eye, end).isPresent());
                    row.put("projectedRay", inner.offset(lead).raycast(eye, end).isPresent());
                }
            }
            instance.diagnosticLog.append(instance.output.resolve("opportunities.jsonl"), instance.diagnosticsJson.toJson(row) + "\n");
        } catch (Exception failure) { instance.diagnosticFailure(failure); }
    }

    private void diagnosticFailure(Exception failure) {
        diagnosticError = failure;
    }

    @SuppressWarnings("unchecked")
    private void verifySettingsVisibility(MinecraftClient client) throws Exception {
        ModuleCatalog.Module module = ModuleCatalog.find(ID);
        ModScreen screen = new ModScreen();
        client.setScreen(screen);
        Field expanded = ModScreen.class.getDeclaredField("expandedModuleIds");
        expanded.setAccessible(true);
        ((Set<String>) expanded.get(screen)).add(ID);
        Method rows = ModScreen.class.getDeclaredMethod("settingRows", ModuleCatalog.Module.class);
        Method height = ModScreen.class.getDeclaredMethod("getCardHeight", ModuleCatalog.Module.class);
        rows.setAccessible(true);
        height.setAccessible(true);
        AnticheatTestMod.CONFIG.setModuleBoolSetting(ID, "aimAssist", true);
        AnticheatTestMod.CONFIG.setModuleSetting(ID, "aimPrediction", 1.25);
        AnticheatTestMod.CONFIG.setModuleBoolSetting(ID, "silentAim", false);
        List<List<ModuleCatalog.Setting>> shown = (List<List<ModuleCatalog.Setting>>) rows.invoke(null, module);
        int shownHeight = (int) height.invoke(screen, module);
        require(shown.stream().flatMap(List::stream).count() == module.settings().size(),
                "settings: aim on shows all controls in production menu rows");
        AnticheatTestMod.CONFIG.setModuleBoolSetting(ID, "aimAssist", false);
        List<List<ModuleCatalog.Setting>> hidden = (List<List<ModuleCatalog.Setting>>) rows.invoke(null, module);
        require(hidden.stream().flatMap(List::stream).noneMatch(setting -> setting.key().equals("silentAim")
                        || (setting.key().startsWith("aim") && !setting.key().equals("aimAssist"))),
                "settings: aim off removes every dependent control from layout and hit testing");
        require(hidden.stream().flatMap(List::stream).anyMatch(setting -> setting.key().equals("aimAssist"))
                        && hidden.stream().flatMap(List::stream).anyMatch(setting -> setting.key().equals("minFall")),
                "settings: master switch and slam controls stay available");
        require((int) height.invoke(screen, module) < shownHeight, "settings: card shrinks without empty aim rows");
        AnticheatTestMod.CONFIG.saveProfile("auto-mace-ui-roundtrip");
        AnticheatTestMod.CONFIG.loadProfile("auto-mace-ui-roundtrip");
        require(!AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "aimAssist", true),
                "settings: aim off survives a production profile roundtrip");
        AnticheatTestMod.CONFIG.setModuleBoolSetting(ID, "aimAssist", true);
        require(((List<?>) rows.invoke(null, module)).size() == shown.size()
                        && (int) height.invoke(screen, module) == shownHeight,
                "settings: aim on restores all rows and original card height");
        require(AnticheatTestMod.CONFIG.getModuleSetting(ID, "aimPrediction", -1.0) == 1.25
                        && !AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "silentAim", true),
                "settings: hidden values survive toggling and profile reload");
        client.setScreen(null);
    }

    public static void recordSwing(ServerPlayerEntity player) {
        Sample current = instance == null ? null : instance.sample;
        if (current != null && current.startTick != 0) current.swings++;
    }

    private static ServerPlayerEntity serverPlayer(MinecraftServer server) {
        return server.getPlayerManager().getPlayerList().getFirst();
    }

    private static void command(MinecraftServer server, String command) {
        server.getCommandManager().parseAndExecute(server.getCommandSource(), command);
    }

    private void require(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
        checks.add("PASS: " + description);
    }

    private void finish(MinecraftClient client, boolean failed) {
        finished = true;
        phase = -1;
        AnticheatTestMod.CONFIG.setModuleEnabled(ID, false);
        Thread finisher = new Thread(() -> {
            try {
                if (diagnosticLog != null) diagnosticLog.close();
                Files.createDirectories(output);
                Files.write(output.resolve("checks.txt"), checks);
                if (diagnosticError != null) Files.writeString(output.resolve("diagnostic-error.txt"), diagnosticError.toString());
                Files.writeString(output.resolve("result.txt"), failed || diagnosticError != null ? "FAIL" : "PASS");
            } catch (Exception failure) {
                failure.printStackTrace();
                try { Files.writeString(output.resolve("result.txt"), "FAIL"); }
                catch (Exception ignored) { }
            } finally { client.execute(client::scheduleStop); }
        }, "auto-mace-regression-drain");
        finisher.start();
    }
}
