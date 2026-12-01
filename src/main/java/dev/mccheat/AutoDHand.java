package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.math.Box;

/**
 * Auto D-Hand: while an end crystal is sitting under or next to the player, a totem is moved into
 * the offhand; once the crystal is gone the item that was there is put back.
 */
public final class AutoDHand {
    private static final String ID = "autoDHand";
    private static final int OFFHAND_SLOT = 40;

    private static boolean swapped;
    /** Inventory slot the totem came from; it holds the displaced offhand item afterwards. */
    private static int totemSourceSlot = -1;
    private static ItemStack previousOffhand = ItemStack.EMPTY;

    private AutoDHand() { }

    public static void tick(MinecraftClient client) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) {
            restore(client);
            return;
        }
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null) {
            reset();
            return;
        }
        if (client.currentScreen != null && !(client.currentScreen instanceof InventoryScreen)) {
            return;
        }

        boolean aboveCrystal = crystalNearby(client, player);
        boolean offhandHasTotem = player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING);

        if (aboveCrystal && !offhandHasTotem) {
            int totemSlot = findItem(player, Items.TOTEM_OF_UNDYING);
            if (totemSlot == -1) return;
            if (!swapped) {
                previousOffhand = player.getOffHandStack().copy();
                totemSourceSlot = totemSlot;
            }
            swapToOffhand(client, player, containerSlot(totemSlot));
            swapped = true;
        } else if (!aboveCrystal && swapped) {
            restore(client);
        }
    }

    private static void restore(MinecraftClient client) {
        if (!swapped) {
            reset();
            return;
        }
        ClientPlayerEntity player = client.player;
        if (player != null && client.interactionManager != null
                && (client.currentScreen == null || client.currentScreen instanceof InventoryScreen)) {
            int slot = totemSourceSlot;
            // Prefer swapping the exact slot back; fall back to hunting the displaced item.
            if (slot < 0 || slot >= 36
                    || (!previousOffhand.isEmpty()
                    && !player.getInventory().getStack(slot).isOf(previousOffhand.getItem()))) {
                slot = previousOffhand.isEmpty() ? -1 : findItem(player, previousOffhand.getItem());
            }
            if (slot >= 0) swapToOffhand(client, player, containerSlot(slot));
        }
        reset();
    }

    private static boolean crystalNearby(MinecraftClient client, ClientPlayerEntity player) {
        Box area = player.getBoundingBox().expand(1.0, 3.0, 1.0).offset(0.0, -1.0, 0.0);
        return !client.world.getEntitiesByClass(EndCrystalEntity.class, area, EndCrystalEntity::isAlive).isEmpty();
    }

    private static void swapToOffhand(MinecraftClient client, ClientPlayerEntity player, int slotId) {
        if (slotId < 0) return;
        client.interactionManager.clickSlot(player.currentScreenHandler.syncId, slotId, OFFHAND_SLOT,
                SlotActionType.SWAP, player);
    }

    /** Inventory index (0-35) to the slot id used by the player's own screen handler. */
    private static int containerSlot(int inventorySlot) {
        return inventorySlot < 9 ? 36 + inventorySlot : inventorySlot;
    }

    /** Hotbar first, then the rest of the inventory. */
    private static int findItem(ClientPlayerEntity player, net.minecraft.item.Item item) {
        for (int i = 0; i < 36; i++) {
            if (player.getInventory().getStack(i).isOf(item)) return i;
        }
        return -1;
    }

    private static void reset() {
        swapped = false;
        totemSourceSlot = -1;
        previousOffhand = ItemStack.EMPTY;
    }
}
