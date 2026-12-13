package dev.mccheat.check;

import dev.mccheat.ModConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Built by Olivia — https://discord.gg/TuYdwURgMH */
public final class PearlProfileCheck {
    public static void main(String[] arguments) throws Exception {
        Path root = Path.of(arguments[0]);
        Files.createDirectories(root);
        System.setProperty("fabric.configDir", root.toAbsolutePath().toString());
        ModConfig config = new ModConfig();
        config.setModuleEnabled("pearlCatch", true);
        config.setModuleSetting("pearlCatch", "chargeDelay", 6);
        config.setModuleEnabled("autoMace", true);
        config.save();
        Properties saved = new Properties();
        try (var reader = Files.newBufferedReader(root.resolve("matictf/profiles/default.properties"))) { saved.load(reader); }
        if (!saved.getProperty("moduleEnabled.pearlCatch").equals("false")) {
            throw new AssertionError("An in-flight one-shot activation survives restart in the saved profile");
        }
        if (!saved.getProperty("moduleSetting.pearlCatch.chargeDelay").equals("6.0")
                || !saved.getProperty("moduleEnabled.autoMace").equals("true")) throw new AssertionError("Persistent settings lost");
        if (!config.extraModules.get("pearlCatch")) throw new AssertionError("Saving cancelled the running activation");
        saved.setProperty("moduleEnabled.pearlCatch", "true");
        var apply = ModConfig.class.getDeclaredMethod("apply", Properties.class);
        apply.setAccessible(true);
        apply.invoke(config, saved);
        if (config.extraModules.get("pearlCatch")) throw new AssertionError("Legacy saved activation replays on load");
        System.out.println("PASS: one-shot activation is transient; delay and other modules persist; running state is unchanged");
    }
}
