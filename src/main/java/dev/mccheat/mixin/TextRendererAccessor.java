package dev.mccheat.mixin;

import net.minecraft.client.font.TextRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Allows GUI text fields to use the same font for drawing and cursor measurements. */
@Mixin(TextRenderer.class)
public interface TextRendererAccessor {
    @Accessor("fonts")
    TextRenderer.GlyphsProvider mccheat$glyphs();
}
