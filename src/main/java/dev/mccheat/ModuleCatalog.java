package dev.mccheat;

import java.util.List;

public final class ModuleCatalog {
    /** {@code row} groups sliders onto one line: 0 means the setting gets its own row. */
    public record Setting(String key, String label, boolean isBoolean, double min, double max, double initial, String unit, int row, List<String> options) {
        public static Setting slider(String key, String label, double min, double max, double initial, String unit) {
            return new Setting(key, label, false, min, max, initial, unit, 0, List.of());
        }
        public static Setting slider(String key, String label, double min, double max, double initial, String unit, int row) {
            return new Setting(key, label, false, min, max, initial, unit, row, List.of());
        }
        public static Setting toggle(String key, String label, boolean initial) {
            return new Setting(key, label, true, 0, 1, initial ? 1.0 : 0.0, "", 0, List.of());
        }
        /** A cycling choice: the stored value is the index into {@code options}. */
        public static Setting choice(String key, String label, List<String> options, String initial) {
            int index = Math.max(0, options.indexOf(initial));
            return new Setting(key, label, false, 0, Math.max(0, options.size() - 1), index, "", 0, List.copyOf(options));
        }
        public boolean isChoice() {
            return !options.isEmpty();
        }
        public String optionName(double value) {
            int index = (int) Math.round(value);
            if (index < 0 || index >= options.size()) index = 0;
            return options.get(index);
        }
    }
    public record Module(String id, String category, String name, String detail, boolean risky, List<Setting> settings) {
        public List<Setting> visibleSettings(ModConfig config) {
            return settings;
        }
    }

    public static final List<Module> ALL = List.of(
            // ==================== COMBAT ====================
            module("aimAssist", "Combat", "AimAssist", "Smoothly tracks target players with customized rotation", false,
                    toggle("clickAim", "Click Aim", false),
                    toggle("strafeIncrease", "Strafe Increase", true),
                    setting("range", "Range", 2.0, 8.0, 4.5, "m"),
                    setting("fov", "FOV", 5.0, 90.0, 20.0, "°"),
                    setting("strength", "Strength", 0.1, 3.0, 1.0, "x"),
                    setting("smooth", "Smoothness", 1.0, 20.0, 6.0, ""),
                    setting("aimHeight", "Aim Height", 0.0, 100.0, 100.0, "%"),
                    toggle("predict", "Predict Motion", true),
                    setting("predictTicks", "Prediction Ticks", 0.0, 5.0, 1.0, ""),
                    toggle("sortDistance", "Sort By Distance", true),
                    toggle("ignoreWalls", "Ignore Walls", false),
                    toggle("horizontalOnly", "Horizontal Only", false)),

            module("autoMace", "Combat", "AutoMace", "Lands a mace slam on the target you aim at during a fall", false,
                    setting("minFall", "Min Fall Distance", 1.0, 10.0, 3.0, " blocks"),
                    setting("attackDelay", "Attack Delay", 0.0, 500.0, 100.0, " ms"),
                    setting("densityThreshold", "Density Threshold", 1.0, 20.0, 7.0, " blocks"),
                    toggle("targetPlayers", "Target Players", true),
                    toggle("targetMobs", "Target Mobs", false),
                    toggle("stunSlam", "Stun Slam", false),
                    toggle("twoTickStunSlam", "Hold Axe Before Slam", true),
                    setting("axeShowTicks", "Axe Show Ticks", 1.0, 4.0, 1.0, " ticks"),
                    toggle("onlyAxe", "Only Axe", false),
                    toggle("chainSlams", "Chain Slams", true),
                    setting("slamMinFall", "Slam Min Fall", 0.5, 10.0, 1.5, " blocks"),
                    toggle("autoSwitchMace", "Auto Switch Mace", true),
                    toggle("detectMace", "Detect Mace", true),
                    toggle("requireFullCooldown", "Require Full Cooldown", true),
                    toggle("stayOnMace", "Stay On Mace", false)),

            module("breachSwap", "Combat", "BreachSwap", "Swaps to a Breach mace for the hit and straight back afterwards", true,
                    toggle("silent", "Silent Swap", true)),

            module("attributeSwap", "Combat", "Lunge Swap", "Lunges forward with the Lunge spear in your hotbar as soon as the attack bar allows it, then swaps back and switches itself off", true,
                    ModuleCatalog.Setting.choice("mode", "Mode", List.of("Swap", "Silent"), "Swap"),
                    toggle("swapBack", "Swap Back", true),
                    setting("swapBackDelay", "Swap Back Delay", 1.0, 20.0, 1.0, " ticks")),

            module("pearlCatch", "Combat", "PearlCatch", "Throws one pearl and one wind charge, then restores your slot and view; zero delay uses the next tick", false,
                    toggle("straightUp", "Straight Up", false),
                    setting("chargeDelay", "Charge Delay", 0.0, 6.0, 1.0, " ticks"),
                    setting("minPitch", "Min Pitch", 0.0, 90.0, 45.0, "°")),

            module("autoAggroPearl", "Combat", "Auto Aggro Pearl", "Throws an ender pearl at pearls other players throw", true,
                    setting("range", "Max Distance", 8.0, 48.0, 24.0, "m"),
                    setting("leadTime", "Target Lead", 0.0, 10.0, 3.0, " ticks"),
                    toggle("predict", "Predict Motion", true),
                    toggle("swapBack", "Swap Back", true)),

            module("bowAimbot", "Combat", "BowAimbot", "Aims bows, crossbows and throwables at the best target with ballistic lead", false,
                    ModuleCatalog.Setting.choice("priority", "Priority", List.of("Angle+Dist", "Distance", "Angle", "Health"), "Angle+Dist"),
                    toggle("predict", "Predict", true),
                    setting("predictStrength", "Predict Strength", 0.0, 2.0, 1.0, "x"),
                    setting("range", "Range", 5.0, 100.0, 40.0, "m"),
                    toggle("silent", "Silent", true),
                    toggle("autoFire", "Auto Fire", false),
                    setting("smoothTicks", "Smooth Ticks", 1.0, 30.0, 8.0, " ticks"),
                    toggle("players", "Players", true),
                    toggle("hostileMobs", "Hostile Mobs", true),
                    toggle("passiveMobs", "Passive Mobs", false)),

            module("autoClicker", "Combat", "Auto Clicker", "Simulates realistic high-speed clicking patterns", false,
                    setting("cps", "Clicks Per Second", 6.0, 20.0, 14.0, " CPS"),
                    setting("jitter", "Jitter Amount", 0.0, 5.0, 0.5, ""),
                    toggle("holdMode", "Hold Mode", true),
                    toggle("cooldownSync", "Cooldown Sync", false),
                    toggle("breakBlocks", "Break Blocks", false)),

            module("autoJumpReset", "Combat", "Auto Jump Reset", "Performs jump reset right before taking knockback", false,
                    setting("timing", "Pre-hit Timing", 0.0, 6.0, 2.0, " ticks"),
                    setting("chance", "Success Chance", 50.0, 100.0, 95.0, "%"),
                    toggle("sprintReset", "Sprint Reset", true)),

            module("autoTotem", "Combat", "AutoTotem", "Equips a totem into the offhand cleanly and instantly", true,
                    toggle("pauseInputs", "Pause Inputs", true),
                    setting("cooldownMs", "Cooldown", 50.0, 500.0, 200.0, " ms")),

            module("autoCrystal", "Combat", "Auto Crystal", "Places a crystal on the block under the crosshair, one tick behind Auto Hit Crystal", false,
                    setting("range", "Place Range", 2.0, 6.0, 4.5, "m"),
                    toggle("onlyOnRightClick", "Only On Right Click", true),
                    toggle("preferOffhand", "Prefer Offhand", true),
                    toggle("autoSwap", "Auto Swap", true),
                    toggle("excludeBedrock", "Exclude Bedrock", false),
                    toggle("requireHoldingCrystal", "Require Holding Crystal", false),
                    toggle("requireHoldingWeapon", "Require Holding Weapon", false),
                    setting("minSideHeight", "Min Side Height", 0.0, 1.0, 0.5, ""),
                    toggle("pauseOnBlocks", "Pause When Holding Items", true)),

            module("crystalAura", "Combat", "Crystal Aura", "Places and breaks end crystals at the crosshair while the use key is held", true,
                    setting("placeDelay", "Place Delay", 0.0, 20.0, 2.0, " ticks"),
                    setting("breakDelay", "Break Delay", 0.0, 20.0, 0.0, " ticks"),
                    toggle("place", "Place Crystals", true),
                    toggle("break", "Break Crystals", true)),

            module("autoXp", "Combat", "Auto XP", "Throws experience bottles downwards to repair armor", false,
                    setting("durability", "Repair Below", 10.0, 90.0, 45.0, "%"),
                    setting("speed", "Throw Delay", 1.0, 10.0, 2.0, " ticks"),
                    toggle("lookDown", "Look Down", true),
                    toggle("autoStop", "Auto Stop", true)),

            module("autoHotbar", "Combat", "Auto Hotbar", "Keeps weapons and consumables in optimal hotbar slots", false,
                    setting("swapDelay", "Swap Delay", 0.0, 10.0, 1.0, " ticks"),
                    toggle("autoSword", "Sword First", true),
                    toggle("autoPotions", "Keep Pots Ready", true)),

            module("anchorMacro", "Combat", "Anchor Macro", "Places, charges and detonates respawn anchors, with a humanized silent-aim Anchor Aura", false,
                    ModuleCatalog.Setting.choice("activation", "Activation", List.of("Hold", "Click"), "Hold"),
                    ModuleCatalog.Setting.choice("activateKey", "Activate Key", List.of("Mouse Right", "Mouse Left", "Mouse Middle", "None"), "Mouse Right"),
                    ModuleCatalog.Setting.choice("placeKey", "Place Key", List.of("None", "Mouse Left", "Mouse Right", "Mouse Middle"), "None"),
                    setting("switchDelay", "Switch Delay", 0.0, 20.0, 0.0, " ticks"),
                    setting("glowstoneDelay", "Glowstone Delay", 0.0, 20.0, 0.0, " ticks"),
                    setting("explodeDelay", "Explode Delay", 0.0, 20.0, 0.0, " ticks"),
                    setting("totemSlot", "Detonate Slot", 1.0, 9.0, 1.0, ""),
                    toggle("fastMode", "Fast Mode", false),
                    toggle("doubleAnchor", "Double Anchor", false),
                    ModuleCatalog.Setting.choice("doubleAnchorCondition", "Double Condition", List.of("Always", "Hold Slot", "Key Bind"), "Always"),
                    setting("doubleAnchorCount", "Double Anchor Count", 2.0, 5.0, 2.0, ""),
                    toggle("switchBack", "Switch Back", true),
                    setting("switchBackDelay", "Switch Back Delay", 0.0, 20.0, 5.0, " ticks"),
                    toggle("pauseOnKill", "Pause On Kill", true),
                    setting("pauseTime", "Pause Time", 0.5, 10.0, 2.0, " s"),
                    toggle("anchorAura", "Anchor Aura", false),
                    toggle("auraAutoExplode", "Aura Auto Explode", true),
                    setting("auraRange", "Aura Range", 1.5, 6.0, 4.5, " m"),
                    setting("auraTurnSpeed", "Aura Turn Speed", 5.0, 140.0, 32.0, "°/tick"),
                    setting("auraCurve", "Aura Speed Curve", 0.10, 1.00, 0.25, ""),
                    setting("auraArc", "Aura Arc", 0.0, 100.0, 55.0, "%"),
                    setting("auraJitter", "Aura Jitter", 0.0, 4.0, 1.15, "°")),

            module("autoHitCrystal", "Combat", "Auto Hit Crystal", "Attacks end crystals instantly with 2-tick synchronization", true,
                    setting("range", "Hit Range", 1.0, 6.0, 4.5, "m"),
                    ModuleCatalog.Setting.choice("targetMode", "Target Mode", List.of("Crosshair", "Closest"), "Crosshair"),
                    toggle("onlyOnRightClick", "Only On Right Click", true),
                    toggle("requireHoldingCrystal", "Require Holding Crystal", false),
                    toggle("requireHoldingWeapon", "Require Holding Weapon", false)),

            module("autoInventoryTotem", "Combat", "Auto Inventory Totem", "Moves totems from main inventory into hotbar", false,
                    toggle("reserveSlot", "Reserve Slot", true),
                    setting("totemSlot", "Totem Slot", 1.0, 9.0, 7.0, ""),
                    toggle("humanize", "Humanize", true),
                    setting("minReaction", "Min Reaction", 10.0, 300.0, 77.0, "ms"),
                    setting("maxReaction", "Max Reaction", 50.0, 500.0, 200.0, "ms"),
                    setting("swapSpacing", "Swap Spacing", 0.0, 10.0, 1.0, " ticks"),
                    toggle("clicksOnlyWhenIdle", "Clicks Only When Idle", false),
                    toggle("moveBypass", "Move Bypass", true),
                    toggle("closeAfterSwap", "Close After Swap", true),
                    toggle("panicReequip", "Panic Re-equip", true),
                    toggle("offhandViaHandSwap", "Off-hand Via Hand Swap", true)),

            module("reach", "Combat", "Reach", "Increases client attack and interaction distance", true,
                    setting("reach", "Combat Reach", 3.0, 6.0, 3.8, "m"),
                    toggle("sprintOnly", "Only Sprinting", false),
                    toggle("throughBlocks", "Through Blocks", false)),

            module("triggerBot", "Combat", "Trigger Bot", "Attacks when the crosshair target is in reach and cooldown passes a randomized threshold", false,
                    toggle("stickyTarget", "Sticky Target", false),
                    toggle("weaponOnly", "Weapon Only", true),
                    toggle("requireLeftClick", "Require Left Click", false),
                    toggle("ignoreFirstClick", "Ignore First Click", true),
                    toggle("pauseOnMining", "Pause On Mining", false),
                    toggle("pauseInGui", "Pause in GUI", true),
                    setting("delayMin", "Min Delay", 0.0, 300.0, 25.0, " ms", 1),
                    setting("delayMax", "Max Delay", 0.0, 300.0, 75.0, " ms", 1),
                    setting("cooldownMin", "Min Cooldown", 30.0, 100.0, 78.0, "%", 2),
                    setting("cooldownMax", "Max Cooldown", 30.0, 100.0, 100.0, "%", 2),
                    ModuleCatalog.Setting.choice("critTiming", "Criticals Timing", List.of("None", "Smart"), "None"),
                    toggle("antiLag", "Anti-Lag", false),
                    setting("missChance", "Miss Chance", 0.0, 100.0, 0.0, "%")),

            module("spearMaceDTap", "Combat", "SpearMaceDTap", "Hits a falling target with a spear first, then swaps to a Density mace for the slam", true,
                    ModuleCatalog.Setting.choice("mode", "Mode", List.of("Auto", "On Attack"), "Auto"),
                    setting("minFall", "Min Fall Distance", 1.5, 15.0, 2.5, " blocks"),
                    setting("swapDelay", "Swap Delay", 1.0, 4.0, 1.0, " ticks"),
                    setting("range", "Range", 2.0, 4.5, 3.3, "m"),
                    toggle("autoUnglide", "Auto Un-Glide", true),
                    toggle("preferPiercing", "Prefer Piercing", true),
                    toggle("swapBack", "Swap Back", true),
                    toggle("targetPlayers", "Target Players", true),
                    toggle("targetMobs", "Target Mobs", false)),

            module("instaCart", "Combat", "InstaCart", "Places a rail and a TNT minecart with silent aim, then fires a bow into it", true,
                    ModuleCatalog.Setting.choice("spot", "Spot", List.of("Auto", "Crosshair", "Target"), "Auto"),
                    setting("targetRange", "Target Range", 2.0, 10.0, 6.0, "m"),
                    setting("drawTicks", "Draw Ticks", 3.0, 20.0, 5.0, " ticks"),
                    toggle("shoot", "Shoot", true),
                    toggle("swapBack", "Swap Back", true)),

            module("blink", "Combat", "Blink", "Holds outgoing packets back and releases them in bursts so the server sees you lag behind", true,
                    ModuleCatalog.Setting.choice("mode", "Mode", List.of("Pulse", "Hold"), "Pulse"),
                    setting("delayMin", "Min Delay", 50.0, 2000.0, 100.0, " ms", 1),
                    setting("delayMax", "Max Delay", 50.0, 2000.0, 500.0, " ms", 1)),

            module("wTap", "Combat", "W-Tap", "Releases W for the configured duration, then resumes forward movement", false,
                    setting("delay", "Tap Duration", 0.0, 500.0, 80.0, "ms")),

            module("sTap", "Combat", "S-Tap", "Holds S for the configured duration, then resumes forward movement", false,
                    setting("delay", "Tap Duration", 0.0, 500.0, 100.0, "ms")),

            module("autoShieldBreaker", "Combat", "AutoShieldBreaker", "Swaps to an axe when the target raises a shield, then hands the slot back", false,
                    ModuleCatalog.Setting.choice("mode", "Mode", List.of("Swap", "Silent"), "Swap"),
                    setting("delay", "Delay", 0.0, 1000.0, 0.0, "ms"),
                    toggle("swapBack", "Swap Back", true),
                    setting("swapBackDelay", "Swap Back Delay", 0.0, 1000.0, 150.0, "ms"),
                    toggle("stun", "Stun", true),
                    setting("hitDelay", "Hit Delay", 0.0, 500.0, 100.0, "ms")),


            module("crystalOptimizer", "Combat", "Crystal Optimizer", "Quietly swaps to a crystal or obsidian on left click depending on the targeted block", false,
                    toggle("holdTrigger", "Hold Trigger", false),
                    setting("cooldown", "Cooldown", 0.0, 1000.0, 200.0, "ms"),
                    toggle("excludeBedrock", "Exclude Bedrock", false),
                    toggle("onCrystal", "On Crystal", true),
                    toggle("onObsidian", "On Obsidian", true),
                    toggle("onlySelected", "Only Selected", true),
                    toggle("onAny", "On Any", false),
                    toggle("onEmpty", "On Empty", true),
                    toggle("onSword", "On Sword", true),
                    toggle("onCrystalItem", "On Crystal Item", true),
                    toggle("onObsidianItem", "On Obsidian Item", true),
                    toggle("onTotem", "On Totem", true),
                    toggle("onGlowstone", "On Glowstone", true),
                    toggle("onAnchor", "On Anchor", true)),

            // ==================== VISUALS ====================
 module("hud", "Visuals", "HUD", "On-screen module list; drag it around and it flips to hug the nearest edge", false,
 toggle("shadow", "Text Shadow", true)),

            module("targetHud", "Visuals", "Target HUD", "Displays opponent health, avatar, and equipment overlay", false,
                    setting("duration", "Display Duration", 500.0, 5000.0, 1800.0, "ms"),
                    toggle("showArmor", "Show Armor", true),
                    toggle("showSkin", "Show Avatar", true),
                    toggle("showPing", "Show Ping", true)),

            module("playerEsp", "Visuals", "ESP", "Boxes around players and mobs with fill, health and name tags", false,
                    ModuleCatalog.Setting.choice("mode", "Mode", List.of("Box", "Corners"), "Box"),
                    ModuleCatalog.Setting.choice("colorMode", "Color Mode", List.of("Theme", "Per Type"), "Theme"),
                    toggle("showMobs", "Show Mobs", false),
                    toggle("fill", "Fill", true),
                    toggle("health", "Health", true),
                    toggle("names", "Names", true),
                    toggle("border", "Border", true),
                    setting("outlineThickness", "Outline Thickness", 1.0, 3.0, 1.0, "px"),
                    setting("cornerGap", "Corner Gap", 0.0, 90.0, 50.0, "%"),
                    toggle("tagDistance", "Tag Distance", true),
                    toggle("tagHealth", "Tag Health", true),
                    toggle("tagItem", "Tag Item", true),
                    setting("range", "Range", 16.0, 128.0, 64.0, "m")),

            module("tracers", "Visuals", "Tracers", "Draws line indicators directly to nearby enemy players", false,
                    setting("thickness", "Line Thickness", 0.5, 3.0, 1.2, "px"),
                    setting("range", "Max Distance", 16.0, 128.0, 64.0, "m"),
                    toggle("drawFromCenter", "From Crosshair", false)),

            module("nametags", "Visuals", "NameTags", "Renders custom distance, health, and equipment tags", false,
                    setting("scale", "Tag Scale", 0.5, 2.0, 1.0, "x"),
                    toggle("showHealth", "Show Health", true),
                    toggle("showDistance", "Show Distance", true),
                    toggle("showEnchants", "Show Enchants", true)),

            module("chams", "Visuals", "Chams", "Glowing outline around players, mobs, crystals and items with several colour modes", false,
                    ModuleCatalog.Setting.choice("colorMode", "Color Mode", Chams.colorModes(), "Custom"),
                    toggle("showPlayers", "Show Players", true),
                    toggle("showSelf", "Show Self", true),
                    toggle("showMobs", "Show Mobs", true),
                    toggle("showCrystals", "Show Crystals", true),
                    toggle("showItems", "Show Items", false),
                    toggle("wallhack", "Wallhack Colors", false),
                    setting("maxDistance", "Max Distance", 16.0, 256.0, 128.0, "m")),

            module("hurtCam", "Visuals", "HurtCAM", "Modifies or disables screen shaking upon taking damage", false,
                    setting("shakeIntensity", "Shake Intensity", 0.0, 100.0, 0.0, "%"),
                    toggle("removeShake", "Remove Shake", true),
                    toggle("flashColor", "Red Flash", false)),

            module("fullbright", "Visuals", "Fullbright", "Sets gamma lighting to maximum daytime clarity", false,
                    setting("brightness", "Gamma Level", 1.0, 15.0, 15.0, " lvl"),
                    toggle("nightVision", "Night Vision Effect", true)),

            module("itemEsp", "Visuals", "Item ESP", "Draws tags and boxes on dropped loot items", false,
                    setting("range", "Item Radius", 16.0, 64.0, 32.0, "m"),
                    toggle("itemName", "Show Name", true),
                    toggle("itemCount", "Show Count", true),
                    toggle("boxOverlay", "Bounding Box", true)),

            module("freecam", "Visuals", "Freecam", "Leaves your body behind while your camera flies freely", false,
                    setting("horizontalSpeed", "Horizontal Speed", 0.1, 4.0, 1.0, ""),
                    setting("verticalSpeed", "Vertical Speed", 0.1, 4.0, 0.5, ""),
                    toggle("autoDisableOnDamage", "Auto Disable on Damage", true)),

            module("armorHud", "Visuals", "Armor HUD", "Displays equipped armor icons and durability on screen", false,
                    setting("scale", "HUD Scale", 0.5, 2.0, 1.0, "x"),
                    toggle("showDurability", "Show Durability", true),
                    toggle("showPercentages", "Show Percentages", true),
                    toggle("horizontal", "Horizontal Layout", false)),

            module("customVisuals", "Visuals", "Custom Visuals", "Rain with puddles and ripples, plus a custom sky, glowing lights and wind", false,
                    toggle("rain", "Rain", true),
                    toggle("skyWorld", "Sky & World", true)),

            // ==================== MISC ====================
            module("fakeLag", "Misc", "Fake Lag", "Simulates network latency with dynamic combat packet scheduling", false,
                    ModuleCatalog.Setting.choice("mode", "Mode", List.of("Dynamic", "Latency", "Repel", "Pulse"), "Dynamic"),
                    setting("delay", "Delay", 1.0, 1000.0, 100.0, "ms"),
                    setting("transmissionOffset", "Transmission Offset", 0.0, 50.0, 5.0, "ms"),
                    toggle("randomize", "Randomize (100-200ms)", false),
                    toggle("flushOnAttack", "Flush on Attack", true)),

            module("fastPlace", "Misc", "Fast Place", "Removes the 4-tick block placement cooldown", false,
                    setting("placeDelay", "Place Delay", 0.0, 4.0, 0.0, " ticks"),
                    toggle("blocksOnly", "Blocks Only", true),
                    toggle("crystalsOnly", "Fast Crystals", false),
                    toggle("projectiles", "Projectiles (Eggs/Snow)", false)),

            module("autoDHand", "Misc", "AutoDHand", "Moves a totem into the offhand while an end crystal is under you, then swaps back", false),

            module("bypass", "Misc", "Bypass", "Hides visuals and makes the menu require looking down and a five second hold", false,
                    toggle("disableCommandAutofill", "Disable Command Autofill", false)),

            module("autoTool", "Misc", "AutoTool", "Switches to the fastest tool while mining and swaps back afterwards", false),

            module("autoWalk", "Misc", "AutoWalk", "Automatically holds down your walk forward key", false),

            module("scaffold", "Misc", "Scaffold", "Holds back and use while bridging, with Fast Place switched on for the duration", false),

            module("xRay", "Misc", "X-Ray", "Hides the world and leaves only ores and the blocks you choose", true,
                    toggle("ores", "Show Ores", true),
                    toggle("containers", "Show Chests", true),
                    toggle("spawners", "Show Spawners", true),
                    toggle("liquids", "Show Water/Lava", false),
                    toggle("exposedOnly", "Exposed Only", false)),

            // ==================== BAD AC ====================
            module("killAura", "Blatant", "KillAura", "Automatically attacks nearby targets without manually aiming; turn Players Only off to hit mobs and animals instead", true,
                    setting("range", "Attack Range", 2.0, 6.0, 3.2, "m"),
                    setting("cps", "Clicks Per Second", 4.0, 20.0, 11.0, " CPS"),
                    setting("fov", "FOV", 30.0, 360.0, 120.0, "°"),
                    toggle("playersOnly", "Players Only", true),
                    toggle("autoBlock", "Auto Block", false),
                    toggle("throughWalls", "Through Walls", false),
                    toggle("swing", "Client Swing", true)),

            module("fly", "Blatant", "Fly", "Allows players to fly without creative mode", true,
                    setting("speed", "Flight Speed", 0.5, 5.0, 1.0, "x"),
                    setting("verticalSpeed", "Vertical Speed", 0.5, 5.0, 1.0, "x"),
                    toggle("antiKick", "Anti Kick", true),
                    toggle("glide", "Glide", false)),

            module("speed", "Blatant", "Speed", "Makes the player move significantly faster than normal", true,
                    setting("multiplier", "Speed Multiplier", 1.1, 3.0, 1.4, "x"),
                    toggle("onlyOnGround", "Only On Ground", true),
                    toggle("sprintBoost", "Sprint Boost", true)),

            module("jesus", "Blatant", "Jesus", "Allows walking or moving across water as if it were solid ground", true,
                    toggle("walkOnWater", "Walk On Water", true),
                    toggle("lavaProof", "Lava Proof", false),
                    setting("sinkSpeed", "Sink Speed", 0.0, 1.0, 0.2, "x")),

            module("noFall", "Blatant", "NoFall", "Prevents fall damage", false,
                    setting("minHeight", "Min Fall Height", 1.0, 5.0, 2.0, " blocks"),
                    toggle("groundSpoof", "Ground Spoof", true)),

            module("nuker", "Blatant", "Nuker", "Breaks nearby blocks automatically", true,
                    setting("range", "Break Range", 2.0, 6.0, 4.5, "m"),
                    setting("delay", "Break Delay", 0.0, 10.0, 1.0, " ticks"),
                    toggle("onlyOres", "Only Ores", false),
                    toggle("skipUnbreakable", "Skip Unbreakable", true)),

            module("backTrack", "Blatant", "BackTrack", "Delays outgoing packets so the server keeps working from older positions", true,
                    ModuleCatalog.Setting.choice("mode", "Mode", List.of("Latency", "Pulse"), "Latency"),
                    setting("delayMin", "Min Delay", 50.0, 2000.0, 100.0, " ms", 1),
                    setting("delayMax", "Max Delay", 50.0, 2000.0, 500.0, " ms", 1)),

            module("silentAim", "Blatant", "Silent Aim", "Aims your outgoing rotation at nearby targets without moving the camera", true,
                    setting("range", "Range", 2.0, 8.0, 4.5, "m"),
                    setting("fov", "FOV", 10.0, 360.0, 120.0, "°"),
                    toggle("players", "Players", true),
                    toggle("hostileMobs", "Hostile Mobs", true),
                    toggle("passiveMobs", "Passive Mobs", false)),

            module("hitFlick", "Blatant", "Hit Flick", "Silently points your knockback direction elsewhere on hit without moving the camera", true,
                    ModuleCatalog.Setting.choice("mode", "Mode", List.of("Pull", "Upward", "Horizontal", "Custom"), "Pull"),
                    setting("customYaw", "Custom Yaw", -180.0, 180.0, 0.0, "°"),
                    setting("customPitch", "Custom Pitch", -90.0, 90.0, 0.0, "°"),
                    setting("cooldown", "Cooldown", 1.0, 40.0, 15.0, " ticks")),

            module("criticals", "Blatant", "Criticals", "Makes attacks count as critical hits without normal jumping", true,
                    toggle("always", "Always Critical", true),
                    setting("packetOffset", "Packet Offset", 0.0, 0.5, 0.0625, " y")),

            module("timer", "Blatant", "Timer", "Alters the client's game timer, changing how quickly the game runs", true,
                    setting("speed", "Timer Speed", 0.5, 3.0, 1.2, "x"),
                    toggle("onlyWhileMoving", "Only While Moving", false)),

            module("velocity", "Blatant", "Velocity", "Modifies incoming knockback", true,
                    setting("horizontal", "Horizontal", 0.0, 100.0, 0.0, "%"),
                    setting("vertical", "Vertical", 0.0, 100.0, 0.0, "%"),
                    toggle("onlyInCombat", "Only In Combat", false)),

            module("chestStealer", "Blatant", "ChestStealer", "Automatically takes items from chests", false,
                    setting("delay", "Take Delay", 0.0, 10.0, 1.0, " ticks"),
                    toggle("pageFiller", "Ignore Filler Items", true),
                    toggle("closeWhenEmpty", "Close When Empty", true)),

            module("autoArmor", "Blatant", "AutoArmor", "Automatically equips the best available armor", false,
                    setting("delay", "Equip Delay", 0.0, 10.0, 1.0, " ticks"),
                    toggle("compareDurability", "Compare Durability", true)),

            module("noSlow", "Blatant", "NoSlow", "Prevents movement slowdowns from certain actions", true,
                    toggle("items", "While Using Items", true),
                    toggle("webs", "Cobwebs", true),
                    toggle("soulSand", "Soul Sand", true),
                    toggle("sneaking", "Sneaking", false)),

            // ==================== DONUT ====================
            module("donutBlockEsp", "Donut", "BlockESP", "Marks every ore the server sends in loaded chunks with boxes, tracers and a coordinates HUD", false,
                    toggle("emerald", "Emerald", true),
                    toggle("diamond", "Diamond", true),
                    toggle("gold", "Gold", true),
                    toggle("coal", "Coal", false),
                    toggle("iron", "Iron", false),
                    toggle("redstone", "Redstone", false),
                    toggle("lapis", "Lapis", false),
                    toggle("copper", "Copper", false),
                    toggle("quartz", "Quartz", false),
                    toggle("debris", "Ancient Debris", false),
                    toggle("outline", "Outlines", true),
                    toggle("fill", "Fill", true),
                    toggle("tracers", "Tracers", false),
                    toggle("showHud", "Coordinates HUD", true),
                    setting("range", "Scan Range", 16.0, 128.0, 48.0, "m"),
                    setting("opacity", "Opacity", 10.0, 255.0, 200.0, "")),

            module("baseFinder", "Donut", "Base Finder", "Finds bases from amethyst, chests, barrels, shulkers and the sounds of someone using them", false,
                    toggle("amethyst", "Amethyst Clusters", true),
                    toggle("budding", "Budding Amethyst", true),
                    toggle("chest", "Chests", true),
                    toggle("enderChest", "Ender Chests", true),
                    toggle("barrel", "Barrels", true),
                    toggle("shulker", "Shulker Boxes", true),
                    toggle("spawner", "Spawners / Dungeons", true),
                    toggle("storage", "Hoppers / Furnaces", false),
                    toggle("outline", "Outlines", true),
                    toggle("fill", "Fill", true),
                    toggle("tracers", "Tracers", false),
                    toggle("showHud", "Show HUD", true),
                    setting("range", "Scan Range", 16.0, 128.0, 64.0, "m"),
                    setting("opacity", "Opacity", 10.0, 255.0, 190.0, ""),
                    toggle("sound", "Sound Detection", true),
                    setting("soundRange", "Sound Range", 16.0, 256.0, 96.0, "m"),
                    toggle("soundChime", "Sound Chime", true)),

            module("staffDetector", "Donut", "Staff Detector", "Flags staff from spectator reports, hidden tab entries, invisible bodies and vanish-like removals", false,
                    toggle("spectator", "Spectator Alerts", true),
                    toggle("invisible", "Invisible Alerts", true),
                    toggle("unlisted", "Body Not In Tab", true),
                    toggle("invisibleAny", "Invisible Any", false),
                    toggle("tabHidden", "Tab-hidden Alerts", true),
                    toggle("roster", "Leave / Vanish Alerts", false),
                    toggle("chat", "Chat Alerts", true),
                    toggle("showHud", "Show HUD", true),
                    setting("range", "Nearby Range", 8.0, 256.0, 64.0, "m"),
                    setting("hint", "Hint Lifetime", 10.0, 180.0, 30.0, "s"),
                    setting("cooldown", "Alert Cooldown", 5.0, 300.0, 30.0, "s"),
                    setting("rows", "HUD Rows", 1.0, 8.0, 4.0, "")),

            module("autoOreMiner", "Donut", "Auto Ore Miner", "Mines the ores BlockESP marks with a Baritone-style A* router built into the module: it digs its own way down to the ore and never goes below Y -52, plans around lava, water and falls, re-plans when the world changes, and stops dead on a Staff Detector alert", true,
                    toggle("emerald", "Emerald", true),
                    toggle("diamond", "Diamond", true),
                    toggle("gold", "Gold", true),
                    toggle("coal", "Coal", false),
                    toggle("iron", "Iron", false),
                    toggle("redstone", "Redstone", false),
                    toggle("lapis", "Lapis", false),
                    toggle("copper", "Copper", false),
                    toggle("quartz", "Quartz", false),
                    toggle("debris", "Ancient Debris", false),
                    setting("range", "Ore Scan Range", 16.0, 96.0, 48.0, "m"),
                    toggle("requireStaffDetector", "Require Staff Detector", true),
                    toggle("autoResume", "Auto Resume", false),
                    setting("resumeDelay", "Resume Delay", 5.0, 120.0, 20.0, " s"),
                    toggle("pauseNearPlayers", "Pause Near Players", true),
                    setting("minHealth", "Pause Below Health", 0.0, 20.0, 8.0, " HP"),
                    toggle("autoTool", "Auto Tool", true),
                    toggle("autoEat", "Auto Eat", true),
                    toggle("showPath", "Show Path", true),
                    toggle("showHud", "Show HUD", true))
    );

    private ModuleCatalog() { }

    private static Setting setting(String key, String label, double min, double max, double initial, String unit) {
        return Setting.slider(key, label, min, max, initial, unit);
    }

    private static Setting setting(String key, String label, double min, double max, double initial, String unit, int row) {
        return Setting.slider(key, label, min, max, initial, unit, row);
    }

    private static Setting toggle(String key, String label, boolean initial) {
        return Setting.toggle(key, label, initial);
    }

    private static Module module(String id, String category, String name, String detail, boolean risky, Setting... settings) {
        return new Module(id, category, name, detail, risky, List.of(settings));
    }

    public static Module find(String id) {
        return ALL.stream().filter(m -> m.id().equals(id)).findFirst().orElse(null);
    }
}
