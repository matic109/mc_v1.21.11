package dev.mccheat;

import dev.mccheat.mixin.MinecraftClientAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;

/** Runs before vanilla input checks the cooldown; doItemUse is already too late. */
public final class FastPlace {
    private static final String ID = "fastPlace";

    private FastPlace() { }

    public static void tick(MinecraftClient client) {
        ModConfig config = AnticheatTestMod.CONFIG;
        if (!config.moduleEnabled(ID) || client.player == null || client.currentScreen != null) return;
        if (!eligible(client.player.getMainHandStack(), config) && !eligible(client.player.getOffHandStack(), config)) return;
        double configured = config.getModuleSetting(ID, "placeDelay", 0.0);
        int delay = Double.isFinite(configured) ? (int) Math.round(Math.max(0.0, Math.min(4.0, configured))) : 4;
        MinecraftClientAccessor accessor = (MinecraftClientAccessor) client;
        if (accessor.mccheat$getItemUseCooldown() > delay) accessor.mccheat$setItemUseCooldown(delay);
    }

    private static boolean eligible(ItemStack stack, ModConfig config) {
        if (stack.isEmpty()) return false;
        if (stack.isOf(Items.END_CRYSTAL)) return config.moduleBoolSetting(ID, "crystalsOnly", false);
        if (stack.isOf(Items.EGG) || stack.isOf(Items.SNOWBALL)) return config.moduleBoolSetting(ID, "projectiles", false);
        return stack.getItem() instanceof BlockItem || !config.moduleBoolSetting(ID, "blocksOnly", true);
    }
}
