package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;
import java.util.ArrayList;
import java.util.List;

/** HUD overlay modules; Player ESP and chams use their own world/entity render paths. */
public final class VisualModules {
    private static final int TRACER = 0xFFFFFFFF;
    private static final int ITEM_COLOR = 0xFFA0E7A0;

    private VisualModules() { }

    public static void render(DrawContext ctx, MinecraftClient client) {
        if (client.player == null || client.world == null) return;
        if (client.options.hudHidden) return;
        // Bypass hides every client-side overlay, including the brand block and the FPS counter.
        if (Bypass.hideVisuals()) return;

        renderHud(ctx, client);
        if (AnticheatTestMod.CONFIG.moduleEnabled("tracers")) renderTracers(ctx, client);
        if (AnticheatTestMod.CONFIG.moduleEnabled("nametags")) renderNametags(ctx, client);
        if (AnticheatTestMod.CONFIG.moduleEnabled("itemEsp")) renderItemEsp(ctx, client);
        if (AnticheatTestMod.CONFIG.moduleEnabled("donutBlockEsp")) DonutBlockEsp.render(ctx, client);
        if (AnticheatTestMod.CONFIG.moduleEnabled("baseFinder")) BaseFinder.render(ctx, client);
        if (AnticheatTestMod.CONFIG.moduleEnabled("staffDetector")) StaffDetector.render(ctx, client);
        if (AnticheatTestMod.CONFIG.moduleEnabled("autoOreMiner")) AutoOreMiner.render(ctx, client);
        Notifications.render(ctx, client);
    }

    // ------------------------------------------------------------------ hud

    private static final int HUD_MARGIN = 6;
    private static final int HUD_PAD = 2;
    private static final int HUD_TEXT = 0xFFEDEDED;
    private static final int HUD_DIM = 0xFF9AA0A6;
    private static final int HUD_MIN_WIDTH = 18;
    private static final int FPS_HIT_PAD = 1;

    private static boolean hudDragging;
    private static float hudDragOffsetX;
    private static float hudDragOffsetY;

    private static boolean fpsDragging;
    private static float fpsDragOffsetX;
    private static float fpsDragOffsetY;

    /** Block rectangle plus the side the list hugs, so it always reads away from the screen edge. */
    private record HudBounds(int x, int y, int width, int height, boolean alignRight) { }

    /** FPS counter rectangle; small text, so it is hit-tested with a little padding. */
    private record FpsBounds(int x, int y, int width, int height) { }

    /** Enabled module names in catalog order; the HUD module itself never appears in its own list. */
    private static List<ModuleCatalog.Module> hudModules(ModConfig config) {
        List<ModuleCatalog.Module> modules = new ArrayList<>();
        for (ModuleCatalog.Module module : ModuleCatalog.ALL) {
            if (module.id().equals("hud")) continue;
            if (!config.moduleEnabled(module.id())) continue;
            modules.add(module);
        }
        return modules;
    }

    private static Text fpsText(MinecraftClient client) {
        return Text.literal(client.getCurrentFps() + " fps");
    }

    /** Top-centre until the player drags it somewhere; clamped to the screen like the module list. */
    private static FpsBounds fpsBounds(MinecraftClient client, int screenWidth, int screenHeight) {
        ModConfig config = AnticheatTestMod.CONFIG;
        int width = client.textRenderer.getWidth(fpsText(client));
        int height = client.textRenderer.fontHeight;
        float x = config.fpsPositioned ? config.fpsX : (screenWidth - width) / 2.0f;
        float y = config.fpsPositioned ? config.fpsY : 2.0f;
        return new FpsBounds(
                Math.round(clamp(x, HUD_MARGIN, screenWidth - HUD_MARGIN - width)),
                Math.round(clamp(y, HUD_MARGIN, screenHeight - HUD_MARGIN - height)),
                width, height);
    }

    /** FPS counter, then the draggable module list. */
    private static void renderHud(DrawContext ctx, MinecraftClient client) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled("hud")) return;

        FpsBounds fps = fpsBounds(client, ctx.getScaledWindowWidth(), ctx.getScaledWindowHeight());
        ctx.drawTextWithShadow(client.textRenderer, fpsText(client), fps.x(), fps.y(), HUD_DIM);

        drawHudBlock(ctx, client);
    }

    /** Same block, drawn inside a screen so the cursor can drag it around. */
    public static void renderHudInScreen(DrawContext ctx, MinecraftClient client) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled("hud")) return;
        renderHud(ctx, client);
    }

    private static void drawHudBlock(DrawContext ctx, MinecraftClient client) {
        ModConfig config = AnticheatTestMod.CONFIG;
        HudBounds bounds = hudBounds(client, ctx.getScaledWindowWidth(), ctx.getScaledWindowHeight());
        boolean shadow = config.moduleBoolSetting("hud", "shadow", true);
        int lineHeight = client.textRenderer.fontHeight + 2;
        int cursor = bounds.y() + HUD_PAD;

        for (ModuleCatalog.Module module : hudModules(config)) {
            Text name = Text.literal(module.name());
            int textX = bounds.alignRight()
                    ? bounds.x() + bounds.width() - client.textRenderer.getWidth(name)
                    : bounds.x();
            if (shadow) {
                ctx.drawTextWithShadow(client.textRenderer, name, textX, cursor, HUD_TEXT);
            } else {
                ctx.drawText(client.textRenderer, name, textX, cursor, HUD_TEXT, false);
            }
            cursor += lineHeight;
        }
    }

    /**
     * Block size and clamped position. The list hugs whichever half of the screen it was dragged
     * into: left-aligned on the right half, right-aligned on the left half, so names never run
     * off the edge as the block crosses the middle.
     */
    private static HudBounds hudBounds(MinecraftClient client, int screenWidth, int screenHeight) {
        ModConfig config = AnticheatTestMod.CONFIG;
        int lineHeight = client.textRenderer.fontHeight + 2;
        int width = HUD_MIN_WIDTH;
        int enabled = 0;
        for (ModuleCatalog.Module module : hudModules(config)) {
            enabled++;
            width = Math.max(width, client.textRenderer.getWidth(Text.literal(module.name())));
        }
        int height = enabled * lineHeight + HUD_PAD * 2;

        float x = config.hudPositioned ? config.hudX : screenWidth - HUD_MARGIN - width;
        float y = config.hudPositioned ? config.hudY : HUD_MARGIN;
        int bx = Math.round(clamp(x, HUD_MARGIN, screenWidth - HUD_MARGIN - width));
        int by = Math.round(clamp(y, HUD_MARGIN, screenHeight - HUD_MARGIN - height));
        boolean alignRight = bx + width / 2f >= screenWidth / 2f;
        return new HudBounds(bx, by, width, height, alignRight);
    }

    private static float clamp(float value, float min, float max) {
        if (max < min) return min;
        return Math.max(min, Math.min(max, value));
    }

    private static boolean inside(double mouseX, double mouseY, int x, int y, int width, int height) {
        return mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height;
    }

    /** Starts dragging the FPS counter or the module list; used by the client GUI. */
    public static boolean hudMouseClicked(double mouseX, double mouseY) {
        MinecraftClient client = MinecraftClient.getInstance();
        int screenWidth = client.getWindow().getScaledWidth();
        int screenHeight = client.getWindow().getScaledHeight();
        if (!AnticheatTestMod.CONFIG.moduleEnabled("hud")) return false;

        FpsBounds fps = fpsBounds(client, screenWidth, screenHeight);
        if (inside(mouseX, mouseY, fps.x() - FPS_HIT_PAD, fps.y() - FPS_HIT_PAD,
                fps.width() + FPS_HIT_PAD * 2, fps.height() + FPS_HIT_PAD * 2)) {
            fpsDragging = true;
            fpsDragOffsetX = (float) mouseX - fps.x();
            fpsDragOffsetY = (float) mouseY - fps.y();
            return true;
        }

        HudBounds bounds = hudBounds(client, screenWidth, screenHeight);
        if (!inside(mouseX, mouseY, bounds.x(), bounds.y(), bounds.width(), bounds.height())) return false;
        hudDragging = true;
        hudDragOffsetX = (float) mouseX - bounds.x();
        hudDragOffsetY = (float) mouseY - bounds.y();
        return true;
    }

    public static boolean hudMouseDragged(double mouseX, double mouseY) {
        if (!hudDragging && !fpsDragging) return false;
        MinecraftClient client = MinecraftClient.getInstance();
        int screenWidth = client.getWindow().getScaledWidth();
        int screenHeight = client.getWindow().getScaledHeight();
        ModConfig config = AnticheatTestMod.CONFIG;

        if (fpsDragging) {
            FpsBounds fps = fpsBounds(client, screenWidth, screenHeight);
            config.fpsX = clamp((float) mouseX - fpsDragOffsetX, HUD_MARGIN, screenWidth - HUD_MARGIN - fps.width());
            config.fpsY = clamp((float) mouseY - fpsDragOffsetY, HUD_MARGIN, screenHeight - HUD_MARGIN - fps.height());
            config.fpsPositioned = true;
            return true;
        }

        HudBounds size = hudBounds(client, screenWidth, screenHeight);
        config.hudX = clamp((float) mouseX - hudDragOffsetX, HUD_MARGIN, screenWidth - HUD_MARGIN - size.width());
        config.hudY = clamp((float) mouseY - hudDragOffsetY, HUD_MARGIN, screenHeight - HUD_MARGIN - size.height());
        config.hudPositioned = true;
        return true;
    }

    public static boolean hudMouseReleased() {
        if (!hudDragging && !fpsDragging) return false;
        hudDragging = false;
        fpsDragging = false;
        AnticheatTestMod.CONFIG.save();
        return true;
    }

    // ------------------------------------------------------------------ players

    private static void renderTracers(DrawContext ctx, MinecraftClient client) {
        double range = AnticheatTestMod.CONFIG.getModuleSetting("tracers", "range", 64.0);
        int thickness = Math.max(1, (int) Math.round(AnticheatTestMod.CONFIG.getModuleSetting("tracers", "thickness", 1.2)));
        boolean fromCenter = AnticheatTestMod.CONFIG.moduleBoolSetting("tracers", "drawFromCenter", false);
        double originX = ctx.getScaledWindowWidth() / 2.0;
        double originY = fromCenter ? ctx.getScaledWindowHeight() / 2.0 : ctx.getScaledWindowHeight() - 40.0;

        for (PlayerEntity target : client.world.getPlayers()) {
            if (target == client.player || !target.isAlive()) continue;
            double distance = client.player.distanceTo(target);
            if (distance > range) continue;
            Render2D.Projected p = Render2D.project(client, target.getEntityPos().add(0, target.getHeight() * 0.5, 0));
            if (p == null) continue;
            Render2D.line(ctx, originX, originY, p.x(), p.y(), TRACER, thickness);
        }
    }

    private static void renderNametags(DrawContext ctx, MinecraftClient client) {
        double range = AnticheatTestMod.CONFIG.getModuleSetting("playerEsp", "range", 64.0);
        boolean showHealth = AnticheatTestMod.CONFIG.moduleBoolSetting("nametags", "showHealth", true);
        boolean showDistance = AnticheatTestMod.CONFIG.moduleBoolSetting("nametags", "showDistance", true);
        boolean showEnchants = AnticheatTestMod.CONFIG.moduleBoolSetting("nametags", "showEnchants", true);

        for (PlayerEntity target : client.world.getPlayers()) {
            if (target == client.player || !target.isAlive()) continue;
            double distance = client.player.distanceTo(target);
            if (distance > range) continue;
            Render2D.Projected p = Render2D.project(client, new Vec3d(target.getX(), target.getY() + target.getHeight() + 0.4, target.getZ()));
            if (p == null) continue;

            StringBuilder line = new StringBuilder(target.getName().getString());
            if (showHealth) line.append("  ").append(Math.round(target.getHealth())).append(" HP");
            if (showDistance) line.append("  ").append(Math.round(distance)).append("m");
            ItemStack held = target.getMainHandStack();
            if (showEnchants && held.hasEnchantments()) line.append("  ★");

            Text text = Text.literal(line.toString());
            int width = client.textRenderer.getWidth(text);
            int x = (int) Math.round(p.x() - width / 2.0);
            int y = (int) Math.round(p.y());
            ctx.fill(x - 3, y - 2, x + width + 3, y + 10, 0x90000000);
            ctx.drawTextWithShadow(client.textRenderer, text, x, y, 0xFFFFFFFF);
        }
    }

    private static void renderItemEsp(DrawContext ctx, MinecraftClient client) {
        double range = AnticheatTestMod.CONFIG.getModuleSetting("itemEsp", "range", 32.0);
        boolean showName = AnticheatTestMod.CONFIG.moduleBoolSetting("itemEsp", "itemName", true);
        boolean showCount = AnticheatTestMod.CONFIG.moduleBoolSetting("itemEsp", "itemCount", true);
        boolean boxOverlay = AnticheatTestMod.CONFIG.moduleBoolSetting("itemEsp", "boxOverlay", true);

        for (ItemEntity item : client.world.getEntitiesByClass(ItemEntity.class,
                client.player.getBoundingBox().expand(range), e -> e.isAlive())) {
            if (client.player.distanceTo(item) > range) continue;
            double[] r = Render2D.projectBox(client, item.getBoundingBox().expand(0.05));
            if (r == null) continue;
            if (boxOverlay) Render2D.outline(ctx, r, ITEM_COLOR, 1);
            if (!showName) continue;
            ItemStack stack = item.getStack();
            String label = stack.getName().getString() + (showCount && stack.getCount() > 1 ? " x" + stack.getCount() : "");
            int width = client.textRenderer.getWidth(label);
            int x = (int) Math.round((r[0] + r[2]) / 2.0 - width / 2.0);
            int y = (int) Math.round(r[1]) - 10;
            ctx.drawTextWithShadow(client.textRenderer, Text.literal(label), x, y, ITEM_COLOR);
        }
    }
}
