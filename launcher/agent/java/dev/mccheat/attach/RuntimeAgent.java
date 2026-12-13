package dev.mccheat.attach;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayDeque;
import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.jar.JarFile;

/** Attaches to an already running game without installing a startup mod. */
public final class RuntimeAgent {
    private static final ArrayDeque<String> RESULT_KEYS = new ArrayDeque<>();
    private static PayloadClassLoader payload;
    private static RuntimeHooks hooks;
    private static String activeBuild;
    private static String activeResult;
    private static JarFile bridgeJar;
    private RuntimeAgent() { }

    public static synchronized void agentmain(String options, Instrumentation instrumentation) {
        String[] parts = options == null ? new String[0] : options.split(":", 3);
        if ((parts.length != 2 && parts.length != 3) || !parts[0].matches("[a-f0-9]{32}")
                || !parts[1].matches("[a-f0-9]{64}|development")) {
            throw new IllegalArgumentException("Invalid Matictf attachment request");
        }
        String key = "matictf.attach." + parts[0];
        // Keep recent replies long enough for concurrent workers to read their own result.
        while (RESULT_KEYS.size() >= 64) System.clearProperty(RESULT_KEYS.removeFirst());
        RESULT_KEYS.addLast(key);
        try {
            Path permit = parts.length == 3 ? Path.of(parts[2]) : null;
            java.util.function.BooleanSupplier cancelled = () -> permit != null && !Files.isRegularFile(permit);
            requirePending(cancelled);
            if (activeBuild != null) {
                if (!activeBuild.equals(parts[1])) throw new IllegalStateException("The running client is from another build. Restart Minecraft before updating");
                System.setProperty(key, activeResult.replace("|ACTIVE|", "|ALREADY_ACTIVE|"));
                return;
            }
            Class<?> bridge = null;
            Class<?> game = null;
            String namespace = null;
            for (Class<?> candidate : instrumentation.getAllLoadedClasses()) {
                if (candidate.getName().equals("dev.mccheat.InjectionBridge")
                        && !(candidate.getClassLoader() instanceof PayloadClassLoader)) {
                    if (bridge != null) throw new IllegalStateException("Multiple client class loaders were found");
                    bridge = candidate;
                }
                for (String[] name : new String[][] {
                        {"net.minecraft.client.MinecraftClient", "named"}, {"net.minecraft.class_310", "intermediary"},
                        {"gfj", "official"}}) {
                    if (candidate.getName().equals(name[0])) { game = candidate; namespace = name[1]; }
                }
            }
            if (bridge != null) {
                String result = (String) bridge.getMethod("attach", String.class, java.util.function.BooleanSupplier.class)
                        .invoke(null, parts[1], cancelled);
                System.setProperty(key, result);
                return;
            }
            if (game == null) throw new IllegalStateException("No supported Minecraft Java 1.21.11 client is running in this process");
            if (!instrumentation.isRetransformClassesSupported()) throw new IllegalStateException("This JVM does not support runtime hooks");
            Path agentPath = Path.of(RuntimeAgent.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path payloadPath = agentPath.resolveSibling("matictf_runtime.jar");
            try (JarFile jar = new JarFile(payloadPath.toFile()); var input = jar.getInputStream(jar.getJarEntry("matictf-injection.properties"))) {
                java.util.Properties marker = new java.util.Properties();
                marker.load(input);
                if (!parts[1].equals(marker.getProperty("build"))) throw new IllegalStateException("The embedded payload is from another build");
            }
            installBridge(agentPath, game.getClassLoader(), instrumentation);
            requirePending(cancelled);
            RuntimeMembers.gameLoader = game.getClassLoader();
            payload = new PayloadClassLoader(payloadPath, namespace, game.getClassLoader());
            hooks = new RuntimeHooks(payload, instrumentation);
            requirePending(cancelled);
            hooks.install();
            requirePending(cancelled);
            Class<?> entrypoint = payload.loadClass("dev.mccheat.RuntimeEntrypoint");
            String result = (String) entrypoint.getMethod("start", String.class, String.class, String.class)
                    .invoke(null, payloadPath.toString(), parts[1], permit == null ? "" : permit.toString());
            HookDispatch.enabled = true;
            activeBuild = parts[1];
            activeResult = result;
            System.setProperty("matictf.runtime.hooks", Integer.toString(hooks.count()));
            System.setProperty("matictf.runtime.namespace", namespace);
            System.setProperty(key, result);
        } catch (Throwable failure) {
            if (activeBuild == null) {
                try { if (hooks != null) hooks.rollback(); }
                catch (Throwable rollback) { failure.addSuppressed(rollback); }
                try { if (payload != null) payload.close(); }
                catch (Throwable close) { failure.addSuppressed(close); }
                hooks = null;
                payload = null;
            }
            failure.printStackTrace();
            while ((failure instanceof InvocationTargetException
                    || failure instanceof java.util.concurrent.ExecutionException) && failure.getCause() != null) {
                failure = failure.getCause();
            }
            String message = failure.getMessage();
            System.setProperty(key, "ERROR|" + (message == null ? failure.getClass().getSimpleName() : message)
                    .replace('\n', ' ').replace('\r', ' '));
        }
    }

    private static void requirePending(java.util.function.BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean()) throw new IllegalStateException("Client loading was cancelled");
    }

    private static void installBridge(Path agentPath, ClassLoader gameLoader,
                                      Instrumentation instrumentation) throws Exception {
        if (bridgeJar == null) {
            byte[] embedded;
            try (JarFile agent = new JarFile(agentPath.toFile())) {
                var entry = agent.getJarEntry("matictf_runtime_bridge.jar");
                if (entry == null) throw new IllegalStateException("The loader has no runtime bridge");
                try (var input = agent.getInputStream(entry)) { embedded = input.readAllBytes(); }
            }
            Path bridgePath = agentPath.resolveSibling("matictf_runtime_bridge.jar");
            if (!Files.isRegularFile(bridgePath) || !MessageDigest.isEqual(
                    MessageDigest.getInstance("SHA-256").digest(embedded),
                    MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(bridgePath)))) {
                Path temporary = Files.createTempFile(agentPath.getParent(), "matictf-bridge-", ".jar");
                try {
                    Files.write(temporary, embedded);
                    Files.move(temporary, bridgePath, StandardCopyOption.REPLACE_EXISTING);
                } finally { Files.deleteIfExists(temporary); }
            }
            JarFile bridge = new JarFile(bridgePath.toFile());
            try { instrumentation.appendToBootstrapClassLoaderSearch(bridge); }
            catch (Throwable failure) { bridge.close(); throw failure; }
            bridgeJar = bridge;
        }
        // Fabric's Knot loader restricts new system-loader jars. Resolve the exact
        // bootstrap classes through the game loader before modifying any method.
        for (String name : new String[]{"HookCallback", "HookReturn", "HookDispatch", "HookDispatch$Handler"}) {
            String qualified = "dev.mccheat.attach." + name;
            Class<?> shared = Class.forName(qualified, true, null);
            if (Class.forName(qualified, false, gameLoader) != shared
                    || Class.forName(qualified, false, RuntimeAgent.class.getClassLoader()) != shared) {
                throw new IllegalStateException("The game cannot share the runtime bridge: " + qualified);
            }
        }
    }
}
