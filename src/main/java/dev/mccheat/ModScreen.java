package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.font.EffectGlyph;
import net.minecraft.client.font.GlyphProvider;
import net.minecraft.client.font.TextRenderer;
import dev.mccheat.mixin.TextRendererAccessor;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.client.texture.TextureManager;
import net.minecraft.entity.EntityPose;
import net.minecraft.entity.player.SkinTextures;
import net.minecraft.text.Text;
import net.minecraft.text.Style;
import net.minecraft.text.StyleSpriteSource;
import net.minecraft.util.AssetInfo;
import net.minecraft.util.Identifier;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

public final class ModScreen extends Screen {
    // Exact icons from user reference screenshots
    private static final Identifier ICON_COMBAT = Identifier.of("mccheat", "textures/gui/icon_combat.png");
    private static final Identifier ICON_VISUALS = Identifier.of("mccheat", "textures/gui/icon_visuals.png");
    private static final Identifier ICON_MISC = Identifier.of("mccheat", "textures/gui/icon_misc.png");
    private static final Identifier ICON_SETTINGS = Identifier.of("mccheat", "textures/gui/icon_settings.png");
    private static final Identifier ICON_CONFIGS = Identifier.of("mccheat", "textures/gui/icon_configs.png");
    private static final Identifier ICON_THEME = Identifier.of("mccheat", "textures/gui/icon_theme.png");
    private static final Identifier ICON_SOCIALS = Identifier.of("mccheat", "textures/gui/icon_socials.png");
    /** Reuse the supplied reference icon without resampling or editing its pixels. */
    private static final Identifier ICON_DONUT = Identifier.of("mccheat", "textures/gui/icon_donutsmp.png");

    private static final Identifier ICON_SEARCH = Identifier.of("mccheat", "textures/gui/icon_search.png");
    private static final Identifier ICON_RISK = Identifier.of("mccheat", "textures/gui/icon_risk.png");
    private static final Identifier ICON_BADAC = Identifier.of("mccheat", "textures/gui/icon_badac.png");
    private static final Identifier ICON_COMMAND = Identifier.of("mccheat", "textures/gui/icon_command.png");
    private static final Identifier ICON_KEYCAP = Identifier.of("mccheat", "textures/gui/icon_keycap.png");
    private static final Identifier TEX_CIRCLE = Identifier.of("mccheat", "textures/gui/circle.png");
    private static final Identifier TEX_CIRCLE_GLOW = Identifier.of("mccheat", "textures/gui/circle_glow.png");
    private static final Identifier TEX_ROUNDED_BOX = Identifier.of("mccheat", "textures/gui/rounded_box.png");
    private static final Identifier TEX_CARD_GLOW = Identifier.of("mccheat", "textures/gui/card_glow.png");
    private static final Identifier CLIENT_LOGO = Identifier.of("mccheat", "textures/gui/logo_mark.png");
    /** Stored keybind code for mouse buttons; keyboard binds are stored as plain key codes. */
    public static final int MOUSE_BIND_BASE = 1000;
    private static final int WHITE = 0xFFE9EAEC;
    private static final int MUTED = 0xFF85898F;
    private static final int DARK_MUTED = 0xFF62676D;
    private static final int SECTION_LABEL = 0xFF9A9FA5;
    private static final Style GUI_STYLE = Style.EMPTY.withFont(
            new StyleSpriteSource.Font(Identifier.of("mccheat", "gui")));
    private static final StyleSpriteSource.Font INPUT_FONT =
            new StyleSpriteSource.Font(Identifier.of("mccheat", "gui_input"));
    private static final Style INPUT_STYLE = Style.EMPTY.withFont(INPUT_FONT);
    /** Neutral translucent layers keep the menu calm instead of tinting every surface. */
    private static final int TRACK = 0x1FFFFFFF;
    private static final int CHIP_BG = 0x12FFFFFF;
    private static final int CHIP_BORDER = 0x24FFFFFF;
    private static final int HAIRLINE = 0x1FFFFFFF;
    /** Offset of the GENERAL header; leaves room for the fourth MODULES tab. */
    /** Five module tabs now sit above GENERAL, so the divider moved down one row. */
    private static final int GENERAL_HEADER_OFFSET = 136;
    private static final int SIDEBAR_TAB_Y = 44;
    private static final int SIDEBAR_TAB_H = 12;
    private static final int SIDEBAR_TAB_INSET = 5;
    private static final float SECTION_LABEL_SCALE = 0.70f;
    private static final float SIDEBAR_ICON_SIZE = 32.0f / 3.0f;
    private static final int SIDEBAR_TEXT_INSET = 21;
    private static final int SEARCH_TEXT_INSET = 16;
    /** Window height; the Combat page uses the extra row for its sub-tabs instead of squeezing cards. */
    private static final int PANEL_HEIGHT = 248;
    /** Combat sub-tabs: a browse filter that exists on the Combat page only. */
    private static final String COMBAT_ALL = "All";
    private static final String[] COMBAT_TABS = {"All", "Sword", "Crystal", "Mace", "Other"};
    private static final int COMBAT_TABS_Y = 24;
    private static final int COMBAT_TABS_H = 16;
    /** First grid row: below the header normally, below the sub-tab strip on Combat. */
    private static final int GRID_OFFSET = 26;
    private static final int COMBAT_GRID_OFFSET = COMBAT_TABS_Y + COMBAT_TABS_H + 5;
    /**
     * Which combat use-group each module is filed under. Every module keeps its catalog category;
     * this only decides which combat sub-tab lists it, and unlisted combat modules fall back to Other.
     */
    private static final Map<String, String> COMBAT_GROUPS = Map.ofEntries(
            // --- Sword: melee fundamentals and hit-timing helpers ---
            Map.entry("aimAssist", "Sword"),
            Map.entry("autoClicker", "Sword"),
            Map.entry("triggerBot", "Sword"),
            Map.entry("reach", "Sword"),
            Map.entry("wTap", "Sword"),
            Map.entry("sTap", "Sword"),
            Map.entry("autoJumpReset", "Sword"),
            Map.entry("autoShieldBreaker", "Sword"),
            // --- Crystal: end crystal / respawn anchor play ---
            Map.entry("autoCrystal", "Crystal"),
            Map.entry("crystalAura", "Crystal"),
            Map.entry("autoHitCrystal", "Crystal"),
            Map.entry("crystalOptimizer", "Crystal"),
            Map.entry("anchorMacro", "Crystal"),
            Map.entry("autoAggroPearl", "Crystal"),
            // --- Mace: fall damage slams, swaps and launch setups ---
            Map.entry("autoMace", "Mace"),
            Map.entry("breachSwap", "Mace"),
            Map.entry("spearMaceDTap", "Mace"),
            Map.entry("pearlCatch", "Mace"),
            Map.entry("attributeSwap", "Mace"),
            // --- Other: support, ranged, cart and packet combat tools (no Cart tab by request) ---
            Map.entry("autoTotem", "Other"),
            Map.entry("autoInventoryTotem", "Other"),
            Map.entry("autoXp", "Other"),
            Map.entry("autoHotbar", "Other"),
            Map.entry("bowAimbot", "Other"),
            Map.entry("instaCart", "Other"),
            Map.entry("blink", "Other")
    );
    private static final int CARD_GAP_V = 3;
    private static final int CARD_GAP_H = 3;
    private static final int TAB_GAP = 1;
    private static final int SETTINGS_PANEL_INSET = 5;
    private static final int SETTINGS_CONTENT_INSET = 10;
    private static final int SETTINGS_SLIDER_INSET = SETTINGS_CONTENT_INSET + 3;
    private static final int SETTINGS_ROWS_OFFSET = 35;
    private static final int RESET_BUTTON_W = 34;
    private static final int RESET_BUTTON_H = 12;
    private static final int RESET_BUTTON_GAP = 4;

    public record ThemeDef(
        String id,
        String name,
        String subtitle,
        int accent,
        int glow,
        int panelTop,
        int panelBot,
        int sidebarTop,
        int sidebarBot,
        int panelBorder,
        int activePill,
        int cardBg,
        int cardBorder,
        int cardHoverBorder,
        String texSuffix
    ) {
        public ThemeDef {
            // Themes retain their accents; the reference uses neutral surfaces throughout.
            panelTop = 0xFF111417;
            panelBot = 0xFF101215;
            sidebarTop = 0xFF0C0F11;
            sidebarBot = 0xFF0B0E10;
            panelBorder = 0xFF23282D;
            activePill = 0xFF27231F;
            cardBg = 0xFF121519;
            cardBorder = 0xFF252A30;
            cardHoverBorder = 0xFF41464D;
        }
    }

    public static final List<ThemeDef> THEMES = List.of(
        new ThemeDef(
            "Purple", "Neon Violet", "Cyber Velvet & Glow",
            0xFFD946EF, 0x26D946EF,
            0xFF150A20, 0xFF07040C,
            0xFF2B0D3D, 0xFF0A0412,
            0xFF3A1C52,
            0xFF2A1040,
            0xFF0C0714, 0xFF231230, 0xFF7C3BB6,
            "violet"
        ),
        new ThemeDef(
            "Orange", "Sunset Orange", "Warm Amber & Sunset",
            0xFFFF7300, 0x24FF7300,
            0xFF1B0C05, 0xFF0A0402,
            0xFF321309, 0xFF0B0503,
            0xFF452310,
            0xFF331609,
            0xFF130805, 0xFF2D170C, 0xFFB35B22,
            "orange"
        ),
        new ThemeDef(
            "Cyan", "Deep Ocean", "Electric Aqua & Abyss",
            0xFF22D3EE, 0x2422D3EE,
            0xFF061722, 0xFF02080D,
            0xFF082733, 0xFF03090E,
            0xFF0F3D4F,
            0xFF0A2C3A,
            0xFF040F16, 0xFF0D2C39, 0xFF2796B6,
            "cyan"
        ),
        new ThemeDef(
            "Red", "Crimson Rush", "Scarlet Heat & Ember",
            0xFFEF4444, 0x26EF4444,
            0xFF1A0808, 0xFF080203,
            0xFF330C0C, 0xFF0A0303,
            0xFF471515,
            0xFF2C0E0E,
            0xFF100606, 0xFF2A1212, 0xFFB33A3A,
            "red"
        ),
        new ThemeDef(
            "Green", "Emerald Glow", "Fresh Mint & Forest",
            0xFF22C55E, 0x2622C55E,
            0xFF071510, 0xFF020805,
            0xFF0C3320, 0xFF030A06,
            0xFF154527,
            0xFF0E2E1B,
            0xFF061009, 0xFF12291A, 0xFF3BB66A,
            "green"
        ),
        new ThemeDef(
            "Blue", "Azure Wave", "Electric Blue & Ink",
            0xFF3B82F6, 0x263B82F6,
            0xFF081022, 0xFF02060E,
            0xFF0D1F42, 0xFF030812,
            0xFF162E5C,
            0xFF0F2148,
            0xFF060B16, 0xFF12233F, 0xFF3B6FD1,
            "blue"
        ),
        new ThemeDef(
            "Pink", "Bubblegum", "Soft Rose & Neon",
            0xFFEC4899, 0x26EC4899,
            0xFF190713, 0xFF070206,
            0xFF350D24, 0xFF0A0308,
            0xFF481533,
            0xFF2C0E1F,
            0xFF0F060B, 0xFF291120, 0xFFB63C80,
            "pink"
        ),
        new ThemeDef(
            "Yellow", "Golden Hour", "Warm Gold & Honey",
            0xFFFACC15, 0x26FACC15,
            0xFF171204, 0xFF070501,
            0xFF33270A, 0xFF0A0702,
            0xFF45350F,
            0xFF2B2108,
            0xFF0F0C03, 0xFF2A2109, 0xFFB89A1E,
            "yellow"
        ),
        new ThemeDef(
            "Mint", "Mint Frost", "Cool Teal & Sugar",
            0xFF2DD4BF, 0x262DD4BF,
            0xFF05130F, 0xFF010706,
            0xFF0B2E29, 0xFF020908,
            0xFF143D37,
            0xFF0D2823,
            0xFF050E0C, 0xFF112823, 0xFF2FA893,
            "mint"
        ),
        new ThemeDef(
            "Sky", "Skyline", "Daybreak Blue & Cloud",
            0xFF38BDF8, 0x2638BDF8,
            0xFF061420, 0xFF02070C,
            0xFF0C2B3E, 0xFF030A10,
            0xFF153A52,
            0xFF0E2738,
            0xFF050D14, 0xFF112838, 0xFF2E96C6,
            "sky"
        ),
        new ThemeDef(
            "Lime", "Lime Zest", "Acid Green & Citrus",
            0xFFA3E635, 0x26A3E635,
            0xFF101503, 0xFF040501,
            0xFF24300B, 0xFF070902,
            0xFF334312,
            0xFF1F2A09,
            0xFF0A0D03, 0xFF20280C, 0xFF86B32C,
            "lime"
        ),
        new ThemeDef(
            "Rose", "Rosewater", "Blush Pink & Petal",
            0xFFFB7185, 0x26FB7185,
            0xFF1A080C, 0xFF080204,
            0xFF36101A, 0xFF0A0406,
            0xFF491725,
            0xFF2D0F18,
            0xFF100608, 0xFF2A1319, 0xFFC44B5F,
            "rose"
        ),
        new ThemeDef(
            "Royal", "Royal Purple", "Deep Regal & Satin",
            0xFF9333EA, 0x269333EA,
            0xFF140823, 0xFF05020A,
            0xFF2A1150, 0xFF080312,
            0xFF381B66,
            0xFF231043,
            0xFF0A0515, 0xFF1E1030, 0xFF7A2CC4,
            "royal"
        )
    );

    public static ThemeDef currentTheme() {
        String cur = AnticheatTestMod.CONFIG.theme;
        if (cur != null) {
            for (ThemeDef t : THEMES) {
                if (t.id.equalsIgnoreCase(cur) || t.name.equalsIgnoreCase(cur)) return t;
            }
            if (cur.equalsIgnoreCase("violet") || cur.equalsIgnoreCase("purple")) return THEMES.get(0);
        }
        return THEMES.get(0);
    }

    /** Category tab shared by every module in the BAD AC group. */
    public static final String BAD_AC = "Blatant";
    /** Module tab added for the Donut ports; keeps its own logo instead of a sprite icon. */
    public static final String DONUT = "Donut";
    private static final String[] MODULE_CATEGORIES = {
            "Combat", "Visuals", "Misc", BAD_AC, DONUT
    };
    private static final String[] GENERAL_CATEGORIES = {
            "Settings", "Configs", "Theme"
    };

    private int panelX, panelY, panelW, panelH, sidebarW, gapBetweenPanels;
    private int contentX, contentY, contentW, contentH;
    private int gridX, gridY, gridW, gridH;
    private TextFieldWidget searchField;
    private TextRenderer inputTextRenderer;
    private int searchX, searchY, searchW, searchH;
    private String waitingForBindModuleId;
    /** True while the Settings page is waiting for the next key press to become the menu key. */
    private boolean waitingForGuiBind;
    /** Row box of the "GUI Open Key" setting from the last frame, so the click target matches. */
    private final int[] guiKeyRowHit = {-1, -1, 0, 0};
    private String page = "Combat";
    /** Active Combat sub-tab; only meaningful while {@link #page} is "Combat". */
    private String combatTab = COMBAT_ALL;
    private TextFieldWidget profileNameField;
    /** Keycap hitboxes from the last frame, so the click target always matches what is drawn. */
    private final Map<String, int[]> keycapHits = new HashMap<>();
    /** Module whose info icon is hovered this frame; its purpose is shown in a tooltip. */
    private ModuleCatalog.Module tooltipModule;
    private int tooltipX, tooltipY;
    private int configScroll;
    /** Theme page grid scroll; the theme cards no longer fit in a single row. */
    private int themeScroll;
    private float moduleScroll;
    private float targetScroll;
    private boolean isDraggingScrollbar;
    /** init() also runs on window resize; the saved state is only replayed on the first one. */
    private boolean uiStateRestored;

    // --- Open / close animation ---
    private static final long OPEN_ANIM_MS = 170L;
    private static final long CLOSE_ANIM_MS = 130L;
    /** When the window was created; the pop-in plays once from here. */
    private long openedAtMs = System.currentTimeMillis();
    /** Start of the shrink-out, or -1 while the menu is open. */
    private long closingAtMs = -1L;

    // Zero settings opened by default
    private final Set<String> expandedModuleIds = new HashSet<>();

    private String draggingSliderModId;
    private String draggingSliderSettingKey;
    private double draggingSliderMin;
    private double draggingSliderMax;
    private int draggingSliderBarX;
    private int draggingSliderBarW;
    private boolean draggingSliderIsInt;

    public ModScreen() {
        super(Text.literal("Matictf Client"));
    }

    @Override
    protected void init() {
        // Compact GUI sizing: 390 x 248 (the extra row belongs to the Combat sub-tabs)
        panelW = Math.min(390, width - 16);
        panelH = Math.min(PANEL_HEIGHT, height - 16);
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;

        sidebarW = 82;
        gapBetweenPanels = 4;

        contentX = panelX + sidebarW + gapBetweenPanels;
        contentY = panelY;
        contentW = panelW - sidebarW - gapBetweenPanels;
        contentH = panelH;

        gridX = contentX;
        gridW = contentW;
        updateGridGeometry();

        searchW = 100;
        searchH = 13;
        searchX = contentX + contentW - searchW - 5;
        searchY = panelY + 4;

        int textStartX = searchX + SEARCH_TEXT_INSET;
        int textW = searchW - SEARCH_TEXT_INSET - hintKeycapWidth("Ctrl K") - 8;
        if (inputTextRenderer == null) inputTextRenderer = createInputTextRenderer();
        searchField = new TextFieldWidget(inputTextRenderer, textStartX, searchY,
                textW, 10, Text.literal(""));
        searchField.setCentered(false);
        searchField.setTextShadow(false);
        searchField.setPlaceholder(Text.literal(""));
        searchField.setDrawsBackground(false);
        searchField.setEditableColor(WHITE);
        searchField.addFormatter((value, firstCharacterIndex) -> Text.literal(value).setStyle(INPUT_STYLE).asOrderedText());
        searchField.setMaxLength(32);
        searchField.setChangedListener(text -> {
            moduleScroll = 0;
            targetScroll = 0;
            cachedFilteredModules = null;
        });
        addDrawableChild(searchField);

        profileNameField = new TextFieldWidget(inputTextRenderer, configsFieldX() + 5, configsFieldY() + 3, 140, 10, Text.literal(""));
        profileNameField.setCentered(false);
        profileNameField.setTextShadow(false);
        profileNameField.setPlaceholder(Text.literal("New config name").setStyle(INPUT_STYLE));
        profileNameField.setDrawsBackground(false);
        profileNameField.setEditableColor(WHITE);
        profileNameField.addFormatter((value, firstCharacterIndex) -> Text.literal(value).setStyle(INPUT_STYLE).asOrderedText());
        profileNameField.setMaxLength(32);
        profileNameField.setVisible(false);
        addDrawableChild(profileNameField);

        restoreUiState();
    }

    /**
     * Module viewport below the header. The Combat page reserves a full row for its sub-tabs so no
     * module ever shares that line; every other page keeps the compact header spacing.
     */
    private void updateGridGeometry() {
        int top = panelY + (page.equals("Combat") ? COMBAT_GRID_OFFSET : GRID_OFFSET);
        gridY = top;
        gridH = Math.max(24, panelY + panelH - 6 - top);
    }

    /** Reopens the menu exactly as it was closed: same tab, same open settings, same scroll. */
    private void restoreUiState() {
        ModConfig config = AnticheatTestMod.CONFIG;
        if (config == null || uiStateRestored) return;
        uiStateRestored = true;

        if (isKnownPage(config.uiPage)) {
            page = config.uiPage;
        }

        expandedModuleIds.clear();
        if (config.uiExpandedModules != null && !config.uiExpandedModules.isBlank()) {
            for (String id : config.uiExpandedModules.split(",")) {
                String trimmed = id.trim();
                if (trimmed.isEmpty()) continue;
                if (ModuleCatalog.ALL.stream().anyMatch(module -> module.id().equals(trimmed))) {
                    expandedModuleIds.add(trimmed);
                }
            }
        }

        float scroll = (float) Math.max(0.0, config.uiScroll);
        targetScroll = scroll;
        moduleScroll = scroll;
        configScroll = Math.max(0, config.uiConfigScroll);
    }

    /** Stores the visible menu state in the config so {@link #restoreUiState()} can replay it. */
    private void persistUiState() {
        ModConfig config = AnticheatTestMod.CONFIG;
        if (config == null) return;
        config.uiPage = page;
        List<String> open = new ArrayList<>(expandedModuleIds);
        Collections.sort(open);
        config.uiExpandedModules = String.join(",", open);
        config.uiScroll = targetScroll;
        config.uiConfigScroll = configScroll;
    }

    private static boolean isKnownPage(String candidate) {
        if (candidate == null) return false;
        for (String category : MODULE_CATEGORIES) {
            if (category.equals(candidate)) return true;
        }
        for (String category : GENERAL_CATEGORIES) {
            if (category.equals(candidate)) return true;
        }
        return false;
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        // Intentionally keep game world visible
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        // The shrink-out is done: release the screen so the game gets its input back.
        if (closingAtMs >= 0 && System.currentTimeMillis() - closingAtMs >= CLOSE_ANIM_MS) {
            finishClose();
            return;
        }
        ThemeDef theme = currentTheme();
        int accent = theme.accent;

        // Page can change without init(); keep the module viewport in sync every frame.
        updateGridGeometry();

        // Smooth scroll interpolation
        float scrollDelta = targetScroll - moduleScroll;
        if (Math.abs(scrollDelta) < 0.2f) {
            moduleScroll = targetScroll;
        } else {
            moduleScroll += scrollDelta * 0.45f;
        }

        // Darken the world without a blur pass or a change to the configured GUI scale.
        ctx.fill(0, 0, width, height, 0x80000000);
        pushAnimationTransform(ctx);

        // The original fixed-size shell encloses a sidebar and an independent header.
        drawGlowCard(ctx, panelX - 3, panelY - 3, panelW + 6, panelH + 6, 9, 4, 0x70000000);
        fillRoundRect(ctx, panelX - 3, panelY - 3, panelW + 6, panelH + 6, 9, 0xF9080B0D);
        drawRoundedOutline(ctx, panelX - 3, panelY - 3, panelW + 6, panelH + 6, 9, theme.panelBorder);

        // --- 1. SIDEBAR PANEL ---
        fillRoundRectGradient(ctx, panelX, panelY, sidebarW, panelH, 5, theme.sidebarTop, theme.sidebarBot);
        drawRoundedOutline(ctx, panelX, panelY, sidebarW, panelH, 5, theme.panelBorder);

        // --- 3. Draw Inner Sections ---
        drawSidebar(ctx, mouseX, mouseY, theme);
        drawHeader(ctx, mouseX, mouseY, theme);

        // Combat-only browse tabs; other pages never show them and keep their full grid height.
        if (page.equals("Combat")) {
            drawCombatTabs(ctx, mouseX, mouseY, theme);
        }

        if (page.equals("Settings")) {
            drawGeneralSettings(ctx, theme);
        } else if (page.equals("Configs")) {
            drawConfigs(ctx, mouseX, mouseY, theme);
        } else if (page.equals("Theme")) {
            drawThemes(ctx, mouseX, mouseY, theme);
        } else {
            drawModuleGrid(ctx, mouseX, mouseY, theme);
        }

        if (profileNameField != null) {
            boolean onConfigs = page.equals("Configs");
            profileNameField.setVisible(onConfigs);
            if (!onConfigs && getFocused() == profileNameField) setFocused(null);
        }

        super.render(ctx, mouseX, mouseY, delta);

        ctx.getMatrices().popMatrix();

        // Draggable HUD preview: grab the FPS counter or the module list and move either anywhere.
        VisualModules.renderHudInScreen(ctx, MinecraftClient.getInstance());
    }

    /** 0 = fully hidden, 1 = settled. Opening eases out, closing eases in. */
    private float animationProgress() {
        long now = System.currentTimeMillis();
        if (closingAtMs >= 0) {
            float t = Math.min(1.0f, (now - closingAtMs) / (float) CLOSE_ANIM_MS);
            return 1.0f - t * t;
        }
        float t = Math.min(1.0f, (now - openedAtMs) / (float) OPEN_ANIM_MS);
        float inv = 1.0f - t;
        return 1.0f - inv * inv * inv;
    }

    /** Scales the menu around its centre and lifts it a few pixels while it settles. */
    private void pushAnimationTransform(DrawContext ctx) {
        float progress = animationProgress();
        float scale = 0.90f + 0.10f * progress;
        float cx = panelX + panelW / 2.0f;
        float cy = panelY + panelH / 2.0f;
        ctx.getMatrices().pushMatrix();
        ctx.getMatrices().translate(cx, cy + (1.0f - progress) * 8.0f);
        ctx.getMatrices().scale(scale, scale);
        ctx.getMatrices().translate(-cx, -cy);
    }

    // --- Sidebar Section ---

    private void drawSidebar(DrawContext ctx, int mouseX, int mouseY, ThemeDef theme) {
        int accent = theme.accent;

        // Transparent white line emblem from the supplied logo reference.
        int logoX = panelX + 10, logoY = panelY + 10;
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, CLIENT_LOGO, logoX - 1, logoY, 0f, 0f,
                19, 16, 512, 414, 512, 414, 0xFFFFFFFF);
        drawScaledText(ctx, "Matictf", logoX + 21, logoY - 0.5f, 1.0f, WHITE);
        drawScaledText(ctx, "v1.0.0", logoX + 21, logoY + 8.5f, 0.62f, DARK_MUTED);

        // Black space / subtle divider below brand
        drawSeparator(ctx, panelX + 10, panelY + 33, sidebarW - 20, 0xFF303135);

        // MODULES Category Section
        drawScaledText(ctx, "MODULES", panelX + 10, panelY + 36, SECTION_LABEL_SCALE, SECTION_LABEL);

        int tabX = panelX + SIDEBAR_TAB_INSET;
        int tabW = sidebarW - SIDEBAR_TAB_INSET * 2;
        int startY = panelY + SIDEBAR_TAB_Y;
        int itemH = SIDEBAR_TAB_H;
        int itemGap = TAB_GAP;

        for (int i = 0; i < MODULE_CATEGORIES.length; i++) {
            String cat = MODULE_CATEGORIES[i];
            int itemY = startY + i * (itemH + itemGap);
            boolean active = page.equals(cat);
            boolean hovered = inside(mouseX, mouseY, tabX, itemY, tabW, itemH);

            if (active) {
                fillRoundRect(ctx, tabX, itemY, tabW, itemH, 4, theme.activePill);
                drawRoundedOutline(ctx, tabX, itemY, tabW, itemH, 4, 0xFF3B332C);
                drawSeparator(ctx, tabX + 2, itemY + 3, 1, accent, itemH - 6);
            } else if (hovered) {
                fillRoundRect(ctx, tabX, itemY, tabW, itemH, 4, 0x0DFFFFFF);
            }

            int iconColor = active ? accent : (hovered ? 0xFFFFFFFF : MUTED);
            int textColor = active ? accent : (hovered ? 0xFFFFFFFF : MUTED);
            float iconY = itemY + (itemH - SIDEBAR_ICON_SIZE) / 2.0f;

            if (DONUT.equals(cat)) {
                drawIcon(ctx, ICON_DONUT, tabX + 5, iconY, 11, 11, iconColor);
            } else {
                Identifier icon = switch (cat) {
                    case "Visuals" -> ICON_VISUALS;
                    case "Misc" -> ICON_MISC;
                    case BAD_AC -> ICON_BADAC;
                    default -> ICON_COMBAT;
                };
                drawIcon(ctx, icon, tabX + 5, iconY, 11, 11, iconColor);
            }
            // Align the visible glyphs with the centre of the native-size icon.
            drawScaledText(ctx, cat, tabX + SIDEBAR_TEXT_INSET, itemY + 2.0f, 0.80f, textColor);

            if (cat.equals("Visuals") || cat.equals("Combat") || cat.equals(BAD_AC) || DONUT.equals(cat)) {
                int count = countActiveModulesInCategory(cat);
                if (count > 0) {
                    int bx = tabX + tabW - 13, by = itemY + 2;
                    fillRoundRect(ctx, bx, by, 9, 8, 3, CHIP_BG);
                    drawScaledText(ctx, String.valueOf(count), bx + 2.5f, by + 0.8f, 0.72f, 0xFFB6B0C4);
                }
            }
        }

        // Distinct black space & divider between MODULES and GENERAL
        int genHeaderY = panelY + GENERAL_HEADER_OFFSET;
        drawScaledText(ctx, "GENERAL", panelX + 10, genHeaderY - 1, SECTION_LABEL_SCALE, SECTION_LABEL);

        int genStartY = genHeaderY + 8;
        for (int i = 0; i < GENERAL_CATEGORIES.length; i++) {
            String cat = GENERAL_CATEGORIES[i];
            int itemY = genStartY + i * (itemH + itemGap);
            boolean active = page.equals(cat);
            boolean hovered = inside(mouseX, mouseY, tabX, itemY, tabW, itemH);

            if (active) {
                fillRoundRect(ctx, tabX, itemY, tabW, itemH, 4, theme.activePill);
                drawRoundedOutline(ctx, tabX, itemY, tabW, itemH, 4, 0xFF3B332C);
                drawSeparator(ctx, tabX + 2, itemY + 3, 1, accent, itemH - 6);
            } else if (hovered) {
                fillRoundRect(ctx, tabX, itemY, tabW, itemH, 4, 0x0DFFFFFF);
            }

            int iconColor = active ? accent : (hovered ? 0xFFFFFFFF : MUTED);
            int textColor = active ? accent : (hovered ? 0xFFFFFFFF : MUTED);

            Identifier icon = switch (i) {
                case 1 -> ICON_CONFIGS;
                case 2 -> ICON_THEME;
                default -> ICON_SETTINGS;
            };

            float iconY = itemY + (itemH - SIDEBAR_ICON_SIZE) / 2.0f;
            drawIcon(ctx, icon, tabX + 5, iconY, 11, 11, iconColor);
            drawScaledText(ctx, cat, tabX + SIDEBAR_TEXT_INSET, itemY + 2.0f, 0.80f, textColor);
        }

        // User Profile Card at bottom (floating separately with black space)
        drawProfileCard(ctx, theme);
    }

    private void drawProfileCard(DrawContext ctx, ThemeDef theme) {
        int cardX = panelX + 5, cardY = panelY + panelH - 29;
        int cardW = sidebarW - 10, cardH = 24;
        drawSeparator(ctx, panelX + 10, cardY - 7, sidebarW - 20, 0xFF303135);

        fillRoundRect(ctx, cardX, cardY, cardW, cardH, 6, theme.cardBg);
        drawRoundedOutline(ctx, cardX, cardY, cardW, cardH, 6, theme.cardBorder);

        MinecraftClient client = MinecraftClient.getInstance();
        String name = client.player != null ? client.player.getName().getString() : "You";

        int avSize = 16;
        int avX = cardX + 3, avY = cardY + (cardH - avSize) / 2;
        if (client.player != null) {
            Identifier skin = skinTexture(client.player);
            ctx.drawTexture(RenderPipelines.GUI_TEXTURED, skin, avX, avY, 8.0F, 8.0F, avSize, avSize, 8, 8, 64, 64);
            ctx.drawTexture(RenderPipelines.GUI_TEXTURED, skin, avX, avY, 40.0F, 8.0F, avSize, avSize, 8, 8, 64, 64);
        } else {
            fillRoundRect(ctx, avX, avY, avSize, avSize, 3, 0xFFE6B496);
        }

        drawScaledText(ctx, fit(name, (int)((cardW - avSize - 13) / 0.80f)), avX + avSize + 5, cardY + 5f, 0.80f, WHITE);
        drawScaledText(ctx, "Lifetime", avX + avSize + 5, cardY + 13.5f, 0.66f, MUTED);

        // Smooth online indicator green dot with soft glow on the right
        int dotX = avX + avSize - 1, dotY = avY + avSize - 1;
        drawCircle(ctx, dotX, dotY, 2.3f, 0xFF123D29);
        drawCircle(ctx, dotX, dotY, 1.5f, 0xFF35CE78);
    }

    /**
     * Skin texture for an avatar. The server's player-list properties win when they carry
     * textures (that is where skins from server skin plugins live), otherwise the client's
     * locally resolved skin is used.
     */
    private static Identifier skinTexture(ClientPlayerEntity player) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.getNetworkHandler() != null) {
            var entry = client.getNetworkHandler().getPlayerListEntry(player.getUuid());
            if (entry != null && entry.getSkinTextures() != null) {
                Identifier texture = entry.getSkinTextures().body().texturePath();
                if (texture != null) return texture;
            }
        }
        return player.getSkin().body().texturePath();
    }

    // --- Chams preview card ---

    private static final int CHAMS_PREVIEW_H = 150;
    /** Model size of the preview. */
    private static final int CHAMS_PREVIEW_SIZE = 64;

    /**
     * Pixel offsets the solid-colour model is stamped at to build the glow rim. Pushing the draw
     * rectangle instead of the model keeps every copy exactly the same distance out on screen, so
     * the rim has an even thickness while the player turns.
     */
    private static final int[][] CHAMS_GLOW_OFFSETS = {
            {3, 0}, {3, 2}, {0, 3}, {-3, 2}, {-3, 0}, {-3, -2}, {0, -3}, {3, -2},
            {2, 0}, {2, 1}, {1, 2}, {0, 2}, {-1, 2}, {-2, 1}, {-2, 0}, {-2, -1},
            {-1, -2}, {0, -2}, {1, -2}, {2, -1}
    };

    /** Large 3D model of the local player that turns towards the mouse, wrapped in a glow. */
    private void drawChamsPreview(DrawContext ctx, int x, int y, int w, int h, int mouseX, int mouseY) {
        int rgb = Chams.rgb();
        fillRoundRect(ctx, x, y, w, h, 6, currentTheme().cardBg);

        ClientPlayerEntity player = MinecraftClient.getInstance().player;
        if (player == null) {
            drawRoundedOutline(ctx, x, y, w, h, 6, currentTheme().cardBorder);
            drawScaledText(ctx, "Join a world to preview", x + 7, y + h / 2f - 2, 0.72f, MUTED);
            return;
        }

        int x1 = x + 2, y1 = y + 2, x2 = x + w - 2, y2 = y + h - 2;
        drawChamsSilhouette(ctx, player, rgb, x1, y1, x2, y2, mouseX, mouseY);
        drawRoundedOutline(ctx, x, y, w, h, 6, currentTheme().cardBorder);
    }

    private static final Map<Integer, NativeImageBackedTexture> CHAMS_GLOW_TEXTURES = new HashMap<>();
    private static boolean chamsGlowErrorLogged;

    /**
     * Minecraft-style glow: the player model is stamped around itself in a solid chams colour, so a
     * uniform rim shows on the player while the real model hides the middle. Rotation maths mirrors
     * {@link InventoryScreen#drawEntity} so the glow follows the model exactly.
     */
    private static void drawChamsSilhouette(DrawContext ctx, ClientPlayerEntity player, int rgb,
                                            int x1, int y1, int x2, int y2, int mouseX, int mouseY) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!(client.getEntityRenderDispatcher().getRenderer(player) instanceof PlayerEntityRenderer renderer)) {
            return;
        }
        try {
            PlayerEntityRenderState state = new PlayerEntityRenderState();
            renderer.updateRenderState(player, state, 1.0f);
            if (state.skinTextures == null) return;

            AssetInfo.TextureAssetInfo solid = new AssetInfo.TextureAssetInfo(chamsGlowTexture(rgb));
            state.skinTextures = new SkinTextures(solid, solid, solid, state.skinTextures.model(), false);

            float centerX = (x1 + x2) / 2.0f;
            float centerY = (y1 + y2) / 2.0f;
            float yaw = (float) Math.atan((centerX - mouseX) / 40.0);
            float pitch = (float) Math.atan((centerY - mouseY) / 40.0);

            state.bodyYaw = 180.0f + yaw * 20.0f;
            state.relativeHeadYaw = yaw * 20.0f;
            state.pitch = state.pose == EntityPose.GLIDING ? 0.0f : -pitch * 20.0f;
            state.width /= state.baseScale;
            state.height /= state.baseScale;
            state.baseScale = 1.0f;

            Quaternionf rotateZ = new Quaternionf().rotateZ((float) Math.PI);
            Quaternionf rotateX = new Quaternionf().rotateX(pitch * 20.0f * 0.017453292f);
            rotateZ.mul(rotateX);

            Vector3f translation = new Vector3f(0.0f, state.height / 2.0f, 0.0f);
            for (int[] offset : CHAMS_GLOW_OFFSETS) {
                ctx.addEntity(state, CHAMS_PREVIEW_SIZE, translation, rotateZ, rotateX,
                        x1 + offset[0], y1 + offset[1], x2 + offset[0], y2 + offset[1]);
            }

            // Draw the normal-skinned player last with the exact same pose and transform. This
            // covers the center of the colored silhouette copies, leaving only the rim visible.
            PlayerEntityRenderState playerState = new PlayerEntityRenderState();
            renderer.updateRenderState(player, playerState, 1.0f);
            if (playerState.skinTextures == null) return;
            playerState.bodyYaw = state.bodyYaw;
            playerState.relativeHeadYaw = state.relativeHeadYaw;
            playerState.pitch = state.pitch;
            playerState.width = state.width;
            playerState.height = state.height;
            playerState.baseScale = state.baseScale;
            ctx.addEntity(playerState, CHAMS_PREVIEW_SIZE, translation, rotateZ, rotateX, x1, y1, x2, y2);
        } catch (RuntimeException exception) {
            if (!chamsGlowErrorLogged) {
                chamsGlowErrorLogged = true;
                exception.printStackTrace();
            }
        }
    }

    /** Solid 64x64 skin texture in the chams colour, generated and uploaded once per colour. */
    private static Identifier chamsGlowTexture(int rgb) {
        int color = rgb & 0xFFFFFF;
        Identifier id = Identifier.of("mccheat", "chams_glow_" + String.format(Locale.ROOT, "%06x", color));
        TextureManager textures = MinecraftClient.getInstance().getTextureManager();
        NativeImageBackedTexture cached = CHAMS_GLOW_TEXTURES.get(color);
        // Re-create the texture when a resource reload has dropped it from the texture manager.
        if (cached != null && textures.getTexture(id) == cached) return id;

        NativeImage image = new NativeImage(64, 64, false);
        image.fillRect(0, 0, 64, 64, 0xFF000000 | brighten(color));
        NativeImageBackedTexture texture = new NativeImageBackedTexture(() -> "matictf chams glow", image);
        texture.upload();
        textures.registerTexture(id, texture);
        CHAMS_GLOW_TEXTURES.put(color, texture);
        return id;
    }

    /** Lifts the colour towards white so the entity shading still reads as a bright coloured glow. */
    private static int brighten(int color) {
        int r = brightenChannel((color >> 16) & 0xFF);
        int g = brightenChannel((color >> 8) & 0xFF);
        int b = brightenChannel(color & 0xFF);
        return (r << 16) | (g << 8) | b;
    }

    private static int brightenChannel(int channel) {
        return Math.min(255, channel + (255 - channel) * 45 / 100);
    }

    // --- Header Section ---

    private void drawHeader(DrawContext ctx, int mouseX, int mouseY, ThemeDef theme) {
        int accent = theme.accent;
        MinecraftClient client = MinecraftClient.getInstance();
        String name = client.player != null ? client.player.getName().getString() : "You";

        fillRoundRectGradient(ctx, contentX, panelY, contentW, 20, 5, theme.panelTop, theme.panelBot);
        drawRoundedOutline(ctx, contentX, panelY, contentW, 20, 5, theme.panelBorder);

        // Greeting: "Hello, You"
        float headScale = 0.80f;
        String helloStr = "Hello, ";
        int helloW = Math.round(guiTextWidth(helloStr) * headScale);
        drawScaledText(ctx, helloStr, contentX + 6, panelY + 7f, headScale, MUTED);
        drawScaledText(ctx, name, contentX + 6 + helloW, panelY + 7f, headScale, WHITE);

        // Digital Real-time Clock in Center
        String clock = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
        int clockW = Math.round(guiTextWidth(clock) * headScale);
        int clockX = contentX + Math.round(contentW * 0.42f) - clockW / 2;
        drawScaledText(ctx, clock, clockX, panelY + 7f, headScale, accent);

        // Search bar
        fillRoundRect(ctx, searchX, searchY, searchW, searchH, 6, 0xFF0A0D0F);
        drawRoundedOutline(ctx, searchX, searchY, searchW, searchH, 6, theme.cardBorder);

        drawIcon(ctx, ICON_SEARCH, searchX + 5, searchY + 2, 9, 9, MUTED);

        if (searchField.getText().isEmpty() && !searchField.isFocused()) {
            drawScaledText(ctx, "Search...", searchX + SEARCH_TEXT_INSET, searchY + 2f, 0.80f, MUTED);
        }
        drawHintKeycap(ctx, searchX + searchW - 4, searchY + 2, "Ctrl K");

        // Soft header hairline
        drawGlowHorizontalLine(ctx, contentX + 5, contentX + contentW - 5, panelY + 19, accent);
    }

    /**
     * Combat-only sub-tab strip. A rounded track holds one rounded pill per use-group, and every
     * colour comes from the active {@link ThemeDef} so the bar matches all themes.
     */
    private void drawCombatTabs(DrawContext ctx, int mouseX, int mouseY, ThemeDef theme) {
        int accent = theme.accent;
        int stripX = gridX;
        int stripY = panelY + COMBAT_TABS_Y;

        fillRoundRect(ctx, stripX, stripY, gridW, COMBAT_TABS_H, 4, 0xFF0E1114);
        drawRoundedOutline(ctx, stripX, stripY, gridW, COMBAT_TABS_H, 4, theme.cardBorder);

        float scale = 0.80f;
        for (int i = 0; i < COMBAT_TABS.length; i++) {
            String tab = COMBAT_TABS[i];
            int[] box = combatTabBounds(i);
            int x = box[0], y = box[1], w = box[2], h = box[3];
            boolean active = combatTab.equals(tab);
            boolean hovered = inside(mouseX, mouseY, x, y, w, h);

            if (active) {
                // Soft dark pill with fully rounded ends marks the active sub-tab; no outline
                fillRoundRect(ctx, x, y, w, h, 3, theme.activePill);
            } else if (hovered) {
                fillRoundRect(ctx, x, y, w, h, h / 2.0, 0x16FFFFFF);
            }

            String label = fit(tab, (int)(w / scale));
            int textW = Math.round(guiTextWidth(label) * scale);
            int textColor = active ? accent : (hovered ? WHITE : MUTED);
            // Vertically centred: pill is 12px tall, scaled text is ~7.2px
            drawScaledText(ctx, label, x + (w - textW) / 2.0f, y + 2.4f, scale, textColor);
        }
    }

    /** Evenly divided pill slots inside the sub-tab strip; leftover pixels stay spread out. */
    private int[] combatTabBounds(int index) {
        int pad = 2;
        int gap = 4;
        int inner = gridW - pad * 2 - gap * (COMBAT_TABS.length - 1);
        int base = inner / COMBAT_TABS.length;
        int extra = inner % COMBAT_TABS.length;

        int x = gridX + pad;
        for (int i = 0; i < index; i++) {
            x += base + (i < extra ? 1 : 0) + gap;
        }
        int w = base + (index < extra ? 1 : 0);
        return new int[]{x, panelY + COMBAT_TABS_Y + pad, w, COMBAT_TABS_H - pad * 2};
    }

    /** Use-group a combat module is filed under; unlisted ids land in "Other". */
    private static String combatGroup(ModuleCatalog.Module module) {
        return COMBAT_GROUPS.getOrDefault(module.id(), "Other");
    }

    /** Compact shortcut hint drawn as a tiny keycap, aligned to its right edge. */
    private void drawHintKeycap(DrawContext ctx, int right, int y, String label) {
        float scale = 0.62f;
        int w = hintKeycapWidth(label), h = 9;
        int x = right - w;
        fillRoundRect(ctx, x, y, w, h, 3, CHIP_BG);
        drawRoundedOutline(ctx, x, y, w, h, 3, CHIP_BORDER);
        drawScaledText(ctx, label, x + 2.5f, y + 1.333333f, scale, MUTED);
    }

    private int hintKeycapWidth(String label) {
        return Math.round(guiTextWidth(label) * 0.62f) + 5;
    }

    // --- Dynamic Card Heights for Inline Dropdown Settings ---

    private int getCardHeight(ModuleCatalog.Module module) {
        if (!expandedModuleIds.contains(module.id())) {
            return 24;
        }
        int h = settingsStartY(module, 0);
        for (List<ModuleCatalog.Setting> row : settingRows(module)) {
            h += (row.size() == 1 && (row.get(0).isBoolean() || row.get(0).isChoice())) ? 14 : 17;
        }
        if (!module.settings().isEmpty()) {
            h += RESET_BUTTON_GAP + RESET_BUTTON_H + SETTINGS_PANEL_INSET;
        }
        return h + SETTINGS_PANEL_INSET;
    }

    /** First y of the settings rows inside an expanded card; the chams preview sits above them. */
    private int settingsStartY(ModuleCatalog.Module module, int cardY) {
        return cardY + SETTINGS_ROWS_OFFSET + (module.id().equals("chams") ? CHAMS_PREVIEW_H + 6 : 0);
    }

    private int settingsSwitchX(int cardX, int cardWidth) {
        return cardX + cardWidth - SETTINGS_CONTENT_INSET - 18;
    }

    private int resetButtonX(int cardX, int cardWidth) {
        return cardX + cardWidth - SETTINGS_CONTENT_INSET - RESET_BUTTON_W;
    }

    private static List<List<ModuleCatalog.Setting>> settingRows(ModuleCatalog.Module module) {
        List<List<ModuleCatalog.Setting>> rows = new ArrayList<>();
        Map<Integer, List<ModuleCatalog.Setting>> grouped = new HashMap<>();
        for (ModuleCatalog.Setting setting : module.visibleSettings(AnticheatTestMod.CONFIG)) {
            if (setting.row() <= 0) {
                List<ModuleCatalog.Setting> solo = new ArrayList<>();
                solo.add(setting);
                rows.add(solo);
                continue;
            }
            List<ModuleCatalog.Setting> row = grouped.get(setting.row());
            if (row == null) {
                row = new ArrayList<>();
                grouped.put(setting.row(), row);
                rows.add(row);
            }
            row.add(setting);
        }
        return rows;
    }

    private int computeMaxScroll(List<ModuleCatalog.Module> modules) {
        int col0H = 0;
        int col1H = 0;
        int gapV = CARD_GAP_V;
        for (int i = 0; i < modules.size(); i++) {
            ModuleCatalog.Module module = modules.get(i);
            int cardH = getCardHeight(module);
            if (i % 2 == 0) col0H += cardH + gapV;
            else col1H += cardH + gapV;
        }
        int totalH = Math.max(col0H, col1H);
        return Math.max(0, totalH - gridH);
    }

    // --- 2-Column Grid with Accordion Settings Dropdowns ---

    private void drawModuleGrid(DrawContext ctx, int mouseX, int mouseY, ThemeDef theme) {
        int accent = theme.accent;
        List<ModuleCatalog.Module> modules = filteredModules(page);
        int gapV = CARD_GAP_V;
        int gapH = CARD_GAP_H;
        int scrollbarW = 3;
        int usableW = gridW - scrollbarW - 4;
        int cardW = (usableW - gapH) / 2;

        tooltipModule = null;
        keycapHits.clear();

        int maxScroll = computeMaxScroll(modules);
        targetScroll = Math.max(0, Math.min(targetScroll, maxScroll));
        moduleScroll = Math.max(0, Math.min(moduleScroll, maxScroll));

        int col1X = gridX;
        int col2X = col1X + cardW + gapH;

        int col0Y = gridY - Math.round(moduleScroll);
        int col1Y = gridY - Math.round(moduleScroll);

        ctx.enableScissor(gridX, gridY, gridX + gridW, gridY + gridH);

        for (int i = 0; i < modules.size(); i++) {
            ModuleCatalog.Module module = modules.get(i);
            int col = i % 2;
            int x = (col == 0) ? col1X : col2X;
            int y = (col == 0) ? col0Y : col1Y;
            int cardH = getCardHeight(module);

            if (col == 0) col0Y += cardH + gapV;
            else col1Y += cardH + gapV;

            if (y + cardH < gridY || y > gridY + gridH) continue;

            boolean isExpanded = expandedModuleIds.contains(module.id());
            boolean enabled = AnticheatTestMod.CONFIG.moduleEnabled(module.id());
            boolean cardHovered = inside(mouseX, mouseY, x, y, cardW, cardH) && mouseY >= gridY && mouseY <= gridY + gridH;

            // Keep the warm spill around actual cards, including sparse search results.
            drawGlowCard(ctx, x, y, cardW, cardH, 5, 4, withAlpha(accent, 0.14));
            // Neutral cards let the warm background show only in the narrow gutters.
            if (isExpanded) {
                fillRoundRectGradient(ctx, x, y, cardW, cardH, 5, theme.cardBg, theme.panelBot);
                drawRoundedOutline(ctx, x, y, cardW, cardH, 5, withAlpha(accent, 0.40));
            } else if (cardHovered) {
                fillRoundRect(ctx, x, y, cardW, cardH, 5, lerpColor(theme.cardBg, WHITE, 0.025));
                drawRoundedOutline(ctx, x, y, cardW, cardH, 5, theme.cardHoverBorder);
            } else {
                fillRoundRect(ctx, x, y, cardW, cardH, 5, col == 0 ? 0xFF171719 : 0xFF101417);
                drawRoundedOutline(ctx, x, y, cardW, cardH, 5, theme.cardBorder);
            }

            // Module Title (scaled down to 0.80f so text is compact and switch stands out)
            float titleScale = 0.80f;
            String titleStr = fit(module.name(), (int)((cardW - 44) / titleScale));
            int titleW = Math.round(guiTextWidth(titleStr) * titleScale);
            drawScaledText(ctx, titleStr, x + 6, y + 4.5f, titleScale, WHITE);

            // Info icon: hovering only the icon (never the card) explains what the module does
            int infoX = x + 6 + titleW + 3;
            boolean infoHovered = inside(mouseX, mouseY, infoX - 1, y + 3, 9, 9);
            drawCircle(ctx, infoX + 3, y + 8, 2.6f, infoHovered ? accent : 0xFFBFC1C4);
            drawScaledText(ctx, "i", infoX + 2.25f, y + 5.3f, 0.57f, 0xFF202326);
            if (infoHovered) {
                tooltipModule = module;
                tooltipX = infoX;
                tooltipY = y + 12;
            }

            // Red risk diamond
            if (module.risky()) {
                drawIcon(ctx, ICON_RISK, infoX + 11, y + 5, 5, 5, 0xFFFF1026);
            }

            // Clean On/Off Switch on top right (prominently visible)
            int swX = x + cardW - 24, swY = y + 8;
            drawSmallSwitch(ctx, swX, swY, enabled, accent);

            if (!isExpanded) {
                // Collapsed: Keybind row (scaled to 0.80f to match module names and settings)
                float kbScale = 0.80f;
                drawScaledText(ctx, "KeyBind: ", x + 6, y + 13f, kbScale, MUTED);
                int kbW = Math.round(guiTextWidth("KeyBind: ") * kbScale);
                int chipX = x + 6 + kbW;
                int chipY = y + 12;
                boolean listening = waitingForBindModuleId != null && waitingForBindModuleId.equals(module.id());
                int keyCode = AnticheatTestMod.CONFIG.moduleKeybind(module.id());
                String keyName = keyCode > 0 ? keyName(keyCode) : null;
                int[] keycap = drawKeycap(ctx, chipX, chipY, keyName, listening, accent);
                keycapHits.put(module.id(), keycap);
            } else {
                // Expanded: Keybind row
                float kbScale = 0.80f;
                drawScaledText(ctx, "KeyBind: ", x + 7, y + 18.5f, kbScale, MUTED);
                int kbW = Math.round(guiTextWidth("KeyBind: ") * kbScale);
                int chipX = x + 7 + kbW;
                int chipY = y + 17;
                boolean listening = waitingForBindModuleId != null && waitingForBindModuleId.equals(module.id());
                int keyCode = AnticheatTestMod.CONFIG.moduleKeybind(module.id());
                String keyName = keyCode > 0 ? keyName(keyCode) : null;
                int[] keycap = drawKeycap(ctx, chipX, chipY, keyName, listening, accent);
                keycapHits.put(module.id(), keycap);

                // Hairline under the keybind row separates the header from the settings block
                ctx.fill(x + 7, y + 29, x + cardW - 7, y + 30, 0x16FFFFFF);

                // Chams: show the local skin tinted with the chosen outline color
                if (module.id().equals("chams")) {
                    drawChamsPreview(ctx, x + SETTINGS_PANEL_INSET, y + SETTINGS_ROWS_OFFSET,
                            cardW - SETTINGS_PANEL_INSET * 2, CHAMS_PREVIEW_H, mouseX, mouseY);
                }

                // Settings block: inset plate so the settings read as their own clean section
                float settingScale = 0.80f;
                int rowsY = settingsStartY(module, y);
                boolean hasSettingsPanel = !module.settings().isEmpty() || module.id().equals("chams");
                if (hasSettingsPanel) {
                    fillRoundRect(ctx, x + SETTINGS_PANEL_INSET, rowsY - 3,
                            cardW - SETTINGS_PANEL_INSET * 2,
                            y + cardH - SETTINGS_PANEL_INSET - (rowsY - 3), 5, 0x0CFFFFFF);
                }
                int curY = rowsY;
                for (List<ModuleCatalog.Setting> row : settingRows(module)) {
                    if (row.size() == 1 && row.get(0).isChoice()) {
                        ModuleCatalog.Setting setting = row.get(0);
                        double raw = AnticheatTestMod.CONFIG.getModuleSetting(module.id(), setting.key(), setting.initial());
                        String cycle = "< " + setting.optionName(raw) + " >";
                        int cycleW = Math.round(guiTextWidth(cycle) * settingScale);
                        int cycChipW = cycleW + 10;
                        int cycChipX = x + cardW - SETTINGS_CONTENT_INSET - cycChipW;
                        String label = fit(setting.label(), Math.max(10, (int) ((cycChipX - x - 16) / settingScale)));
                        drawScaledText(ctx, label, x + SETTINGS_CONTENT_INSET, curY + 2.0f, settingScale, 0xFFB6AFC2);
                        fillRoundRect(ctx, cycChipX, curY - 1, cycChipW, 11, 4, 0x14FFFFFF);
                        drawRoundedOutline(ctx, cycChipX, curY - 1, cycChipW, 11, 4, 0x24FFFFFF);
                        drawScaledText(ctx, cycle, cycChipX + 5, curY + 1.5f, settingScale, accent);
                        if (module.id().equals("chams") && setting.key().equals("color")) {
                            drawCircleGlow(ctx, cycChipX - 7, curY + 4, 4, 0x88000000 | Chams.rgb());
                            drawCircle(ctx, cycChipX - 7, curY + 4, 2, 0xFF000000 | Chams.rgb());
                        }
                        curY += 14;
                    } else if (row.size() == 1 && row.get(0).isBoolean()) {
                        ModuleCatalog.Setting setting = row.get(0);
                        boolean val = AnticheatTestMod.CONFIG.moduleBoolSetting(module.id(), setting.key(), setting.initial() > 0.5);
                        String sLabel = fit(setting.label(), (int) ((cardW - 42) / settingScale));
                        drawScaledText(ctx, sLabel, x + SETTINGS_CONTENT_INSET, curY + 2.0f, settingScale, 0xFFB6AFC2);
                        int sswX = settingsSwitchX(x, cardW), sswY = curY;
                        drawSmallSwitch(ctx, sswX, sswY, val, accent);
                        curY += 14;
                    } else {
                        int count = row.size();
                        int cellW = (cardW - SETTINGS_SLIDER_INSET * 2 - (count - 1) * 5) / count;
                        for (int k = 0; k < count; k++) {
                            ModuleCatalog.Setting setting = row.get(k);
                            double val = AnticheatTestMod.CONFIG.getModuleSetting(module.id(), setting.key(), setting.initial());
                            String valStr = formatValue(val, setting.unit());
                            int barX = x + SETTINGS_SLIDER_INSET + k * (cellW + 5);
                            int barY = curY + 9;
                            int barW = count == 1 ? cardW - SETTINGS_SLIDER_INSET * 2 : cellW;

                            if (count == 1) {
                                // Label left, live value right in the accent colour
                                String label = fit(setting.label(), Math.max(10, (int) ((barW - 34) / settingScale)));
                                drawScaledText(ctx, label, barX, curY + 1.0f, settingScale, 0xFFA69EB3);
                                int valW = Math.round(guiTextWidth(valStr) * settingScale);
                                drawScaledText(ctx, valStr, barX + barW - valW, curY + 1.0f, settingScale, accent);
                            } else {
                                String sText = settingRowText(setting, valStr, (int) (barW / settingScale));
                                drawScaledText(ctx, sText, barX, curY + 0.5f, settingScale, 0xFFABA5B9);
                            }

                            double t = Math.max(0.0, Math.min(1.0, (val - setting.min()) / (setting.max() - setting.min())));
                            int fillW = (int) (barW * t);

                            // Rounded slider track with an accent fill and a soft glowing knob
                            fillRoundRect(ctx, barX, barY, barW, 3, 1.5, 0x2AFFFFFF);
                            if (fillW >= 3) {
                                fillRoundRect(ctx, barX, barY, fillW, 3, 1.5, accent);
                            } else if (fillW > 0) {
                                ctx.fill(barX, barY, barX + fillW, barY + 3, accent);
                            }

                            int thumbX = barX + fillW;
                            int thumbY = barY + 1;
                            drawCircleGlow(ctx, thumbX, thumbY, 4, withAlpha(accent, 0.35));
                            drawCircle(ctx, thumbX, thumbY, 2.8f, WHITE);
                        }
                        curY += 17;
                    }
                }

                if (!module.settings().isEmpty()) {
                    int resetX = resetButtonX(x, cardW), resetY = curY + RESET_BUTTON_GAP;
                    boolean resetHovered = inside(mouseX, mouseY, resetX, resetY, RESET_BUTTON_W, RESET_BUTTON_H);
                    fillRoundRect(ctx, resetX, resetY, RESET_BUTTON_W, RESET_BUTTON_H, 4, resetHovered ? 0x22FFFFFF : 0x10FFFFFF);
                    drawRoundedOutline(ctx, resetX, resetY, RESET_BUTTON_W, RESET_BUTTON_H, 4, resetHovered ? withAlpha(accent, 0.55) : 0x1EFFFFFF);
                    int rW = Math.round(guiTextWidth("Reset") * settingScale);
                    drawScaledText(ctx, "Reset", resetX + (RESET_BUTTON_W - rW) / 2.0f, resetY + 2.5f, settingScale, resetHovered ? WHITE : 0xFFA69EB3);
                }
            }
        }

        ctx.disableScissor();

        drawModuleTooltip(ctx, theme);

        // Sleek Scrollbar on the right
        if (maxScroll > 0) {
            int trackX = gridX + gridW - scrollbarW;
            int trackY = gridY + 2;
            int trackH = gridH - 4;

            fillRoundRect(ctx, trackX, trackY, scrollbarW, trackH, 2, HAIRLINE);

            int totalContentH = maxScroll + gridH;
            int thumbH = Math.max(14, (int)((float)gridH / totalContentH * trackH));
            int thumbY = trackY + (int)((float)moduleScroll / maxScroll * (trackH - thumbH));

            boolean thumbHovered = inside(mouseX, mouseY, trackX - 2, trackY, scrollbarW + 4, trackH);
            int thumbColor = isDraggingScrollbar ? 0xFF777E87 : (thumbHovered ? 0xFF626972 : 0xFF383D43);
            fillRoundRect(ctx, trackX, thumbY, scrollbarW, thumbH, 2, thumbColor);
        }
    }

    private String settingRowText(ModuleCatalog.Setting setting, String valueStr, int cellW) {
        String full = setting.label() + ": " + valueStr;
        if (guiTextWidth(full) <= cellW) return full;
        String shortText = setting.label().split(" ")[0] + " " + valueStr;
        if (guiTextWidth(shortText) <= cellW) return shortText;
        return valueStr;
    }

    /**
     * Keycap drawn like the reference key: a rounded plate with a soft top highlight. Returns the
     * box it occupies so the click target can use exactly the same geometry.
     */
    private int[] drawKeycap(DrawContext ctx, int x, int y, String label, boolean listening, int accentColor) {
        float kScale = 0.78f;
        boolean hasLabel = label != null && !label.isEmpty() && !label.equalsIgnoreCase("None");
        String text = listening ? "..." : (hasLabel ? label : "");
        int textW = Math.round(guiTextWidth(text) * kScale);
        int chipW = hasLabel || listening ? Math.max(10, textW + 5) : 7;
        int chipH = 9;

        if (hasLabel || listening) {
            fillRoundRect(ctx, x, y, chipW, chipH, 3, listening ? currentTheme().activePill : 0xFF0D1115);
            drawRoundedOutline(ctx, x, y, chipW, chipH, 3, listening ? accentColor : CHIP_BORDER);
        }

        if (hasLabel || listening) {
            drawScaledText(ctx, text, x + (chipW - textW) / 2.0f, y + 2.0f, kScale, listening ? accentColor : WHITE);
        } else {
            drawIcon(ctx, ICON_KEYCAP, x + 1, y + 2, 5, 5, MUTED);
        }
        return new int[]{x, y, chipW, chipH};
    }

    private void drawSmallSwitch(DrawContext ctx, int x, int y, boolean enabled, int accentColor) {
        drawToggle(ctx, x + 4, y + 1, 14, 7, enabled, accentColor);
    }

    private void drawToggle(DrawContext ctx, int x, int y, int w, int h, boolean on, int accent) {
        fillRoundRect(ctx, x, y, w, h, h / 2.0, on ? accent : 0xFF292F39);
        float radius = (h - 1.4f) / 2.0f;
        float centerX = on ? x + w - h / 2.0f : x + h / 2.0f;
        drawCircle(ctx, centerX, y + h / 2.0f, radius, on ? 0xFFF0F1F3 : 0xFF939EAA);
    }

    // --- General Pages (Settings, Configs, Themes, Socials) ---

    private void drawGeneralSettings(DrawContext ctx, ThemeDef theme) {
        int accent = theme.accent;
        int y = panelY + 34;
        drawScaledText(ctx, "Settings", contentX + 10, y, 0.85f, accent);
        drawScaledText(ctx, "Global test options", contentX + 10, y + 9f, 0.75f, MUTED);

        int rowY = y + 22;
        int rowW = contentW - 20;
        boolean listening = waitingForGuiBind;
        fillRoundRect(ctx, contentX + 10, rowY, rowW, 23, 6, listening ? theme.activePill : theme.cardBg);
        drawRoundedOutline(ctx, contentX + 10, rowY, rowW, 23, 6, listening ? accent : theme.cardBorder);
        drawScaledText(ctx, "GUI Open Key", contentX + 18, rowY + 7.5f, 0.80f, WHITE);
        String keyLabel = keyName(AnticheatTestMod.CONFIG.guiKey);
        String shownLabel = listening ? "..." : keyLabel;
        int chipW = Math.max(13, Math.round(guiTextWidth(shownLabel) * 0.78f) + 7);
        drawKeycap(ctx, contentX + 10 + rowW - chipW - 8, rowY + 6, keyLabel, listening, accent);
        guiKeyRowHit[0] = contentX + 10;
        guiKeyRowHit[1] = rowY;
        guiKeyRowHit[2] = rowW;
        guiKeyRowHit[3] = 23;
        drawInfoRow(ctx, contentX + 10, rowY + 28, contentW - 20, "Target Filters", "Players Only", theme);
        drawInfoRow(ctx, contentX + 10, rowY + 56, contentW - 20, "Logging", "Active", theme);

        int btnX = contentX + 10, btnY = rowY + 90;
        fillRoundRect(ctx, btnX, btnY, 90, 18, 6, CHIP_BG);
        drawRoundedOutline(ctx, btnX, btnY, 90, 18, 6, accent);
        float bScale = 0.80f;
        int bTextW = Math.round(guiTextWidth("Reset Defaults") * bScale);
        drawScaledText(ctx, "Reset Defaults", btnX + (90 - bTextW) / 2f, btnY + 4.5f, bScale, accent);
    }

    private static final int CONFIGS_ROW_H = 21;

    private int configsFieldX() { return contentX + 10; }

    private int configsFieldY() { return panelY + 58; }

    private int configsListTop() { return panelY + 80; }

    private int configsListBottom() { return panelY + panelH - 8; }

    private int configsVisibleRows() { return Math.max(1, (configsListBottom() - configsListTop()) / CONFIGS_ROW_H); }

    private void drawConfigButton(DrawContext ctx, int x, int y, int w, String label, ThemeDef theme) {
        fillRoundRect(ctx, x, y, w, 16, 5, CHIP_BG);
        drawRoundedOutline(ctx, x, y, w, 16, 5, theme.cardHoverBorder);
        int textW = Math.round(guiTextWidth(label) * 0.80f);
        drawScaledText(ctx, label, x + (w - textW) / 2f, y + 4.5f, 0.80f, WHITE);
    }

    private void drawConfigs(DrawContext ctx, int mouseX, int mouseY, ThemeDef theme) {
        int accent = theme.accent;
        drawScaledText(ctx, "Configs", contentX + 10, panelY + 34, 0.85f, accent);
        drawScaledText(ctx, "Create, save and load as many configs as you want", contentX + 10, panelY + 43, 0.72f, MUTED);

        int fieldY = configsFieldY();
        fillRoundRect(ctx, configsFieldX(), fieldY, 150, 16, 7, theme.cardBg);
        drawRoundedOutline(ctx, configsFieldX(), fieldY, 150, 16, 7, theme.cardBorder);
        drawConfigButton(ctx, contentX + 166, fieldY, 50, "Create", theme);
        drawConfigButton(ctx, contentX + 220, fieldY, 50, "Save", theme);

        List<String> profiles = AnticheatTestMod.CONFIG.listProfiles();
        int maxScroll = Math.max(0, profiles.size() - configsVisibleRows());
        configScroll = Math.max(0, Math.min(configScroll, maxScroll));

        int top = configsListTop();
        if (profiles.isEmpty()) {
            drawScaledText(ctx, "No configs yet. Type a name, then Create.", contentX + 12, top + 6, 0.75f, MUTED);
            return;
        }

        int rows = configsVisibleRows();
        ctx.enableScissor(contentX + 8, top - 2, contentX + contentW - 8, configsListBottom() + 2);
        for (int r = 0; r < rows && configScroll + r < profiles.size(); r++) {
            String name = profiles.get(configScroll + r);
            int y = top + r * CONFIGS_ROW_H;
            boolean selected = name.equalsIgnoreCase(AnticheatTestMod.CONFIG.activeProfile);
            boolean hovered = mouseX >= contentX + 10 && mouseX <= contentX + contentW - 10 && mouseY >= y && mouseY <= y + 18;

            fillRoundRect(ctx, contentX + 10, y, contentW - 20, 18, 5, selected ? theme.activePill : theme.cardBg);
            drawRoundedOutline(ctx, contentX + 10, y, contentW - 20, 18, 5,
                    selected ? accent : (hovered ? theme.cardHoverBorder : theme.cardBorder));
            drawIcon(ctx, ICON_COMMAND, contentX + 16, y + 4, 10, 10, selected ? accent : 0xFF8B919D);
            drawScaledText(ctx, fit(name, contentW - 118), contentX + 30, y + 5f, 0.80f, selected ? WHITE : 0xFFD4CEE0);

            int delX = contentX + contentW - 24;
            boolean delHovered = mouseX >= delX && mouseX <= delX + 12 && mouseY >= y + 3 && mouseY <= y + 15;
            fillRoundRect(ctx, delX, y + 3, 12, 12, 3, delHovered ? 0x24FF4D6D : 0x14FF4D6D);
            drawRoundedOutline(ctx, delX, y + 3, 12, 12, 3, 0x33FF4D6D);
            drawScaledText(ctx, "x", delX + 3.6f, y + 4.4f, 0.72f, 0xFFFF8A9E);

            if (selected) {
                String label = "ACTIVE";
                float labelScale = 0.66f;
                float labelWidth = guiTextWidth(label) * labelScale;
                int badgeWidth = (int) Math.ceil(labelWidth) + 8;
                int badgeHeight = 10;
                int badgeGap = 6;
                int tagX = delX - badgeGap - badgeWidth;
                int tagY = y + (18 - badgeHeight) / 2;
                fillRoundRect(ctx, tagX, tagY, badgeWidth, badgeHeight, badgeHeight / 2.0f, theme.activePill);
                drawRoundedOutline(ctx, tagX, tagY, badgeWidth, badgeHeight, badgeHeight / 2.0f, accent);
                float labelY = tagY + (badgeHeight - labelScale * textRenderer.fontHeight) / 2.0f;
                drawScaledText(ctx, label, tagX + (badgeWidth - labelWidth) / 2.0f, labelY, labelScale, accent);
            }
        }
        ctx.disableScissor();

        if (maxScroll > 0) {
            int trackX = contentX + contentW - 5;
            int trackH = rows * CONFIGS_ROW_H - 4;
            fillRoundRect(ctx, trackX, top, 2, trackH, 2, HAIRLINE);
            int thumbH = Math.max(10, (int)((float)rows / profiles.size() * trackH));
            int thumbY = top + (int)((float)configScroll / maxScroll * (trackH - thumbH));
            fillRoundRect(ctx, trackX, thumbY, 2, thumbH, 2, accent);
        }
    }

    /** Layout shared by the theme grid renderer and its click/scroll handlers. */
    private int themeCardW() {
        int cols = 3, gap = 6;
        return (contentW - 20 - (cols - 1) * gap) / cols;
    }

    private int themesViewTop() { return panelY + 32 + 21; }

    private int themesViewBottom() { return panelY + panelH - 8; }

    private int themesMaxScroll() {
        int cols = 3, gap = 6, cardH = 78;
        int rows = (THEMES.size() + cols - 1) / cols;
        int totalH = rows * (cardH + gap) - gap;
        return Math.max(0, totalH - (themesViewBottom() - themesViewTop()));
    }

    private void drawThemes(DrawContext ctx, int mouseX, int mouseY, ThemeDef curTheme) {
        int y = panelY + 32;
        drawScaledText(ctx, "Themes", contentX + 10, y, 0.85f, curTheme.accent);
        drawScaledText(ctx, "Atmospheric gradient & accent palettes", contentX + 10, y + 9f, 0.75f, MUTED);

        int cols = 3, gap = 6, cardH = 78;
        int cardW = themeCardW();
        int startY = themesViewTop();
        themeScroll = Math.max(0, Math.min(themeScroll, themesMaxScroll()));

        ctx.enableScissor(contentX + 4, startY, contentX + contentW - 4, themesViewBottom());
        for (int i = 0; i < THEMES.size(); i++) {
            ThemeDef t = THEMES.get(i);
            int col = i % cols, row = i / cols;
            int cx = contentX + 10 + col * (cardW + gap);
            int cy = startY + row * (cardH + gap) - themeScroll;
            if (cy + cardH < startY || cy > themesViewBottom()) continue;
            boolean selected = curTheme.id.equalsIgnoreCase(t.id);
            boolean hovered = inside(mouseX, mouseY, cx, cy, cardW, cardH);

            fillRoundRectGradient(ctx, cx, cy, cardW, cardH, 6, t.panelTop, t.panelBot);
            drawRoundedOutline(ctx, cx, cy, cardW, cardH, 6, selected ? t.accent : (hovered ? t.cardHoverBorder : t.cardBorder));

            fillRoundRect(ctx, cx + 4, cy + 4, cardW - 8, 24, 4, t.panelTop);
            drawRoundedOutline(ctx, cx + 4, cy + 4, cardW - 8, 24, 4, t.cardBorder);

            drawCircle(ctx, cx + cardW / 2, cy + 16, 4f, t.accent);
            drawCircle(ctx, cx + cardW / 2, cy + 16, 2f, WHITE);

            int nameW = Math.round(guiTextWidth(t.name) * 0.80f);
            drawScaledText(ctx, t.name, cx + (cardW - nameW) / 2f, cy + 32f, 0.80f, WHITE);
            int subW = Math.round(guiTextWidth(t.subtitle) * 0.68f);
            drawScaledText(ctx, t.subtitle, cx + (cardW - subW) / 2f, cy + 42f, 0.68f, MUTED);

            int pillW = 50, pillH = 13;
            int pillX = cx + (cardW - pillW) / 2, pillY = cy + 56;
            fillRoundRect(ctx, pillX, pillY, pillW, pillH, 6, selected ? t.activePill : CHIP_BG);
            drawRoundedOutline(ctx, pillX, pillY, pillW, pillH, 6, selected ? t.accent : CHIP_BORDER);

            String label = selected ? "ACTIVE" : "SELECT";
            int labelW = Math.round(guiTextWidth(label) * 0.75f);
            drawScaledText(ctx, label, pillX + (pillW - labelW) / 2f, pillY + 2.5f, 0.75f, selected ? t.accent : 0xFF8B919D);
        }
        ctx.disableScissor();

        int maxScroll = themesMaxScroll();
        if (maxScroll > 0) {
            int trackH = themesViewBottom() - startY;
            int trackX = contentX + contentW - 5;
            fillRoundRect(ctx, trackX, startY, 2, trackH, 2, HAIRLINE);
            int rows = (THEMES.size() + cols - 1) / cols;
            int thumbH = Math.max(10, (int) ((float) trackH / (rows * (cardH + gap) - gap) * trackH));
            int thumbY = startY + (int) ((float) themeScroll / maxScroll * (trackH - thumbH));
            fillRoundRect(ctx, trackX, thumbY, 2, thumbH, 2, curTheme.accent);
        }
    }

    private void drawSocials(DrawContext ctx, ThemeDef theme) {
        int accent = theme.accent;
        int y = panelY + 34;
        drawScaledText(ctx, "Socials & Info", contentX + 10, y, 0.85f, accent);
        drawScaledText(ctx, "Matictf Client v1.0.0", contentX + 10, y + 9f, 0.75f, MUTED);

        int rowY = y + 24;
        drawInfoRow(ctx, contentX + 10, rowY, contentW - 20, "Client", "Matictf", theme);
        drawInfoRow(ctx, contentX + 10, rowY + 28, contentW - 20, "Version", "Minecraft 1.21.11 (Fabric)", theme);
        drawInfoRow(ctx, contentX + 10, rowY + 56, contentW - 20, "Purpose", "Testing Environment", theme);
        drawInfoRow(ctx, contentX + 10, rowY + 84, contentW - 20, "Author", "Matictf", theme);
    }

    private void drawInfoRow(DrawContext ctx, int x, int y, int w, String title, String val, ThemeDef theme) {
        fillRoundRect(ctx, x, y, w, 23, 6, theme.cardBg);
        drawRoundedOutline(ctx, x, y, w, 23, 6, theme.cardBorder);
        float scale = 0.80f;
        drawScaledText(ctx, title, x + 8, y + 7.5f, scale, WHITE);
        int valW = Math.round(guiTextWidth(val) * scale);
        drawScaledText(ctx, val, x + w - valW - 8, y + 7.5f, scale, theme.accent);
    }

    // --- Anti-Aliased Vector Primitives (no scaled textures, so nothing pixelates) ---

    /** Horizontal inset of a rounded edge on the row {@code dy} pixels below the top edge. */
    private static double rowInset(double dy, double h, double r) {
        if (r <= 0.0) return 0.0;
        double d;
        if (dy < r) {
            d = r - dy;
        } else if (dy > h - r) {
            d = dy - (h - r);
        } else {
            return 0.0;
        }
        d = Math.max(0.0, Math.min(r, d));
        return r - Math.sqrt(Math.max(0.0, r * r - d * d));
    }

    private static int lerpColor(int from, int to, double t) {
        t = Math.max(0.0, Math.min(1.0, t));
        int a = (int) Math.round(((from >>> 24) & 0xFF) + (((to >>> 24) & 0xFF) - ((from >>> 24) & 0xFF)) * t);
        int r = (int) Math.round(((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * t);
        int g = (int) Math.round(((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * t);
        int b = (int) Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int withAlpha(int color, double alpha) {
        int clamped = (int) Math.round(Math.max(0.0, Math.min(1.0, alpha)) * 255);
        return (clamped << 24) | (color & 0x00FFFFFF);
    }

    private static int lighten(int color, double amount) {
        int a = (color >>> 24) & 0xFF;
        int r = channelTowards((color >> 16) & 0xFF, amount);
        int g = channelTowards((color >> 8) & 0xFF, amount);
        int b = channelTowards(color & 0xFF, amount);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int channelTowards(int channel, double amount) {
        return Math.max(0, Math.min(255, (int) Math.round(channel + (255 - channel) * amount)));
    }

    private static int scaleAlpha(int color, double coverage) {
        int alpha = (int) Math.round(((color >>> 24) & 0xFF) * Math.max(0.0, Math.min(1.0, coverage)));
        return (alpha << 24) | (color & 0x00FFFFFF);
    }

    /** One pixel tall row of a shape: the fully covered core plus fractional edge pixels. */
    private static void drawSpan(DrawContext ctx, double left, double right, int rowY, int color) {
        if (right - left < 0.02) return;
        if (((color >>> 24) & 0xFF) == 0) return;
        int pl = (int) Math.floor(left);
        int pr = (int) Math.ceil(right);
        if (pr - pl <= 1) {
            ctx.fill(pl, rowY, pl + 1, rowY + 1, scaleAlpha(color, right - left));
            return;
        }
        int coreL = pl;
        int coreR = pr;
        double leftCoverage = Math.min(right, pl + 1.0) - left;
        if (leftCoverage < 1.0) {
            if (leftCoverage > 0.02) ctx.fill(pl, rowY, pl + 1, rowY + 1, scaleAlpha(color, leftCoverage));
            coreL = pl + 1;
        }
        double rightCoverage = right - Math.max(left, pr - 1.0);
        if (rightCoverage < 1.0) {
            if (rightCoverage > 0.02) ctx.fill(pr - 1, rowY, pr, rowY + 1, scaleAlpha(color, rightCoverage));
            coreR = pr - 1;
        }
        if (coreR > coreL) ctx.fill(coreL, rowY, coreR, rowY + 1, color);
    }

    private void fillRoundRect(DrawContext ctx, int x, int y, int w, int h, double radius, int color) {
        fillRoundRectGradient(ctx, x, y, w, h, radius, color, color);
    }

    private void fillRoundRectGradient(DrawContext ctx, int x, int y, int w, int h, double radius, int topColor, int botColor) {
        if (w <= 0 || h <= 0) return;
        if (((topColor >>> 24) & 0xFF) == 0 && ((botColor >>> 24) & 0xFF) == 0) return;
        if (w <= 2 || h <= 2 || radius < 1.0) {
            if (topColor == botColor) ctx.fill(x, y, x + w, y + h, topColor);
            else ctx.fillGradient(x, y, x + w, y + h, topColor, botColor);
            return;
        }
        int c = Math.max(1, Math.min((int) Math.round(radius), Math.min(w / 2, h / 2)));
        int srcC = 40;
        int srcW = 256, srcH = 256;
        int midW = w - 2 * c;
        int midH = h - 2 * c;

        // 4 smooth corners sampled from rounded_box.png with linear filtering
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, TEX_ROUNDED_BOX, x, y, 0f, 0f, c, c, srcC, srcC, srcW, srcH, topColor);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, TEX_ROUNDED_BOX, x + w - c, y, srcW - srcC, 0f, c, c, srcC, srcC, srcW, srcH, topColor);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, TEX_ROUNDED_BOX, x, y + h - c, 0f, srcH - srcC, c, c, srcC, srcC, srcW, srcH, botColor);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, TEX_ROUNDED_BOX, x + w - c, y + h - c, srcW - srcC, srcH - srcC, c, c, srcC, srcC, srcW, srcH, botColor);

        // Center fill
        if (midW > 0) {
            if (topColor == botColor) {
                ctx.fill(x + c, y, x + w - c, y + h, topColor);
            } else {
                ctx.fillGradient(x + c, y, x + w - c, y + h, topColor, botColor);
            }
        }
        // Left & right edges between corners
        if (midH > 0) {
            if (topColor == botColor) {
                ctx.fill(x, y + c, x + c, y + h - c, topColor);
                ctx.fill(x + w - c, y + c, x + w, y + h - c, topColor);
            } else {
                int midTop = lerpColor(topColor, botColor, (double) c / h);
                int midBot = lerpColor(topColor, botColor, (double) (h - c) / h);
                ctx.fillGradient(x, y + c, x + c, y + h - c, midTop, midBot);
                ctx.fillGradient(x + w - c, y + c, x + w, y + h - c, midTop, midBot);
            }
        }
    }

    /** Crisp 1px border with softly stepped corners; used for the active tab pills. */
    private void drawHairlineOutline(DrawContext ctx, int x, int y, int w, int h, int color) {
        if (w <= 0 || h <= 0 || ((color >>> 24) & 0xFF) == 0) return;
        if (w <= 4 || h <= 4) {
            ctx.fill(x, y, x + w, y + 1, color);
            ctx.fill(x, y + h - 1, x + w, y + h, color);
            ctx.fill(x, y + 1, x + 1, y + h - 1, color);
            ctx.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
            return;
        }
        // Straight edges, inset so the 1px corner steps round them off
        ctx.fill(x + 2, y, x + w - 2, y + 1, color);
        ctx.fill(x + 2, y + h - 1, x + w - 2, y + h, color);
        ctx.fill(x, y + 2, x + 1, y + h - 2, color);
        ctx.fill(x + w - 1, y + 2, x + w, y + h - 2, color);
        // Single corner pixels keep the pill shape without a thick ring
        ctx.fill(x + 1, y + 1, x + 2, y + 2, color);
        ctx.fill(x + w - 2, y + 1, x + w - 1, y + 2, color);
        ctx.fill(x + 1, y + h - 2, x + 2, y + h - 1, color);
        ctx.fill(x + w - 2, y + h - 2, x + w - 1, y + h - 1, color);
    }

    private void drawRoundedOutline(DrawContext ctx, int x, int y, int w, int h, double radius, int color) {
        if (w <= 0 || h <= 0 || ((color >>> 24) & 0xFF) == 0) return;
        // Border thickness is one framebuffer pixel, independent of Minecraft's GUI scale.
        int scale = Math.max(1, (int) MinecraftClient.getInstance().getWindow().getScaleFactor());
        int px = x * scale, py = y * scale, pw = w * scale, ph = h * scale;
        double r = Math.max(0, Math.min(radius * scale, Math.min(pw, ph) / 2.0));
        int corner = Math.max(1, (int) Math.ceil(r));
        ctx.getMatrices().pushMatrix();
        ctx.getMatrices().scale(1.0f / scale, 1.0f / scale);
        for (int row = 0; row < Math.min(corner, ph); row++) {
            double outer = rowInset(row + 0.5, ph, r);
            if (row == 0 || pw <= 2) {
                drawSpan(ctx, px + outer, px + pw - outer, py + row, color);
                if (ph - 1 - row != row) drawSpan(ctx, px + outer, px + pw - outer, py + ph - 1 - row, color);
            } else {
                double inner = 1.0 + rowInset(row - 0.5, ph - 2, Math.max(0, r - 1));
                drawSpan(ctx, px + outer, px + inner, py + row, color);
                drawSpan(ctx, px + pw - inner, px + pw - outer, py + row, color);
                if (ph - 1 - row != row) {
                    drawSpan(ctx, px + outer, px + inner, py + ph - 1 - row, color);
                    drawSpan(ctx, px + pw - inner, px + pw - outer, py + ph - 1 - row, color);
                }
            }
        }
        if (ph > corner * 2) {
            ctx.fill(px, py + corner, px + 1, py + ph - corner, color);
            ctx.fill(px + pw - 1, py + corner, px + pw, py + ph - corner, color);
        }
        ctx.getMatrices().popMatrix();
    }

    private void drawSeparator(DrawContext ctx, int x, int y, int w, int color) {
        drawSeparator(ctx, x, y, w, color, 0);
    }

    private void drawSeparator(DrawContext ctx, int x, int y, int w, int color, int verticalHeight) {
        int scale = Math.max(1, (int) MinecraftClient.getInstance().getWindow().getScaleFactor());
        ctx.getMatrices().pushMatrix();
        ctx.getMatrices().scale(1.0f / scale, 1.0f / scale);
        ctx.fill(x * scale, y * scale, x * scale + (verticalHeight > 0 ? 1 : w * scale),
                y * scale + (verticalHeight > 0 ? verticalHeight * scale : 1), color);
        ctx.getMatrices().popMatrix();
    }

    private void draw9Slice(DrawContext ctx, Identifier tex, int x, int y, int w, int h, int corner, int srcC, int color) {
        if (w <= 0 || h <= 0 || ((color >>> 24) & 0xFF) == 0) return;
        int c = Math.max(1, Math.min(corner, Math.min(w / 2, h / 2)));
        int srcW = 256, srcH = 256;
        int midW = w - 2 * c;
        int midH = h - 2 * c;
        int srcMidW = srcW - 2 * srcC;
        int srcMidH = srcH - 2 * srcC;

        // Corners
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, x, y, 0f, 0f, c, c, srcC, srcC, srcW, srcH, color);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, x + w - c, y, srcW - srcC, 0f, c, c, srcC, srcC, srcW, srcH, color);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, x, y + h - c, 0f, srcH - srcC, c, c, srcC, srcC, srcW, srcH, color);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, x + w - c, y + h - c, srcW - srcC, srcH - srcC, c, c, srcC, srcC, srcW, srcH, color);

        // Edges
        if (midW > 0) {
            ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, x + c, y, srcC, 0f, midW, c, srcMidW, srcC, srcW, srcH, color);
            ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, x + c, y + h - c, srcC, srcH - srcC, midW, c, srcMidW, srcC, srcW, srcH, color);
        }
        if (midH > 0) {
            ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, x, y + c, 0f, srcC, c, midH, srcC, srcMidH, srcW, srcH, color);
            ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, x + w - c, y + c, srcW - srcC, srcC, c, midH, srcC, srcMidH, srcW, srcH, color);
        }
        // Center
        if (midW > 0 && midH > 0) {
            ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, x + c, y + c, srcC, srcC, midW, midH, srcMidW, srcMidH, srcW, srcH, color);
        }
    }

    /** Smooth halo built from 9-sliced card_glow.png with bilinear filtering. */
    private void drawGlowCard(DrawContext ctx, int x, int y, int w, int h, double radius, int glowPad, int glowColor) {
        if (w <= 0 || h <= 0 || glowPad <= 0 || ((glowColor >>> 24) & 0xFF) == 0) return;
        int gx = x - glowPad;
        int gy = y - glowPad;
        int gw = w + 2 * glowPad;
        int gh = h + 2 * glowPad;
        int c = Math.max(2, Math.min((int) Math.round(radius) + glowPad, Math.min(gw / 2, gh / 2)));
        draw9Slice(ctx, TEX_CARD_GLOW, gx, gy, gw, gh, c, 64, glowColor);
    }

    private void drawIcon(DrawContext ctx, Identifier tex, float x, float y, int w, int h, int color) {
        int scale = Math.max(1, (int) MinecraftClient.getInstance().getWindow().getScaleFactor());
        int pixelW = w == 11 && h == 11 ? Math.round(SIDEBAR_ICON_SIZE * scale) : w * scale;
        int pixelH = w == 11 && h == 11 ? pixelW : h * scale;
        ctx.getMatrices().pushMatrix();
        ctx.getMatrices().scale(1.0f / scale, 1.0f / scale);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, Math.round(x * scale), Math.round(y * scale), 0f, 0f,
                pixelW, pixelH, 32, 32, 32, 32, color);
        ctx.getMatrices().popMatrix();
    }

    /** Round dot drawn from the smooth circle asset, tinted with {@code color}. */
    private void drawCircleSprite(DrawContext ctx, float cx, float cy, float size, int color) {
        int s = Math.max(1, Math.round(size));
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, TEX_CIRCLE,
                Math.round(cx - s / 2.0f), Math.round(cy - s / 2.0f), 0f, 0f, s, s, 128, 128, 128, 128, color);
    }

    /** Purpose tooltip for the hovered info icon only; nothing is drawn for the card body. */
    private void drawModuleTooltip(DrawContext ctx, ThemeDef theme) {
        if (tooltipModule == null) return;
        float bodyScale = 0.76f;
        List<String> lines = wrapText(tooltipModule.detail(), (int) (122 / bodyScale));
        int textW = Math.round(guiTextWidth(tooltipModule.name()) * 0.80f);
        for (String line : lines) textW = Math.max(textW, Math.round(guiTextWidth(line) * bodyScale));
        int w = Math.max(60, textW + 12);
        // Extra room below the description when the "Risky module" line is shown
        int h = 15 + lines.size() * 9 + 3 + (tooltipModule.risky() ? 8 : 0);

        int x = tooltipX + 6;
        int y = tooltipY;
        if (x + w > panelX + panelW - 5) x = tooltipX - w - 8;
        if (y + h > panelY + panelH - 5) y = panelY + panelH - 5 - h;
        x = Math.max(panelX + 5, x);
        y = Math.max(panelY + 5, y);

        fillRoundRect(ctx, x, y, w, h, 5, 0xF20A0612);
        drawRoundedOutline(ctx, x, y, w, h, 5, withAlpha(theme.accent, 0.45));
        drawScaledText(ctx, tooltipModule.name(), x + 6, y + 4, 0.80f, theme.accent);
        int lineY = y + 14;
        for (String line : lines) {
            drawScaledText(ctx, line, x + 6, lineY, bodyScale, 0xFFBDB6CC);
            lineY += 9;
        }
        if (tooltipModule.risky()) {
            // Clear gap between the description and the risk warning
            drawScaledText(ctx, "Risky module", x + 6, lineY + 1, 0.68f, 0xFFEF4444);
        }
    }

    private List<String> wrapText(String text, int maxWidth) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String candidate = line.length() == 0 ? word : line + " " + word;
            if (line.length() > 0 && guiTextWidth(candidate) > maxWidth) {
                lines.add(line.toString());
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(candidate);
            }
        }
        if (line.length() > 0) lines.add(line.toString());
        return lines;
    }

    private void drawScaledText(DrawContext ctx, String text, float x, float y, float scale, int color) {
        if (Math.abs(scale - 1.0f) < 0.01f) {
            ctx.drawText(textRenderer, guiText(text), Math.round(x), Math.round(y), color, false);
            return;
        }
        ctx.getMatrices().pushMatrix();
        float pixelScale = (float) MinecraftClient.getInstance().getWindow().getScaleFactor();
        ctx.getMatrices().translate(Math.round(x * pixelScale) / pixelScale, Math.round(y * pixelScale) / pixelScale);
        ctx.getMatrices().scale(scale, scale);
        ctx.drawText(textRenderer, guiText(text), 0, 0, color, false);
        ctx.getMatrices().popMatrix();
    }

    private void drawCircle(DrawContext ctx, float cx, float cy, float r, int color) {
        int scale = Math.max(1, (int) MinecraftClient.getInstance().getWindow().getScaleFactor());
        int d = Math.max(1, Math.round(r * 2.0f * scale));
        int x = Math.round(cx * scale - d / 2.0f);
        int y = Math.round(cy * scale - d / 2.0f);
        ctx.getMatrices().pushMatrix();
        ctx.getMatrices().scale(1.0f / scale, 1.0f / scale);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, TEX_CIRCLE, x, y, 0f, 0f, d, d, 128, 128, 128, 128, color);
        ctx.getMatrices().popMatrix();
    }

    private void drawCircleGlow(DrawContext ctx, float cx, float cy, float r, int color) {
        int d = Math.max(2, Math.round(r * 2.8f));
        int x = Math.round(cx - d / 2.0f);
        int y = Math.round(cy - d / 2.0f);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, TEX_CIRCLE_GLOW, x, y, 0f, 0f, d, d, 128, 128, 128, 128, color);
    }

    private void drawGlowHorizontalLine(DrawContext ctx, int x1, int x2, int y, int color) {
        if (x2 <= x1) return;
        int mid = (x1 + x2) / 2;
        int span = Math.max(1, (x2 - x1) / 2);
        for (int x = x1; x < x2; x++) {
            double intensity = 1.0 - Math.min(1.0, Math.abs(x - mid) / (double) span);
            drawSeparator(ctx, x, y, 1, withAlpha(color, 0.65 * intensity));
        }
    }

    // --- Interaction & Events ---

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        updateGridGeometry();
        if (page.equals("Configs")) {
            int max = Math.max(0, AnticheatTestMod.CONFIG.listProfiles().size() - configsVisibleRows());
            if (max > 0) {
                configScroll = Math.max(0, Math.min(configScroll - (int)Math.signum(verticalAmount), max));
                return true;
            }
        }
        if (page.equals("Theme")) {
            int max = themesMaxScroll();
            if (max > 0) {
                themeScroll = Math.max(0, Math.min(themeScroll - (int) Math.signum(verticalAmount) * 39, max));
                return true;
            }
        }
        if (!page.equals("Settings") && !page.equals("Configs") && !page.equals("Theme")) {
            List<ModuleCatalog.Module> modules = filteredModules(page);
            int maxScroll = computeMaxScroll(modules);
            if (maxScroll > 0) {
                targetScroll = Math.max(0, Math.min(targetScroll - (float)Math.signum(verticalAmount) * 26, maxScroll));
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        // Clicks are ignored while the window is shrinking away.
        if (closingAtMs >= 0) return true;

        // Clicking anywhere else cancels a pending menu-key capture instead of acting on it.
        if (waitingForGuiBind) {
            waitingForGuiBind = false;
            return true;
        }

        double mx = click.x(), my = click.y();

        // Capture every standard GLFW mouse button while waiting for a module bind.
        if (waitingForBindModuleId != null) {
            if (click.button() >= 0 && click.button() <= GLFW.GLFW_MOUSE_BUTTON_LAST) {
                AnticheatTestMod.CONFIG.setModuleKeybind(waitingForBindModuleId, MOUSE_BIND_BASE + click.button());
                AnticheatTestMod.CONFIG.save();
                waitingForBindModuleId = null;
            }
            return true;
        }

        // 0. Draggable HUD: FPS counter first, then the module list
        if (VisualModules.hudMouseClicked(mx, my)) return true;

        // 0b. Config name field
        if (page.equals("Configs") && inside(mx, my, configsFieldX(), configsFieldY(), 150, 16)) {
            setFocused(profileNameField);
            return true;
        }

        // 1. Search Bar
        if (inside(mx, my, searchX, searchY, searchW, searchH)) {
            if (super.mouseClicked(click, doubled)) return true;
        }

        // 2. Sidebar Navigation Tabs
        int tabX = panelX + SIDEBAR_TAB_INSET;
        int tabW = sidebarW - SIDEBAR_TAB_INSET * 2;
        int startY = panelY + SIDEBAR_TAB_Y;
        int itemH = SIDEBAR_TAB_H;
        int itemGap = TAB_GAP;

        for (int i = 0; i < MODULE_CATEGORIES.length; i++) {
            int itemY = startY + i * (itemH + itemGap);
            if (click.button() == 0 && inside(mx, my, tabX, itemY, tabW, itemH)) {
                page = MODULE_CATEGORIES[i];
                targetScroll = 0;
                moduleScroll = 0;
                return true;
            }
        }

        int genHeaderY = panelY + GENERAL_HEADER_OFFSET;
        int genStartY = genHeaderY + 8;
        for (int i = 0; i < GENERAL_CATEGORIES.length; i++) {
            int itemY = genStartY + i * (itemH + itemGap);
            if (click.button() == 0 && inside(mx, my, tabX, itemY, tabW, itemH)) {
                page = GENERAL_CATEGORIES[i];
                return true;
            }
        }

        // 2b. Combat sub-tabs: only drawn on the Combat page, so only clickable there.
        if (page.equals("Combat") && click.button() == 0) {
            for (int i = 0; i < COMBAT_TABS.length; i++) {
                int[] box = combatTabBounds(i);
                if (inside(mx, my, box[0], box[1], box[2], box[3])) {
                    if (!combatTab.equals(COMBAT_TABS[i])) {
                        combatTab = COMBAT_TABS[i];
                        targetScroll = 0;
                        moduleScroll = 0;
                        cachedFilteredModules = null;
                    }
                    return true;
                }
            }
        }

        // 3. Scrollbar dragging check
        int scrollbarW = 3;
        int trackX = gridX + gridW - scrollbarW;
        int trackY = gridY + 2;
        int trackH = gridH - 4;
        if (click.button() == 0 && inside(mx, my, trackX - 3, trackY, scrollbarW + 6, trackH)) {
            isDraggingScrollbar = true;
            updateScrollbarDrag(my, trackY, trackH);
            return true;
        }

        // 4. Page Clicks
        if (page.equals("Settings") && click.button() == 0) {
            handleSettingsClick(mx, my);
            return true;
        }
        if (page.equals("Configs") && click.button() == 0) {
            handleConfigsClick(mx, my);
            return true;
        }
        if (page.equals("Theme") && click.button() == 0) {
            handleThemeClick(mx, my);
            return true;
        }

        // 5. Module Grid Clicks (within grid viewport)
        if (my >= gridY && my <= gridY + gridH && mx >= gridX && mx <= gridX + gridW - scrollbarW - 4) {
            handleModuleGridClick(mx, my, click.button());
            return true;
        }

        return super.mouseClicked(click, doubled);
    }

    private void updateScrollbarDrag(double mouseY, int trackY, int trackH) {
        int maxScroll = computeMaxScroll(filteredModules(page));
        if (maxScroll <= 0) return;

        double t = Math.max(0, Math.min(1, (mouseY - trackY) / (double)trackH));
        targetScroll = (float)(t * maxScroll);
        moduleScroll = targetScroll;
    }

    private void handleModuleGridClick(double mx, double my, int button) {
        List<ModuleCatalog.Module> modules = filteredModules(page);
        int gapV = CARD_GAP_V;
        int gapH = CARD_GAP_H;
        int scrollbarW = 3;
        int usableW = gridW - scrollbarW - 4;
        int cardW = (usableW - gapH) / 2;
        int col1X = gridX;
        int col2X = col1X + cardW + gapH;

        int col0Y = gridY - Math.round(moduleScroll);
        int col1Y = gridY - Math.round(moduleScroll);

        for (int i = 0; i < modules.size(); i++) {
            ModuleCatalog.Module module = modules.get(i);
            int col = i % 2;
            int x = (col == 0) ? col1X : col2X;
            int y = (col == 0) ? col0Y : col1Y;
            int cardH = getCardHeight(module);

            if (col == 0) col0Y += cardH + gapV;
            else col1Y += cardH + gapV;

            if (inside(mx, my, x, y, cardW, cardH) && my >= gridY && my <= gridY + gridH) {
                boolean isExpanded = expandedModuleIds.contains(module.id());

                float titleScale = 0.80f;
                String titleStr = fit(module.name(), (int)((cardW - 44) / titleScale));
                int titleW = Math.round(guiTextWidth(titleStr) * titleScale);
                int infoX = x + 6 + titleW + 3;
                boolean clickedInfo = inside(mx, my, infoX - 2, y + 3, 10, 9);

                // Right click on the card OR clicking the info icon -> toggle dropdown settings!
                if (button == 1 || clickedInfo) {
                    if (isExpanded) {
                        expandedModuleIds.remove(module.id());
                    } else {
                        expandedModuleIds.add(module.id());
                    }
                    return;
                }

                // Left click handlers (button == 0)
                if (button == 0) {
                    // 1. Main on/off switch on the top right
                    int swX = x + cardW - 24, swY = y + 7;
                    if (inside(mx, my, swX - 4, swY - 2, 26, 14)) {
                        boolean curr = AnticheatTestMod.CONFIG.moduleEnabled(module.id());
                        AnticheatTestMod.CONFIG.setModuleEnabled(module.id(), !curr);
                        AnticheatTestMod.CONFIG.save();
                        AttributeSwapModule.onModuleToggled(module.id(), !curr);
                        Notifications.moduleToggled(module.name(), !curr);
                        return;
                    }

                    // 2. Keybind keycap: uses the drawn keycap box so the hit area is exact
                    int[] keycap = keycapHits.get(module.id());
                    if (keycap != null && inside(mx, my, keycap[0] - 2, keycap[1] - 2, keycap[2] + 4, keycap[3] + 4)) {
                        waitingForBindModuleId = module.id();
                        return;
                    }

                    // 3. Clicking the body of a collapsed module opens its settings
                    if (!isExpanded) {
                        expandedModuleIds.add(module.id());
                        return;
                    }

                    // 4. Settings inside dropdown
                    if (isExpanded) {
                        int curY = settingsStartY(module, y);
                        for (List<ModuleCatalog.Setting> row : settingRows(module)) {
                            if (row.size() == 1 && row.get(0).isChoice()) {
                                ModuleCatalog.Setting choice = row.get(0);
                                if (inside(mx, my, x + SETTINGS_CONTENT_INSET, curY - 1,
                                        cardW - SETTINGS_CONTENT_INSET * 2, 12)) {
                                    int size = Math.max(1, choice.options().size());
                                    int current = (int) Math.round(AnticheatTestMod.CONFIG.getModuleSetting(module.id(), choice.key(), choice.initial()));
                                    AnticheatTestMod.CONFIG.setModuleSetting(module.id(), choice.key(), (current + 1) % size);
                                    AnticheatTestMod.CONFIG.save();
                                    return;
                                }
                                curY += 14;
                            } else if (row.size() == 1 && row.get(0).isBoolean()) {
                                ModuleCatalog.Setting setting = row.get(0);
                                int sswX = settingsSwitchX(x, cardW), sswY = curY;
                                if (inside(mx, my, sswX - 4, sswY - 2, 24, 14)
                                        || inside(mx, my, x + SETTINGS_CONTENT_INSET, curY,
                                        cardW - SETTINGS_CONTENT_INSET * 2, 13)) {
                                    boolean curVal = AnticheatTestMod.CONFIG.moduleBoolSetting(module.id(), setting.key(), setting.initial() > 0.5);
                                    AnticheatTestMod.CONFIG.setModuleBoolSetting(module.id(), setting.key(), !curVal);
                                    AnticheatTestMod.CONFIG.save();
                                    return;
                                }
                                curY += 14;
                            } else {
                                int count = row.size();
                                int cellW = (cardW - SETTINGS_SLIDER_INSET * 2 - (count - 1) * 5) / count;
                                int barY = curY + 9;
                                for (int k = 0; k < count; k++) {
                                    int barW = count == 1 ? cardW - SETTINGS_SLIDER_INSET * 2 : cellW;
                                    int barX = x + SETTINGS_SLIDER_INSET + k * (cellW + 5);
                                    if (inside(mx, my, barX - 4, barY - 5, barW + 8, 12)) {
                                        beginSliderDrag(module, row.get(k), mx, barX, barW);
                                        return;
                                    }
                                }
                                curY += 17;
                            }
                        }
                        if (!module.settings().isEmpty()) {
                            if (inside(mx, my, resetButtonX(x, cardW), curY + RESET_BUTTON_GAP,
                                    RESET_BUTTON_W, RESET_BUTTON_H)) {
                                for (ModuleCatalog.Setting s : module.settings()) {
                                    AnticheatTestMod.CONFIG.setModuleSetting(module.id(), s.key(), s.initial());
                                }
                                AnticheatTestMod.CONFIG.save();
                                return;
                            }
                        }
                    }
                }
                return;
            }
        }
    }

    private void beginSliderDrag(ModuleCatalog.Module module, ModuleCatalog.Setting setting, double mouseX, int barX, int barW) {
        draggingSliderModId = module.id();
        draggingSliderSettingKey = setting.key();
        draggingSliderMin = setting.min();
        draggingSliderMax = setting.max();
        draggingSliderBarX = barX;
        draggingSliderBarW = barW;
        draggingSliderIsInt = isIntegerUnit(setting.unit());

        double t = Math.max(0.0, Math.min(1.0, (mouseX - barX) / (double) barW));
        double val = draggingSliderMin + t * (draggingSliderMax - draggingSliderMin);
        if (draggingSliderIsInt) val = Math.round(val);
        AnticheatTestMod.CONFIG.setModuleSetting(module.id(), setting.key(), val);
    }

    @Override
    public boolean mouseDragged(Click click, double deltaX, double deltaY) {
        if (VisualModules.hudMouseDragged(click.x(), click.y())) return true;
        if (isDraggingScrollbar) {
            int trackY = gridY + 2;
            int trackH = gridH - 4;
            updateScrollbarDrag(click.y(), trackY, trackH);
            return true;
        }
        if (draggingSliderModId != null && draggingSliderSettingKey != null) {
            double t = Math.max(0.0, Math.min(1.0, (click.x() - draggingSliderBarX) / (double)draggingSliderBarW));
            double val = draggingSliderMin + t * (draggingSliderMax - draggingSliderMin);
            if (draggingSliderIsInt) {
                val = Math.round(val);
            } else {
                double step = (draggingSliderMax - draggingSliderMin <= 10) ? 0.1 : 1.0;
                val = Math.round(val / step) * step;
            }
            AnticheatTestMod.CONFIG.setModuleSetting(draggingSliderModId, draggingSliderSettingKey, val);
            return true;
        }
        return super.mouseDragged(click, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(Click click) {
        if (VisualModules.hudMouseReleased()) return true;
        if (draggingSliderModId != null) {
            draggingSliderModId = null;
            draggingSliderSettingKey = null;
            AnticheatTestMod.CONFIG.save();
        }
        isDraggingScrollbar = false;
        return super.mouseReleased(click);
    }

    @Override
    public boolean keyPressed(KeyInput input) {
        // Escape during the shrink-out skips the rest of the animation.
        if (closingAtMs >= 0) {
            finishClose();
            return true;
        }
        // Capturing the menu key: the next keyboard key becomes the new bind, Escape cancels.
        if (waitingForGuiBind) {
            if (input.key() > 0) {
                if (input.key() != GLFW.GLFW_KEY_ESCAPE) {
                    AnticheatTestMod.CONFIG.guiKey = input.key();
                    AnticheatTestMod.CONFIG.save();
                }
                waitingForGuiBind = false;
            }
            return true;
        }
        if (waitingForBindModuleId != null) {
            // Escape clears the existing bind; all other keys, including modifiers, bind normally.
            if (input.key() == GLFW.GLFW_KEY_ESCAPE) {
                AnticheatTestMod.CONFIG.setModuleKeybind(waitingForBindModuleId, 0);
                AnticheatTestMod.CONFIG.save();
                waitingForBindModuleId = null;
            } else if (input.key() > 0) {
                AnticheatTestMod.CONFIG.setModuleKeybind(waitingForBindModuleId, input.key());
                AnticheatTestMod.CONFIG.save();
                waitingForBindModuleId = null;
            }
            return true;
        }
        if (input.key() == GLFW.GLFW_KEY_K && (input.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0) {
            if (searchField != null) setFocused(searchField);
            return true;
        }
        return super.keyPressed(input);
    }

    private void handleSettingsClick(double mx, double my) {
        if (inside(mx, my, guiKeyRowHit[0], guiKeyRowHit[1], guiKeyRowHit[2], guiKeyRowHit[3])) {
            waitingForGuiBind = true;
            return;
        }
        int btnX = contentX + 10, btnY = panelY + 34 + 22 + 90;
        if (inside(mx, my, btnX, btnY, 90, 18)) {
            ModConfig c = AnticheatTestMod.CONFIG;
            c.aimAssist = c.triggerBot = c.playerEsp = false;
            c.targetHud = true;
            for (ModuleCatalog.Module m : ModuleCatalog.ALL) {
                c.setModuleEnabled(m.id(), m.id().equals("targetHud"));
                for (ModuleCatalog.Setting s : m.settings()) {
                    c.setModuleSetting(m.id(), s.key(), s.initial());
                }
            }
            c.save();
        }
    }

    private void handleConfigsClick(double mx, double my) {
        if (profileNameField != null && getFocused() == profileNameField) setFocused(null);

        int fieldY = configsFieldY();
        if (inside(mx, my, contentX + 166, fieldY, 50, 16)) {
            AnticheatTestMod.CONFIG.createProfile(profileNameField == null ? "" : profileNameField.getText());
            if (profileNameField != null) profileNameField.setText("");
            return;
        }
        if (inside(mx, my, contentX + 220, fieldY, 50, 16)) {
            AnticheatTestMod.CONFIG.save();
            Notifications.configSaved(AnticheatTestMod.CONFIG.activeProfile);
            return;
        }

        int top = configsListTop();
        int row = (int)((my - top) / CONFIGS_ROW_H);
        if (my < top || row < 0 || row >= configsVisibleRows()) return;

        List<String> profiles = AnticheatTestMod.CONFIG.listProfiles();
        int index = configScroll + row;
        if (index < 0 || index >= profiles.size()) return;

        String name = profiles.get(index);
        int rowY = top + row * CONFIGS_ROW_H;
        if (inside(mx, my, contentX + contentW - 24, rowY + 3, 12, 12)) {
            AnticheatTestMod.CONFIG.deleteProfile(name);
        } else if (inside(mx, my, contentX + 10, rowY, contentW - 20, 18)) {
            AnticheatTestMod.CONFIG.loadProfile(name);
        }
    }

    private void handleThemeClick(double mx, double my) {
        int startY = themesViewTop();
        int cols = 3;
        int gap = 6;
        int cardW = themeCardW();
        int cardH = 78;

        for (int i = 0; i < THEMES.size(); i++) {
            int cx = contentX + 10 + (i % cols) * (cardW + gap);
            int cy = startY + (i / cols) * (cardH + gap) - themeScroll;
            if (inside(mx, my, cx, cy, cardW, cardH)) {
                AnticheatTestMod.CONFIG.theme = THEMES.get(i).id;
                AnticheatTestMod.CONFIG.save();
                return;
            }
        }
    }

    // --- Helpers ---

    private String lastSearchQuery = "";
    private String lastCategory = "";
    private String lastCombatTab = "";
    private List<ModuleCatalog.Module> cachedFilteredModules = null;

    private List<ModuleCatalog.Module> filteredModules(String category) {
        String query = searchField == null ? "" : searchField.getText().trim().toLowerCase(Locale.ROOT);
        // The sub-tab narrows the Combat page; every other page and the "All" tab stay unfiltered.
        String group = category.equals("Combat") ? combatTab : COMBAT_ALL;
        if (cachedFilteredModules != null && category.equals(lastCategory)
                && query.equals(lastSearchQuery) && group.equals(lastCombatTab)) {
            return cachedFilteredModules;
        }
        lastCategory = category;
        lastSearchQuery = query;
        lastCombatTab = group;
        cachedFilteredModules = ModuleCatalog.ALL.stream()
                .filter(m -> query.isEmpty() ? m.category().equals(category) :
                        (m.name().toLowerCase(Locale.ROOT).contains(query) || m.detail().toLowerCase(Locale.ROOT).contains(query)))
                .filter(m -> group.equals(COMBAT_ALL)
                        || (m.category().equals("Combat") && group.equals(combatGroup(m))))
                .toList();
        return cachedFilteredModules;
    }

    private int countActiveModulesInCategory(String category) {
        int count = 0;
        for (ModuleCatalog.Module m : ModuleCatalog.ALL) {
            if (m.category().equals(category) && AnticheatTestMod.CONFIG.moduleEnabled(m.id())) {
                count++;
            }
        }
        return count;
    }

    private static boolean isIntegerUnit(String unit) {
        return unit.contains("%") || unit.contains("ticks") || unit.contains("HP") || unit.contains("CPS")
                || unit.isEmpty() || unit.equals("ms") || unit.equals("$");
    }

    private String formatValue(double val, String unit) {
        if (isIntegerUnit(unit)) {
            return Math.round(val) + unit;
        }
        return String.format(Locale.ROOT, "%.1f%s", val, unit);
    }

    private String keyName(int keyCode) {
        if (keyCode <= 0) return "None";
        if (isMouseBind(keyCode)) return mouseBindName(keyCode);
        return net.minecraft.client.util.InputUtil.fromKeyCode(new KeyInput(keyCode, 0, 0)).getLocalizedText().getString();
    }

    public static boolean isMouseBind(int keyCode) {
        return keyCode >= MOUSE_BIND_BASE;
    }

    public static String mouseBindName(int keyCode) {
        return switch (keyCode - MOUSE_BIND_BASE) {
            case GLFW.GLFW_MOUSE_BUTTON_LEFT -> "LMB";
            case GLFW.GLFW_MOUSE_BUTTON_RIGHT -> "RMB";
            case GLFW.GLFW_MOUSE_BUTTON_MIDDLE -> "MMB";
            default -> "MB" + (keyCode - MOUSE_BIND_BASE + 1);
        };
    }

    private String fit(String text, int maxWidth) {
        return textRenderer.getTextHandler().trimToWidth(text, Math.max(0, maxWidth), GUI_STYLE);
    }

    private static Text guiText(String value) {
        return Text.literal(value).setStyle(GUI_STYLE);
    }

    private int guiTextWidth(String value) {
        return textRenderer.getWidth(guiText(value));
    }

    private TextRenderer createInputTextRenderer() {
        TextRenderer.GlyphsProvider original = ((TextRendererAccessor) textRenderer).mccheat$glyphs();
        // The widget uses plain strings for cursor positions and selections as well as drawing.
        // Give all those paths the same font metrics without replacing Minecraft's global font.
        return new TextRenderer(new TextRenderer.GlyphsProvider() {
            @Override
            public GlyphProvider getGlyphs(StyleSpriteSource source) {
                return original.getGlyphs(source instanceof StyleSpriteSource.Font ? INPUT_FONT : source);
            }

            @Override
            public EffectGlyph getRectangleGlyph() {
                return original.getRectangleGlyph();
            }
        });
    }

    private static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    @Override
    public void close() {
        persistUiState();
        AnticheatTestMod.CONFIG.save();
        // Play the shrink-out first; render() releases the screen when it finishes.
        if (closingAtMs < 0) {
            closingAtMs = System.currentTimeMillis();
            return;
        }
        finishClose();
    }

    /** Ends the screen after (or instead of) the close animation. */
    private void finishClose() {
        closingAtMs = -1;
        super.close();
    }

    @Override
    public void removed() {
        persistUiState();
        AnticheatTestMod.CONFIG.save();
        super.removed();
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
