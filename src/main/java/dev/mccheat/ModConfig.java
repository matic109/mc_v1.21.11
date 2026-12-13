package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

public final class ModConfig {
    public boolean aimAssist = false;
    public boolean triggerBot = false;
    public boolean playerEsp = false;
    public boolean targetHud = true;
 // The module list on screen (the "HUD" module under Visuals).
 public boolean hud = true;
    public double aimRange = 4.5;
    public double aimStrength = 0.18;
    public double aimFov = 12.0;
    public double triggerRange = 4.5;
    public double playerEspRange = 64.0;
    public int triggerDelayMs = 120;
    public int targetHudDurationMs = 1800;
    /** GLFW key code of the menu key; Right Shift so existing configs keep working. */
    public int guiKey = 344;
    public String theme = "orange";
    public String activeProfile = "default";
    public float hudX = -1f;
    public float hudY = -1f;
    public boolean hudPositioned = false;
 public float fpsX = -1f;
 public float fpsY = -1f;
 public boolean fpsPositioned = false;
    /** Last GUI state, restored the next time the menu is opened. */
    public String uiPage = "Combat";
    public String uiExpandedModules = "";
    public double uiScroll = 0.0;
    public int uiConfigScroll = 0;
    public final Map<String, Boolean> extraModules = new LinkedHashMap<>();
    public final Map<String, Double> moduleSettings = new LinkedHashMap<>();
    public final Map<String, Integer> moduleKeybinds = new LinkedHashMap<>();

    public ModConfig() {
        for (ModuleCatalog.Module module : ModuleCatalog.ALL) {
            if (!isLegacyModule(module.id())) {
                extraModules.put(module.id(), false);
            }
            moduleKeybinds.put(module.id(), 0);
            for (ModuleCatalog.Setting setting : module.settings()) {
                moduleSettings.put(module.id() + "." + setting.key(), setting.initial());
            }
        }
    }

    // --- Storage locations -------------------------------------------------

    private static Path baseDir() {
        return configDirectory().resolve("matictf");
    }

    private static Path configDirectory() {
        String configured = System.getProperty("fabric.configDir");
        return configured == null ? MinecraftClient.getInstance().runDirectory.toPath().resolve("config")
                : Path.of(configured);
    }

    private static Path profilesDir() {
        return baseDir().resolve("profiles");
    }

    private static Path activeFile() {
        return baseDir().resolve("active.txt");
    }

    // --- Profile management -------------------------------------------------

    /** Every profile file currently on disk, sorted by name. */
    public List<String> listProfiles() {
        Path dir = profilesDir();
        if (!Files.isDirectory(dir)) return new ArrayList<>();
        List<String> names = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            stream.filter(Files::isRegularFile)
                    .map(Path::getFileName)
                    .map(Path::toString)
                    .filter(file -> file.toLowerCase(Locale.ROOT).endsWith(".properties"))
                    .map(file -> file.substring(0, file.length() - ".properties".length()))
                    .forEach(names::add);
        } catch (Exception ignored) { }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    /** Trims a user supplied name into something safe to use as a file name. */
    public static String normalizeProfileName(String raw) {
        if (raw == null) return "";
        String name = raw.trim().replaceAll("[\\\\/:*?\"<>|]", "").replaceAll("\\s+", " ");
        if (name.length() > 32) name = name.substring(0, 32).trim();
        return name;
    }

    /** Creates a new profile with the current settings and makes it active. */
    public String createProfile(String rawName) {
        String base = normalizeProfileName(rawName);
        if (base.isEmpty()) base = "config";

        Set<String> taken = new HashSet<>();
        for (String existing : listProfiles()) taken.add(existing.toLowerCase(Locale.ROOT));

        String name = base;
        int suffix = 2;
        while (taken.contains(name.toLowerCase(Locale.ROOT))) {
            name = base + " " + suffix;
            suffix++;
        }

        activeProfile = name;
        save();
        Notifications.configCreated(name);
        return name;
    }

    /** Writes the current settings into the active profile file. */
    public void save() {
        writeActiveName();
        writeProfile(activeProfile);
    }

    /** Saves the current settings under a specific name (creating it if needed). */
    public void saveProfile(String rawName) {
        String name = normalizeProfileName(rawName);
        if (name.isEmpty()) return;
        activeProfile = name;
        save();
        Notifications.configSaved(name);
    }

    /** Loads the given profile and makes it active. */
    public void loadProfile(String rawName) {
        String name = normalizeProfileName(rawName);
        if (name.isEmpty()) return;
        Path file = profilesDir().resolve(name + ".properties");
        if (!Files.isRegularFile(file)) return;
        Properties p = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            p.load(reader);
            apply(p);
        } catch (Exception ignored) { return; }
        activeProfile = name;
        writeActiveName();
        Notifications.configLoaded(name);
    }

    /** Deletes a profile file; the active profile falls back to another one. */
    public void deleteProfile(String rawName) {
        String name = normalizeProfileName(rawName);
        if (name.isEmpty()) return;
        try {
            Files.deleteIfExists(profilesDir().resolve(name + ".properties"));
        } catch (Exception ignored) { }
        Notifications.configDeleted(name);
        if (!name.equalsIgnoreCase(activeProfile)) return;

        List<String> remaining = listProfiles();
        if (remaining.isEmpty()) {
            activeProfile = "default";
            save();
        } else {
            loadProfile(remaining.get(0));
        }
    }

    private void writeProfile(String name) {
        String safe = normalizeProfileName(name);
        if (safe.isEmpty()) safe = "default";
        try {
            Files.createDirectories(profilesDir());
            try (Writer writer = Files.newBufferedWriter(profilesDir().resolve(safe + ".properties"))) {
                snapshot().store(writer, "Matictf profile: " + safe);
            }
        } catch (Exception ignored) { }
    }

    private void writeActiveName() {
        try {
            Files.createDirectories(baseDir());
            Files.writeString(activeFile(), activeProfile);
        } catch (Exception ignored) { }
    }

    private String readActiveName() {
        try {
            if (!Files.isRegularFile(activeFile())) return "";
            return normalizeProfileName(Files.readString(activeFile()));
        } catch (Exception ignored) {
            return "";
        }
    }

    // --- Loading ------------------------------------------------------------

    public void load() {
        removeLegacyConfigs();

        List<String> profiles = listProfiles();
        String saved = readActiveName();
        if (!saved.isEmpty() && profiles.stream().anyMatch(p -> p.equalsIgnoreCase(saved))) {
            activeProfile = profiles.stream().filter(p -> p.equalsIgnoreCase(saved)).findFirst().orElse(saved);
        } else if (!profiles.isEmpty()) {
            activeProfile = profiles.get(0);
        } else {
            activeProfile = "default";
        }

        loadProfile(activeProfile);
        if (!Files.isRegularFile(profilesDir().resolve(activeProfile + ".properties"))) {
            save();
        }
    }

    /** Deletes config files written by older builds of this client. */
    private static void removeLegacyConfigs() {
        Path configDir = configDirectory();
        try {
            Files.deleteIfExists(configDir.resolve("anticheat-test.properties"));
        } catch (Exception ignored) { }
        deleteTree(configDir.resolve("anticheat-test"));
    }

    private static void deleteTree(Path dir) {
        if (!Files.exists(dir)) return;
        try (Stream<Path> stream = Files.walk(dir)) {
            stream.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (Exception ignored) { }
            });
        } catch (Exception ignored) { }
    }

    private void apply(Properties p) {
        aimAssist = Boolean.parseBoolean(p.getProperty("aimAssist", "false"));
        triggerBot = Boolean.parseBoolean(p.getProperty("triggerBot", "false"));
        playerEsp = Boolean.parseBoolean(p.getProperty("playerEsp", "false"));
        targetHud = Boolean.parseBoolean(p.getProperty("targetHud", "true"));
 hud = Boolean.parseBoolean(p.getProperty("hud", "true"));
        aimRange = Double.parseDouble(p.getProperty("aimRange", "4.5"));
        aimStrength = Double.parseDouble(p.getProperty("aimStrength", "0.18"));
        aimFov = Double.parseDouble(p.getProperty("aimFov", "12.0"));
        triggerRange = Double.parseDouble(p.getProperty("triggerRange", "4.5"));
        playerEspRange = Double.parseDouble(p.getProperty("playerEspRange", "64.0"));
        triggerDelayMs = Integer.parseInt(p.getProperty("triggerDelayMs", "120"));
        targetHudDurationMs = Integer.parseInt(p.getProperty("targetHudDurationMs", "1800"));
        try {
            guiKey = Integer.parseInt(p.getProperty("guiKey", "344"));
        } catch (NumberFormatException ignored) {
            guiKey = 344;
        }
        // GLFW key codes end at KEY_LAST (348); anything else means the file was hand-edited.
        if (guiKey < 0 || guiKey > 348) guiKey = 344;
        theme = p.getProperty("theme", "orange");
        hudPositioned = Boolean.parseBoolean(p.getProperty("hudPositioned", "false"));
        hudX = Float.parseFloat(p.getProperty("hudX", "-1"));
        hudY = Float.parseFloat(p.getProperty("hudY", "-1"));
 fpsPositioned = Boolean.parseBoolean(p.getProperty("fpsPositioned", "false"));
 fpsX = Float.parseFloat(p.getProperty("fpsX", "-1"));
 fpsY = Float.parseFloat(p.getProperty("fpsY", "-1"));
        uiPage = p.getProperty("uiPage", "Combat");
        uiExpandedModules = p.getProperty("uiExpandedModules", "");
        uiScroll = Double.parseDouble(p.getProperty("uiScroll", "0"));
        uiConfigScroll = Integer.parseInt(p.getProperty("uiConfigScroll", "0"));

        for (Map.Entry<String, Boolean> entry : extraModules.entrySet()) {
            entry.setValue(Boolean.parseBoolean(p.getProperty("moduleEnabled." + entry.getKey(), "false")));
        }
        // A saved profile describes settings, not a queued throwable activation.
        extraModules.put("pearlCatch", false);
        for (Map.Entry<String, Double> entry : moduleSettings.entrySet()) {
            entry.setValue(Double.parseDouble(p.getProperty("moduleSetting." + entry.getKey(), Double.toString(entry.getValue()))));
        }
        // Older versions stored the cooldown bounds under delayMin/delayMax as percentages. Move
        // them onto the dedicated cooldown keys once, then give the millisecond delay pair its new
        // defaults instead of re-reading those percentages as delays.
        String cooldownMinKey = "triggerBot.cooldownMin";
        String cooldownMaxKey = "triggerBot.cooldownMax";
        if (!p.containsKey("moduleSetting." + cooldownMinKey)) {
            double legacyMin = moduleSettings.getOrDefault("triggerBot.delayMin", 78.0);
            double legacyMax = moduleSettings.getOrDefault("triggerBot.delayMax", 100.0);
            moduleSettings.put(cooldownMinKey, clamp(legacyMin, 78.0, 30.0, 100.0));
            moduleSettings.put(cooldownMaxKey, clamp(legacyMax, 100.0, 30.0, 100.0));
            moduleSettings.put("triggerBot.delayMin", 25.0);
            moduleSettings.put("triggerBot.delayMax", 75.0);
        }
        clampSetting("triggerBot.delayMin", 25.0, 0.0, 300.0);
        clampSetting("triggerBot.delayMax", 75.0, 0.0, 300.0);
        clampSetting(cooldownMinKey, 78.0, 30.0, 100.0);
        clampSetting(cooldownMaxKey, 100.0, 30.0, 100.0);
        // Existing W/S-Tap settings used zero as their no-delay default; give the new
        // duration controls a short usable duration while preserving any chosen positive value.
        if (moduleSettings.getOrDefault("wTap.delay", 80.0) <= 0.0) moduleSettings.put("wTap.delay", 80.0);
        if (moduleSettings.getOrDefault("sTap.delay", 100.0) <= 0.0) moduleSettings.put("sTap.delay", 100.0);
        for (Map.Entry<String, Integer> entry : moduleKeybinds.entrySet()) {
            entry.setValue(Integer.parseInt(p.getProperty("moduleKeybind." + entry.getKey(), "0")));
        }
    }

    /** Keeps one stored slider inside the range its setting currently declares. */
    private void clampSetting(String key, double fallback, double min, double max) {
        double value = moduleSettings.getOrDefault(key, fallback);
        if (!Double.isFinite(value)) value = fallback;
        moduleSettings.put(key, Math.max(min, Math.min(max, value)));
    }

    private static double clamp(double value, double fallback, double min, double max) {
        if (!Double.isFinite(value)) value = fallback;
        return Math.max(min, Math.min(max, value));
    }

    private Properties snapshot() {
        Properties p = new Properties();
        p.setProperty("aimAssist", Boolean.toString(aimAssist));
        p.setProperty("triggerBot", Boolean.toString(triggerBot));
        p.setProperty("playerEsp", Boolean.toString(playerEsp));
        p.setProperty("targetHud", Boolean.toString(targetHud));
 p.setProperty("hud", Boolean.toString(hud));
        p.setProperty("aimRange", Double.toString(aimRange));
        p.setProperty("aimStrength", Double.toString(aimStrength));
        p.setProperty("aimFov", Double.toString(aimFov));
        p.setProperty("triggerRange", Double.toString(triggerRange));
        p.setProperty("playerEspRange", Double.toString(playerEspRange));
        p.setProperty("triggerDelayMs", Integer.toString(triggerDelayMs));
        p.setProperty("targetHudDurationMs", Integer.toString(targetHudDurationMs));
        p.setProperty("guiKey", Integer.toString(guiKey));
        p.setProperty("theme", theme);
        p.setProperty("hudPositioned", Boolean.toString(hudPositioned));
        p.setProperty("hudX", Float.toString(hudX));
        p.setProperty("hudY", Float.toString(hudY));
 p.setProperty("fpsPositioned", Boolean.toString(fpsPositioned));
 p.setProperty("fpsX", Float.toString(fpsX));
 p.setProperty("fpsY", Float.toString(fpsY));
        p.setProperty("uiPage", uiPage);
        p.setProperty("uiExpandedModules", uiExpandedModules);
        p.setProperty("uiScroll", Double.toString(uiScroll));
        p.setProperty("uiConfigScroll", Integer.toString(uiConfigScroll));
        for (Map.Entry<String, Boolean> entry : extraModules.entrySet()) {
            p.setProperty("moduleEnabled." + entry.getKey(), Boolean.toString(!entry.getKey().equals("pearlCatch") && entry.getValue()));
        }
        for (Map.Entry<String, Double> entry : moduleSettings.entrySet()) {
            p.setProperty("moduleSetting." + entry.getKey(), Double.toString(entry.getValue()));
        }
        for (Map.Entry<String, Integer> entry : moduleKeybinds.entrySet()) {
            p.setProperty("moduleKeybind." + entry.getKey(), Integer.toString(entry.getValue()));
        }
        return p;
    }

    private static boolean isLegacyModule(String id) {
        return id.equals("aimAssist") || id.equals("triggerBot") || id.equals("playerEsp") || id.equals("targetHud")
 || id.equals("hud");
    }

    public boolean moduleEnabled(String id) {
        if (!InjectionBridge.isActive()) return false;
        return switch (id) {
            case "aimAssist" -> aimAssist;
            case "triggerBot" -> triggerBot;
            case "playerEsp" -> playerEsp;
            case "targetHud" -> targetHud;
 case "hud" -> hud;
            default -> extraModules.getOrDefault(id, false);
        };
    }

    public void setModuleEnabled(String id, boolean enabled) {
        switch (id) {
            case "aimAssist" -> aimAssist = enabled;
            case "triggerBot" -> triggerBot = enabled;
            case "playerEsp" -> playerEsp = enabled;
            case "targetHud" -> targetHud = enabled;
 case "hud" -> hud = enabled;
            default -> extraModules.put(id, enabled);
        }
    }

    public int moduleKeybind(String id) {
        return moduleKeybinds.getOrDefault(id, 0);
    }

    public void setModuleKeybind(String id, int keyCode) {
        moduleKeybinds.put(id, keyCode);
    }

    public boolean moduleBoolSetting(String id, String key, boolean fallback) {
        Double val = moduleSettings.get(id + "." + key);
        return val != null ? val > 0.5 : fallback;
    }

    public void setModuleBoolSetting(String id, String key, boolean value) {
        setModuleSetting(id, key, value ? 1.0 : 0.0);
    }

    public double getModuleSetting(String id, String key, double fallback) {
        Double configured = moduleSettings.get(id + "." + key);
        if (configured != null) return configured;
        if (id.equals("aimAssist")) return switch (key) { case "range" -> aimRange; case "fov" -> aimFov; case "smooth" -> aimStrength; default -> fallback; };
        if (id.equals("triggerBot")) return switch (key) {
            case "range" -> triggerRange;
            case "delay" -> triggerDelayMs;
            case "delayMin" -> 80.0;
            case "delayMax" -> 90.0;
            default -> fallback;
        };
        if (id.equals("playerEsp") && key.equals("range")) return playerEspRange;
        if (id.equals("targetHud") && key.equals("duration")) return targetHudDurationMs;
        return moduleSettings.getOrDefault(id + "." + key, fallback);
    }

    public void setModuleSetting(String id, String key, double value) {
        if (id.equals("aimAssist")) {
            switch (key) { case "range" -> aimRange = value; case "fov" -> aimFov = value; case "smooth" -> aimStrength = value; }
        } else if (id.equals("triggerBot")) {
            switch (key) { case "range" -> triggerRange = value; case "delay" -> triggerDelayMs = (int)value; }
        } else if (id.equals("playerEsp") && key.equals("range")) playerEspRange = value;
        else if (id.equals("targetHud") && key.equals("duration")) targetHudDurationMs = (int)value;
        moduleSettings.put(id + "." + key, value);
    }
}
