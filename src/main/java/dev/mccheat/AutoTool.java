package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;

/** AutoTool: switches to the fastest hotbar tool while mining and swaps back afterwards. */
public final class AutoTool {
    private static final String ID = "autoTool";
    private static int previousSlot = -1;
    private static boolean wasBreaking;

    private AutoTool() { }

    public static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID) || player == null || client.world == null) {
            release(player);
            return;
        }

        HitResult result = client.crosshairTarget;
        if (!client.options.attackKey.isPressed() || result == null
                || result.getType() != HitResult.Type.BLOCK || !(result instanceof BlockHitResult hit)) {
            release(player);
            return;
        }

        var state = client.world.getBlockState(hit.getBlockPos());
        float bestSpeed = 1.0F;
        int bestSlot = -1;
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (stack.isEmpty()) continue;
            float speed = stack.getMiningSpeedMultiplier(state);
            if (speed > bestSpeed) {
                bestSpeed = speed;
                bestSlot = i;
            }
        }

        if (bestSlot != -1 && player.getInventory().getSelectedSlot() != bestSlot) {
            if (!wasBreaking) previousSlot = player.getInventory().getSelectedSlot();
            player.getInventory().setSelectedSlot(bestSlot);
            wasBreaking = true;
        } else if (bestSlot == -1 && !wasBreaking) {
            // Nothing beats the current tool; still mark the break so release happens once.
            wasBreaking = true;
        }
    }

    /** Puts the original slot back once mining stops or the module is turned off. */
    private static void release(ClientPlayerEntity player) {
        if (!wasBreaking) return;
        if (player != null && previousSlot >= 0 && previousSlot < 9) {
            player.getInventory().setSelectedSlot(previousSlot);
        }
        previousSlot = -1;
        wasBreaking = false;
    }
}
