package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.PlayerInteractEntityC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.Hand;

/**
 * Breach Swap: puts a Breach mace in hand for the attack that is about to happen and swaps straight
 * back afterwards. In silent mode the hotbar slot is only changed in the packet the server sees, so
 * the screen never leaves the item the player is actually holding.
 */
public final class BreachSwapModule {
    private static final String ID = "breachSwap";

    private static boolean needsSwapBack;
    private static int originalSlot = -1;
    private static int ticksWaited;

    private BreachSwapModule() { }

    /**
     * Called from the interaction manager before an attack runs.
     *
     * @return true when the attack was already sent silently and the caller must not send its own
     */
    public static boolean onAttack(MinecraftClient client, PlayerEntity player, Entity target) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) return false;
        if (player == null || target == null || client.getNetworkHandler() == null) return false;
        int maceSlot = findBreachMace(player);
        if (maceSlot == -1) return false;
        int oldSlot = player.getInventory().getSelectedSlot();
        if (oldSlot == maceSlot) return false;

        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "silent", true)) {
            client.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(maceSlot));
            client.getNetworkHandler().sendPacket(PlayerInteractEntityC2SPacket.attack(target, player.isSneaking()));
            player.swingHand(Hand.MAIN_HAND, true);
            player.resetTicksSinceLastAttack();
            needsSwapBack = true;
            originalSlot = oldSlot;
            ticksWaited = 0;
            return true;
        }

        player.getInventory().setSelectedSlot(maceSlot);
        client.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(maceSlot));
        needsSwapBack = true;
        originalSlot = oldSlot;
        ticksWaited = 0;
        return false;
    }

    public static void tick(MinecraftClient client) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) {
            restore(client);
            return;
        }
        if (!needsSwapBack) return;
        // One tick with the mace in hand is enough for the attack packet to carry it.
        if (++ticksWaited < 1) return;
        restore(client);
    }

    private static void restore(MinecraftClient client) {
        if (!needsSwapBack) return;
        ClientPlayerEntity player = client.player;
        if (player != null && originalSlot >= 0 && originalSlot < 9) {
            player.getInventory().setSelectedSlot(originalSlot);
            if (client.getNetworkHandler() != null) {
                client.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(originalSlot));
            }
        }
        needsSwapBack = false;
        originalSlot = -1;
        ticksWaited = 0;
    }

    private static int findBreachMace(PlayerEntity player) {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (!stack.isOf(Items.MACE)) continue;
            for (RegistryEntry<Enchantment> entry : stack.getEnchantments().getEnchantments()) {
                if (entry.getKey().map(key -> key.getValue().getPath()).filter("breach"::equals).isPresent()) return i;
            }
        }
        return -1;
    }
}
