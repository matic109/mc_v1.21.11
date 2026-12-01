package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;

/**
 * Pearl Catch: throws an ender pearl straight up and follows it with a wind charge, so the two
 * collide and launch the pearl far higher than a normal throw for a mace drop. The module toggle is
 * the trigger: it runs the whole sequence once and switches itself back off.
 */
public final class PearlCatchModule {
    private static final String ID = "pearlCatch";

    private enum Stage { AIM, PEARL, CHARGE }

    private static Stage stage;
    private static int wait;
    private static int originalSlot = -1;
    private static float yaw;
    private static float pitch;
    private static float originalYaw;
    private static float originalPitch;

    private PearlCatchModule() { }

    public static void tick(MinecraftClient client) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) {
            if (stage != null) finish(client);
            return;
        }
        ClientPlayerEntity player = client.player;
        if (player == null || client.interactionManager == null) {
            stage = null;
            return;
        }
        if (stage == null) {
            if (!begin(player)) disable();
            return;
        }

        // Hold the throw angle for the whole sequence: the pearl and the charge only collide when
        // both leave the hand along the same line.
        player.setYaw(yaw);
        player.setPitch(pitch);

        switch (stage) {
            case AIM -> stage = Stage.PEARL;
            case PEARL -> {
                if (!throwItem(client, player, Items.ENDER_PEARL)) {
                    finish(client);
                    return;
                }
                wait = (int) Math.round(AnticheatTestMod.CONFIG.getModuleSetting(ID, "chargeDelay", 1.0));
                stage = Stage.CHARGE;
                if (wait <= 0) {
                    throwItem(client, player, Items.WIND_CHARGE);
                    finish(client);
                }
            }
            case CHARGE -> {
                if (--wait > 0) return;
                throwItem(client, player, Items.WIND_CHARGE);
                finish(client);
            }
        }
    }

    private static boolean begin(ClientPlayerEntity player) {
        if (!hasItem(player, Items.ENDER_PEARL) || !hasItem(player, Items.WIND_CHARGE)) return false;
        if (player.getItemCooldownManager().isCoolingDown(Items.ENDER_PEARL.getDefaultStack())) return false;
        if (player.getItemCooldownManager().isCoolingDown(Items.WIND_CHARGE.getDefaultStack())) return false;

        originalSlot = player.getInventory().getSelectedSlot();
        originalYaw = player.getYaw();
        originalPitch = player.getPitch();
        yaw = originalYaw;
        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "straightUp", false)) {
            pitch = -90.0F;
        } else {
            double minPitch = AnticheatTestMod.CONFIG.getModuleSetting(ID, "minPitch", 45.0);
            pitch = Math.min(originalPitch, -(float) MathHelper.clamp(minPitch, 0.0, 90.0));
        }
        stage = Stage.AIM;
        return true;
    }

    private static boolean throwItem(MinecraftClient client, ClientPlayerEntity player, Item item) {
        Hand hand;
        if (player.getOffHandStack().isOf(item)) {
            hand = Hand.OFF_HAND;
        } else {
            int slot = hotbarSlot(player, item);
            if (slot == -1) return false;
            player.getInventory().setSelectedSlot(slot);
            hand = Hand.MAIN_HAND;
        }
        client.interactionManager.interactItem(player, hand);
        player.swingHand(hand);
        return true;
    }

    private static boolean hasItem(ClientPlayerEntity player, Item item) {
        return player.getOffHandStack().isOf(item) || hotbarSlot(player, item) != -1;
    }

    private static int hotbarSlot(ClientPlayerEntity player, Item item) {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (stack.isOf(item)) return i;
        }
        return -1;
    }

    private static void finish(MinecraftClient client) {
        if (client.player != null) {
            if (originalSlot >= 0 && originalSlot < 9) client.player.getInventory().setSelectedSlot(originalSlot);
            // Put the view back where it was before the throw aimed up.
            client.player.setYaw(originalYaw);
            client.player.setPitch(originalPitch);
        }
        originalSlot = -1;
        wait = 0;
        stage = null;
    }

    private static void disable() {
        stage = null;
        wait = 0;
        originalSlot = -1;
        AnticheatTestMod.CONFIG.setModuleEnabled(ID, false);
        AnticheatTestMod.CONFIG.save();
    }
}
