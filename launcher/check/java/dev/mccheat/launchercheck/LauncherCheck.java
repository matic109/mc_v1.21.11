package dev.mccheat.launchercheck;

import dev.mccheat.AnticheatTestMod;
import dev.mccheat.InjectionBridge;
import dev.mccheat.ModConfig;
import dev.mccheat.ModScreen;
import dev.mccheat.ModuleCatalog;
import dev.mccheat.mixin.GameRendererAccessor;
import dev.mccheat.mixin.MinecraftClientAccessor;
import dev.mccheat.mixin.TextRendererAccessor;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screen.world.CreateWorldScreen;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.util.ScreenshotRecorder;
import net.minecraft.text.Text;
import net.minecraft.world.Difficulty;
import net.minecraft.world.gen.WorldPresets;
import org.lwjgl.glfw.GLFW;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/** Checks the actual intermediary-mapped release mod with an external EXE attachment. */
public final class LauncherCheck implements ClientModInitializer {
    private final Path output = Path.of(System.getProperty("matictf.launcherCheck.output"));
    private final List<String> checks = new ArrayList<>();
    private final AtomicInteger captures = new AtomicInteger();
    private final long started = System.nanoTime();
    private int phase;
    private int ticks;
    private int moduleIndex;
    private boolean finished;
    private boolean failure;
    private CompletableFuture<?> serverWork = CompletableFuture.completedFuture(null);

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(MinecraftClient client) {
        if (finished) return;
        try {
            if ((System.nanoTime() - started) / 1_000_000_000L > 360) {
                throw new AssertionError("Game verification timed out in phase " + phase + ", module " + moduleIndex
                        + ", screen=" + client.currentScreen);
            }
            switch (phase) {
                case 0 -> {
                    if (client.currentScreen instanceof AccessibilityOnboardingScreen && client.getOverlay() == null) {
                        client.setScreen(new TitleScreen());
                        return;
                    }
                    if (!(client.currentScreen instanceof TitleScreen) || client.getOverlay() != null) return;
                    Files.createDirectories(output);
                    require(!FabricLoader.getInstance().isDevelopmentEnvironment(), "Release game uses intermediary mappings");
                    require(!InjectionBridge.isActive(), "Client remains dormant before external attachment");
                    for (var module : ModuleCatalog.ALL) {
                        require(!AnticheatTestMod.CONFIG.moduleEnabled(module.id()), "Dormant: " + module.id());
                    }
                    client.options.pauseOnLostFocus = false;
                    client.options.getViewDistance().setValue(3);
                    client.options.getMaxFps().setValue(60);
                    client.options.getGuiScale().setValue(2);
                    client.onResolutionChanged();
                    Properties payload = new Properties();
                    try (InputStream input = InjectionBridge.class.getResourceAsStream("/matictf-injection.properties")) {
                        require(input != null, "Release payload includes its build marker");
                        payload.load(input);
                    }
                    write("ready.txt", ProcessHandle.current().pid() + "\n" + payload.getProperty("build") + "\n");
                    phase = 1;
                }
                case 1 -> {
                    if (!Files.exists(output.resolve("mismatch.checked"))) return;
                    require(!InjectionBridge.isActive(), "Rejected build cannot activate any module");
                    write("mismatch-verified.txt", "PASS\n");
                    phase = 2;
                }
                case 2 -> {
                    if (!InjectionBridge.isActive()) return;
                    Field count = InjectionBridge.class.getDeclaredField("activationCount");
                    count.setAccessible(true);
                    require(count.getInt(null) == 1, "External attachment initializes Java callbacks exactly once");
                    require(client instanceof MinecraftClientAccessor, "Minecraft accessor is present in release game");
                    require(client.gameRenderer instanceof GameRendererAccessor, "Renderer accessor is present in release game");
                    require(client.textRenderer instanceof TextRendererAccessor, "Font accessor is present in release game");
                    verifyConfiguration();
                    if (Files.exists(client.runDirectory.toPath().resolve("saves/Launcher Check/level.dat"))) {
                        client.createIntegratedServerLoader().start("Launcher Check", () -> {});
                        phase = 4;
                    } else {
                        CreateWorldScreen.show(client, () -> {});
                        phase = 3;
                    }
                }
                case 3 -> {
                    if (!(client.currentScreen instanceof CreateWorldScreen screen)) return;
                    WorldCreator creator = screen.getWorldCreator();
                    creator.setWorldName("Launcher Check");
                    creator.setGameMode(WorldCreator.Mode.SURVIVAL);
                    creator.setCheatsEnabled(true);
                    creator.setDifficulty(Difficulty.PEACEFUL);
                    creator.setGenerateStructures(false);
                    creator.setSeed("0");
                    creator.getNormalWorldTypes().stream().filter(type -> type.preset().matchesKey(WorldPresets.FLAT))
                            .findFirst().ifPresent(creator::setWorldType);
                    String create = Text.translatable("selectWorld.create").getString();
                    ButtonWidget button = screen.children().stream().filter(ButtonWidget.class::isInstance)
                            .map(ButtonWidget.class::cast).filter(child -> child.getMessage().getString().equals(create))
                            .findFirst().orElseThrow(() -> new AssertionError("Create World button is unavailable"));
                    phase = 4;
                    button.onPress(new KeyInput(GLFW.GLFW_KEY_ENTER, 0, 0));
                }
                case 4 -> {
                    if (client.player == null || client.world == null || client.getServer() == null || ++ticks < 60) return;
                    client.setScreen(null);
                    write("keyboard-ready.txt", "READY\n");
                    ticks = 0;
                    phase = 5;
                }
                case 5 -> {
                    if (!(client.currentScreen instanceof ModScreen)) {
                        if (++ticks > 400) throw new AssertionError("Right Shift did not open the injected menu");
                        return;
                    }
                    require(true, "Actual Right Shift input opens the original Java menu");
                    capture(client, "injected-menu.png");
                    ticks = 0;
                    phase = 6;
                }
                case 6 -> {
                    if (++ticks < 15) return;
                    client.setScreen(null);
                    verifyReach(client);
                    ticks = 0;
                    phase = 7;
                }
                case 7 -> {
                    if (!serverWork.isDone()) return;
                    serverWork.join();
                    if (moduleIndex == ModuleCatalog.ALL.size()) {
                        capture(client, "game-after-modules.png");
                        write("modules-complete.txt", "PASS\n");
                        ticks = 0;
                        phase = 8;
                        return;
                    }
                    var module = ModuleCatalog.ALL.get(moduleIndex);
                    if (ticks++ == 0) {
                        AnticheatTestMod.CONFIG.setModuleEnabled(module.id(), true);
                        require(AnticheatTestMod.CONFIG.moduleEnabled(module.id()), "Enable: " + module.id());
                    }
                    if (ticks < 13) return;
                    AnticheatTestMod.CONFIG.setModuleEnabled(module.id(), false);
                    require(!AnticheatTestMod.CONFIG.moduleEnabled(module.id()), "Disable after 12 world ticks: " + module.id());
                    client.options.forwardKey.setPressed(false);
                    client.options.backKey.setPressed(false);
                    client.options.useKey.setPressed(false);
                    client.options.sneakKey.setPressed(false);
                    moduleIndex++;
                    ticks = 0;
                    serverWork = client.getServer().submit(() -> {
                        var player = client.getServer().getPlayerManager().getPlayer(client.player.getUuid());
                        if (player != null) player.requestTeleport(0.5, -60.0, 0.5);
                    });
                }
                case 8 -> {
                    if (!Files.exists(output.resolve("duplicate.checked")) || captures.get() != 0 || ++ticks < 40) return;
                    Field count = InjectionBridge.class.getDeclaredField("activationCount");
                    count.setAccessible(true);
                    require(count.getInt(null) == 1, "Repeated EXE injection registers no duplicate callbacks");
                    require(client.world != null && client.player != null, "Game remains in its world after all module smoke checks");
                    checks.add("SMOKE MODULE COUNT: " + ModuleCatalog.ALL.size());
                    checks.add("LIMIT: smoke checks do not prove every item, target, server, and setting combination.");
                    finish(client);
                }
                default -> throw new AssertionError("Unexpected verification phase");
            }
        } catch (Throwable error) {
            error.printStackTrace();
            checks.add("FAIL: " + error);
            failure = true;
            finish(client);
        }
    }

    private void verifyConfiguration() {
        ModConfig config = AnticheatTestMod.CONFIG;
        for (var module : ModuleCatalog.ALL) config.setModuleEnabled(module.id(), false);
        for (var module : ModuleCatalog.ALL) {
            config.setModuleKeybind(module.id(), GLFW.GLFW_KEY_F8);
            for (var setting : module.settings()) {
                config.setModuleSetting(module.id(), setting.key(), setting.isBoolean() ? 1.0
                        : setting.isChoice() ? setting.max() : (setting.min() + setting.max()) / 2.0);
            }
        }
        Map<String, Double> settings = Map.copyOf(config.moduleSettings);
        Map<String, Integer> binds = Map.copyOf(config.moduleKeybinds);
        config.saveProfile("Launcher roundtrip");
        ModConfig restored = new ModConfig();
        restored.loadProfile("Launcher roundtrip");
        require(settings.equals(restored.moduleSettings), "Every existing module setting survives profile save/reload");
        require(binds.equals(restored.moduleKeybinds), "Every existing module keybind survives profile save/reload");
        ModConfig defaults = new ModConfig();
        config.moduleSettings.clear();
        config.moduleSettings.putAll(defaults.moduleSettings);
        config.moduleKeybinds.clear();
        config.moduleKeybinds.putAll(defaults.moduleKeybinds);
        config.guiKey = GLFW.GLFW_KEY_RIGHT_SHIFT;
        config.uiPage = "Combat";
        config.uiExpandedModules = "";
        config.uiScroll = 0;
        config.save();
    }

    private void verifyReach(MinecraftClient client) {
        ModConfig config = AnticheatTestMod.CONFIG;
        double vanilla = client.player.getEntityInteractionRange();
        config.setModuleSetting("reach", "reach", 6.0);
        config.setModuleEnabled("reach", true);
        require(client.player.getEntityInteractionRange() >= 6.0, "Release Reach mixin changes the actual player's interaction range");
        config.setModuleEnabled("reach", false);
        require(Math.abs(client.player.getEntityInteractionRange() - vanilla) < 0.0001, "Disabling Reach restores vanilla range");
    }

    private void capture(MinecraftClient client, String name) {
        captures.incrementAndGet();
        ScreenshotRecorder.saveScreenshot(output.toFile(), name, client.getFramebuffer(), 1, message -> captures.decrementAndGet());
    }

    private void require(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks.add("PASS: " + label);
    }

    private void write(String name, String content) throws Exception {
        Path temporary = output.resolve(name + ".tmp");
        Files.writeString(temporary, content);
        Files.move(temporary, output.resolve(name), StandardCopyOption.REPLACE_EXISTING);
    }

    private void finish(MinecraftClient client) {
        if (finished) return;
        finished = true;
        try {
            Files.createDirectories(output);
            write("checks.txt", String.join("\n", checks) + "\n");
            write("result.txt", failure ? "FAIL\n" : "PASS\n");
        } catch (Exception error) {
            error.printStackTrace();
        }
        client.scheduleStop();
    }
}
