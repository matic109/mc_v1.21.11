package dev.mccheat;

import dev.mccheat.mixin.MinecraftClientAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.PiercingWeaponComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.registry.Registries;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.Hand;

/**
 * Lunge Swap: only ever touches spears. The moment the module is switched on it finds the Lunge
 * spear in the hotbar, puts it in hand and performs a jab so the server gives the player the
 * lunge boost, then hands the original slot back after the configured delay and switches itself
 * off again, so one click is one lunge.
 *
 * <p>The jab is the part servers are picky about. It is a {@code STAB} action with no target: the
 * server raycasts itself and throws the whole attack away when the attack bar is not full, and it
 * then applies Lunge from the armed slot, not from the item the client asked about. So the module
 * waits for a full attack bar (holding whatever is in hand, which sets how fast the bar refills)
 * and only then hands the server the spear slot and the jab inside one tick.
 */
public final class AttributeSwapModule {
    private static final String ID = "attributeSwap";
    /** Upper bound on how long a click is kept alive while the attack bar refills. */
    private static final int MAX_CHARGE_WAIT_TICKS = 60;

    /** Module state adopted on the first tick in a world, so joining with it on never dashes. */
    private static boolean primed;
    private static boolean wasEnabled;
    /** Slot to hand back, or -1 when nothing is pending. */
    private static int prevSlot = -1;
    /** Ticks left before the slot is handed back; 0 means the delay is not running. */
    private static int delayTicks;
    /** "Swap" or "Silent"; empty when no swap is pending. */
    private static String swapMode = "";
    /** Player age the last jab was sent in, so the slot never returns inside that same tick. */
    private static long lastLungeTick = Long.MIN_VALUE;
    /** True while the module should switch itself off once the slot has been handed back. */
    private static boolean autoDisablePending;
    /** Ticks left to wait for a jab the server will accept; 0 means no lunge is armed. */
    private static int waitTicks;

    private AttributeSwapModule() { }

    /**
     * Runs the lunge the instant the module switch is clicked, so nothing is spent waiting for the
     * next client tick. Called from every place that toggles a module by hand.
     */
    public static void onModuleToggled(String moduleId, boolean enabled) {
        if (!ID.equals(moduleId)) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null || client.interactionManager == null) {
            // Outside a world: only adopt the state, so joining the next world never dashes.
            primed = true;
            wasEnabled = enabled;
            waitTicks = 0;
            return;
        }
        if (!enabled) {
            disarm(client, client.player);
            wasEnabled = false;
            return;
        }
        primed = true;
        wasEnabled = true;
        autoDisablePending = true;
        arm(client, client.player);
    }

    public static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null) {
            reset();
            return;
        }
        boolean enabled = AnticheatTestMod.CONFIG.moduleEnabled(ID);
        if (!primed) {
            // First tick of this session: adopt the saved state instead of acting on it.
            primed = true;
            wasEnabled = enabled;
            return;
        }
        if (!enabled) {
            if (wasEnabled) disarm(client, player);
            wasEnabled = false;
            return;
        }
        if (!wasEnabled) {
            wasEnabled = true;
            autoDisablePending = true;
            arm(client, player);
        }
        boolean jabbed = false;
        if (waitTicks > 0) {
            jabbed = tryJab(client, player);
            if (!jabbed && --waitTicks == 0) {
                Notifications.push("Lunge Swap", failureReason(player), 0xFFF87171);
            }
        }
        // A lunge started this tick keeps the spear in hand until the next tick, so the jab always
        // reaches the server with the spear still selected.
        if (!jabbed) tickSwapBack(client, player);
        if (autoDisablePending && waitTicks == 0 && prevSlot < 0) switchOff();
    }

    /** Arms one click: remembers that a lunge is wanted and tries it straight away. */
    private static void arm(MinecraftClient client, ClientPlayerEntity player) {
        if (waitTicks > 0) return;
        if (findLungeSpearSlot(player) == -1) {
            Notifications.push("Lunge Swap", "No spear with Lunge in the hotbar", 0xFFF87171);
            return;
        }
        // A jab is only accepted when the bar is full, and how long that takes depends on the item
        // held between lunges, so the wait is taken from the current attack cooldown.
        waitTicks = Math.min(MAX_CHARGE_WAIT_TICKS,
                Math.max(10, (int) Math.ceil(player.getAttackCooldownProgressPerTick()) + 5));
        tryJab(client, player);
    }

    /** Why the last click never turned into a lunge, for the failure toast. */
    private static String failureReason(ClientPlayerEntity player) {
        if (findLungeSpearSlot(player) == -1) return "No spear with Lunge in the hotbar";
        if (!canLunge(player)) return "Cannot lunge while riding, gliding or in water";
        return "No lunge: attack bar was not ready";
    }

    /**
     * Swaps to the lunge spear and jabs with it once the server will accept the attack.
     *
     * @return true when the jab was sent this tick
     */
    private static boolean tryJab(MinecraftClient client, ClientPlayerEntity player) {
        int spearSlot = findLungeSpearSlot(player);
        if (spearSlot == -1) return false;
        ItemStack spear = player.getInventory().getStack(spearSlot);
        PiercingWeaponComponent piercing = spear.get(DataComponentTypes.PIERCING_WEAPON);
        if (piercing == null) return false;
        // The server drops the whole STAB - Lunge included - while the attack bar is below the
        // spear's minimum charge, so the click waits for the bar instead of firing into nothing.
        if (player.isBelowMinimumAttackCharge(spear, 0)) return false;
        // Lunge is skipped while riding, gliding or in water, so the click is held back too.
        if (!canLunge(player)) return false;

        int oldSlot = player.getInventory().getSelectedSlot();
        boolean silent = "Silent".equals(choiceName());
        boolean swapped = oldSlot != spearSlot;
        if (swapped) {
            if (flag("swapBack", true)) {
                prevSlot = oldSlot;
                swapMode = silent ? "Silent" : "Swap";
                delayTicks = swapBackDelay();
            }
            // The jab reads the main hand, so the spear has to be the held item before the attack
            // goes out; the server is told as well, because the jab only re-syncs that same slot.
            player.getInventory().setSelectedSlot(spearSlot);
            sendSlot(client, spearSlot);
        } else {
            // Already holding it: nothing to hand back.
            prevSlot = -1;
            swapMode = "";
        }

        // A jab is exactly the STAB action, which is what carries the Lunge boost. It goes through
        // the same vanilla attack a left click runs (which also clears the 10-tick punched-air
        // delay), so the client sends what a real jab would send.
        lastLungeTick = player.age;
        MinecraftClientAccessor accessor = (MinecraftClientAccessor) client;
        accessor.mccheat$setAttackCooldown(0);
        boolean jabbed;
        if (client.crosshairTarget == null) {
            // doAttack refuses to run without a hit result; send the jab directly instead.
            client.interactionManager.attackWithPiercingWeapon(piercing);
            player.swingHand(Hand.MAIN_HAND, true);
            jabbed = true;
        } else {
            jabbed = accessor.mccheat$doAttack();
        }

        // Silent mode puts the item on screen straight back; the server keeps the spear until the
        // swap-back sends the old slot, so the hotbar never visibly moves.
        if (silent && swapped) {
            player.getInventory().setSelectedSlot(oldSlot);
        }
        if (!jabbed) {
            // Vanilla refused the attack (riding, item disabled): undo the swap and keep waiting.
            if (swapped) {
                if (silent) sendSlot(client, oldSlot);
                else selectSlot(client, player, oldSlot);
            }
            prevSlot = -1;
            swapMode = "";
            delayTicks = 0;
            return false;
        }
        waitTicks = 0;
        return true;
    }

    /** Lunge is not applied to a rider, an elytra glider or a player in water. */
    private static boolean canLunge(PlayerEntity player) {
        return !player.hasVehicle() && !player.isGliding() && !player.isTouchingWater();
    }

    private static void tickSwapBack(MinecraftClient client, ClientPlayerEntity player) {
        if (delayTicks <= 0) return;
        // The spear stays selected for the rest of the tick the jab went out in.
        if (player.age == lastLungeTick) return;
        delayTicks--;
        if (delayTicks > 0 || prevSlot < 0) return;
        if ("Silent".equals(swapMode)) {
            sendSlot(client, prevSlot);
        } else {
            selectSlot(client, player, prevSlot);
        }
        prevSlot = -1;
        swapMode = "";
    }

    /** Switching the module off (or leaving the world) hands the item back straight away. */
    private static void disarm(MinecraftClient client, ClientPlayerEntity player) {
        restore(client, player);
        waitTicks = 0;
        autoDisablePending = false;
    }

    private static void restore(MinecraftClient client, ClientPlayerEntity player) {
        if (prevSlot >= 0) {
            if ("Silent".equals(swapMode)) {
                sendSlot(client, prevSlot);
            } else {
                selectSlot(client, player, prevSlot);
            }
        }
        prevSlot = -1;
        delayTicks = 0;
        swapMode = "";
    }

    /** The first hotbar spear carrying the Lunge enchantment, or -1. */
    private static int findLungeSpearSlot(PlayerEntity player) {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (isSpear(stack) && hasEnchantment(stack, "lunge")) return i;
        }
        return -1;
    }

    private static boolean isSpear(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (stack.get(DataComponentTypes.PIERCING_WEAPON) != null) return true;
        return Registries.ITEM.getId(stack.getItem()).getPath().contains("spear");
    }

    private static boolean hasEnchantment(ItemStack stack, String path) {
        for (RegistryEntry<Enchantment> entry : stack.getEnchantments().getEnchantments()) {
            if (entry.getKey().map(key -> key.getValue().getPath()).filter(path::equals).isPresent()) return true;
        }
        return false;
    }

    /** Server-side slot change only; the item on screen never moves. */
    private static void sendSlot(MinecraftClient client, int slot) {
        if (slot >= 0 && slot < 9 && client.getNetworkHandler() != null) {
            client.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(slot));
        }
    }

    /** Real hotbar change, announced to the server the way vanilla does it. */
    private static void selectSlot(MinecraftClient client, PlayerEntity player, int slot) {
        if (slot < 0 || slot >= 9) return;
        player.getInventory().setSelectedSlot(slot);
        sendSlot(client, slot);
    }

    private static int swapBackDelay() {
        return Math.max(1, (int) Math.round(AnticheatTestMod.CONFIG.getModuleSetting(ID, "swapBackDelay", 1.0)));
    }

    private static boolean flag(String key, boolean fallback) {
        return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, key, fallback);
    }

    private static String choiceName() {
        ModuleCatalog.Module module = ModuleCatalog.find(ID);
        if (module != null) {
            for (ModuleCatalog.Setting setting : module.settings()) {
                if (setting.isChoice() && setting.key().equals("mode")) {
                    return setting.optionName(AnticheatTestMod.CONFIG.getModuleSetting(ID, "mode", setting.initial()));
                }
            }
        }
        return "Swap";
    }

    /** One click, one lunge: the module turns itself back off once the slot is back in place. */
    private static void switchOff() {
        autoDisablePending = false;
        wasEnabled = false;
        AnticheatTestMod.CONFIG.setModuleEnabled(ID, false);
        AnticheatTestMod.CONFIG.save();
    }

    private static void reset() {
        primed = false;
        wasEnabled = false;
        prevSlot = -1;
        delayTicks = 0;
        swapMode = "";
        lastLungeTick = Long.MIN_VALUE;
        autoDisablePending = false;
        waitTicks = 0;
    }
}
