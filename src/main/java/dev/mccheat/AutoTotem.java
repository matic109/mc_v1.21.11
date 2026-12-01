package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;

/**
 * AutoTotem: keeps a totem in the offhand, swapping one in the moment the offhand is empty or
 * holds something else. A swap optionally pauses inputs for a fraction of a second so the swap
 * lands before the next click.
 */
public final class AutoTotem {
    private static final String ID = "autoTotem";
    private static final int OFFHAND_BUTTON = 40;
    private static final long POP_COOLDOWN_MS = 80L;
    private static final long INPUT_PAUSE_MS = 60L;

    private static volatile long pauseInputsUntilMs;
    private static long lastSwapTime;
    private static boolean offhandHadTotem;

    private AutoTotem() { }

    public static boolean shouldPauseInputs() {
        return System.currentTimeMillis() < pauseInputsUntilMs;
    }

    public static void triggerInputPause() {
        pauseInputsUntilMs = System.currentTimeMillis() + INPUT_PAUSE_MS;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player != null) client.player.setSprinting(false);
    }

    public static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null) {
            offhandHadTotem = false;
            return;
        }
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID) || player.isDead() || player.isSpectator()) {
            offhandHadTotem = player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING);
            return;
        }

        boolean hasTotem = player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING);
        // A totem vanished from the offhand without us swapping: the server popped it.
        if (offhandHadTotem && !hasTotem) onLocalTotemPop(client, player);
        offhandHadTotem = hasTotem;

        if (hasTotem) return;
        if (System.currentTimeMillis() - lastSwapTime <
                AnticheatTestMod.CONFIG.getModuleSetting(ID, "cooldownMs", 200.0)) return;

        performTotemSwap(client, player);
    }

    public static void onLocalTotemPop() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player != null) onLocalTotemPop(client, client.player);
    }

    private static void onLocalTotemPop(MinecraftClient client, ClientPlayerEntity player) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID) || client.interactionManager == null) return;
        if (System.currentTimeMillis() - lastSwapTime < POP_COOLDOWN_MS) return;
        performTotemSwap(client, player);
    }

    private static void performTotemSwap(MinecraftClient client, ClientPlayerEntity player) {
        int totemSlot = findTotemSlot(player);
        if (totemSlot == -1) return;

        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "pauseInputs", true)) triggerInputPause();

        client.interactionManager.clickSlot(player.currentScreenHandler.syncId, totemSlot, OFFHAND_BUTTON,
                SlotActionType.SWAP, player);
        lastSwapTime = System.currentTimeMillis();
    }

    /** Hotbar first (slots 36-44 in the handler), then the rest of the inventory. */
    private static int findTotemSlot(ClientPlayerEntity player) {
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isOf(Items.TOTEM_OF_UNDYING)) return i + 36;
        }
        for (int i = 9; i < 36; i++) {
            if (player.getInventory().getStack(i).isOf(Items.TOTEM_OF_UNDYING)) return i;
        }
        return -1;
    }
}
