package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Vec3d;

/**
 * AutoShieldBreaker: when the target has its shield up and is facing you, an axe is selected
 * before the hit goes out, because an axe disables a shield. The hit itself is left to the normal
 * attack, optionally followed by a second stunned hit, and the original slot comes back after.
 */
public final class AutoShieldBreaker {
    private static final String ID = "autoShieldBreaker";
    /** Silent mode hands the slot back on the next tick. */
    private static final long SILENT_SWAP_BACK_MS = 50L;

    private static long lastBreakTime;
    private static boolean needsSwapBack;
    private static long swapBackTime;
    private static int originalSlot = -1;

    private static boolean pendingStun;
    private static int stunTargetId = -1;
    private static long stunAttackTime;

    private AutoShieldBreaker() { }

    /** Called from the attack mixin before the hit is sent; the hit itself is not cancelled. */
    public static void onAttack(MinecraftClient client, PlayerEntity player, Entity target) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) return;
        if (client.world == null || client.interactionManager == null) return;
        if (!(target instanceof LivingEntity living) || !living.isBlocking()) return;
        if (!shieldFacesUs(living, player)) return;
        // Only sword hits are turned into axe hits; anything else is left alone.
        if (!player.getMainHandStack().isIn(ItemTags.SWORDS)) return;

        long now = System.currentTimeMillis();
        if (now - lastBreakTime < (long) AnticheatTestMod.CONFIG.getModuleSetting(ID, "delay", 0.0)) return;

        int axeSlot = findAxeSlot(player);
        if (axeSlot == -1) return;

        int oldSlot = player.getInventory().getSelectedSlot();
        if (oldSlot == axeSlot) {
            // Already holding the axe: just take the free hit.
            lastBreakTime = now;
            triggerStun(living, now);
            return;
        }

        select(player, axeSlot);
        lastBreakTime = now;

        if ("Silent".equals(choiceName("mode"))) {
            needsSwapBack = true;
            originalSlot = oldSlot;
            swapBackTime = now + SILENT_SWAP_BACK_MS;
        } else if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "swapBack", true)) {
            needsSwapBack = true;
            originalSlot = oldSlot;
            swapBackTime = now + (long) AnticheatTestMod.CONFIG.getModuleSetting(ID, "swapBackDelay", 150.0);
        } else {
            needsSwapBack = false;
            originalSlot = -1;
        }

        triggerStun(living, now);
    }

    public static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) {
            if (needsSwapBack && player != null) select(player, originalSlot);
            reset();
            return;
        }
        if (player == null || client.world == null || client.interactionManager == null) {
            reset();
            return;
        }

        long now = System.currentTimeMillis();
        if (needsSwapBack && now >= swapBackTime) {
            select(player, originalSlot);
            needsSwapBack = false;
            originalSlot = -1;
            swapBackTime = 0L;
        }

        if (pendingStun && now >= stunAttackTime) {
            pendingStun = false;
            Entity target = client.world.getEntityById(stunTargetId);
            stunTargetId = -1;
            if (target instanceof LivingEntity living && living.isAlive()
                    && player.distanceTo(living) <= player.getEntityInteractionRange()) {
                client.interactionManager.attackEntity(player, living);
                player.swingHand(Hand.MAIN_HAND);
            }
        }
    }

    private static void triggerStun(LivingEntity target, long now) {
        if (!AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "stun", true)) return;
        pendingStun = true;
        stunTargetId = target.getId();
        stunAttackTime = now + (long) AnticheatTestMod.CONFIG.getModuleSetting(ID, "hitDelay", 100.0);
    }

    /** True when the target's shield is turned towards the attacker. */
    private static boolean shieldFacesUs(LivingEntity target, PlayerEntity player) {
        Vec3d attackerPos = player.getEntityPos();
        Vec3d defenderPos = target.getEntityPos();
        Vec3d toDefender = defenderPos.subtract(attackerPos);
        toDefender = new Vec3d(toDefender.x, 0.0, toDefender.z);
        if (toDefender.lengthSquared() < 1.0E-6) return true;
        Vec3d defenderLook = target.getRotationVector();
        Vec3d flatLook = new Vec3d(defenderLook.x, 0.0, defenderLook.z);
        if (flatLook.lengthSquared() < 1.0E-6) return true;
        return toDefender.normalize().dotProduct(flatLook.normalize()) < 0.0;
    }

    private static int findAxeSlot(PlayerEntity player) {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (stack.isIn(ItemTags.AXES)) return i;
        }
        return -1;
    }

    private static void select(PlayerEntity player, int slot) {
        if (slot >= 0 && slot < 9 && player.getInventory().getSelectedSlot() != slot) {
            player.getInventory().setSelectedSlot(slot);
        }
    }

    private static String choiceName(String key) {
        ModuleCatalog.Module module = ModuleCatalog.find(ID);
        if (module != null) {
            for (ModuleCatalog.Setting setting : module.settings()) {
                if (setting.isChoice() && setting.key().equals(key)) {
                    return setting.optionName(AnticheatTestMod.CONFIG.getModuleSetting(ID, key, 0.0));
                }
            }
        }
        return "Swap";
    }

    private static void reset() {
        needsSwapBack = false;
        swapBackTime = 0L;
        originalSlot = -1;
        pendingStun = false;
        stunTargetId = -1;
        lastBreakTime = 0L;
    }
}
