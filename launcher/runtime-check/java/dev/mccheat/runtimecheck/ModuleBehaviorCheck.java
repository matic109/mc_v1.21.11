package dev.mccheat.runtimecheck;

import dev.mccheat.*;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.tick.TickManager;

import java.util.List;
import java.util.Map;

/** Assertions use game results, including cancellation, return hooks and runtime accessors. */
final class ModuleBehaviorCheck {
    private final MinecraftClient client = MinecraftClient.getInstance();
    private final ModConfig config = AnticheatTestMod.CONFIG;
    private final List<String> checks;

    ModuleBehaviorCheck(List<String> checks) { this.checks = checks; }

    void configuration() {
        require(ModuleCatalog.ALL.stream().map(ModuleCatalog.Module::id).distinct().count() == ModuleCatalog.ALL.size(),
                "Every registered module has a unique identifier");
        for (var module : ModuleCatalog.ALL) {
            config.setModuleEnabled(module.id(), true);
            config.setModuleKeybind(module.id(), 297);
            for (var setting : module.settings()) config.setModuleSetting(module.id(), setting.key(),
                    setting.isChoice() || setting.isBoolean() ? setting.max() : (setting.min() + setting.max()) / 2.0);
        }
        Map<String, Double> settings = Map.copyOf(config.moduleSettings);
        Map<String, Integer> binds = Map.copyOf(config.moduleKeybinds);
        config.saveProfile("runtime-all-modules");
        ModConfig restored = new ModConfig();
        restored.loadProfile("runtime-all-modules");
        require(ModuleCatalog.ALL.stream().filter(module -> !module.id().equals("pearlCatch"))
                        .allMatch(module -> restored.moduleEnabled(module.id())),
                "Persistent module switches survive profile save/reload");
        require(!restored.moduleEnabled("pearlCatch") && config.moduleEnabled("pearlCatch"),
                "Profile reload clears the one-shot trigger without cancelling the saved live activation");
        require(settings.equals(restored.moduleSettings), "All module settings survive profile save/reload");
        require(binds.equals(restored.moduleKeybinds), "All module keybinds survive profile save/reload");
        for (var module : ModuleCatalog.ALL) config.setModuleEnabled(module.id(), false);
        ModConfig defaults = new ModConfig();
        config.moduleSettings.clear();
        config.moduleSettings.putAll(defaults.moduleSettings);
        config.moduleKeybinds.clear();
        config.moduleKeybinds.putAll(defaults.moduleKeybinds);
        config.uiPage = "Combat";
        config.uiExpandedModules = "";
        config.uiScroll = 0;
        config.saveProfile("runtime-roundtrip");
    }

    void gameplay() throws Exception {
        checkReach();
        checkXray();
        checkChams();
        checkTimer();
        checkVelocity();
        checkFullbright();
        checkMovement();
        checkFreecam();
        checkAutoTool();
        checkFastPlace();
        checkPearlCatch();
        require(System.getProperty("matictf.runtime.failure") == null, "Behavior checks produce no suppressed runtime callback failure");
    }

    private void checkReach() {
        boolean sprinting = client.player.isSprinting();
        double entities = client.player.getEntityInteractionRange();
        double blocks = client.player.getBlockInteractionRange();
        config.setModuleSetting("reach", "reach", 6.0);
        config.setModuleBoolSetting("reach", "sprintOnly", true);
        config.setModuleEnabled("reach", true);
        client.player.setSprinting(false);
        require(client.player.getEntityInteractionRange() == entities && client.player.getBlockInteractionRange() == blocks,
                "Reach respects the sprint-only gate for both entities and blocks");
        client.player.setSprinting(true);
        require(client.player.getEntityInteractionRange() >= 6.0 && client.player.getBlockInteractionRange() >= 6.0,
                "Reach extends both entity and block interactions while sprinting");
        config.setModuleEnabled("reach", false);
        client.player.setSprinting(sprinting);
        config.setModuleBoolSetting("reach", "sprintOnly", false);
        require(client.player.getEntityInteractionRange() == entities && client.player.getBlockInteractionRange() == blocks,
                "Disabling Reach restores both entity and block interaction distances");
    }

    private void checkXray() {
        var stone = Blocks.STONE.getDefaultState();
        var ore = Blocks.DIAMOND_ORE.getDefaultState();
        var chest = Blocks.CHEST.getDefaultState();
        config.setModuleEnabled("xRay", true);
        MiscModules.tick(client);
        require(stone.getRenderType() == BlockRenderType.INVISIBLE && !stone.isOpaqueFullCube()
                        && stone.getCullingShape().isEmpty(), "X-Ray hides stone through the actual render and culling hooks");
        require(ore.getRenderType() == BlockRenderType.MODEL && chest.getRenderType() != BlockRenderType.INVISIBLE,
                "X-Ray keeps enabled ore and container blocks visible");
        config.setModuleBoolSetting("xRay", "ores", false);
        config.setModuleBoolSetting("xRay", "containers", false);
        MiscModules.tick(client);
        require(ore.getRenderType() == BlockRenderType.INVISIBLE && chest.getRenderType() == BlockRenderType.INVISIBLE,
                "X-Ray settings control the blocks selected in the menu");
        config.setModuleEnabled("xRay", false);
        config.setModuleBoolSetting("xRay", "ores", true);
        config.setModuleBoolSetting("xRay", "containers", true);
        MiscModules.tick(client);
        require(stone.getRenderType() == BlockRenderType.MODEL && stone.isOpaqueFullCube(),
                "Disabling X-Ray restores the original block rendering");
    }

    private void checkChams() {
        boolean original = client.player.isGlowing();
        config.setModuleEnabled("chams", true);
        require(client.player.isGlowing() && client.player.getTeamColorValue() == Chams.getGlowColor(client.player),
                "Chams changes the game's glow flag and outline color");
        config.setModuleBoolSetting("chams", "showSelf", false);
        require(client.player.isGlowing() == original, "Chams respects its self visibility setting");
        config.setModuleBoolSetting("chams", "showSelf", true);
        config.setModuleEnabled("chams", false);
        require(client.player.isGlowing() == original, "Disabling Chams restores the original glow flag");
    }

    private void checkTimer() {
        TickManager ticks = new TickManager();
        float millis = ticks.getMillisPerTick();
        long nanos = ticks.getNanosPerTick();
        config.setModuleEnabled("timer", true);
        config.setModuleSetting("timer", "speed", 2.0);
        require(Math.abs(ticks.getMillisPerTick() - millis / 2.0F) < 0.001F && ticks.getNanosPerTick() == nanos / 2,
                "Timer changes both floating-point and long game tick results");
        config.setModuleBoolSetting("timer", "onlyWhileMoving", true);
        require(ticks.getMillisPerTick() == millis, "Timer waits while movement keys are released");
        client.options.forwardKey.setPressed(true);
        require(ticks.getMillisPerTick() == millis / 2.0F, "Timer responds to its movement-only setting");
        client.options.forwardKey.setPressed(false);
        config.setModuleEnabled("timer", false);
        config.setModuleBoolSetting("timer", "onlyWhileMoving", false);
        config.setModuleSetting("timer", "speed", 1.2);
        require(ticks.getMillisPerTick() == millis && ticks.getNanosPerTick() == nanos,
                "Disabling Timer restores both game tick results");
    }

    private void checkVelocity() {
        Vec3d saved = client.player.getVelocity();
        config.setModuleEnabled("velocity", true);
        config.setModuleSetting("velocity", "horizontal", 25.0);
        config.setModuleSetting("velocity", "vertical", 50.0);
        EntityVelocityUpdateS2CPacket packet = new EntityVelocityUpdateS2CPacket(client.player.getId(), new Vec3d(0.8, 0.6, -0.4));
        client.getNetworkHandler().onEntityVelocityUpdate(packet);
        Vec3d received = packet.getVelocity();
        require(client.player.getVelocity().distanceTo(new Vec3d(received.x * 0.25, received.y * 0.5, received.z * 0.25)) < 0.0001,
                "Velocity scales actual incoming knockback and cancels vanilla replacement");
        config.setModuleEnabled("velocity", false);
        client.getNetworkHandler().onEntityVelocityUpdate(packet);
        require(client.player.getVelocity().distanceTo(received) < 0.0001, "Disabling Velocity restores unmodified incoming knockback");
        config.setModuleSetting("velocity", "horizontal", 0.0);
        config.setModuleSetting("velocity", "vertical", 0.0);
        client.player.setVelocity(saved);
    }

    private void checkFullbright() {
        double gamma = client.options.getGamma().getValue();
        boolean nightVision = client.player.hasStatusEffect(StatusEffects.NIGHT_VISION);
        config.setModuleEnabled("fullbright", true);
        MiscModules.tick(client);
        require(client.options.getGamma().getValue() == 1.0 && client.player.hasStatusEffect(StatusEffects.NIGHT_VISION),
                "Fullbright changes gamma and applies client night vision");
        config.setModuleEnabled("fullbright", false);
        MiscModules.tick(client);
        require(client.options.getGamma().getValue() == gamma && client.player.hasStatusEffect(StatusEffects.NIGHT_VISION) == nightVision,
                "Disabling Fullbright restores gamma and the previous night vision state");
    }

    private void checkMovement() {
        Vec3d velocity = client.player.getVelocity();
        var abilities = client.player.getAbilities();
        boolean flying = abilities.flying;
        boolean allowed = abilities.allowFlying;
        float speed = abilities.getFlySpeed();
        config.setModuleEnabled("fly", true);
        BadAcModules.tickPost(client);
        require(abilities.flying && abilities.allowFlying, "Fly grants actual client flight abilities");
        config.setModuleEnabled("fly", false);
        BadAcModules.tickPost(client);
        require(abilities.flying == flying && abilities.allowFlying == allowed && abilities.getFlySpeed() == speed,
                "Disabling Fly restores the previous game abilities");
        client.player.setVelocity(velocity);
        config.setModuleEnabled("autoWalk", true);
        AutoWalk.tick(client);
        require(client.options.forwardKey.isPressed(), "AutoWalk holds the actual forward input");
        config.setModuleEnabled("autoWalk", false);
        AutoWalk.tick(client);
        require(!client.options.forwardKey.isPressed(), "Disabling AutoWalk releases its input");
        config.setModuleEnabled("scaffold", true);
        Scaffold.tick(client);
        require(client.options.backKey.isPressed() && client.options.useKey.isPressed() && config.moduleEnabled("fastPlace"),
                "Scaffold applies bridging inputs and enables Fast Place");
        config.setModuleEnabled("scaffold", false);
        Scaffold.tick(client);
        require(!client.options.backKey.isPressed() && !client.options.useKey.isPressed() && !config.moduleEnabled("fastPlace"),
                "Disabling Scaffold releases inputs and restores Fast Place");
    }

    private void checkFreecam() {
        Vec3d body = client.player.getEntityPos();
        config.setModuleEnabled("freecam", true);
        Freecam.tick(client);
        Vec3d start = Freecam.getCamPos(1.0F);
        client.options.forwardKey.setPressed(true);
        Freecam.tick(client);
        client.options.forwardKey.setPressed(false);
        var camera = client.gameRenderer.getCamera();
        camera.update(client.world, client.player, false, false, 1.0F);
        require(camera.getCameraPos().distanceTo(Freecam.getCamPos(1.0F)) < 0.0001
                        && camera.getCameraPos().distanceTo(start) > 0.5 && client.player.getEntityPos().equals(body),
                "Freecam moves the real camera through runtime accessors while leaving the body in place");
        config.setModuleEnabled("freecam", false);
        Freecam.tick(client);
        require(!Freecam.active(), "Disabling Freecam returns camera control to the game");
    }

    private void checkAutoTool() {
        var inventory = client.player.getInventory();
        ItemStack[] saved = new ItemStack[9];
        int selected = inventory.getSelectedSlot();
        var crosshair = client.crosshairTarget;
        var pos = client.player.getBlockPos().add(1, 0, 0);
        var state = client.world.getBlockState(pos);
        try {
            for (int index = 0; index < 9; index++) { saved[index] = inventory.getStack(index); inventory.setStack(index, ItemStack.EMPTY); }
            inventory.setStack(3, new ItemStack(Items.DIAMOND_PICKAXE));
            inventory.setSelectedSlot(4);
            client.world.setBlockState(pos, Blocks.STONE.getDefaultState(), 3);
            client.crosshairTarget = new BlockHitResult(Vec3d.ofCenter(pos), Direction.UP, pos, false);
            client.options.attackKey.setPressed(true);
            config.setModuleEnabled("autoTool", true);
            AutoTool.tick(client);
            require(inventory.getSelectedSlot() == 3, "AutoTool selects the fastest tool for the targeted block");
            client.options.attackKey.setPressed(false);
            AutoTool.tick(client);
            require(inventory.getSelectedSlot() == 4, "AutoTool restores the previous hotbar slot when mining stops");
        } finally {
            config.setModuleEnabled("autoTool", false);
            client.options.attackKey.setPressed(false);
            AutoTool.tick(client);
            for (int index = 0; index < 9; index++) inventory.setStack(index, saved[index]);
            inventory.setSelectedSlot(selected);
            client.crosshairTarget = crosshair;
            client.world.setBlockState(pos, state, 3);
        }
    }

    private void checkFastPlace() throws Exception {
        var accessor = Class.forName("dev.mccheat.mixin.MinecraftClientAccessor");
        var get = accessor.getMethod("mccheat$getItemUseCooldown", Object.class);
        var set = accessor.getMethod("mccheat$setItemUseCooldown", Object.class, int.class);
        var inventory = client.player.getInventory();
        int slot = inventory.getSelectedSlot();
        ItemStack main = inventory.getStack(slot);
        ItemStack offhand = inventory.getStack(40);
        int cooldown = (int) get.invoke(null, client);
        try {
            inventory.setStack(40, ItemStack.EMPTY);
            inventory.setStack(slot, new ItemStack(Items.STONE));
            config.setModuleEnabled("fastPlace", true);
            set.invoke(null, client, 4);
            FastPlace.tick(client);
            require(get.invoke(null, client).equals(0), "Fast Place clears block cooldown before the next vanilla input check");
            config.setModuleSetting("fastPlace", "placeDelay", 2.0);
            set.invoke(null, client, 4);
            FastPlace.tick(client);
            require(get.invoke(null, client).equals(2), "Fast Place uses the configured block placement delay");
            set.invoke(null, client, 1);
            FastPlace.tick(client);
            require(get.invoke(null, client).equals(1), "Fast Place never increases an already shorter cooldown");
            config.setModuleSetting("fastPlace", "placeDelay", 0.0);
            inventory.setStack(slot, new ItemStack(Items.END_CRYSTAL));
            set.invoke(null, client, 4);
            FastPlace.tick(client);
            require(get.invoke(null, client).equals(4), "Fast Place leaves crystals at vanilla speed when their filter is off");
            config.setModuleBoolSetting("fastPlace", "crystalsOnly", true);
            FastPlace.tick(client);
            require(get.invoke(null, client).equals(0), "Fast Place applies the crystal setting");
            inventory.setStack(slot, new ItemStack(Items.SNOWBALL));
            set.invoke(null, client, 4);
            FastPlace.tick(client);
            require(get.invoke(null, client).equals(4), "Fast Place leaves projectiles at vanilla speed when their filter is off");
            config.setModuleBoolSetting("fastPlace", "projectiles", true);
            FastPlace.tick(client);
            require(get.invoke(null, client).equals(0), "Fast Place applies the projectile setting");
            config.setModuleEnabled("fastPlace", false);
            set.invoke(null, client, 4);
            FastPlace.tick(client);
            require(get.invoke(null, client).equals(4), "Disabling Fast Place preserves vanilla cooldown");
        } finally {
            config.setModuleEnabled("fastPlace", false);
            config.setModuleBoolSetting("fastPlace", "crystalsOnly", false);
            config.setModuleBoolSetting("fastPlace", "projectiles", false);
            config.setModuleSetting("fastPlace", "placeDelay", 0.0);
            inventory.setStack(slot, main);
            inventory.setStack(40, offhand);
            set.invoke(null, client, cooldown);
        }
    }

    private void checkPearlCatch() throws Exception {
        var use = Class.forName("dev.mccheat.mixin.MinecraftClientAccessor")
                .getMethod("mccheat$doItemUse", Object.class);
        var inventory = client.player.getInventory();
        int selected = inventory.getSelectedSlot();
        ItemStack pearl = inventory.getStack(0);
        ItemStack charge = inventory.getStack(1);
        ItemStack offhand = inventory.getStack(40);
        boolean held = client.options.useKey.isPressed();
        var crosshair = client.crosshairTarget;
        float yaw = client.player.getYaw();
        float pitch = client.player.getPitch();
        try {
            client.options.useKey.setPressed(false);
            config.setModuleEnabled("pearlCatch", false);
            PearlCatchModule.tick(client);
            inventory.setStack(0, new ItemStack(Items.ENDER_PEARL, 8));
            inventory.setStack(1, new ItemStack(Items.WIND_CHARGE, 8));
            inventory.setStack(40, ItemStack.EMPTY);
            inventory.setSelectedSlot(1);
            client.crosshairTarget = BlockHitResult.createMissed(client.player.getEyePos(), Direction.UP,
                    client.player.getBlockPos());
            client.options.useKey.setPressed(true);
            config.setModuleEnabled("pearlCatch", true);
            client.player.age++;
            PearlCatchModule.tick(client);
            use.invoke(null, client);
            require(inventory.getStack(1).getCount() == 8,
                    "PearlCatch runtime hook prevents a simultaneous vanilla wind charge");
            config.setModuleEnabled("pearlCatch", false);
            client.player.age++;
            PearlCatchModule.tick(client);
            use.invoke(null, client);
            require(inventory.getStack(1).getCount() == 8,
                    "PearlCatch consumes the same held use after switching off");
            require(PearlCatchModule.lastOutcome() == PearlCatchModule.Outcome.CANCELLED,
                    "PearlCatch exposes a cancelled runtime sequence");
            require(PearlCatchModule.ownsActions(client),
                    "PearlCatch retains exclusive actions through the cleanup tick");
            client.options.useKey.setPressed(false);
            client.player.age++;
            PearlCatchModule.tick(client);
            use.invoke(null, client);
            require(inventory.getStack(1).getCount() == 7,
                    "Releasing PearlCatch's trigger restores vanilla item use");
            require(!PearlCatchModule.ownsActions(client),
                    "PearlCatch releases runtime action ownership after cleanup");
        } finally {
            client.options.useKey.setPressed(false);
            config.setModuleEnabled("pearlCatch", false);
            PearlCatchModule.tick(client);
            inventory.setStack(0, pearl);
            inventory.setStack(1, charge);
            inventory.setStack(40, offhand);
            inventory.setSelectedSlot(selected);
            client.player.setYaw(yaw);
            client.player.setPitch(pitch);
            client.crosshairTarget = crosshair;
            client.options.useKey.setPressed(held);
        }
    }

    private void require(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks.add("PASS: " + label);
    }
}
