package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.PiercingWeaponComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.Vec3d;

/**
 * SpearMaceDTap: hits a falling target with a spear first (the piercing hit does not cancel the
 * fall) and then swaps to a Density mace for the slam, so one fall lands two hits.
 *
 * <p>Auto mode starts the sequence by itself when the player is falling; On Attack mode only
 * reacts to the player's own spear hit, which it sees from the interaction-manager mixin.
 */
public final class SpearMaceDTap {
    private static final String ID = "spearMaceDTap";
    /** Extra reach margin the reference adds on top of the configured range. */
    private static final double RANGE_MARGIN = 0.35;
    private static final int RESTORE_COOLDOWN_TICKS = 6;

    private enum Phase { IDLE, UNGLIDE_CHEST, WAIT_MACE, RESTORE_SLOT }

    private static Phase phase = Phase.IDLE;
    private static int targetEntityId = -1;
    private static int savedSlot = -1;
    private static int maceSlot = -1;
    private static int waitTicks;
    private static int cooldownTicks;
    /** True while the module itself attacks, so its own hit never restarts the sequence. */
    private static boolean internalGuard;

    private SpearMaceDTap() { }

    /** Called from the attack mixin before the player's own hit is sent (Mode: On Attack). */
    public static void onManualAttack(MinecraftClient client, PlayerEntity player, Entity target) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID) || internalGuard) return;
        if (phase != Phase.IDLE || cooldownTicks > 0) return;
        if (client.world == null || client.interactionManager == null) return;
        if (onAttackMode() != 1) return;
        if (!isValidTarget(client, target)) return;
        if (!isSpear(player.getMainHandStack())) return;
        double minFall = num("minFall", 2.5);
        if (player.fallDistance < minFall && !player.isGliding()) return;
        int foundMace = findMaceSlot(player);
        if (foundMace == -1) return;

        savedSlot = player.getInventory().getSelectedSlot();
        targetEntityId = target.getId();
        maceSlot = foundMace;
        if (player.isGliding() && flag("autoUnglide", true) && findChestplateSlot(player) != -1) {
            phase = Phase.UNGLIDE_CHEST;
            waitTicks = 0;
        } else {
            phase = Phase.WAIT_MACE;
            waitTicks = swapDelay();
        }
    }

    public static void tick(MinecraftClient client) {
        PlayerEntity player = client.player;
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) {
            if (savedSlot != -1 && player != null) select(player, savedSlot);
            reset();
            return;
        }
        if (player == null || client.world == null || client.interactionManager == null) {
            reset();
            return;
        }

        if (cooldownTicks > 0) cooldownTicks--;

        switch (phase) {
            case IDLE -> {
                if (onAttackMode() == 0 && cooldownTicks <= 0) tryStartAuto(client, player);
            }
            case UNGLIDE_CHEST -> executeUnglideStep(client, player);
            case WAIT_MACE -> executeMaceSlamStep(client, player);
            case RESTORE_SLOT -> {
                if (flag("swapBack", true)) {
                    restoreSlotNow(player);
                } else {
                    savedSlot = -1;
                }
                cooldownTicks = RESTORE_COOLDOWN_TICKS;
                resetPhase();
            }
        }
    }

    private static void tryStartAuto(MinecraftClient client, PlayerEntity player) {
        Vec3d velocity = player.getVelocity();
        boolean gliding = player.isGliding();
        if (player.isOnGround() || (!gliding && velocity.y >= -0.08)) return;
        double minFall = num("minFall", 2.5);
        if (!gliding && player.fallDistance < minFall) return;

        Entity target = resolveTarget(client, player);
        if (target == null) return;

        int spearSlot = findSpearSlot(player);
        int foundMace = findMaceSlot(player);
        if (spearSlot == -1 || foundMace == -1) return;
        ItemStack offhand = player.getOffHandStack();
        if (gliding && flag("autoUnglide", true)
                && findChestplateSlot(player) == -1 && !isChestplate(offhand)) {
            return;
        }

        savedSlot = player.getInventory().getSelectedSlot();
        select(player, spearSlot);

        ItemStack spear = player.getInventory().getStack(spearSlot);
        PiercingWeaponComponent piercing = spear.get(DataComponentTypes.PIERCING_WEAPON);
        boolean onCrosshair = client.crosshairTarget instanceof EntityHitResult hit
                && hit.getEntity() == target;

        internalGuard = true;
        try {
            if (piercing != null && flag("preferPiercing", true) && onCrosshair) {
                client.interactionManager.attackWithPiercingWeapon(piercing);
            } else {
                client.interactionManager.attackEntity(player, target);
            }
            player.swingHand(Hand.MAIN_HAND);
        } finally {
            internalGuard = false;
        }

        targetEntityId = target.getId();
        maceSlot = foundMace;

        if (gliding && flag("autoUnglide", true)) {
            phase = Phase.UNGLIDE_CHEST;
            waitTicks = 0;
        } else {
            phase = Phase.WAIT_MACE;
            waitTicks = swapDelay();
        }
    }

    /** Drops the elytra for a chestplate so the slam counts as a real fall, not flight. */
    private static void executeUnglideStep(MinecraftClient client, PlayerEntity player) {
        ItemStack offhand = player.getOffHandStack();
        if (isChestplate(offhand)) {
            client.interactionManager.interactItem(player, Hand.OFF_HAND);
            player.swingHand(Hand.OFF_HAND);
            phase = Phase.WAIT_MACE;
            waitTicks = 1;
            return;
        }
        int chestSlot = findChestplateSlot(player);
        if (chestSlot == -1) {
            restoreSlotNow(player);
            reset();
            return;
        }
        select(player, chestSlot);
        client.interactionManager.interactItem(player, Hand.MAIN_HAND);
        player.swingHand(Hand.MAIN_HAND);
        phase = Phase.WAIT_MACE;
        waitTicks = swapDelay();
    }

    private static void executeMaceSlamStep(MinecraftClient client, PlayerEntity player) {
        if (waitTicks > 1) {
            waitTicks--;
            return;
        }
        Entity raw = client.world.getEntityById(targetEntityId);
        LivingEntity target = raw instanceof LivingEntity living ? living : null;
        if (target == null || !target.isAlive() || player.isOnGround()) {
            phase = Phase.RESTORE_SLOT;
            return;
        }
        double maxRange = num("range", 3.3) + RANGE_MARGIN;
        if (player.distanceTo(target) > maxRange) {
            phase = Phase.RESTORE_SLOT;
            return;
        }
        int slot = maceSlot >= 0 && maceSlot < 9 ? maceSlot : findMaceSlot(player);
        if (slot == -1) {
            phase = Phase.RESTORE_SLOT;
            return;
        }

        select(player, slot);
        internalGuard = true;
        try {
            client.interactionManager.attackEntity(player, target);
            player.swingHand(Hand.MAIN_HAND);
        } finally {
            internalGuard = false;
        }
        phase = Phase.RESTORE_SLOT;
    }

    private static Entity resolveTarget(MinecraftClient client, PlayerEntity player) {
        double maxRange = num("range", 3.3);
        if (client.crosshairTarget instanceof EntityHitResult hit) {
            Entity hovered = hit.getEntity();
            if (isValidTarget(client, hovered) && player.distanceTo(hovered) <= maxRange) return hovered;
        }
        Entity best = null;
        double bestDist = maxRange;
        for (Entity entity : client.world.getEntities()) {
            if (!isValidTarget(client, entity)) continue;
            double dist = player.distanceTo(entity);
            if (dist <= bestDist) {
                bestDist = dist;
                best = entity;
            }
        }
        return best;
    }

    private static boolean isValidTarget(MinecraftClient client, Entity entity) {
        if (entity == null || entity == client.player) return false;
        if (!(entity instanceof LivingEntity living) || !living.isAlive() || living.isSpectator()) return false;
        if (entity instanceof PlayerEntity) return flag("targetPlayers", true);
        return flag("targetMobs", false);
    }

    private static int findSpearSlot(PlayerEntity player) {
        for (int i = 0; i < 9; i++) {
            if (isSpear(player.getInventory().getStack(i))) return i;
        }
        return -1;
    }

    private static boolean isSpear(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (stack.get(DataComponentTypes.PIERCING_WEAPON) != null) return true;
        return Registries.ITEM.getId(stack.getItem()).getPath().toLowerCase().contains("spear");
    }

    /** Density mace first, any mace as the fallback. */
    private static int findMaceSlot(PlayerEntity player) {
        int anyMace = -1;
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (!stack.isOf(Items.MACE)) continue;
            if (hasEnchantment(stack, "density")) return i;
            if (anyMace == -1) anyMace = i;
        }
        return anyMace;
    }

    private static int findChestplateSlot(PlayerEntity player) {
        if (!player.getEquippedStack(EquipmentSlot.CHEST).isOf(Items.ELYTRA)) return -1;
        for (int i = 0; i < 9; i++) {
            if (isChestplate(player.getInventory().getStack(i))) return i;
        }
        return -1;
    }

    private static boolean isChestplate(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return Registries.ITEM.getId(stack.getItem()).getPath().endsWith("_chestplate");
    }

    private static boolean hasEnchantment(ItemStack stack, String path) {
        for (RegistryEntry<Enchantment> entry : stack.getEnchantments().getEnchantments()) {
            if (entry.getKey().map(key -> key.getValue().getPath()).filter(path::equals).isPresent()) return true;
        }
        return false;
    }

    private static void select(PlayerEntity player, int slot) {
        if (slot >= 0 && slot < 9 && player.getInventory().getSelectedSlot() != slot) {
            player.getInventory().setSelectedSlot(slot);
        }
    }

    private static void restoreSlotNow(PlayerEntity player) {
        if (savedSlot >= 0 && savedSlot < 9) select(player, savedSlot);
        savedSlot = -1;
    }

    private static void resetPhase() {
        phase = Phase.IDLE;
        targetEntityId = -1;
        maceSlot = -1;
        waitTicks = 0;
    }

    private static void reset() {
        resetPhase();
        savedSlot = -1;
        cooldownTicks = 0;
        internalGuard = false;
    }

    /** 0 = Auto, 1 = On Attack. */
    private static int onAttackMode() {
        return (int) Math.round(AnticheatTestMod.CONFIG.getModuleSetting(ID, "mode", 0.0));
    }

    private static int swapDelay() {
        return Math.max(1, (int) Math.round(num("swapDelay", 1.0)));
    }

    private static double num(String key, double fallback) {
        return AnticheatTestMod.CONFIG.getModuleSetting(ID, key, fallback);
    }

    private static boolean flag(String key, boolean fallback) {
        return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, key, fallback);
    }
}
