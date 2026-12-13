package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.HashMap;
import java.util.Map;

/** Performs mace drops and optional axe openers using the player's own aim. */
public final class AutoMaceModule {
    private static final String ID = "autoMace";
    private static final double SLAM_REACH = 3.3;
    private static final int MAX_STUN_WAIT_TICKS = 40;
    private static final long MAX_SENT_POSE_NANOS = 300_000_000L;
    private static final Map<Integer, Long> slammedAt = new HashMap<>();
    private static long nextAttackAtNanos;
    private static long lastAttackTick = Long.MIN_VALUE;
    private static int savedSlot = -1;
    private static double fallStartY = -1;
    private static boolean falling;
    private static boolean slamExecuted;
    private static boolean maceHit;
    private static int pendingStunTargetId = -1;
    private static int pendingStunMaceSlot = -1;
    private static int pendingStunWaitTicks;
    private static int pendingStunAge;
    private static int pendingSlotRestoreTicks = -1;
    private static ClientPlayerEntity activePlayer;
    private static ClientWorld activeWorld;
    private static ClientPlayerEntity tickPlayer;
    private static ClientWorld tickWorld;
    private static int tickAge;
    private static ClientPlayerEntity correctedPlayer;
    private static boolean attacking;
    private static volatile SentPose sentPose;

    private record SentPose(ClientPlayerEntity player, Vec3d position, float yaw, float pitch,
                            boolean hasPosition, boolean hasLook, int age, long nanos) { }

    private AutoMaceModule() { }

    public static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null) {
            sentPose = null;
            correctedPlayer = null;
            reset();
            activeWorld = null;
            tickPlayer = null;
            tickWorld = null;
            return;
        }
        if (correctedPlayer != player || player.isOnGround()) correctedPlayer = null;
        if (activePlayer != player || activeWorld != client.world) {
            if (activeWorld != null && activeWorld != client.world
                    || sentPose != null && sentPose.player != player) sentPose = null;
            reset();
            activePlayer = player;
            activeWorld = client.world;
        }
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) {
            if (savedSlot != -1 && !flag("stayOnMace", false)) select(player, savedSlot);
            reset();
            return;
        }
        if (!player.isAlive() || player.isSpectator() || client.currentScreen != null) {
            if (savedSlot != -1 && !flag("stayOnMace", false)) select(player, savedSlot);
            reset();
            return;
        }
        if (tickPlayer == player && tickWorld == client.world && tickAge == player.age) return;
        tickPlayer = player;
        tickWorld = client.world;
        tickAge = player.age;
        if (PearlCatchModule.ownsActions(client)) {
            suspend(client);
            return;
        }
        tickPendingSlotRestore(player);
        updateFall(player);
        Entity target = aimedTarget(client, player);
        if (tickPendingStunSlam(client, player)) return;
        attack(client, player, target);
    }

    private static boolean tickPendingStunSlam(MinecraftClient client, ClientPlayerEntity player) {
        if (pendingStunTargetId == -1) return false;
        Entity rawTarget = client.world.getEntityById(pendingStunTargetId);
        int maceSlot = pendingStunMaceSlot;
        if (!(rawTarget instanceof LivingEntity target) || !isValidTarget(target)
                || !canSmash(player) || !canHit(client, player, target)
                || ++pendingStunAge > MAX_STUN_WAIT_TICKS) {
            clearPendingStun();
            scheduleSlotRestore();
            return true;
        }
        if (--pendingStunWaitTicks > 0) return true;
        if (maceSlot < 0 || maceSlot >= 9 || !player.getInventory().getStack(maceSlot).isOf(Items.MACE)) {
            maceSlot = pickMaceSlot(player, currentFallDistance(player));
        }
        if (maceSlot == -1) {
            clearPendingStun();
            scheduleSlotRestore();
            return true;
        }
        select(player, maceSlot);
        if (!hit(client, player, target)) return true;
        clearPendingStun();
        slammedAt.put(target.getId(), (long) player.age);
        slamExecuted = true;
        maceHit = true;
        scheduleSlotRestore();
        return true;
    }

    private static void clearPendingStun() {
        pendingStunTargetId = -1;
        pendingStunMaceSlot = -1;
        pendingStunWaitTicks = 0;
        pendingStunAge = 0;
    }

    /** Yield before PearlCatch snapshots the hand, preserving the attack interval. */
    public static void suspend(MinecraftClient client) {
        if (client.player == activePlayer && savedSlot != -1 && !flag("stayOnMace", false)) {
            select(client.player, savedSlot);
        }
        savedSlot = -1;
        pendingSlotRestoreTicks = -1;
        clearPendingStun();
        resetFall();
    }

    public static boolean isAttacking() { return attacking; }

    public static void onServerCorrection(MinecraftClient client) {
        suspend(client);
        sentPose = null;
        // Vanilla does not reset fallDistance when applying a correction.
        correctedPlayer = client.player;
    }

    /** Observe actual dispatch; buffered send requests cannot establish attack alignment. */
    public static void recordMovement(ClientConnection connection, Packet<?> packet) {
        if (!(packet instanceof PlayerMoveC2SPacket move)) return;
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        if (player == null || client.getNetworkHandler() == null
                || client.getNetworkHandler().getConnection() != connection) return;
        SentPose previous = sentPose;
        if (previous != null && previous.player != player) previous = null;
        Vec3d position = previous == null ? player.getEntityPos() : previous.position;
        position = new Vec3d(move.getX(position.x), move.getY(position.y), move.getZ(position.z));
        float yaw = move.getYaw(previous == null ? player.getYaw() : previous.yaw);
        float pitch = move.getPitch(previous == null ? player.getPitch() : previous.pitch);
        if (!Double.isFinite(position.x) || !Double.isFinite(position.y) || !Double.isFinite(position.z)
                || !Float.isFinite(yaw) || !Float.isFinite(pitch)) {
            sentPose = null;
            return;
        }
        sentPose = new SentPose(player, position, yaw, pitch,
                move.changesPosition() || previous != null && previous.hasPosition,
                move.changesLook() || previous != null && previous.hasLook, player.age, System.nanoTime());
    }

    // Retain the runtime hook interface without owning or changing any rotation.
    public static boolean ownsRotation() { return false; }
    public static void beginMovement(ClientPlayerEntity player) { }
    public static void endMovement() { }
    public static void confirmTargetStationary(Entity target) { }

    private static void scheduleSlotRestore() {
        if (savedSlot != -1 && !flag("stayOnMace", false)) pendingSlotRestoreTicks = 1;
    }

    private static void tickPendingSlotRestore(ClientPlayerEntity player) {
        if (pendingSlotRestoreTicks < 0) return;
        if (pendingSlotRestoreTicks > 0) {
            pendingSlotRestoreTicks--;
            return;
        }
        pendingSlotRestoreTicks = -1;
        if (savedSlot != -1 && !flag("stayOnMace", false)) {
            select(player, savedSlot);
            savedSlot = -1;
        }
    }

    private static void updateFall(ClientPlayerEntity player) {
        double vertical = player.getVelocity().y;
        double currentY = player.getY();
        if (player.isOnGround()) {
            if (falling) resetFall();
            if (savedSlot != -1 && pendingStunTargetId == -1 && !flag("stayOnMace", false)) {
                select(player, savedSlot);
                savedSlot = -1;
            }
            return;
        }
        if (vertical > 0.1 && (maceHit || slamExecuted)) {
            maceHit = false;
            if (flag("chainSlams", true)) slamExecuted = false;
            fallStartY = currentY;
        }
        if (!falling) {
            falling = true;
            fallStartY = currentY;
            slamExecuted = false;
            maceHit = false;
        } else if (fallStartY != -1 && currentY > fallStartY) {
            fallStartY = currentY;
        }
    }

    private static Box targetBox(Entity target) {
        Vec3d received = target.getInterpolator() == null ? target.getEntityPos() : target.getInterpolator().getLerpedPos();
        return target.getBoundingBox().offset(received.subtract(target.getEntityPos()));
    }

    private static boolean clearLine(MinecraftClient client, ClientPlayerEntity player, Vec3d point) {
        return client.world.raycast(new RaycastContext(player.getEyePos(), point,
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, player)).getType() == HitResult.Type.MISS;
    }

    private static double attackReach(ClientPlayerEntity player) {
        return Math.min(SLAM_REACH, player.getEntityInteractionRange());
    }

    /** Resolve the current manual ray directly; rendered crosshair selection can lag a falling tick. */
    private static Entity aimedTarget(MinecraftClient client, ClientPlayerEntity player) {
        Vec3d eye = player.getEyePos();
        double reach = attackReach(player);
        Vec3d end = eye.add(player.getRotationVector().multiply(reach));
        Entity closest = null;
        double distance = reach * reach;
        for (Entity candidate : client.world.getOtherEntities(player, player.getBoundingBox().expand(reach),
                AutoMaceModule::isValidTarget)) {
            Box box = targetBox(candidate);
            Vec3d point = box.contains(eye) ? eye : box.raycast(eye, end).orElse(null);
            if (point != null && eye.squaredDistanceTo(point) <= distance && clearLine(client, player, point)) {
                closest = candidate;
                distance = eye.squaredDistanceTo(point);
            }
        }
        return closest;
    }

    private static boolean canHit(MinecraftClient client, ClientPlayerEntity player, Entity target) {
        if (!isValidTarget(target) || client.world.getEntityById(target.getId()) != target) return false;
        SentPose sent = sentPose;
        long now = System.nanoTime();
        if (sent == null || sent.player != player || !sent.hasPosition || !sent.hasLook) return false;
        if (now < sent.nanos || now - sent.nanos > MAX_SENT_POSE_NANOS
                || player.age < sent.age || player.age - sent.age > 1) return false;
        if (sent.position.squaredDistanceTo(player.getEntityPos()) > 1.0E-6) return false;
        Vec3d eye = sent.position.add(0.0, player.getEyePos().y - player.getY(), 0.0);
        Box box = targetBox(target);
        Box visibleBox = target.getBoundingBox();
        Box inner = box.contract(box.getLengthX() * 0.1,
                Math.min(0.05, box.getLengthY() * 0.1), box.getLengthZ() * 0.1);
        // The existing dispatched look must align before the next movement is sent.
        Vec3d sentEnd = eye.add(player.getRotationVector(sent.pitch, sent.yaw).multiply(attackReach(player)));
        Vec3d sentHit = inner.raycast(eye, sentEnd).orElse(null);
        // Replication and rendering can disagree while a target moves. Require
        // the already dispatched look to cross both observed hitboxes.
        Vec3d visibleHit = visibleBox.raycast(eye, sentEnd).orElse(null);
        if (!(inner.contains(eye) || sentHit != null) || !(visibleBox.contains(eye) || visibleHit != null)) return false;
        if (sentHit != null && !clearLine(client, player, sentHit)
                || visibleHit != null && !clearLine(client, player, visibleHit)) return false;
        Vec3d end = eye.add(player.getRotationVector().multiply(attackReach(player)));
        Vec3d hit = box.raycast(eye, end).orElse(null);
        Vec3d visibleCurrentHit = visibleBox.raycast(eye, end).orElse(null);
        return (box.contains(eye) || hit != null && clearLine(client, player, hit))
                && (visibleBox.contains(eye) || visibleCurrentHit != null && clearLine(client, player, visibleCurrentHit));
    }

    private static void attack(MinecraftClient client, ClientPlayerEntity player, Entity target) {
        if (maceHit || !canSmash(player) || !canHit(client, player, target)) return;
        double fallDistance = currentFallDistance(player);
        if (flag("stunSlam", false) && tryStunSlam(client, player, target, fallDistance)) return;
        handleMaceAttack(client, player, target, fallDistance);
    }

    /** Axe opener and mace follow-up always cross a client tick boundary. */
    private static boolean tryStunSlam(MinecraftClient client, ClientPlayerEntity player, Entity target, double fallDistance) {
        if (!(target instanceof PlayerEntity enemy)) return false;
        if (!enemy.isBlocking() || !enemy.getActiveItem().isOf(Items.SHIELD)) return false;
        if (fallDistance < boundedSetting("slamMinFall", 1.5, 0.5, 10.0)) return false;
        if (!flag("chainSlams", true) && slamExecuted) return false;
        long tick = player.age;
        Long last = slammedAt.get(enemy.getId());
        if (last != null && tick - last < 4L) return false;
        if (flag("onlyAxe", false) && !isAxe(player.getMainHandStack())) return false;
        int axeSlot = flag("onlyAxe", false) ? player.getInventory().getSelectedSlot() : findAxeSlot(player);
        if (axeSlot == -1) return false;
        int maceSlot = pickMaceSlot(player, fallDistance);
        if (maceSlot == -1) return false;
        if (savedSlot == -1) savedSlot = player.getInventory().getSelectedSlot();
        select(player, axeSlot);
        if (!hit(client, player, enemy)) return true;
        pendingStunTargetId = enemy.getId();
        pendingStunMaceSlot = maceSlot;
        pendingStunWaitTicks = flag("twoTickStunSlam", true)
                ? (int) Math.round(boundedSetting("axeShowTicks", 1.0, 1.0, 4.0)) : 1;
        pendingStunAge = 0;
        slammedAt.put(enemy.getId(), tick);
        return true;
    }

    private static void handleMaceAttack(MinecraftClient client, ClientPlayerEntity player, Entity target, double fallDistance) {
        if (maceHit) return;
        boolean smartSwitch = flag("autoSwitchMace", true) || flag("detectMace", true);
        if (!holdingMace(player)) {
            if (savedSlot == -1) savedSlot = player.getInventory().getSelectedSlot();
            if (smartSwitch) switchToAppropriateMace(player, fallDistance);
            else select(player, findAnyMaceSlot(player));
        } else if (smartSwitch) switchToAppropriateMace(player, fallDistance);
        if (!holdingMace(player)) return;
        if (hit(client, player, target)) maceHit = true;
    }

    private static boolean canSmash(ClientPlayerEntity player) {
        return falling && !player.isOnGround() && player.getVelocity().y < -0.1
                && !player.getAbilities().flying && !player.hasVehicle() && !player.isTouchingWater()
                && !player.isInLava() && !player.isGliding() && !player.isClimbing() && !player.isUsingItem()
                && currentFallDistance(player) >= boundedSetting("minFall", 3.0, 1.0, 10.0);
    }

    private static boolean hit(MinecraftClient client, ClientPlayerEntity player, Entity target) {
        long now = System.nanoTime();
        if (attacking || player.age == lastAttackTick || now < nextAttackAtNanos) return false;
        if (PearlCatchModule.ownsActions(client) || player.isUsingItem()) return false;
        if (flag("requireFullCooldown", true) && player.getAttackCooldownProgress(0.5F) < 1.0F) return false;
        lastAttackTick = player.age;
        nextAttackAtNanos = now + (long) (boundedSetting("attackDelay", 100.0, 0.0, 500.0) * 1_000_000.0);
        attacking = true;
        try {
            client.interactionManager.attackEntity(player, target);
            player.swingHand(Hand.MAIN_HAND);
        } finally {
            attacking = false;
        }
        return true;
    }

    private static void switchToAppropriateMace(ClientPlayerEntity player, double fallDistance) {
        int slot = pickMaceSlot(player, fallDistance);
        if (slot == -1) slot = findAnyMaceSlot(player);
        if (slot != -1) select(player, slot);
    }

    private static int pickMaceSlot(ClientPlayerEntity player, double fallDistance) {
        int slot = -1;
        if (flag("detectMace", true)) {
            slot = fallDistance <= 20.0 ? findEnchantedMaceSlot(player, "breach") : findEnchantedMaceSlot(player, "density");
        } else if (flag("autoSwitchMace", true)) {
            slot = fallDistance >= setting("densityThreshold", 7.0)
                    ? findEnchantedMaceSlot(player, "density") : findEnchantedMaceSlot(player, "breach");
        }
        if (slot == -1) {
            slot = fallDistance <= 20.0 ? findEnchantedMaceSlot(player, "density") : findEnchantedMaceSlot(player, "breach");
        }
        return slot != -1 ? slot : findAnyMaceSlot(player);
    }

    private static int findEnchantedMaceSlot(ClientPlayerEntity player, String enchantmentPath) {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (stack.isOf(Items.MACE) && hasEnchantment(stack, enchantmentPath)) return i;
        }
        return -1;
    }

    private static int findAnyMaceSlot(ClientPlayerEntity player) {
        for (int i = 0; i < 9; i++) if (player.getInventory().getStack(i).isOf(Items.MACE)) return i;
        return -1;
    }

    private static int findAxeSlot(ClientPlayerEntity player) {
        for (int i = 0; i < 9; i++) if (isAxe(player.getInventory().getStack(i))) return i;
        return -1;
    }

    private static boolean hasEnchantment(ItemStack stack, String path) {
        for (RegistryEntry<Enchantment> entry : stack.getEnchantments().getEnchantments()) {
            if (entry.getKey().map(key -> key.getValue().getPath()).filter(path::equals).isPresent()) return true;
        }
        return false;
    }

    private static boolean holdingMace(ClientPlayerEntity player) { return player.getMainHandStack().isOf(Items.MACE); }
    private static boolean isAxe(ItemStack stack) { return stack.isIn(ItemTags.AXES); }

    private static boolean isValidTarget(Entity entity) {
        if (entity == null || entity == MinecraftClient.getInstance().player) return false;
        if (!(entity instanceof LivingEntity living) || !living.isAlive() || living.isRemoved()
                || living.isSpectator() || !living.canHit() || living instanceof ArmorStandEntity) return false;
        return entity instanceof PlayerEntity ? flag("targetPlayers", true) : flag("targetMobs", false);
    }

    private static void select(ClientPlayerEntity player, int slot) {
        if (slot >= 0 && slot < 9) player.getInventory().setSelectedSlot(slot);
    }

    private static double setting(String key, double fallback) {
        double value = AnticheatTestMod.CONFIG.getModuleSetting(ID, key, fallback);
        return Double.isFinite(value) ? value : fallback;
    }

    private static double boundedSetting(String key, double fallback, double min, double max) {
        return MathHelper.clamp(setting(key, fallback), min, max);
    }

    private static boolean flag(String key, boolean fallback) {
        return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, key, fallback);
    }

    private static void resetFall() {
        falling = false;
        fallStartY = -1;
        slamExecuted = false;
        maceHit = false;
    }

    private static double currentFallDistance(ClientPlayerEntity player) {
        double tracked = fallStartY == -1 ? 0.0 : Math.max(0.0, fallStartY - player.getY());
        return correctedPlayer == player ? tracked : Math.max(tracked, player.fallDistance);
    }

    private static void reset() {
        resetFall();
        activePlayer = null;
        savedSlot = -1;
        // A reset must not shorten an already committed attack interval.
        if (tickPlayer != MinecraftClient.getInstance().player) lastAttackTick = Long.MIN_VALUE;
        clearPendingStun();
        pendingSlotRestoreTicks = -1;
        slammedAt.clear();
    }
}
