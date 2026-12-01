package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;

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
    private static final int HUD_TEXT = 0xFFEDEDED;
    private static final int HUD_DIM = 0xFF9AA0A6;
    private static final int HUD_DIVIDER = 0xFF7D8394;
    private static final float HUD_TITLE_SCALE = 2.0f;
    private static final String HUD_TITLE = "Matictf";

    private static boolean hudDragging;
    private static float hudDragOffsetX;
    private static float hudDragOffsetY;

    private record HudBounds(int x, int y, int width, int height) { }

    /** FPS centred on the top edge, then the draggable brand/module block. */
    private static void renderHud(DrawContext ctx, MinecraftClient client) {
        Text fps = Text.literal(client.getCurrentFps() + " fps");
        int center = ctx.getScaledWindowWidth() / 2;
        ctx.drawTextWithShadow(client.textRenderer, fps, center - client.textRenderer.getWidth(fps) / 2, 2, HUD_DIM);

        drawHudBlock(ctx, client);
    }

    /** Same block, drawn inside a screen so the cursor can drag it around. */
    public static void renderHudInScreen(DrawContext ctx, MinecraftClient client) {
        drawHudBlock(ctx, client);
    }

    private static void drawHudBlock(DrawContext ctx, MinecraftClient client) {
        ModConfig config = AnticheatTestMod.CONFIG;
        HudBounds bounds = hudBounds(client, ctx.getScaledWindowWidth(), ctx.getScaledWindowHeight());
        int fontHeight = client.textRenderer.fontHeight;
        int lineHeight = fontHeight + 2;
        int titleHeight = (int) Math.ceil(fontHeight * HUD_TITLE_SCALE);

        ctx.getMatrices().pushMatrix();
        ctx.getMatrices().translate(bounds.x(), bounds.y());
        ctx.getMatrices().scale(HUD_TITLE_SCALE, HUD_TITLE_SCALE);
        ctx.drawTextWithShadow(client.textRenderer, Text.literal(HUD_TITLE), 0, 0, 0xFFFFFFFF);
        ctx.getMatrices().popMatrix();

        // Grey divider between the brand and the module list.
        int dividerY = bounds.y() + titleHeight + 3;
        ctx.fill(bounds.x(), dividerY, bounds.x() + bounds.width(), dividerY + 1, HUD_DIVIDER);

        int cursor = dividerY + 5;
        for (ModuleCatalog.Module module : ModuleCatalog.ALL) {
            if (!config.moduleEnabled(module.id())) continue;
            ctx.drawTextWithShadow(client.textRenderer, Text.literal(module.name()), bounds.x(), cursor, HUD_TEXT);
            cursor += lineHeight;
        }
    }

    /** Block size and clamped position; unpositioned HUDs default to the top-right with a margin. */
    private static HudBounds hudBounds(MinecraftClient client, int screenWidth, int screenHeight) {
        ModConfig config = AnticheatTestMod.CONFIG;
        int fontHeight = client.textRenderer.fontHeight;
        int lineHeight = fontHeight + 2;
        int titleHeight = (int) Math.ceil(fontHeight * HUD_TITLE_SCALE);

        int width = (int) Math.ceil(client.textRenderer.getWidth(Text.literal(HUD_TITLE)) * HUD_TITLE_SCALE);
        int enabled = 0;
        for (ModuleCatalog.Module module : ModuleCatalog.ALL) {
            if (!config.moduleEnabled(module.id())) continue;
            enabled++;
            width = Math.max(width, client.textRenderer.getWidth(Text.literal(module.name())));
        }
        int height = titleHeight + 8 + enabled * lineHeight;

        float x = config.hudPositioned ? config.hudX : screenWidth - HUD_MARGIN - width;
        float y = config.hudPositioned ? config.hudY : HUD_MARGIN;
        return new HudBounds(
                Math.round(clamp(x, HUD_MARGIN, screenWidth - HUD_MARGIN - width)),
                Math.round(clamp(y, HUD_MARGIN, screenHeight - HUD_MARGIN - height)),
                width, height);
    }

    private static float clamp(float value, float min, float max) {
        if (max < min) return min;
        return Math.max(min, Math.min(max, value));
    }

    /** Starts dragging the HUD when the cursor grabs it; used by the client GUI. */
    public static boolean hudMouseClicked(double mouseX, double mouseY) {
        MinecraftClient client = MinecraftClient.getInstance();
        HudBounds bounds = hudBounds(client, client.getWindow().getScaledWidth(), client.getWindow().getScaledHeight());
        if (mouseX < bounds.x() || mouseX > bounds.x() + bounds.width()) return false;
        if (mouseY < bounds.y() || mouseY > bounds.y() + bounds.height()) return false;
        hudDragging = true;
        hudDragOffsetX = (float) mouseX - bounds.x();
        hudDragOffsetY = (float) mouseY - bounds.y();
        return true;
    }

    public static boolean hudMouseDragged(double mouseX, double mouseY) {
        if (!hudDragging) return false;
        MinecraftClient client = MinecraftClient.getInstance();
        int screenWidth = client.getWindow().getScaledWidth();
        int screenHeight = client.getWindow().getScaledHeight();
        HudBounds size = hudBounds(client, screenWidth, screenHeight);
        ModConfig config = AnticheatTestMod.CONFIG;
        config.hudX = clamp((float) mouseX - hudDragOffsetX, HUD_MARGIN, screenWidth - HUD_MARGIN - size.width());
        config.hudY = clamp((float) mouseY - hudDragOffsetY, HUD_MARGIN, screenHeight - HUD_MARGIN - size.height());
        config.hudPositioned = true;
        return true;
    }

    public static boolean hudMouseReleased() {
        if (!hudDragging) return false;
        hudDragging = false;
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
