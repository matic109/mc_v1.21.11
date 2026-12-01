package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * ESP: draws a screen-space box around players (and optionally mobs) with a soft fill, a health
 * bar and a name tag. Everything is projected through {@link Render2D}, so the box tracks the
 * model exactly and fades with distance.
 */
public final class Esp {
    private static final String ID = "playerEsp";
    private static final int MAX_TARGETS = 64;
    private static final int HOSTILE_COLOR = 0xFF5F5F;
    private static final int OTHER_COLOR = 0xFFCD5A;

    private Esp() { }

    public static void render(DrawContext ctx, MinecraftClient client) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) return;
        if (Bypass.hideVisuals()) return;
        if (client.player == null || client.world == null) return;

        double range = Math.max(1.0, AnticheatTestMod.CONFIG.getModuleSetting(ID, "range", 64.0));
        boolean showMobs = AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "showMobs", false);

        List<LivingEntity> targets = new ArrayList<>();
        for (Entity entity : client.world.getEntities()) {
            if (!(entity instanceof LivingEntity living) || entity == client.player) continue;
            if (!living.isAlive()) continue;
            double distance = client.player.distanceTo(living);
            if (distance > range) continue;
            boolean player = living instanceof PlayerEntity;
            if (!player && !(showMobs && living instanceof Monster)) continue;
            targets.add(living);
        }
        if (targets.isEmpty()) return;

        targets.sort(Comparator.comparingDouble(client.player::distanceTo));
        float tickProgress = client.getRenderTickCounter().getTickProgress(false);
        int count = Math.min(MAX_TARGETS, targets.size());
        for (int i = 0; i < count; i++) {
            drawTarget(ctx, client, targets.get(i), range, tickProgress);
        }
    }

    private static void drawTarget(DrawContext ctx, MinecraftClient client, LivingEntity target, double range,
                                   float tickProgress) {
        double[] rect = Render2D.projectEntityBox(client, target, tickProgress, 0.02);
        if (rect == null) return;
        double width = rect[2] - rect[0];
        double height = rect[3] - rect[1];
        if (width < 1.0 || height < 1.0) return;
        if (rect[2] < -64 || rect[0] > ctx.getScaledWindowWidth() + 64) return;
        if (rect[3] < -64 || rect[1] > ctx.getScaledWindowHeight() + 64) return;

        double distance = client.player.distanceTo(target);
        float alpha = (float) Math.max(0.4, 1.0 - distance / range);
        int rgb = colorFor(target);
        int thickness = (int) Math.max(1, Math.round(
                AnticheatTestMod.CONFIG.getModuleSetting(ID, "outlineThickness", 1.0)));

        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "fill", true)) {
            double inset = thickness;
            if (rect[2] - inset > rect[0] + inset && rect[3] - inset > rect[1] + inset) {
                Render2D.rect(ctx, new double[] {rect[0] + inset, rect[1] + inset, rect[2] - inset, rect[3] - inset},
                        Render2D.withAlpha(rgb, (int) (alpha * 26)));
                // A second, fainter band at the bottom gives the fill its soft gradient.
                double bandY = rect[1] + (rect[3] - rect[1]) * 0.55;
                Render2D.rect(ctx, new double[] {rect[0] + inset, bandY, rect[2] - inset, rect[3] - inset},
                        Render2D.withAlpha(rgb, (int) (alpha * 34)));
            }
        }

        boolean corners = "Corners".equals(choiceName("mode", "Box"));
        double gapPercent = MathHelper.clamp(AnticheatTestMod.CONFIG.getModuleSetting(ID, "cornerGap", 50.0), 0.0, 90.0) / 100.0;

        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "border", true)) {
            double[] outer = {rect[0] - 1, rect[1] - 1, rect[2] + 1, rect[3] + 1};
            if (corners) {
                drawCorners(ctx, outer, 0x000000, (int) (alpha * 160), thickness, gapPercent);
            } else {
                Render2D.outline(ctx, outer, Render2D.withAlpha(0x000000, (int) (alpha * 180)), 1);
            }
        }
        if (corners) {
            drawCorners(ctx, rect, rgb, (int) (alpha * 255), thickness, gapPercent);
        } else {
            Render2D.outline(ctx, rect, Render2D.withAlpha(rgb, (int) (alpha * 255)), thickness);
        }

        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "health", true)) {
            double barX1 = rect[0] - 6;
            double barX2 = rect[0] - 3;
            Render2D.rect(ctx, new double[] {barX1, rect[1], barX2, rect[3]}, Render2D.withAlpha(0x0F0F14, (int) (alpha * 200)));
            float health = target.getHealth() / Math.max(1.0F, target.getMaxHealth());
            double barTop = rect[3] - (rect[3] - rect[1]) * MathHelper.clamp(health, 0.0F, 1.0F);
            Render2D.rect(ctx, new double[] {barX1, barTop, barX2, rect[3]}, Render2D.withAlpha(healthColor(health), (int) (alpha * 255)));
        }

        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "names", true)) {
            drawNameTag(ctx, client, target, rect[0] + width / 2.0, rect[1], rgb, alpha, distance);
        }
    }

    private static void drawNameTag(DrawContext ctx, MinecraftClient client, LivingEntity target,
                                    double centerX, double topY, int rgb, float alpha, double distance) {
        String name = target.getName().getString();
        String dist = AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "tagDistance", true)
                ? "  " + Math.round(distance * 10.0) / 10.0 + "m" : "";
        String hp = AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "tagHealth", true)
                ? "  " + Math.round(target.getHealth() * 10.0F) / 10.0F + " hp" : "";

        int nameWidth = client.textRenderer.getWidth(name);
        int distWidth = dist.isEmpty() ? 0 : client.textRenderer.getWidth(dist);
        int hpWidth = hp.isEmpty() ? 0 : client.textRenderer.getWidth(hp);

        int padding = 5;
        int cardWidth = nameWidth + distWidth + hpWidth + padding * 2;
        int cardHeight = 12;
        int x = (int) Math.round(centerX - cardWidth / 2.0);
        int y = (int) Math.round(topY - cardHeight - 6);

        Render2D.rect(ctx, new double[] {x, y, x + cardWidth, y + cardHeight}, Render2D.withAlpha(0x0C0A12, (int) (alpha * 220)));
        Render2D.outline(ctx, new double[] {x, y, x + cardWidth, y + cardHeight}, Render2D.withAlpha(rgb, (int) (alpha * 90)), 1);

        float health = target.getHealth() / Math.max(1.0F, target.getMaxHealth());
        if (!hp.isBlank()) {
            int barWidth = (int) Math.round((cardWidth - 8) * MathHelper.clamp(health, 0.0F, 1.0F));
            Render2D.rect(ctx, new double[] {x + 4, y + cardHeight - 2, x + 4 + barWidth, y + cardHeight - 1},
                    Render2D.withAlpha(healthColor(health), (int) (alpha * 255)));
        }

        int textY = y + 3;
        int cursor = x + padding;
        ctx.drawTextWithShadow(client.textRenderer, Text.literal(name), cursor, textY, Render2D.withAlpha(0xFFFFFF, (int) (alpha * 255)));
        cursor += nameWidth;
        if (!dist.isEmpty()) {
            ctx.drawTextWithShadow(client.textRenderer, Text.literal(dist), cursor, textY, Render2D.withAlpha(0x9691AA, (int) (alpha * 255)));
            cursor += distWidth;
        }
        if (!hp.isEmpty()) {
            ctx.drawTextWithShadow(client.textRenderer, Text.literal(hp), cursor, textY, Render2D.withAlpha(healthColor(health), (int) (alpha * 255)));
        }

        ItemStack held = target.getMainHandStack();
        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "tagItem", true) && !held.isEmpty()) {
            String item = held.getName().getString();
            int itemWidth = client.textRenderer.getWidth(item) + 10;
            int itemX = (int) Math.round(centerX - itemWidth / 2.0);
            int itemY = y - 14;
            Render2D.rect(ctx, new double[] {itemX, itemY, itemX + itemWidth, itemY + 12}, Render2D.withAlpha(0x0A0812, (int) (alpha * 200)));
            ctx.drawTextWithShadow(client.textRenderer, Text.literal(item), itemX + 5, itemY + 2,
                    Render2D.withAlpha(0xDCD7EB, (int) (alpha * 255)));
        }
    }

    private static void drawCorners(DrawContext ctx, double[] rect, int rgb, int alpha, int thickness, double gapPercent) {
        double x1 = rect[0];
        double y1 = rect[1];
        double x2 = rect[2];
        double y2 = rect[3];
        double cw = Math.max(4.0, (x2 - x1) * (1.0 - gapPercent) / 2.0);
        double ch = Math.max(4.0, (y2 - y1) * (1.0 - gapPercent) / 2.0);
        int color = Render2D.withAlpha(rgb, alpha);

        Render2D.line(ctx, x1, y1, x1 + cw, y1, color, thickness);
        Render2D.line(ctx, x1, y1, x1, y1 + ch, color, thickness);
        Render2D.line(ctx, x2, y1, x2 - cw, y1, color, thickness);
        Render2D.line(ctx, x2, y1, x2, y1 + ch, color, thickness);
        Render2D.line(ctx, x1, y2, x1 + cw, y2, color, thickness);
        Render2D.line(ctx, x1, y2, x1, y2 - ch, color, thickness);
        Render2D.line(ctx, x2, y2, x2 - cw, y2, color, thickness);
        Render2D.line(ctx, x2, y2, x2, y2 - ch, color, thickness);
    }

    private static int colorFor(Entity entity) {
        if ("Per Type".equals(choiceName("colorMode", "Theme"))) {
            if (entity instanceof PlayerEntity) return ModScreen.currentTheme().accent() & 0xFFFFFF;
            if (entity instanceof Monster) return HOSTILE_COLOR;
            return OTHER_COLOR;
        }
        return ModScreen.currentTheme().accent() & 0xFFFFFF;
    }

    /** Green at full health, red at empty. */
    private static int healthColor(float percent) {
        float clamped = MathHelper.clamp(percent, 0.0F, 1.0F);
        return java.awt.Color.getHSBColor(clamped * 0.33F, 0.85F, 1.0F).getRGB() & 0xFFFFFF;
    }

    private static String choiceName(String key, String fallback) {
        ModuleCatalog.Module module = ModuleCatalog.find(ID);
        if (module != null) {
            for (ModuleCatalog.Setting setting : module.settings()) {
                if (setting.isChoice() && setting.key().equals(key)) {
                    return setting.optionName(AnticheatTestMod.CONFIG.getModuleSetting(ID, key, setting.initial()));
                }
            }
        }
        return fallback;
    }
}
