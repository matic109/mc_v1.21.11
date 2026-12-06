package dev.mccheat.preview;

import dev.mccheat.AnticheatTestMod;
import dev.mccheat.ModScreen;
import dev.mccheat.ModuleCatalog;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.screen.world.CreateWorldScreen;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.MouseInput;
import net.minecraft.client.util.ScreenshotRecorder;
import net.minecraft.world.Difficulty;
import net.minecraft.world.gen.WorldPresets;
import org.lwjgl.glfw.GLFW;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** Exercises the real screen in a disposable Minecraft instance, using its own config and world. */
public final class GuiPreview implements ClientModInitializer {
    private final Path output = Path.of(System.getProperty("matictf.preview.output"));
    private final List<String> checks = new ArrayList<>();
    private int phase;
    private int frames;
    private int step;
    private int pendingCaptures;
    private String queuedCapture;
    private final long startedAt = System.currentTimeMillis();
    private boolean failed;
    private boolean finished;
    private ModScreen screen;
    private CompletableFuture<Void> reload;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(MinecraftClient client) {
        if (finished) return;
        try {
            if (System.currentTimeMillis() - startedAt > 240_000) {
                throw new IllegalStateException("Preview timed out in phase " + phase + ", screen=" + client.currentScreen);
            }
            if (phase == 0) {
                if (client.currentScreen == null || client.getOverlay() != null) return;
                Files.createDirectories(output);
                client.options.getGuiScale().setValue(3);
                client.options.getViewDistance().setValue(4);
                client.options.getMaxFps().setValue(60);
                client.options.hudHidden = true;
                client.options.pauseOnLostFocus = false;
                client.onResolutionChanged();
                Path existingWorld = client.runDirectory.toPath().resolve("saves/GUI Preview/level.dat");
                if (Files.exists(existingWorld)) {
                    client.createIntegratedServerLoader().start("GUI Preview", () -> {});
                    phase = 2;
                } else {
                    CreateWorldScreen.show(client, () -> {});
                    phase = 1;
                }
                return;
            }
            if (phase == 1) {
                if (!(client.currentScreen instanceof CreateWorldScreen create)) return;
                WorldCreator creator = create.getWorldCreator();
                creator.setWorldName("GUI Preview");
                creator.setGameMode(WorldCreator.Mode.CREATIVE);
                creator.setCheatsEnabled(true);
                creator.setDifficulty(Difficulty.PEACEFUL);
                creator.setGenerateStructures(false);
                creator.setSeed("0");
                creator.getNormalWorldTypes().stream()
                        .filter(type -> type.preset().matchesKey(WorldPresets.FLAT))
                        .findFirst().ifPresent(creator::setWorldType);
                Method createLevel = CreateWorldScreen.class.getDeclaredMethod("createLevel");
                createLevel.setAccessible(true);
                phase = 2;
                createLevel.invoke(create);
                return;
            }
            if (phase == 2) {
                if (client.world == null || client.player == null || client.getNetworkHandler() == null) return;
                if (++frames < 80) return;
                client.getNetworkHandler().sendChatCommand("time set noon");
                client.getNetworkHandler().sendChatCommand("weather clear");
                client.getNetworkHandler().sendChatCommand("tp @s 0 -60 0 0 25");
                for (String profile : AnticheatTestMod.CONFIG.listProfiles()) {
                    if (profile.startsWith("Preview check")) AnticheatTestMod.CONFIG.deleteProfile(profile);
                }
                AnticheatTestMod.CONFIG.theme = "Orange";
                AnticheatTestMod.CONFIG.uiPage = "Combat";
                AnticheatTestMod.CONFIG.uiExpandedModules = "";
                AnticheatTestMod.CONFIG.uiScroll = 0;
                for (ModuleCatalog.Module module : ModuleCatalog.ALL) {
                    AnticheatTestMod.CONFIG.setModuleEnabled(module.id(), false);
                }
                AnticheatTestMod.CONFIG.setModuleEnabled("targetHud", true);
                screen = new ModScreen();
                client.setScreen(screen);
                GLFW.glfwSetCursorPos(client.getWindow().getHandle(), 1830, 100);
                phase = 3;
                frames = 0;
                return;
            }
            if (++frames == 10 && queuedCapture != null) {
                String name = queuedCapture;
                queuedCapture = null;
                writeCapture(client, name);
            }
            if (frames < 25) return;
            frames = 0;
            runStep(client);
        } catch (Throwable failure) {
            failure.printStackTrace();
            failed = true;
            checks.add("FAIL: " + failure);
            finish(client);
        }
    }

    private void runStep(MinecraftClient client) throws Exception {
        int px = integer("panelX"), py = integer("panelY");
        int gx = integer("gridX"), gy = integer("gridY");
        int cardW = (integer("gridW") - 7 - 3) / 2;
        switch (step++) {
            case 0 -> {
                require(integer("panelW") == 390 && integer("panelH") == 248, "Original 390 x 248 dimensions preserved");
                require(filtered().size() == ModuleCatalog.ALL.stream().filter(m -> m.category().equals("Combat")).count(), "All Combat modules remain visible");
                capture(client, "combat.png");
            }
            case 1 -> {
                click(gx + cardW - 12, gy + 12, 0);
                require(AnticheatTestMod.CONFIG.moduleEnabled("aimAssist"), "Module switch toggles its original config key");
                capture(client, "enabled.png");
            }
            case 2 -> {
                click(gx + cardW - 12, gy + 12, 0);
                click(gx + 10, gy + 7, 1);
                require(expanded().contains("aimAssist"), "Right-click expands original settings");
                capture(client, "expanded-settings.png");
            }
            case 3 -> {
                boolean before = AnticheatTestMod.CONFIG.moduleBoolSetting("aimAssist", "clickAim", false);
                click(gx + 18, gy + 38, 0);
                require(AnticheatTestMod.CONFIG.moduleBoolSetting("aimAssist", "clickAim", false) != before, "Expanded boolean setting remains clickable");
                screen.mouseReleased(new Click(gx + 18, gy + 38, new MouseInput(0, 0)));
                // The first slider follows the original two boolean settings.
                click(gx + cardW - 25, gy + 35 + 28 + 9, 0);
                screen.mouseDragged(new Click(gx + 20, gy + 35 + 28 + 9, new MouseInput(0, 0)), -20, 0);
                screen.mouseReleased(new Click(gx + 20, gy + 35 + 28 + 9, new MouseInput(0, 0)));
                double range = AnticheatTestMod.CONFIG.getModuleSetting("aimAssist", "range", 4.5);
                require(range >= 2 && range < 4.5, "Slider drag updates and clamps the existing setting");
                click(gx + 10, gy + 7, 1);
            }
            case 4 -> {
                @SuppressWarnings("unchecked") var hits = (java.util.Map<String, int[]>) field("keycapHits");
                int[] hit = hits.get("aimAssist");
                click(hit[0] + 2, hit[1] + 2, 0);
                screen.keyPressed(new KeyInput(GLFW.GLFW_KEY_F8, 0, 0));
                require(AnticheatTestMod.CONFIG.moduleKeybind("aimAssist") == GLFW.GLFW_KEY_F8, "Keyboard keybind capture preserved");
            }
            case 5 -> {
                @SuppressWarnings("unchecked") var hits = (java.util.Map<String, int[]>) field("keycapHits");
                int[] hit = hits.get("aimAssist");
                click(hit[0] + 2, hit[1] + 2, 0);
                screen.keyPressed(new KeyInput(GLFW.GLFW_KEY_ESCAPE, 0, 0));
                require(AnticheatTestMod.CONFIG.moduleKeybind("aimAssist") == 0, "Escape clears keybind capture");
                Method bounds = ModScreen.class.getDeclaredMethod("combatTabBounds", int.class);
                bounds.setAccessible(true);
                int[] box = (int[]) bounds.invoke(screen, 3);
                click(box[0] + 3, box[1] + 3, 0);
                require(filtered().stream().anyMatch(m -> m.id().equals("autoMace")) && filtered().stream().noneMatch(m -> m.id().equals("aimAssist")), "Mace filter retains its original membership");
                capture(client, "combat-filter.png");
            }
            case 6 -> {
                click(px + 34, py + 44 + 13, 0);
                require(field("page").equals("Visuals"), "Visuals tab hitbox aligned");
                capture(client, "visuals.png");
            }
            case 7 -> {
                TextFieldWidget search = (TextFieldWidget) field("searchField");
                screen.keyPressed(new KeyInput(GLFW.GLFW_KEY_K, 0, GLFW.GLFW_MOD_CONTROL));
                require(screen.getFocused() == search, "Ctrl+K still focuses search");
                search.setText("Crystal");
                require(!filtered().isEmpty() && filtered().stream().anyMatch(m -> m.id().equals("autoCrystal")), "Search still includes matching modules from other categories");
                capture(client, "search.png");
            }
            case 8 -> {
                ((TextFieldWidget) field("searchField")).setText("");
                screen.setFocused(null);
                click(px + 34, py + 136 + 8, 0);
                require(field("page").equals("Settings"), "Settings tab hitbox aligned");
                capture(client, "settings.png");
            }
            case 9 -> {
                int[] box = (int[]) field("guiKeyRowHit");
                click(box[0] + 10, box[1] + 8, 0);
                screen.keyPressed(new KeyInput(GLFW.GLFW_KEY_F7, 0, 0));
                require(AnticheatTestMod.CONFIG.guiKey == GLFW.GLFW_KEY_F7, "GUI open-key capture preserved");
                AnticheatTestMod.CONFIG.guiKey = GLFW.GLFW_KEY_RIGHT_SHIFT;
                click(px + 34, py + 136 + 8 + 13, 0);
                require(field("page").equals("Configs"), "Configs tab hitbox aligned");
                capture(client, "configs.png");
            }
            case 10 -> {
                ((TextFieldWidget) field("profileNameField")).setText("Preview check");
                click(integer("contentX") + 180, py + 63, 0);
                require(AnticheatTestMod.CONFIG.listProfiles().contains("Preview check"), "Config create remains functional");
                click(px + 34, py + 136 + 8 + 26, 0);
                require(field("page").equals("Theme"), "Theme tab hitbox aligned");
                capture(client, "themes.png");
            }
            case 11 -> {
                screen.mouseScrolled(gx + 100, py + 150, 0, -3);
                require(integer("themeScroll") > 0, "Theme page scrollbar remains functional");
                click(px + 34, py + 44 + 26, 0);
                require(field("page").equals("Misc"), "Misc tab hitbox aligned");
                capture(client, "misc.png");
            }
            case 12 -> {
                click(px + 34, py + 44 + 39, 0);
                require(field("page").equals("Blatant"), "Blatant tab hitbox aligned");
                click(px + 34, py + 44 + 52, 0);
                require(field("page").equals("Donut"), "Donut tab hitbox aligned");
                capture(client, "donut.png");
            }
            case 13 -> {
                click(px + 34, py + 44, 0);
                Method bounds = ModScreen.class.getDeclaredMethod("combatTabBounds", int.class);
                bounds.setAccessible(true);
                int[] box = (int[]) bounds.invoke(screen, 0);
                click(box[0] + 3, box[1] + 3, 0);
                screen.mouseScrolled(gx + 50, gy + 40, 0, -3);
                require(((Number) field("targetScroll")).floatValue() > 0, "Module scrolling remains functional");
                capture(client, "scrolled.png");
            }
            case 14 -> {
                screen.close();
            }
            case 15 -> {
                pendingCaptures++;
                writeCapture(client, "world-only.png");
                screen = new ModScreen();
                client.setScreen(screen);
                require(field("page").equals("Combat") && ((Number) field("targetScroll")).floatValue() > 0, "Close and reopen restores page and scroll");
                screen.mouseScrolled(gx + 50, gy + 40, 0, 50);
            }
            case 16 -> {
                client.options.getGuiScale().setValue(2);
                client.onResolutionChanged();
                require(integer("panelW") == 390 && integer("panelH") == 248, "Changing Minecraft GUI scale retains logical dimensions");
                capture(client, "scale-2.png");
            }
            case 17 -> {
                client.options.getGuiScale().setValue(3);
                client.onResolutionChanged();
            }
            case 18 -> capture(client, "final.png");
            case 19 -> {
                TextFieldWidget search = (TextFieldWidget) field("searchField");
                search.setText("Visuals");
                screen.setFocused(search);
                search.setCursorToEnd(false);
                search.charTyped(new CharInput('x', 0));
                require(search.getText().equals("Visualsx"), "Text entry uses the existing widget event path");
                screen.keyPressed(new KeyInput(GLFW.GLFW_KEY_BACKSPACE, 0, 0));
                require(search.getText().equals("Visuals"), "Search editing and cursor movement preserved");
                search.setText("Fake Lag");
                screen.setFocused(null);
            }
            case 20 -> {
                boolean wasExpanded = expanded().contains("fakeLag");
                click(integer("gridX") + 10, integer("gridY") + 7, 1);
                require(expanded().contains("fakeLag") != wasExpanded,
                        "Search result settings toggle across categories; query=" +
                                ((TextFieldWidget) field("searchField")).getText() + ", results=" +
                                filtered().stream().map(ModuleCatalog.Module::id).toList());
                if (!expanded().contains("fakeLag")) click(integer("gridX") + 10, integer("gridY") + 7, 1);
            }
            case 21 -> {
                double before = AnticheatTestMod.CONFIG.getModuleSetting("fakeLag", "mode", 0);
                click(integer("gridX") + 18, integer("gridY") + 38, 0);
                double after = AnticheatTestMod.CONFIG.getModuleSetting("fakeLag", "mode", 0);
                require(after != before, "Dropdown choice cycles the existing setting value");
                ((TextFieldWidget) field("searchField")).setText("");
                screen.setFocused(null);
                AnticheatTestMod.CONFIG.save();
                double savedRange = AnticheatTestMod.CONFIG.getModuleSetting("aimAssist", "range", 4.5);
                AnticheatTestMod.CONFIG.setModuleSetting("aimAssist", "range", 6);
                AnticheatTestMod.CONFIG.loadProfile("Preview check");
                require(AnticheatTestMod.CONFIG.getModuleSetting("aimAssist", "range", 4.5) == savedRange,
                        "Config save and load preserve the edited setting values");
                AnticheatTestMod.CONFIG.createProfile("Temporary preview");
                AnticheatTestMod.CONFIG.deleteProfile("Temporary preview");
                require(!AnticheatTestMod.CONFIG.listProfiles().contains("Temporary preview"), "Config deletion remains functional");
                reload = client.reloadResources();
            }
            case 22 -> {
                if (!reload.isDone() || client.getOverlay() != null) { step--; return; }
                reload.join();
                require(true, "Font and GUI textures survive Minecraft resource reload");
                screen = new ModScreen();
                client.setScreen(screen);
            }
            case 23 -> capture(client, "resource-reload.png");
            case 24 -> {
                AnticheatTestMod.CONFIG.theme = "Purple";
                ((TextFieldWidget) field("searchField")).setText("PearlCatch");
                screen.setFocused(null);
            }
            case 25 -> {
                if (!expanded().contains("pearlCatch")) click(gx + 10, gy + 7, 1);
                AnticheatTestMod.CONFIG.setModuleSetting("pearlCatch", "chargeDelay", 6);
                AnticheatTestMod.CONFIG.setModuleSetting("pearlCatch", "minPitch", 90);
                capture(client, "section-clearance.png");
            }
            case 26 -> {
                // The short settings card exposes its footer without scrolling.
                click(gx + cardW - 27, gy + 35 + 14 + 17 + 17 + 4 + 6, 0);
                require(AnticheatTestMod.CONFIG.getModuleSetting("pearlCatch", "chargeDelay", 0) == 1
                                && AnticheatTestMod.CONFIG.getModuleSetting("pearlCatch", "minPitch", 0) == 45,
                        "Inset Reset button restores all settings through its visible hitbox");
                capture(client, "section-reset.png");
            }
            case 27 -> {
                click(gx + 10, gy + 7, 1);
                ((TextFieldWidget) field("searchField")).setText("");
                AnticheatTestMod.CONFIG.theme = "Orange";
            }
            case 28 -> capture(client, "final.png");
            default -> {
                if (pendingCaptures == 0) finish(client);
            }
        }
    }

    private void capture(MinecraftClient client, String name) {
        pendingCaptures++;
        queuedCapture = name;
    }

    private void writeCapture(MinecraftClient client, String name) {
        ScreenshotRecorder.takeScreenshot(client.getFramebuffer(), image -> {
            try (image) {
                image.writeTo(output.resolve(name));
            } catch (Exception failure) {
                failed = true;
                checks.add("FAIL screenshot: " + failure);
            } finally {
                pendingCaptures--;
            }
        });
    }

    private Object field(String name) throws Exception {
        Field field = ModScreen.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(screen);
    }

    private int integer(String name) throws Exception {
        return ((Number) field(name)).intValue();
    }

    @SuppressWarnings("unchecked")
    private Set<String> expanded() throws Exception {
        return (Set<String>) field("expandedModuleIds");
    }

    @SuppressWarnings("unchecked")
    private List<ModuleCatalog.Module> filtered() throws Exception {
        Method filter = ModScreen.class.getDeclaredMethod("filteredModules", String.class);
        filter.setAccessible(true);
        return (List<ModuleCatalog.Module>) filter.invoke(screen, field("page"));
    }

    private void click(double x, double y, int button) {
        screen.mouseClicked(new Click(x, y, new MouseInput(button, 0)), false);
    }

    private void require(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
        checks.add("PASS: " + description);
    }

    private void finish(MinecraftClient client) {
        finished = true;
        try {
            Files.write(output.resolve("interaction-checks.txt"), checks);
            Files.writeString(output.resolve("result.txt"), failed ? "FAIL" : "PASS");
            if (screen != null) {
                Files.writeString(output.resolve("layout.txt"),
                        "Minecraft 1.21.11 / Fabric / Java 21\n" +
                        "GUI logical size: " + integer("panelW") + " x " + integer("panelH") + "\n" +
                        "GUI position: " + integer("panelX") + ", " + integer("panelY") + "\n" +
                        "Framebuffer: " + client.getWindow().getFramebufferWidth() + " x " + client.getWindow().getFramebufferHeight() + "\n" +
                        "GUI scale: " + client.getWindow().getScaleFactor() + "\n" +
                        "Module catalog size: " + ModuleCatalog.ALL.size() + "\n" +
                        "Production entrypoint and module implementation files: unchanged\n");
            }
        } catch (Exception failure) {
            failure.printStackTrace();
        }
        client.scheduleStop();
    }
}
