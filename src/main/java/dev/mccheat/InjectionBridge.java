package dev.mccheat;

import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;

import java.io.InputStream;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/** Keeps Fabric's structural hooks at startup and activates Java features on the render thread. */
public final class InjectionBridge {
    public static final int PROTOCOL = 1;
    private static final Properties PAYLOAD = readPayload();
    private static final boolean DEFERRED = Boolean.getBoolean("matictf.injectable")
            || PAYLOAD.containsKey("build");
    private static volatile boolean active = !DEFERRED;
    private static volatile Runnable initializer;
    private static volatile Throwable initializationFailure;
    private static int activationCount;

    private InjectionBridge() { }

    private static Properties readPayload() {
        Properties properties = new Properties();
        try (InputStream stream = InjectionBridge.class.getResourceAsStream("/matictf-injection.properties")) {
            if (stream != null) properties.load(stream);
        } catch (Exception failure) {
            throw new ExceptionInInitializerError(failure);
        }
        return properties;
    }

    public static boolean isActive() {
        return active;
    }

    static synchronized void initialize(Runnable features) {
        if (initializer != null) throw new IllegalStateException("Client initialization was requested twice");
        initializer = features;
        if (!DEFERRED) initializeOnce();
    }

    private static void initializeOnce() {
        if (activationCount > 0) return;
        if (initializationFailure != null) throw new IllegalStateException(
                "Previous initialization failed; restart Minecraft", initializationFailure);
        try {
            if (initializer == null) throw new IllegalStateException("Minecraft is still starting; wait for the main menu");
            initializer.run();
            activationCount++;
            active = true;
        } catch (Throwable failure) {
            active = false;
            initializationFailure = failure;
            throw failure;
        }
    }

    /** Called on the game thread after the runtime hooks and assets are ready. */
    public static String activateRuntime(String expectedBuild) {
        if (!MinecraftClient.getInstance().isOnThread()) throw new IllegalStateException("Activation needs the game thread");
        String build = PAYLOAD.getProperty("build");
        if (!expectedBuild.equals(build)) throw new IllegalStateException("The runtime payload is from another build");
        boolean alreadyActive = activationCount > 0;
        initializeOnce();
        return "OK|" + (alreadyActive ? "ALREADY_ACTIVE" : "ACTIVE")
                + "|" + ModuleCatalog.ALL.size() + "|" + activationCount + "|" + build;
    }

    /** Called reflectively by the attach agent; no game classes cross the system class loader. */
    public static String attach(String expectedBuild) throws Exception {
        return attach(expectedBuild, () -> false);
    }

    public static String attach(String expectedBuild, java.util.function.BooleanSupplier cancelled) throws Exception {
        FabricLoader loader = FabricLoader.getInstance();
        String version = loader.getModContainer("minecraft").orElseThrow()
                .getMetadata().getVersion().getFriendlyString();
        if (loader.getEnvironmentType() != EnvType.CLIENT || !version.equals("1.21.11")) {
            throw new IllegalStateException("Requires Minecraft Java 1.21.11 with Fabric");
        }
        String build = PAYLOAD.getProperty("build", System.getProperty("matictf.injectable.build", "development"));
        if (!build.equals(expectedBuild)) {
            throw new IllegalStateException("The running bootstrap is from another build. Close Minecraft, "
                    + "prepare this instance again, then restart Fabric 1.21.11");
        }
        if (!DEFERRED) throw new IllegalStateException("This game loaded the normal mod. "
                + "Close Minecraft and prepare the instance with the launcher first");
        if (initializer == null) throw new IllegalStateException("Minecraft is still starting; wait for the main menu");

        CompletableFuture<String> completion = new CompletableFuture<>();
        AtomicReference<String> request = new AtomicReference<>("pending");
        MinecraftClient.getInstance().execute(() -> {
            if (!request.compareAndSet("pending", "running")) return;
            try {
                if (cancelled.getAsBoolean()) throw new IllegalStateException("Client loading was cancelled");
                boolean alreadyActive = activationCount > 0;
                initializeOnce();
                completion.complete("OK|" + (alreadyActive ? "ALREADY_ACTIVE" : "ACTIVE")
                        + "|" + ModuleCatalog.ALL.size() + "|" + activationCount + "|" + build);
            } catch (Throwable failure) {
                completion.completeExceptionally(failure);
            }
        });
        try {
            return completion.get(25, TimeUnit.SECONDS);
        } catch (TimeoutException failure) {
            request.compareAndSet("pending", "cancelled");
            throw new IllegalStateException("Minecraft did not acknowledge activation within 25 seconds. "
                    + "Return to the game and retry", failure);
        }
    }
}
