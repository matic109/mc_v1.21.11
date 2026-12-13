package dev.mccheat.mixin;

import dev.mccheat.AnticheatTestMod;
import dev.mccheat.BowAimbot;
import dev.mccheat.ClientFeatures;
import dev.mccheat.Esp;
import dev.mccheat.VisualModules;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InGameHud.class)
public abstract class InGameHudMixin {
    @Inject(method = "render", at = @At("TAIL"))
    private void anticheatTest$renderHudFeatures(DrawContext context, net.minecraft.client.render.RenderTickCounter tickCounter, CallbackInfo ci) {
        if (!dev.mccheat.InjectionBridge.isActive()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null) return;

        VisualModules.render(context, client);
        Esp.render(context, client);
        BowAimbot.render(context, client);

        if (AnticheatTestMod.CONFIG.moduleEnabled("targetHud")) {
            renderTargetHud(context, client, ClientFeatures.getHudTarget(client));
        }
        if (AnticheatTestMod.CONFIG.moduleEnabled("armorHud")) {
            renderArmorHud(context, client.player);
        }
    }

    private static void renderTargetHud(DrawContext context, MinecraftClient client, PlayerEntity player) {
        if (player == null) return;
        int x = context.getScaledWindowWidth() / 2 + 14;
        int y = context.getScaledWindowHeight() / 2 + 14;
        context.fill(x, y, x + 142, y + 38, 0xD8171B24);
        context.fill(x, y, x + 2, y + 38, 0xFFFF6B72);
        context.drawTextWithShadow(client.textRenderer, Text.literal(player.getName().getString()), x + 10, y + 7, 0xFFFFFFFF);
        int health = Math.max(0, Math.round(player.getHealth()));
        context.drawTextWithShadow(client.textRenderer, Text.literal("♥ " + health + " HP"), x + 10, y + 21, 0xFFFF7C83);
        int bar = Math.max(0, Math.min(74, Math.round(74.0F * player.getHealth() / Math.max(1.0F, player.getMaxHealth()))));
        context.fill(x + 58, y + 24, x + 132, y + 32, 0xFF303743);
        context.fill(x + 58, y + 24, x + 58 + bar, y + 32, 0xFF69D2C1);

        if (AnticheatTestMod.CONFIG.moduleBoolSetting("targetHud", "showArmor", true)) {
            int armor = 0;
            for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD}) {
                if (!player.getEquippedStack(slot).isEmpty()) armor++;
            }
            context.drawTextWithShadow(client.textRenderer, Text.literal("Armor " + armor + "/4"), x + 92, y + 7, 0xFFD6DCE6);
        }
        if (AnticheatTestMod.CONFIG.moduleBoolSetting("targetHud", "showPing", true)) {
            var entry = client.getNetworkHandler() == null ? null : client.getNetworkHandler().getPlayerListEntry(player.getUuid());
            if (entry != null) context.drawTextWithShadow(client.textRenderer, Text.literal(entry.getLatency() + " ms"), x + 92, y + 18, 0xFFB0B6C2);
        }
    }

    private static void renderArmorHud(DrawContext context, PlayerEntity player) {
        var config = AnticheatTestMod.CONFIG;
        boolean horizontal = config.moduleBoolSetting("armorHud", "horizontal", false);
        boolean showDurability = config.moduleBoolSetting("armorHud", "showDurability", true);
        boolean showPercentages = config.moduleBoolSetting("armorHud", "showPercentages", true);
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        int width = slots.length * 24;
        int startX = (context.getScaledWindowWidth() - width) / 2;
        int startY = context.getScaledWindowHeight() - (horizontal ? 58 : 88);

        for (int i = 0; i < slots.length; i++) {
            ItemStack stack = player.getEquippedStack(slots[i]);
            if (stack.isEmpty()) continue;
            int x = horizontal ? startX + i * 24 : startX;
            int y = horizontal ? startY : startY + i * 22;
            context.drawItem(stack, x, y);
            if (showDurability && stack.isDamageable()) {
                int remaining = Math.max(0, stack.getMaxDamage() - stack.getDamage());
                String label = showPercentages
                        ? Math.round(100.0 * remaining / Math.max(1, stack.getMaxDamage())) + "%"
                        : Integer.toString(remaining);
                context.drawTextWithShadow(MinecraftClient.getInstance().textRenderer, Text.literal(label), x + 18, y + 10, remaining < stack.getMaxDamage() * 0.2 ? 0xFFFF6666 : 0xFFFFFFFF);
            }
        }
    }
}
