package dev.mccheat.runtimecheck;

import dev.mccheat.InjectionBridge;
import dev.mccheat.attach.HookCallback;
import dev.mccheat.check.PearlAnticheatCheck;
import net.minecraft.client.MinecraftClient;

import java.nio.file.Path;

/** Test-only driver called after real vanilla ticks, after EXE attachment. */
public final class RuntimePearlCheck {
    private static PearlAnticheatCheck check;

    public static void start(String root, String output) throws Exception {
        if (!InjectionBridge.isActive()) throw new AssertionError("EXE has not activated the runtime");
        var count = InjectionBridge.class.getDeclaredField("activationCount");
        count.setAccessible(true);
        if (count.getInt(null) != 1) throw new AssertionError("Duplicate attachment registered another activation");
        if (!System.getProperty("matictf.runtime.namespace", "").equals("official")) {
            throw new AssertionError("Runtime anticheat test requires vanilla Minecraft");
        }
        java.nio.file.Files.createDirectories(Path.of(output));
        java.nio.file.Files.writeString(Path.of(output).resolve("runtime-activation.txt"),
                "activationCount=" + count.getInt(null) + "\nnamespace=" + System.getProperty("matictf.runtime.namespace")
                        + "\nhooks=" + System.getProperty("matictf.runtime.hooks") + "\npid=" + ProcessHandle.current().pid() + "\n");
        System.setProperty("matictf.pearlCheck.output", output);
        check = new PearlAnticheatCheck(Path.of(root));
    }

    public static void endTick(HookCallback callback) {
        if (check != null) check.tick(MinecraftClient.getInstance());
    }
}
