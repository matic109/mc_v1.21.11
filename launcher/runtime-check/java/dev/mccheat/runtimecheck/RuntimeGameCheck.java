package dev.mccheat.runtimecheck;

import dev.mccheat.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.world.CreateWorldScreen;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.util.ScreenshotRecorder;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.world.Difficulty;
import net.minecraft.world.gen.WorldPresets;
import org.lwjgl.glfw.GLFW;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class RuntimeGameCheck implements Runnable {
    private final Path output;
    private final List<String> checks = new ArrayList<>();
    private final MinecraftClient client = MinecraftClient.getInstance();
    private final ScheduledExecutorService clock = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Matictf verification");
        thread.setDaemon(true);
        return thread;
    });
    private final long started = System.nanoTime();
    private int phase;
    private int moduleIndex;
    private int settingsPass;
    private long tickStart = -1;
    private long cleanupUntil;
    private boolean finished;
    private final java.util.concurrent.ExecutorService evidence = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "runtime-check-evidence");
        thread.setDaemon(true);
        return thread;
    });

    private RuntimeGameCheck(Path output) { this.output = output; }

    public static void start(String output) {
        RuntimeGameCheck check = new RuntimeGameCheck(Path.of(output));
        AtomicBoolean queued = new AtomicBoolean();
        check.clock.scheduleAtFixedRate(() -> {
            if (!queued.compareAndSet(false, true)) return;
            check.client.execute(() -> {
                try { check.run(); } finally { queued.set(false); }
            });
        }, 0, 50, TimeUnit.MILLISECONDS);
    }

    private void require(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks.add("PASS: " + label);
        String snapshot = String.join("\n", checks) + "\n";
        evidence.execute(() -> {
            try { write("checks-progress.txt", snapshot); }
            catch (Exception failure) { failure.printStackTrace(); }
        });
    }

    private void write(String file, String text) throws Exception {
        Files.createDirectories(output);
        Files.writeString(output.resolve(file), text);
    }

    @Override public void run() {
        if (finished) return;
        try {
            if (System.nanoTime() - started > TimeUnit.MINUTES.toNanos(6)) throw new AssertionError("Timed out in phase " + phase
                    + " module=" + moduleIndex + " settings=" + settingsPass
                    + " worldTime=" + (client.world == null ? -1 : client.world.getTime())
                    + " screen=" + (client.currentScreen == null ? "none" : client.currentScreen.getClass().getName()));
            if (client.getOverlay() != null) return;
            switch (phase) {
                case 0 -> {
                    boolean vanilla = System.getProperty("matictf.runtime.namespace", "").equals("official");
                    require(client.getClass().getName().equals(vanilla ? "gfj" : "net.minecraft.class_310"),
                            vanilla ? "Game is vanilla with official obfuscated names" : "Game uses Fabric's isolated intermediary class loader");
                    if (vanilla) require(!Files.exists(client.runDirectory.toPath().resolve("mods")), "Game instance has no mods directory");
                    require(InjectionBridge.isActive(), "EXE activated the client after game startup");
                    Field count = InjectionBridge.class.getDeclaredField("activationCount");
                    count.setAccessible(true);
                    require(count.getInt(null) == 1, "Activation occurs exactly once");
                    require(Integer.parseInt(System.getProperty("matictf.runtime.hooks", "0")) >= 30,
                            "Runtime transformer installed every hook group");
                    require(Class.forName("dev.mccheat.attach.HookDispatch", false, null)
                                    == client.getClass().getClassLoader().loadClass("dev.mccheat.attach.HookDispatch"),
                            "The actual game resolves the shared bootstrap dispatch boundary");
                    require(client.getResourceManager().getResource(Identifier.of("mccheat", "textures/gui/logo_mark.png")).isPresent(),
                            "Client images load from the EXE payload");
                    require(client.getResourceManager().getResource(Identifier.of("mccheat", "font/gui.json")).isPresent(),
                            "Client fonts load from the EXE payload");
                    new ModuleBehaviorCheck(checks).configuration();
                    AnticheatTestMod.CONFIG.guiKey = GLFW.GLFW_KEY_RIGHT_SHIFT;
                    AnticheatTestMod.CONFIG.saveProfile("runtime-roundtrip");
                    ModConfig config = new ModConfig();
                    config.loadProfile("runtime-roundtrip");
                    require(config.guiKey == GLFW.GLFW_KEY_RIGHT_SHIFT, "Profiles persist in the selected game instance");
                    client.options.pauseOnLostFocus = false;
                    client.options.getViewDistance().setValue(3);
                    client.options.getMaxFps().setValue(60);
                    client.options.getGuiScale().setValue(2);
                    client.onResolutionChanged();
                    if (client.currentScreen instanceof AccessibilityOnboardingScreen) client.setScreen(new TitleScreen());
                    if (Files.exists(client.runDirectory.toPath().resolve("saves/Runtime Check/level.dat"))) {
                        phase = 2;
                        client.createIntegratedServerLoader().start("Runtime Check", () -> {});
                    } else {
                        phase = 1;
                        CreateWorldScreen.show(client, () -> {});
                    }
                }
                case 1 -> {
                    if (!(client.currentScreen instanceof CreateWorldScreen screen)) return;
                    WorldCreator creator = screen.getWorldCreator();
                    creator.setWorldName("Runtime Check");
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
                            .findFirst().orElseThrow();
                    phase = 2;
                    button.onPress(new KeyInput(GLFW.GLFW_KEY_ENTER, 0, 0));
                }
                case 2 -> {
                    if (client.player == null || client.world == null || client.getServer() == null) return;
                    client.setScreen(null);
                    write("keyboard-ready.txt", "READY\n");
                    phase = 3;
                }
                case 3 -> {
                    if (!(client.currentScreen instanceof ModScreen)) return;
                    require(true, "Actual Right Shift input opens the existing client menu");
                    tickStart = client.world.getTime();
                    phase = 4;
                }
                case 4 -> {
                    if (client.world.getTime() - tickStart < 15) return;
                    ScreenshotRecorder.saveScreenshot(output.toFile(), "injected-menu.png", client.getFramebuffer(), 1, message -> {});
                    client.setScreen(null);
                    double vanillaReach = client.player.getEntityInteractionRange();
                    AnticheatTestMod.CONFIG.setModuleEnabled("reach", true);
                    AnticheatTestMod.CONFIG.setModuleSetting("reach", "reach", 6.0);
                    require(client.player.getEntityInteractionRange() >= 6.0, "Runtime Reach hook changes the vanilla game result");
                    AnticheatTestMod.CONFIG.setModuleEnabled("reach", false);
                    require(Math.abs(client.player.getEntityInteractionRange() - vanillaReach) < 0.0001,
                             "Disabling runtime Reach restores the original game result");
                    new ModuleBehaviorCheck(checks).gameplay();
                    tickStart = -1;
                    phase = 5;
                }
                case 5 -> {
                    if (moduleIndex >= ModuleCatalog.ALL.size()) {
                        require(client.world != null && client.player != null && client.player.isAlive(),
                                "Player remains alive in the world after all module tick/render checks");
                        require(Boolean.TRUE.equals(Class.forName("dev.mccheat.attach.HookDispatch").getField("enabled").get(null)),
                                "Every runtime callback remains enabled after smoke checks");
                        write("modules-complete.txt", "PASS\n");
                        phase = 6;
                        return;
                    }
                    var module = ModuleCatalog.ALL.get(moduleIndex);
                    if (tickStart < 0) {
                        if (client.world.getTime() < cleanupUntil) return;
                        for (var setting : module.settings()) AnticheatTestMod.CONFIG.setModuleSetting(module.id(), setting.key(),
                                settingsPass == 0 ? setting.initial() : settingsPass == 1 ? setting.min() : setting.max());
                        AnticheatTestMod.CONFIG.setModuleEnabled(module.id(), true);
                        tickStart = client.world.getTime();
                    }
                    if (client.world.getTime() - tickStart < (settingsPass == 0 ? 12 : 6)) return;
                    AnticheatTestMod.CONFIG.setModuleEnabled(module.id(), false);
                    require(client.player != null && client.player.isAlive() && System.getProperty("matictf.runtime.failure") == null,
                            "Tick/render with " + List.of("default", "minimum", "maximum").get(settingsPass) + " settings: " + module.id());
                    client.options.forwardKey.setPressed(false);
                    client.options.backKey.setPressed(false);
                    client.options.useKey.setPressed(false);
                    client.options.sneakKey.setPressed(false);
                    cleanupUntil = client.world.getTime() + 2;
                    if (++settingsPass == 3) {
                        for (var setting : module.settings()) AnticheatTestMod.CONFIG.setModuleSetting(module.id(), setting.key(), setting.initial());
                        moduleIndex++;
                        settingsPass = 0;
                    }
                    tickStart = -1;
                }
                case 6 -> {
                    if (!Files.exists(output.resolve("duplicate.checked"))) return;
                    Field count = InjectionBridge.class.getDeclaredField("activationCount");
                    count.setAccessible(true);
                    require(count.getInt(null) == 1, "Duplicate EXE attachment does not register hooks twice");
                    if (System.getProperty("matictf.runtime.namespace", "").equals("official"))
                        require(!Files.exists(client.runDirectory.toPath().resolve("mods")), "Mods directory stays absent after injection");
                    require(Files.isRegularFile(output.resolve("screenshots/injected-menu.png")), "Game framebuffer captures the injected menu");
                    finish(true);
                }
                default -> throw new AssertionError("Unexpected phase");
            }
        } catch (Throwable failure) {
            failure.printStackTrace();
            checks.add("FAIL: " + failure);
            finish(false);
        }
    }

    private void finish(boolean success) {
        finished = true;
        clock.shutdown();
        evidence.shutdown();
        try {
            write("checks.txt", String.join("\n", checks) + "\n");
            write("result.txt", success ? "PASS\n" : "FAIL\n");
        } catch (Exception failure) { failure.printStackTrace(); }
        client.scheduleStop();
    }
}
