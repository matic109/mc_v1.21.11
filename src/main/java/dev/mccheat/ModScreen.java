package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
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
    /** Donut tab mark, traced from the brand artwork and reduced to the 32x32 icon grid. */
    private static final Identifier ICON_DONUT = Identifier.of("mccheat", "textures/gui/icon_donut.png");

    private static final Identifier ICON_SEARCH = Identifier.of("mccheat", "textures/gui/icon_search.png");
    private static final Identifier ICON_INFO = Identifier.of("mccheat", "textures/gui/icon_info.png");
    private static final Identifier ICON_RISK = Identifier.of("mccheat", "textures/gui/icon_risk.png");
    private static final Identifier ICON_BADAC = Identifier.of("mccheat", "textures/gui/icon_badac.png");
    private static final Identifier ICON_COMMAND = Identifier.of("mccheat", "textures/gui/icon_command.png");
    private static final Identifier ICON_KEYCAP = Identifier.of("mccheat", "textures/gui/icon_keycap.png");
    private static final Identifier TEX_CIRCLE = Identifier.of("mccheat", "textures/gui/circle.png");
    private static final Identifier TEX_CIRCLE_GLOW = Identifier.of("mccheat", "textures/gui/circle_glow.png");
    private static final Identifier TEX_ROUNDED_BOX = Identifier.of("mccheat", "textures/gui/rounded_box.png");
    private static final Identifier TEX_ROUNDED_OUTLINE = Identifier.of("mccheat", "textures/gui/rounded_outline_thin.png");
    private static final Identifier TEX_CARD_GLOW = Identifier.of("mccheat", "textures/gui/card_glow.png");
    private static final Identifier TEX_SWITCH_OFF = Identifier.of("mccheat", "textures/gui/switch_off.png");
    /** Stored keybind code for mouse buttons; keyboard binds are stored as plain key codes. */
    public static final int MOUSE_BIND_BASE = 1000;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int MUTED = 0xFF8E8A9C;
    private static final int DARK_MUTED = 0xFF6C6779;
    /** Neutral translucent layers keep the menu calm instead of tinting every surface. */
    private static final int TRACK = 0x1FFFFFFF;
    private static final int CHIP_BG = 0x12FFFFFF;
    private static final int CHIP_BORDER = 0x24FFFFFF;
    private static final int HAIRLINE = 0x1FFFFFFF;
    /** Offset of the GENERAL header; leaves room for the fourth MODULES tab. */
    /** Five module tabs now sit above GENERAL, so the divider moved down one row. */
    private static final int GENERAL_HEADER_OFFSET = 142;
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
    private static final int CARD_GAP_V = 6;
    private static final int CARD_GAP_H = 7;
    private static final int TAB_GAP = 4;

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
    ) {}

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
            0xFFFF7A33, 0x24FF7A33,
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

        sidebarW = 96;
        gapBetweenPanels = 6; // Black space separating sidebar from main content panel!

        contentX = panelX + sidebarW + gapBetweenPanels;
        contentY = panelY;
        contentW = panelW - sidebarW - gapBetweenPanels;
        contentH = panelH;

        gridX = contentX + 6;
        gridW = contentW - 12;
        updateGridGeometry();

        searchW = 98;
        searchH = 15;
        searchX = contentX + contentW - searchW - 8;
        searchY = panelY + 5;

        int textStartX = searchX + 18;
        int textW = searchW - 50;
        searchField = new TextFieldWidget(textRenderer, textStartX, searchY + 3,
                textW, 10, Text.literal(""));
        searchField.setCentered(false);
        searchField.setTextShadow(false);
        searchField.setPlaceholder(Text.literal(""));
        searchField.setDrawsBackground(false);
        searchField.setEditableColor(WHITE);
        searchField.setMaxLength(32);
        searchField.setChangedListener(text -> {
            moduleScroll = 0;
            targetScroll = 0;
            cachedFilteredModules = null;
        });
        addDrawableChild(searchField);

        profileNameField = new TextFieldWidget(textRenderer, configsFieldX() + 5, configsFieldY() + 3, 140, 10, Text.literal(""));
        profileNameField.setCentered(false);
        profileNameField.setTextShadow(false);
        profileNameField.setPlaceholder(Text.literal("New config name"));
        profileNameField.setDrawsBackground(false);
        profileNameField.setEditableColor(WHITE);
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

        // Whole window scales up from 90% and slides down into place; closing reverses it.
        pushAnimationTransform(ctx);

        // --- 0. Window plate: one soft accent halo behind a near-black rounded shell ---
        drawGlowCard(ctx, panelX - 3, panelY - 3, panelW + 6, panelH + 6, 12, 6, theme.glow);
        fillRoundRect(ctx, panelX - 3, panelY - 3, panelW + 6, panelH + 6, 12, 0xFF030207);
        drawRoundedOutline(ctx, panelX - 3, panelY - 3, panelW + 6, panelH + 6, 12, theme.panelBorder);

        // --- 1. SIDEBAR PANEL ---
        fillRoundRectGradient(ctx, panelX, panelY, sidebarW, panelH, 10, theme.sidebarTop, theme.sidebarBot);
        drawRoundedOutline(ctx, panelX, panelY, sidebarW, panelH, 10, theme.panelBorder);

        // --- 2. MAIN CONTENT PANEL ---
        fillRoundRectGradient(ctx, contentX, contentY, contentW, contentH, 10, theme.panelTop, theme.panelBot);
        drawRoundedOutline(ctx, contentX, contentY, contentW, contentH, 10, theme.panelBorder);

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

        // Brand mark: drawn as vectors so the emblem stays crisp at any GUI scale
        int logoX = panelX + 8, logoY = panelY + 7;
        fillRoundRectGradient(ctx, logoX, logoY, 15, 15, 5, lighten(accent, 0.30), accent);
        drawRoundedOutline(ctx, logoX, logoY, 15, 15, 5, withAlpha(WHITE, 0.20));
        int markW = Math.round(textRenderer.getWidth("M") * 1.05f);
        drawScaledText(ctx, "M", logoX + 7.5f - markW / 2.0f, logoY + 3.5f, 1.05f, WHITE);
        drawScaledText(ctx, "Matictf", logoX + 19, logoY + 2.5f, 0.80f, WHITE);
        drawScaledText(ctx, "v1.0.0", logoX + 19, logoY + 9.5f, 0.68f, 0xFF6E6880);

        // Black space / subtle divider below brand
        ctx.fill(panelX + 9, panelY + 26, panelX + sidebarW - 9, panelY + 27, HAIRLINE);

        // MODULES Category Section
        drawScaledText(ctx, "MODULES", panelX + 9, panelY + 32, 0.75f, DARK_MUTED);

        int tabX = panelX + 5;
        int tabW = sidebarW - 10;
        int startY = panelY + 42;
        int itemH = 15;
        int itemGap = TAB_GAP;

        for (int i = 0; i < MODULE_CATEGORIES.length; i++) {
            String cat = MODULE_CATEGORIES[i];
            int itemY = startY + i * (itemH + itemGap);
            boolean active = page.equals(cat);
            boolean hovered = inside(mouseX, mouseY, tabX, itemY, tabW, itemH);

            if (active) {
                // Soft dark pill with fully rounded ends marks the active tab; no outline
                fillRoundRect(ctx, tabX, itemY, tabW, itemH, itemH / 2.0, theme.activePill);
                fillRoundRect(ctx, tabX + 3, itemY + 3, 2, itemH - 6, 1, accent);
            } else if (hovered) {
                fillRoundRect(ctx, tabX, itemY, tabW, itemH, itemH / 2.0, 0x14FFFFFF);
            }

            int iconColor = active ? accent : (hovered ? 0xFFFFFFFF : MUTED);
            int textColor = active ? accent : (hovered ? 0xFFFFFFFF : MUTED);

            if (DONUT.equals(cat)) {
                drawIcon(ctx, ICON_DONUT, tabX + 8, itemY + 2, 11, 11, iconColor);
            } else {
                Identifier icon = switch (cat) {
                    case "Visuals" -> ICON_VISUALS;
                    case "Misc" -> ICON_MISC;
                    case BAD_AC -> ICON_BADAC;
                    default -> ICON_COMBAT;
                };
                drawIcon(ctx, icon, tabX + 8, itemY + 2, 11, 11, iconColor);
            }
            // Vertically centred: pill is 15px tall, scaled text is ~7.2px
            drawScaledText(ctx, cat, tabX + 24, itemY + 3.9f, 0.80f, textColor);

            if (cat.equals("Visuals") || cat.equals("Combat") || cat.equals(BAD_AC) || DONUT.equals(cat)) {
                int count = countActiveModulesInCategory(cat);
                if (count > 0) {
                    int bx = tabX + tabW - 13, by = itemY + 3;
                    fillRoundRect(ctx, bx, by, 9, 8, 3, CHIP_BG);
                    drawScaledText(ctx, String.valueOf(count), bx + 2.5f, by + 0.8f, 0.72f, 0xFFB6B0C4);
                }
            }
        }

        // Distinct black space & divider between MODULES and GENERAL
        int genHeaderY = panelY + GENERAL_HEADER_OFFSET;
        ctx.fill(panelX + 9, genHeaderY - 5, panelX + sidebarW - 9, genHeaderY - 4, HAIRLINE);
        drawScaledText(ctx, "GENERAL", panelX + 9, genHeaderY, 0.78f, DARK_MUTED);

        int genStartY = genHeaderY + 8;
        for (int i = 0; i < GENERAL_CATEGORIES.length; i++) {
            String cat = GENERAL_CATEGORIES[i];
            int itemY = genStartY + i * (itemH + itemGap);
            boolean active = page.equals(cat);
            boolean hovered = inside(mouseX, mouseY, tabX, itemY, tabW, itemH);

            if (active) {
                // Soft dark pill with fully rounded ends marks the active tab; no outline
                fillRoundRect(ctx, tabX, itemY, tabW, itemH, itemH / 2.0, theme.activePill);
                fillRoundRect(ctx, tabX + 3, itemY + 3, 2, itemH - 6, 1, accent);
            } else if (hovered) {
                fillRoundRect(ctx, tabX, itemY, tabW, itemH, itemH / 2.0, 0x14FFFFFF);
            }

            int iconColor = active ? accent : (hovered ? 0xFFFFFFFF : MUTED);
            int textColor = active ? accent : (hovered ? 0xFFFFFFFF : MUTED);

            Identifier icon = switch (i) {
                case 1 -> ICON_CONFIGS;
                case 2 -> ICON_THEME;
                default -> ICON_SETTINGS;
            };

            drawIcon(ctx, icon, tabX + 8, itemY + 2, 11, 11, iconColor);
            // Vertically centred: pill is 15px tall, scaled text is ~7.2px
            drawScaledText(ctx, cat, tabX + 24, itemY + 3.9f, 0.80f, textColor);
        }

        // User Profile Card at bottom (floating separately with black space)
        drawProfileCard(ctx, theme);
    }

    private void drawProfileCard(DrawContext ctx, ThemeDef theme) {
        int cardX = panelX + 5, cardY = panelY + panelH - 23;
        int cardW = sidebarW - 10, cardH = 19;

        fillRoundRect(ctx, cardX, cardY, cardW, cardH, 6, theme.cardBg);
        drawRoundedOutline(ctx, cardX, cardY, cardW, cardH, 6, theme.cardBorder);

        MinecraftClient client = MinecraftClient.getInstance();
        String name = client.player != null ? client.player.getName().getString() : "You";

        int avSize = 13;
        int avX = cardX + 3, avY = cardY + (cardH - avSize) / 2;
        if (client.player != null) {
            Identifier skin = skinTexture(client.player);
            ctx.drawTexture(RenderPipelines.GUI_TEXTURED, skin, avX, avY, 8.0F, 8.0F, avSize, avSize, 8, 8, 64, 64);
            ctx.drawTexture(RenderPipelines.GUI_TEXTURED, skin, avX, avY, 40.0F, 8.0F, avSize, avSize, 8, 8, 64, 64);
        } else {
            fillRoundRect(ctx, avX, avY, avSize, avSize, 3, 0xFFE6B496);
        }

        drawScaledText(ctx, fit(name, (int)((cardW - avSize - 20) / 0.80f)), avX + avSize + 4, cardY + 2.5f, 0.80f, WHITE);
        drawScaledText(ctx, "Lifetime", avX + avSize + 4, cardY + 9.5f, 0.80f, 0xFF7A7488);

        // Smooth online indicator green dot with soft glow on the right
        int dotX = cardX + cardW - 7, dotY = cardY + cardH / 2;
        drawCircleGlow(ctx, dotX, dotY, 4.5f, 0x8822C55E);
        drawCircle(ctx, dotX, dotY, 2.5f, 0xFF22C55E);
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

        // Greeting: "Hello, You"
        float headScale = 0.80f;
        String helloStr = "Hello, ";
        int helloW = Math.round(textRenderer.getWidth(helloStr) * headScale);
        drawScaledText(ctx, helloStr, contentX + 10, panelY + 8f, headScale, 0xFF8B919D);
        drawScaledText(ctx, name, contentX + 10 + helloW, panelY + 8f, headScale, WHITE);

        // Digital Real-time Clock in Center
        String clock = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
        int clockW = Math.round(textRenderer.getWidth(clock) * headScale);
        int clockX = contentX + (contentW - clockW) / 2;
        drawScaledText(ctx, clock, clockX, panelY + 8f, headScale, accent);

        // Search bar
        fillRoundRect(ctx, searchX, searchY, searchW, searchH, 7, theme.cardBg);
        drawRoundedOutline(ctx, searchX, searchY, searchW, searchH, 7, theme.cardBorder);

        drawIcon(ctx, ICON_SEARCH, searchX + 6, searchY + 3, 9, 9, 0xFF7E788C);

        if (searchField.getText().isEmpty() && !searchField.isFocused()) {
            drawScaledText(ctx, "Search...", searchX + 19, searchY + 3.5f, 0.80f, 0xFF6B6679);
        }
        drawHintKeycap(ctx, searchX + searchW - 6, searchY + 3, "Ctrl K");

        // Soft header hairline
        drawGlowHorizontalLine(ctx, contentX + 4, contentX + contentW - 4, panelY + 22, accent);
    }

    /**
     * Combat-only sub-tab strip. A rounded track holds one rounded pill per use-group, and every
     * colour comes from the active {@link ThemeDef} so the bar matches all themes.
     */
    private void drawCombatTabs(DrawContext ctx, int mouseX, int mouseY, ThemeDef theme) {
        int accent = theme.accent;
        int stripX = gridX;
        int stripY = panelY + COMBAT_TABS_Y;

        fillRoundRect(ctx, stripX, stripY, gridW, COMBAT_TABS_H, 8, theme.cardBg);
        drawRoundedOutline(ctx, stripX, stripY, gridW, COMBAT_TABS_H, 8, theme.cardBorder);

        float scale = 0.80f;
        for (int i = 0; i < COMBAT_TABS.length; i++) {
            String tab = COMBAT_TABS[i];
            int[] box = combatTabBounds(i);
            int x = box[0], y = box[1], w = box[2], h = box[3];
            boolean active = combatTab.equals(tab);
            boolean hovered = inside(mouseX, mouseY, x, y, w, h);

            if (active) {
                // Soft dark pill with fully rounded ends marks the active sub-tab; no outline
                fillRoundRect(ctx, x, y, w, h, h / 2.0, theme.activePill);
            } else if (hovered) {
                fillRoundRect(ctx, x, y, w, h, h / 2.0, 0x16FFFFFF);
            }

            String label = fit(tab, (int)(w / scale));
            int textW = Math.round(textRenderer.getWidth(label) * scale);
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
        int textW = Math.round(textRenderer.getWidth(label) * scale);
        int w = textW + 5, h = 9;
        int x = right - w;
        fillRoundRect(ctx, x, y, w, h, 3, CHIP_BG);
        drawRoundedOutline(ctx, x, y, w, h, 3, CHIP_BORDER);
        drawScaledText(ctx, label, x + 2.5f, y + 2f, scale, 0xFFA6A0B6);
    }

    // --- Dynamic Card Heights for Inline Dropdown Settings ---

    private int getCardHeight(ModuleCatalog.Module module) {
        if (!expandedModuleIds.contains(module.id())) {
            return 26; // Compact collapsed height
        }
        int h = 32;
        if (module.id().equals("chams")) {
            h += CHAMS_PREVIEW_H + 6;
        }
        for (List<ModuleCatalog.Setting> row : settingRows(module)) {
            h += (row.size() == 1 && (row.get(0).isBoolean() || row.get(0).isChoice())) ? 14 : 17;
        }
        if (!module.settings().isEmpty()) {
            h += 13;
        }
        return h + 4;
    }

    /** First y of the settings rows inside an expanded card; the chams preview sits above them. */
    private int settingsStartY(ModuleCatalog.Module module, int cardY) {
        return cardY + 31 + (module.id().equals("chams") ? CHAMS_PREVIEW_H + 6 : 0);
    }

    private static List<List<ModuleCatalog.Setting>> settingRows(ModuleCatalog.Module module) {
        List<List<ModuleCatalog.Setting>> rows = new ArrayList<>();
        Map<Integer, List<ModuleCatalog.Setting>> grouped = new HashMap<>();
        for (ModuleCatalog.Setting setting : module.settings()) {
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

            // Card surface: flat dark plate, accent only where it carries meaning
            if (isExpanded) {
                fillRoundRectGradient(ctx, x, y, cardW, cardH, 8, theme.cardBg, theme.panelBot);
                drawGlowCard(ctx, x, y, cardW, cardH, 8, 3, withAlpha(accent, 0.16));
                drawRoundedOutline(ctx, x, y, cardW, cardH, 8, withAlpha(accent, 0.60));
            } else if (cardHovered) {
                fillRoundRect(ctx, x, y, cardW, cardH, 8, lerpColor(theme.cardBg, accent, 0.07));
                drawGlowCard(ctx, x, y, cardW, cardH, 8, 2, withAlpha(accent, 0.16));
                drawRoundedOutline(ctx, x, y, cardW, cardH, 8, withAlpha(accent, 0.55));
            } else {
                fillRoundRect(ctx, x, y, cardW, cardH, 8, theme.cardBg);
                drawRoundedOutline(ctx, x, y, cardW, cardH, 8, theme.cardBorder);
            }

            // Module Title (scaled down to 0.80f so text is compact and switch stands out)
            float titleScale = 0.80f;
            String titleStr = fit(module.name(), (int)((cardW - 44) / titleScale));
            int titleW = Math.round(textRenderer.getWidth(titleStr) * titleScale);
            drawScaledText(ctx, titleStr, x + 6, y + 4.5f, titleScale, WHITE);

            // Info icon: hovering only the icon (never the card) explains what the module does
            int infoX = x + 6 + titleW + 3;
            boolean infoHovered = inside(mouseX, mouseY, infoX - 1, y + 3, 9, 9);
            drawIcon(ctx, ICON_INFO, infoX, y + 4, 7, 7, infoHovered ? accent : 0xFF9A94AA);
            if (infoHovered) {
                tooltipModule = module;
                tooltipX = infoX;
                tooltipY = y + 12;
            }

            // Red risk diamond
            if (module.risky()) {
                drawIcon(ctx, ICON_RISK, infoX + 9, y + 4, 6, 6, 0xFFEF4444);
            }

            // Clean On/Off Switch on top right (prominently visible)
            int swX = x + cardW - 24, swY = y + 8;
            drawSmallSwitch(ctx, swX, swY, enabled, accent);

            if (!isExpanded) {
                // Collapsed: Keybind row (scaled to 0.80f to match module names and settings)
                float kbScale = 0.80f;
                drawScaledText(ctx, "KeyBind: ", x + 6, y + 15.5f, kbScale, 0xFF7A7488);
                int kbW = Math.round(textRenderer.getWidth("KeyBind: ") * kbScale);
                int chipX = x + 6 + kbW;
                int chipY = y + 14;
                boolean listening = waitingForBindModuleId != null && waitingForBindModuleId.equals(module.id());
                int keyCode = AnticheatTestMod.CONFIG.moduleKeybind(module.id());
                String keyName = keyCode > 0 ? keyName(keyCode) : null;
                int[] keycap = drawKeycap(ctx, chipX, chipY, keyName, listening, accent);
                keycapHits.put(module.id(), keycap);
            } else {
                // Expanded: Keybind row
                float kbScale = 0.80f;
                drawScaledText(ctx, "KeyBind: ", x + 7, y + 18.5f, kbScale, 0xFF7A7488);
                int kbW = Math.round(textRenderer.getWidth("KeyBind: ") * kbScale);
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
                    drawChamsPreview(ctx, x + 6, y + 31, cardW - 12, CHAMS_PREVIEW_H, mouseX, mouseY);
                }

                // Settings block: inset plate so the settings read as their own clean section
                float settingScale = 0.80f;
                int rowsY = settingsStartY(module, y);
                boolean hasSettingsPanel = !module.settings().isEmpty() || module.id().equals("chams");
                if (hasSettingsPanel) {
                    fillRoundRect(ctx, x + 5, rowsY - 1, cardW - 10, y + cardH - 5 - (rowsY - 1), 5, 0x0CFFFFFF);
                }
                int curY = rowsY;
                for (List<ModuleCatalog.Setting> row : settingRows(module)) {
                    if (row.size() == 1 && row.get(0).isChoice()) {
                        ModuleCatalog.Setting setting = row.get(0);
                        double raw = AnticheatTestMod.CONFIG.getModuleSetting(module.id(), setting.key(), setting.initial());
                        String cycle = "< " + setting.optionName(raw) + " >";
                        int cycleW = Math.round(textRenderer.getWidth(cycle) * settingScale);
                        int cycChipW = cycleW + 10;
                        int cycChipX = x + cardW - 9 - cycChipW;
                        String label = fit(setting.label(), Math.max(10, (int) ((cycChipX - x - 16) / settingScale)));
                        drawScaledText(ctx, label, x + 9, curY + 2.0f, settingScale, 0xFFB6AFC2);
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
                        drawScaledText(ctx, sLabel, x + 9, curY + 2.0f, settingScale, 0xFFB6AFC2);
                        int sswX = x + cardW - 23, sswY = curY;
                        drawSmallSwitch(ctx, sswX, sswY, val, accent);
                        curY += 14;
                    } else {
                        int count = row.size();
                        int cellW = (cardW - 14 - (count - 1) * 5) / count;
                        for (int k = 0; k < count; k++) {
                            ModuleCatalog.Setting setting = row.get(k);
                            double val = AnticheatTestMod.CONFIG.getModuleSetting(module.id(), setting.key(), setting.initial());
                            String valStr = formatValue(val, setting.unit());
                            int barX = x + 7 + k * (cellW + 5);
                            int barY = curY + 9;
                            int barW = count == 1 ? cardW - 14 : cellW;

                            if (count == 1) {
                                // Label left, live value right in the accent colour
                                String label = fit(setting.label(), Math.max(10, (int) ((barW - 34) / settingScale)));
                                drawScaledText(ctx, label, barX, curY + 1.0f, settingScale, 0xFFA69EB3);
                                int valW = Math.round(textRenderer.getWidth(valStr) * settingScale);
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
                    // Reset chip tucked into the corner of the settings plate
                    boolean resetHovered = inside(mouseX, mouseY, x + cardW - 38, curY - 1, 34, 13);
                    fillRoundRect(ctx, x + cardW - 38, curY - 1, 34, 12, 4, resetHovered ? 0x22FFFFFF : 0x10FFFFFF);
                    drawRoundedOutline(ctx, x + cardW - 38, curY - 1, 34, 12, 4, resetHovered ? withAlpha(accent, 0.55) : 0x1EFFFFFF);
                    int rW = Math.round(textRenderer.getWidth("Reset") * settingScale);
                    drawScaledText(ctx, "Reset", x + cardW - 38 + (34 - rW) / 2.0f, curY + 1.5f, settingScale, resetHovered ? WHITE : 0xFFA69EB3);
                    curY += 13;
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
            int thumbColor = isDraggingScrollbar ? accent : (thumbHovered ? withAlpha(accent, 0.75) : withAlpha(accent, 0.45));
            fillRoundRect(ctx, trackX, thumbY, scrollbarW, thumbH, 2, thumbColor);
        }
    }

    private String settingRowText(ModuleCatalog.Setting setting, String valueStr, int cellW) {
        String full = setting.label() + ": " + valueStr;
        if (textRenderer.getWidth(Text.literal(full)) <= cellW) return full;
        String shortText = setting.label().split(" ")[0] + " " + valueStr;
        if (textRenderer.getWidth(Text.literal(shortText)) <= cellW) return shortText;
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
        int textW = Math.round(textRenderer.getWidth(text) * kScale);
        int chipW = Math.max(13, textW + 7);
        int chipH = 10;

        fillRoundRect(ctx, x, y, chipW, chipH, 4, listening ? currentTheme().activePill : 0x14FFFFFF);
        drawRoundedOutline(ctx, x, y, chipW, chipH, 4,
                listening ? accentColor : (hasLabel ? 0x26FFFFFF : 0x1CFFFFFF));

        if (hasLabel || listening) {
            drawScaledText(ctx, text, x + (chipW - textW) / 2.0f, y + 2.0f, kScale, listening ? accentColor : WHITE);
        } else {
            drawIcon(ctx, ICON_KEYCAP, x + (chipW - 6) / 2, y + 3, 6, 5, 0xFF6E6879);
        }
        return new int[]{x, y, chipW, chipH};
    }

    private static Identifier switchTexture(boolean on, ThemeDef theme) {
        if (!on) return TEX_SWITCH_OFF;
        String suffix = (theme != null && theme.texSuffix() != null) ? theme.texSuffix() : "violet";
        return Identifier.of("mccheat", "textures/gui/switch_on_" + suffix + ".png");
    }

    private void drawCleanSwitch(DrawContext ctx, int x, int y, boolean enabled, int accentColor) {
        Identifier tex = switchTexture(enabled, currentTheme());
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, x, y, 0f, 0f, 22, 12, 130, 70, 130, 70);
    }

    private void drawSmallSwitch(DrawContext ctx, int x, int y, boolean enabled, int accentColor) {
        Identifier tex = switchTexture(enabled, currentTheme());
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, x - 1, y, 0f, 0f, 20, 11, 130, 70, 130, 70);
    }

    private void drawToggle(DrawContext ctx, int x, int y, int w, int h, boolean on, int accent) {
        Identifier tex = switchTexture(on, currentTheme());
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, x, y, 0f, 0f, w, h, 130, 70, 130, 70);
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
        int chipW = Math.max(13, Math.round(textRenderer.getWidth(shownLabel) * 0.78f) + 7);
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
        int bTextW = Math.round(textRenderer.getWidth("Reset Defaults") * bScale);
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
        int textW = Math.round(textRenderer.getWidth(label) * 0.80f);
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
                float labelWidth = textRenderer.getWidth(label) * labelScale;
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

            int nameW = Math.round(textRenderer.getWidth(t.name) * 0.80f);
            drawScaledText(ctx, t.name, cx + (cardW - nameW) / 2f, cy + 32f, 0.80f, WHITE);
            int subW = Math.round(textRenderer.getWidth(t.subtitle) * 0.68f);
            drawScaledText(ctx, t.subtitle, cx + (cardW - subW) / 2f, cy + 42f, 0.68f, MUTED);

            int pillW = 50, pillH = 13;
            int pillX = cx + (cardW - pillW) / 2, pillY = cy + 56;
            fillRoundRect(ctx, pillX, pillY, pillW, pillH, 6, selected ? t.activePill : CHIP_BG);
            drawRoundedOutline(ctx, pillX, pillY, pillW, pillH, 6, selected ? t.accent : CHIP_BORDER);

            String label = selected ? "ACTIVE" : "SELECT";
            int labelW = Math.round(textRenderer.getWidth(label) * 0.75f);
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
        int valW = Math.round(textRenderer.getWidth(val) * scale);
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
        if (w <= 2 || h <= 2 || radius < 1.0) {
            ctx.fill(x, y, x + w, y + 1, color);
            ctx.fill(x, y + h - 1, x + w, y + h, color);
            ctx.fill(x, y + 1, x + 1, y + h - 1, color);
            ctx.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
            return;
        }
        int c = Math.max(1, Math.min((int) Math.round(radius), Math.min(w / 2, h / 2)));
        int srcC = 40;
        int srcW = 256, srcH = 256;
        int midW = w - 2 * c;
        int midH = h - 2 * c;

        // 4 smooth corners sampled from rounded_outline_thin.png with linear filtering
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, TEX_ROUNDED_OUTLINE, x, y, 0f, 0f, c, c, srcC, srcC, srcW, srcH, color);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, TEX_ROUNDED_OUTLINE, x + w - c, y, srcW - srcC, 0f, c, c, srcC, srcC, srcW, srcH, color);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, TEX_ROUNDED_OUTLINE, x, y + h - c, 0f, srcH - srcC, c, c, srcC, srcC, srcW, srcH, color);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, TEX_ROUNDED_OUTLINE, x + w - c, y + h - c, srcW - srcC, srcH - srcC, c, c, srcC, srcC, srcW, srcH, color);

        // 4 straight 1px edges
        if (midW > 0) {
            ctx.fill(x + c, y, x + w - c, y + 1, color);
            ctx.fill(x + c, y + h - 1, x + w - c, y + h, color);
        }
        if (midH > 0) {
            ctx.fill(x, y + c, x + 1, y + h - c, color);
            ctx.fill(x + w - 1, y + c, x + w, y + h - c, color);
        }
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

    private void drawIcon(DrawContext ctx, Identifier tex, int x, int y, int w, int h, int color) {
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, x, y, 0f, 0f, w, h, 32, 32, 32, 32, color);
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
        int textW = Math.round(textRenderer.getWidth(tooltipModule.name()) * 0.80f);
        for (String line : lines) textW = Math.max(textW, Math.round(textRenderer.getWidth(line) * bodyScale));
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
            if (line.length() > 0 && textRenderer.getWidth(candidate) > maxWidth) {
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
            ctx.drawText(textRenderer, Text.literal(text), Math.round(x), Math.round(y), color, false);
            return;
        }
        ctx.getMatrices().pushMatrix();
        ctx.getMatrices().translate(Math.round(x), Math.round(y));
        ctx.getMatrices().scale(scale, scale);
        ctx.drawText(textRenderer, Text.literal(text), 0, 0, color, false);
        ctx.getMatrices().popMatrix();
    }

    private void drawCircle(DrawContext ctx, float cx, float cy, float r, int color) {
        int d = Math.max(1, Math.round(r * 2.0f));
        int x = Math.round(cx - r);
        int y = Math.round(cy - r);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, TEX_CIRCLE, x, y, 0f, 0f, d, d, 128, 128, 128, 128, color);
    }

    private void drawCircleGlow(DrawContext ctx, float cx, float cy, float r, int color) {
        int d = Math.max(2, Math.round(r * 2.8f));
        int x = Math.round(cx - d / 2.0f);
        int y = Math.round(cy - d / 2.0f);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, TEX_CIRCLE_GLOW, x, y, 0f, 0f, d, d, 128, 128, 128, 128, color);
    }

    private void drawGlowHorizontalLine(DrawContext ctx, int x1, int x2, int y, int color) {
        if (x2 <= x1) return;
        ctx.fill(x1, y, x2, y + 1, (color & 0x00FFFFFF) | 0x1F000000);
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
        int tabX = panelX + 5;
        int tabW = sidebarW - 10;
        int startY = panelY + 42;
        int itemH = 15;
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
                int titleW = Math.round(textRenderer.getWidth(titleStr) * titleScale);
                int infoX = x + 6 + titleW + 3;
                boolean clickedInfo = inside(mx, my, infoX - 3, y + 2, 13, 13);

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
                                if (inside(mx, my, x + 7, curY - 1, cardW - 14, 12)) {
                                    int size = Math.max(1, choice.options().size());
                                    int current = (int) Math.round(AnticheatTestMod.CONFIG.getModuleSetting(module.id(), choice.key(), choice.initial()));
                                    AnticheatTestMod.CONFIG.setModuleSetting(module.id(), choice.key(), (current + 1) % size);
                                    AnticheatTestMod.CONFIG.save();
                                    return;
                                }
                                curY += 14;
                            } else if (row.size() == 1 && row.get(0).isBoolean()) {
                                ModuleCatalog.Setting setting = row.get(0);
                                int sswX = x + cardW - 23, sswY = curY;
                                if (inside(mx, my, sswX - 4, sswY - 2, 24, 14) || inside(mx, my, x + 7, curY, cardW - 32, 13)) {
                                    boolean curVal = AnticheatTestMod.CONFIG.moduleBoolSetting(module.id(), setting.key(), setting.initial() > 0.5);
                                    AnticheatTestMod.CONFIG.setModuleBoolSetting(module.id(), setting.key(), !curVal);
                                    AnticheatTestMod.CONFIG.save();
                                    return;
                                }
                                curY += 14;
                            } else {
                                int count = row.size();
                                int cellW = (cardW - 14 - (count - 1) * 5) / count;
                                int barY = curY + 9;
                                for (int k = 0; k < count; k++) {
                                    int barW = count == 1 ? cardW - 14 : cellW;
                                    int barX = x + 7 + k * (cellW + 5);
                                    if (inside(mx, my, barX - 4, barY - 5, barW + 8, 12)) {
                                        beginSliderDrag(module, row.get(k), mx, barX, barW);
                                        return;
                                    }
                                }
                                curY += 17;
                            }
                        }
                        if (!module.settings().isEmpty()) {
                            if (inside(mx, my, x + cardW - 38, curY - 1, 34, 13)) {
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
        return textRenderer.trimToWidth(text, Math.max(0, maxWidth));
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
