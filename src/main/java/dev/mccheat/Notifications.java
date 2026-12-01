package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;

import java.util.ArrayList;
import java.util.List;

/** Bottom-right "toasts": a black box per change (module toggled, config loaded/saved). */
public final class Notifications {
    private static final long LIFETIME_MS = 3500L;
    private static final long FADE_MS = 400L;
    private static final int MAX_ENTRIES = 5;
    private static final int MARGIN = 6;
    private static final int PADDING = 5;
    private static final int ACCENT_W = 2;
    private static final int GAP = 3;

    private static final int ACCENT_ON = 0xFF4ADE80;
    private static final int ACCENT_OFF = 0xFFF87171;
    private static final int ACCENT_CONFIG = 0xFF60A5FA;

    private record Entry(String title, String detail, int accent, long createdAt) { }

    public record OverlayEntry(String title, String detail, int accent, int alpha) { }

    private static final List<Entry> entries = new ArrayList<>();

    private Notifications() { }

    public static void push(String title, String detail, int accent) {
        entries.add(new Entry(title == null ? "" : title, detail == null ? "" : detail, accent, System.currentTimeMillis()));
        while (entries.size() > MAX_ENTRIES) entries.remove(0);
    }

    public static void moduleToggled(String moduleName, boolean enabled) {
        push(enabled ? "Module enabled" : "Module disabled", moduleName, enabled ? ACCENT_ON : ACCENT_OFF);
    }

    public static void configLoaded(String profileName) {
        push("Config loaded", profileName, ACCENT_CONFIG);
    }

    public static void configSaved(String profileName) {
        push("Config saved", profileName, ACCENT_CONFIG);
    }

    public static void configCreated(String profileName) {
        push("Config created", profileName, ACCENT_CONFIG);
    }

    public static void configDeleted(String profileName) {
        push("Config deleted", profileName, ACCENT_CONFIG);
    }

    public static void render(DrawContext ctx, MinecraftClient client) {
        long now = System.currentTimeMillis();
        entries.removeIf(entry -> now - entry.createdAt() >= LIFETIME_MS);
        if (entries.isEmpty()) return;

        int screenWidth = ctx.getScaledWindowWidth();
        int screenHeight = ctx.getScaledWindowHeight();
        int fontHeight = client.textRenderer.fontHeight;

        // Newest sits in the corner; older ones stack upwards.
        int bottom = screenHeight - MARGIN;
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry entry = entries.get(i);
            long age = now - entry.createdAt();
            float fade = age > LIFETIME_MS - FADE_MS ? (LIFETIME_MS - age) / (float) FADE_MS : 1.0f;
            int alpha = Math.max(0, Math.min(255, Math.round(255 * fade)));
            if (alpha == 0) continue;

            boolean hasDetail = !entry.detail().isEmpty();
            int textWidth = client.textRenderer.getWidth(entry.title());
            if (hasDetail) textWidth = Math.max(textWidth, client.textRenderer.getWidth(entry.detail()));

            int boxWidth = ACCENT_W + PADDING * 2 + textWidth + 2;
            int boxHeight = PADDING * 2 + fontHeight + (hasDetail ? fontHeight + 2 : 0);
            int x = screenWidth - MARGIN - boxWidth;
            int y = bottom - boxHeight;

            ctx.fill(x, y, x + boxWidth, y + boxHeight, withAlpha(0xFF050507, (int) (alpha * 0.92f)));
            ctx.fill(x, y, x + boxWidth, y + 1, withAlpha(0xFF2C2F38, alpha));
            ctx.fill(x, y + boxHeight - 1, x + boxWidth, y + boxHeight, withAlpha(0xFF2C2F38, alpha));
            ctx.fill(x, y, x + ACCENT_W, y + boxHeight, withAlpha(entry.accent(), alpha));

            int textX = x + ACCENT_W + PADDING;
            int textY = y + PADDING - 1;
            ctx.drawTextWithShadow(client.textRenderer, net.minecraft.text.Text.literal(entry.title()), textX, textY, withAlpha(0xFFFFFFFF, alpha));
            if (hasDetail) {
                ctx.drawTextWithShadow(client.textRenderer, net.minecraft.text.Text.literal(entry.detail()), textX, textY + fontHeight + 2, withAlpha(entry.accent(), alpha));
            }

            bottom = y - GAP;
        }
    }

    /** Active toasts for the capture-excluded Windows overlay. */
    public static List<OverlayEntry> overlayEntries() {
        long now = System.currentTimeMillis();
        entries.removeIf(entry -> now - entry.createdAt() >= LIFETIME_MS);
        List<OverlayEntry> result = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            long age = now - entry.createdAt();
            float fade = age > LIFETIME_MS - FADE_MS ? (LIFETIME_MS - age) / (float) FADE_MS : 1.0f;
            int alpha = Math.max(0, Math.min(255, Math.round(255 * fade)));
            if (alpha > 0) result.add(new OverlayEntry(entry.title(), entry.detail(), entry.accent(), alpha));
        }
        return result;
    }

    private static int withAlpha(int color, int alpha) {
        return (Math.max(0, Math.min(255, alpha)) << 24) | (color & 0x00FFFFFF);
    }
}
