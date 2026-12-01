package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;

import java.util.HashMap;
import java.util.Map;

/**
 * AutoMace: watches the player's fall and slams the crosshair target with a mace, optionally
 * performing a two-stage axe stun slam against a shielded player first.
 */
public final class AutoMaceModule {
    private static final String ID = "autoMace";
    /** Extra reach margin used for the slam swaps, matching the reference module. */
    private static final double SLAM_REACH = 3.3;

    private static final Map<Integer, Long> slammedAt = new HashMap<>();

    private static long nextAttackAt;
    private static long lastAttackTick = Long.MIN_VALUE;
    private static int savedSlot = -1;
    private static double fallStartY = -1;
    private static boolean falling;
    private static boolean slamExecuted;
    private static boolean maceHit;
    private static int pendingStunTargetId = -1;
    private static int pendingStunMaceSlot = -1;
    private static int pendingStunWaitTicks;
    private static int pendingSlotRestoreTicks = -1;

    private AutoMaceModule() { }

    public static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null) {
            reset();
            return;
        }
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) {
            if (savedSlot != -1 && !flag("stayOnMace", false)) select(player, savedSlot);
            reset();
            return;
        }
        if (tickPendingStunSlam(client, player)) return;
        tickPendingSlotRestore(player);
        updateFall(player);
        attack(client, player);
    }

    private static boolean tickPendingStunSlam(MinecraftClient client, ClientPlayerEntity player) {
        if (pendingStunTargetId == -1) return false;
        if (pendingStunWaitTicks > 1) {
            pendingStunWaitTicks--;
            return true;
        }

        Entity rawTarget = client.world.getEntityById(pendingStunTargetId);
        int maceSlot = pendingStunMaceSlot;
        pendingStunTargetId = -1;
        pendingStunMaceSlot = -1;
        pendingStunWaitTicks = 0;
        if (!(rawTarget instanceof LivingEntity target) || !target.isAlive()) {
            scheduleSlotRestore();
            return true;
        }
        if (player.distanceTo(target) > 3.6F || player.isOnGround()) {
            scheduleSlotRestore();
            return true;
        }
        if (maceSlot < 0 || maceSlot >= 9) maceSlot = pickMaceSlot(player, currentFallDistance(player));
        if (maceSlot == -1) {
            scheduleSlotRestore();
            return true;
        }

        select(player, maceSlot);
        hit(client, player, target);
        slammedAt.put(target.getId(), (long) player.age);
        slamExecuted = true;
        maceHit = true;
        nextAttackAt = System.currentTimeMillis() + (long) Math.max(0.0, setting("attackDelay", 100.0));
        scheduleSlotRestore();
        return true;
    }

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
        boolean descending = vertical < -0.1;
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
            // Jumping again: re-arm for the next slam of the chain.
            maceHit = false;
            if (flag("chainSlams", true)) slamExecuted = false;
            fallStartY = currentY;
        }
        if (!falling) {
            falling = true;
            fallStartY = currentY;
            slamExecuted = false;
            maceHit = false;
        } else if (descending && fallStartY != -1 && currentY > fallStartY) {
            fallStartY = currentY;
        }
    }

    private static void attack(MinecraftClient client, ClientPlayerEntity player) {
        if (!falling || player.getVelocity().y >= -0.1) return;
        double fallDistance = currentFallDistance(player);
        if (fallDistance < setting("minFall", 3.0)) return;

        Entity target = client.crosshairTarget instanceof EntityHitResult hit ? hit.getEntity() : null;
        if (!isValidTarget(target)) return;
        if (flag("stunSlam", false) && tryStunSlam(client, player, target, fallDistance)) return;
        handleMaceAttack(client, player, target, fallDistance);
    }

    /** Axe hit first to drop a raised shield, then the mace hit lands while the shield is down. */
    private static boolean tryStunSlam(MinecraftClient client, ClientPlayerEntity player, Entity target, double fallDistance) {
        if (!(target instanceof PlayerEntity enemy)) return false;
        if (!enemy.isBlocking() || !enemy.getActiveItem().isOf(Items.SHIELD)) return false;
        if (fallDistance < setting("slamMinFall", 1.5)) return false;
        if (!flag("chainSlams", true) && slamExecuted) return false;
        if (player.distanceTo(enemy) > SLAM_REACH) return false;
        long tick = player.age;
        Long last = slammedAt.get(enemy.getId());
        if (last != null && tick - last < 4L) return false;

        int axeSlot = flag("onlyAxe", false) && isAxe(player.getMainHandStack())
                ? player.getInventory().getSelectedSlot()
                : findAxeSlot(player);
        if (axeSlot == -1) return false;
        int maceSlot = pickMaceSlot(player, fallDistance);
        if (maceSlot == -1) return false;

        if (savedSlot == -1) savedSlot = player.getInventory().getSelectedSlot();
        select(player, axeSlot);
        hit(client, player, enemy);

        if (flag("twoTickStunSlam", true)) {
            pendingStunTargetId = enemy.getId();
            pendingStunMaceSlot = maceSlot;
            pendingStunWaitTicks = Math.max(1, (int) Math.round(setting("axeShowTicks", 1.0)));
            return true;
        }

        select(player, maceSlot);
        hit(client, player, enemy);

        slammedAt.put(enemy.getId(), tick);
        slamExecuted = true;
        maceHit = true;
        nextAttackAt = System.currentTimeMillis() + (long) setting("attackDelay", 100.0);
        scheduleSlotRestore();
        return true;
    }

    private static void handleMaceAttack(MinecraftClient client, ClientPlayerEntity player, Entity target, double fallDistance) {
        if (maceHit) return;
        boolean smartSwitch = flag("autoSwitchMace", true) || flag("detectMace", true);
        if (!holdingMace(player)) {
            if (savedSlot == -1) savedSlot = player.getInventory().getSelectedSlot();
            if (smartSwitch) {
                switchToAppropriateMace(player, fallDistance);
            } else {
                select(player, findAnyMaceSlot(player));
            }
        } else if (smartSwitch) {
            switchToAppropriateMace(player, fallDistance);
        }
        if (flag("requireFullCooldown", true) && player.getAttackCooldownProgress(0.5F) < 1.0F) return;
        if (!holdingMace(player)) return;
        long now = System.currentTimeMillis();
        if (now < nextAttackAt) return;
        long tick = player.age;
        if (tick == lastAttackTick) return;
        lastAttackTick = tick;
        nextAttackAt = now + (long) Math.max(0.0, setting("attackDelay", 100.0));
        hit(client, player, target);
        maceHit = true;
    }

    private static void hit(MinecraftClient client, ClientPlayerEntity player, Entity target) {
        client.interactionManager.attackEntity(player, target);
        // attackEntity already swings the arm; an extra swing is a second animation packet the
        // server never asked for, so it is only sent when swing prevention is off.
        if (!flag("swingPrevention", true)) player.swingHand(Hand.MAIN_HAND);
    }

    private static void switchToAppropriateMace(ClientPlayerEntity player, double fallDistance) {
        int slot = pickMaceSlot(player, fallDistance);
        if (slot == -1) slot = findAnyMaceSlot(player);
        if (slot != -1) select(player, slot);
    }

    private static int pickMaceSlot(ClientPlayerEntity player, double fallDistance) {
        int slot = -1;
        if (flag("detectMace", true)) {
            slot = fallDistance <= 20.0
                    ? findEnchantedMaceSlot(player, "breach")
                    : findEnchantedMaceSlot(player, "density");
        } else if (flag("autoSwitchMace", true)) {
            slot = fallDistance >= setting("densityThreshold", 7.0)
                    ? findEnchantedMaceSlot(player, "density")
                    : findEnchantedMaceSlot(player, "breach");
        }
        if (slot == -1) {
            slot = fallDistance <= 20.0
                    ? findEnchantedMaceSlot(player, "density")
                    : findEnchantedMaceSlot(player, "breach");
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
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isOf(Items.MACE)) return i;
        }
        return -1;
    }

    private static int findAxeSlot(ClientPlayerEntity player) {
        for (int i = 0; i < 9; i++) {
            if (isAxe(player.getInventory().getStack(i))) return i;
        }
        return -1;
    }

    private static boolean hasEnchantment(ItemStack stack, String path) {
        for (RegistryEntry<Enchantment> entry : stack.getEnchantments().getEnchantments()) {
            if (entry.getKey().map(key -> key.getValue().getPath()).filter(path::equals).isPresent()) return true;
        }
        return false;
    }

    private static boolean holdingMace(ClientPlayerEntity player) {
        return player.getMainHandStack().isOf(Items.MACE);
    }

    private static boolean isAxe(ItemStack stack) {
        return stack.isIn(ItemTags.AXES);
    }

    private static boolean isValidTarget(Entity entity) {
        if (entity == null || entity == MinecraftClient.getInstance().player) return false;
        if (!(entity instanceof LivingEntity living) || !living.isAlive()) return false;
        return entity instanceof PlayerEntity ? flag("targetPlayers", true) : flag("targetMobs", false);
    }

    private static void select(ClientPlayerEntity player, int slot) {
        if (slot >= 0 && slot < 9) player.getInventory().setSelectedSlot(slot);
    }

    private static double setting(String key, double fallback) {
        return AnticheatTestMod.CONFIG.getModuleSetting(ID, key, fallback);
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
        return Math.max(tracked, player.fallDistance);
    }

    private static void reset() {
        resetFall();
        savedSlot = -1;
        nextAttackAt = 0L;
        lastAttackTick = Long.MIN_VALUE;
        pendingStunTargetId = -1;
        pendingStunMaceSlot = -1;
        pendingStunWaitTicks = 0;
        pendingSlotRestoreTicks = -1;
        slammedAt.clear();
    }
}
