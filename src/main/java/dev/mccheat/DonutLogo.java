package dev.mccheat;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.InputStream;

/**
 * The Donut tab mark: the brand artwork traced into {@code icon_donut.png}. The streamer overlay
 * draws that same texture (tinted), and only falls back to a procedural dotted donut if the asset
 * cannot be loaded.
 */
public final class DonutLogo {
    private static final String TEXTURE = "/assets/mccheat/textures/gui/icon_donut.png";
    private static BufferedImage cached;
    private static boolean loaded;

    private DonutLogo() { }

    /** Draws the mark into a {@code size} x {@code size} box with its top-left corner at x,y. */
    public static void draw(Graphics2D g, int x, int y, int size, int color) {
        BufferedImage mark = texture();
        if (mark == null) {
            drawFallback(g, x, y, size, color);
            return;
        }
        BufferedImage tinted = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D tint = tinted.createGraphics();
        tint.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        tint.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        tint.drawImage(mark, 0, 0, size, size, null);
        // Keep the traced shape, replace its white pixels with the requested tint.
        tint.setComposite(AlphaComposite.SrcIn);
        tint.setColor(new Color((color >> 16) & 0xFF, (color >> 8) & 0xFF, color & 0xFF));
        tint.fillRect(0, 0, size, size);
        tint.dispose();
        g.drawImage(tinted, x, y, null);
    }

    private static BufferedImage texture() {
        if (loaded) return cached;
        loaded = true;
        try (InputStream in = DonutLogo.class.getResourceAsStream(TEXTURE)) {
            if (in != null) cached = ImageIO.read(in);
        } catch (Exception ignored) {
            cached = null;
        }
        return cached;
    }

    /** Four dotted rings, used only when the texture is unavailable. */
    private static void drawFallback(Graphics2D g, int x, int y, int size, int color) {
        double cx = x + size / 2.0, cy = y + size / 2.0;
        g.setColor(new Color(color, true));
        ring(g, cx, cy, size * 0.47, Math.max(10, size));
        ring(g, cx, cy, size * 0.35, Math.max(8, size - 3));
        ring(g, cx, cy, size * 0.20, Math.max(6, size - 6));
        ring(g, cx, cy, size * 0.09, Math.max(4, size - 8));
    }

    private static void ring(Graphics2D g, double cx, double cy, double radius, int dots) {
        int dot = 2;
        for (int i = 0; i < dots; i++) {
            double angle = (Math.PI * 2.0 * i) / dots;
            int x = (int) Math.round(cx + Math.cos(angle) * radius);
            int y = (int) Math.round(cy + Math.sin(angle) * radius);
            g.fillOval(x - dot / 2, y - dot / 2, dot, dot);
        }
    }
}
