package dev.mccheat;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Tick-driven implementations of the BAD AC modules. Movement changes run after the player has
 * been ticked ({@link #tickPost}) so vanilla input handling cannot overwrite them, while combat,
 * inventory and packet work runs before it ({@link #tickPre}) to keep action packets first.
 */
public final class BadAcModules {
    private static final double DEFAULT_REACH = 3.2;

    private static long nextAuraAt;
    private static long nextNukeAt;
    private static long nextChestAt;
    private static long nextArmorAt;

    /** Flight state that has to be handed back when the module switches off. */
    private static ClientPlayerEntity flightPlayer;
    private static boolean flightApplied;
    private static boolean savedFlying;
    private static boolean savedAllowFlying;
    private static float savedFlySpeed;
    private static float savedWalkSpeed;

    private static final Set<Item> JUNK = Set.of(
            Items.DIRT, Items.COBBLESTONE, Items.STONE, Items.GRANITE, Items.DIORITE, Items.ANDESITE,
            Items.GRAVEL, Items.SAND, Items.RED_SAND, Items.NETHERRACK, Items.FLINT, Items.ROTTEN_FLESH,
            Items.POISONOUS_POTATO, Items.STRING, Items.WHEAT_SEEDS, Items.BEETROOT_SEEDS,
            Items.PUMPKIN_SEEDS, Items.MELON_SEEDS);

    private BadAcModules() { }

    // ------------------------------------------------------------------ entry points

    public static void tickPre(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null) {
            resetFlight();
            return;
        }
        runKillAura(client, player);
        runNoFallPackets(client, player);
        runNuker(client, player);
        runChestStealer(client, player);
        runAutoArmor(client, player);
    }

    public static void tickPost(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null) return;
        runFly(client, player);
        runSpeed(client, player);
        runJesus(client, player);
    }

    // ------------------------------------------------------------------ helpers

    private static boolean on(String id) {
        return AnticheatTestMod.CONFIG.moduleEnabled(id);
    }

    private static double num(String id, String key, double fallback) {
        return AnticheatTestMod.CONFIG.getModuleSetting(id, key, fallback);
    }

    private static boolean flag(String id, String key, boolean fallback) {
        return AnticheatTestMod.CONFIG.moduleBoolSetting(id, key, fallback);
    }

    /** True when the target sits inside the configured cone in front of the player. */
    private static boolean withinFov(PlayerEntity player, net.minecraft.entity.LivingEntity target, double fov) {
        if (fov >= 360.0) return true;
        double yaw = Math.toRadians(player.getYaw());
        double pitch = Math.toRadians(player.getPitch());
        Vec3d look = new Vec3d(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
        Vec3d toTarget = target.getEntityPos().add(0.0, target.getHeight() * 0.5, 0.0).subtract(player.getEyePos());
        if (toTarget.lengthSquared() < 1.0E-6) return true;
        double cosine = look.normalize().dotProduct(toTarget.normalize());
        return Math.toDegrees(Math.acos(MathHelper.clamp(cosine, -1.0, 1.0))) <= fov * 0.5;
    }

    private static boolean moving(MinecraftClient client) {
        return client.options.forwardKey.isPressed() || client.options.backKey.isPressed()
                || client.options.leftKey.isPressed() || client.options.rightKey.isPressed();
    }

    // ------------------------------------------------------------------ kill aura

    private static void runKillAura(MinecraftClient client, ClientPlayerEntity player) {
        String id = "killAura";
        if (!on(id)) return;
        if (client.currentScreen != null) return;

        long now = System.currentTimeMillis();
        if (now < nextAuraAt) return;

        double range = Math.max(2.0, num(id, "range", DEFAULT_REACH));
        double fov = num(id, "fov", 120.0);
        boolean throughWalls = flag(id, "throughWalls", false);
        boolean playersOnly = flag(id, "playersOnly", true);

        LivingEntity best = null;
        double bestDistance = range * range;
        List<LivingEntity> candidates = new ArrayList<>();
        if (playersOnly) {
            candidates.addAll(client.world.getPlayers());
        } else {
            // Mob mode: every living non-player entity, so animals, villagers and hostiles all count.
            Box box = player.getBoundingBox().expand(range);
            candidates.addAll(client.world.getEntitiesByClass(LivingEntity.class, box,
                    entity -> !(entity instanceof PlayerEntity)
                            && !(entity instanceof ArmorStandEntity)
                            && entity.isAlive()
                            && !entity.isSpectator()));
        }
        for (LivingEntity target : candidates) {
            if (target == player || !target.isAlive() || target.isSpectator()) continue;
            double distance = player.squaredDistanceTo(target);
            if (distance > bestDistance) continue;
            if (!throughWalls && !player.canSee(target)) continue;
            if (!withinFov(player, target, fov)) continue;
            bestDistance = distance;
            best = target;
        }
        if (best == null) return;

        // Respect the vanilla attack cooldown so the hits are not swallowed by the server.
        if (player.getAttackCooldownProgress(0.0F) < 0.9F) return;

        client.interactionManager.attackEntity(player, best);
        if (flag(id, "swing", true)) player.swingHand(Hand.MAIN_HAND);

        if (flag(id, "autoBlock", false) && !player.isUsingItem()
                && player.getOffHandStack().isOf(Items.SHIELD)) {
            client.interactionManager.interactItem(player, Hand.OFF_HAND);
        }

        double cps = MathHelper.clamp(num(id, "cps", 11.0), 1.0, 20.0);
        nextAuraAt = now + Math.max(50L, Math.round(1000.0 / cps));
    }

    // ------------------------------------------------------------------ no fall

    /**
     * Fall damage is decided by the server, so the client has to claim it is standing on the
     * ground while it falls. The local fall-damage mixin covers singleplayer.
     */
    private static void runNoFallPackets(MinecraftClient client, ClientPlayerEntity player) {
        String id = "noFall";
        if (!on(id) || !flag(id, "groundSpoof", true)) return;
        if (player.isOnGround() || player.getAbilities().flying) return;
        if (player.fallDistance < Math.max(0.0, num(id, "minHeight", 2.0) - 1.0)) return;
        if (client.getNetworkHandler() == null) return;
        client.getNetworkHandler().sendPacket(new PlayerMoveC2SPacket.PositionAndOnGround(
                player.getX(), player.getY(), player.getZ(), true, player.horizontalCollision));
    }

    // ------------------------------------------------------------------ nuker

    private static void runNuker(MinecraftClient client, ClientPlayerEntity player) {
        String id = "nuker";
        if (!on(id)) return;

        long now = System.currentTimeMillis();
        if (now < nextNukeAt) return;

        if (client.currentScreen != null) return;
        double range = Math.max(2.0, num(id, "range", 4.5));
        boolean onlyOres = flag(id, "onlyOres", false);
        boolean skipUnbreakable = flag(id, "skipUnbreakable", true);

        BlockPos origin = player.getBlockPos();
        int radius = (int) Math.ceil(range);
        Vec3d eye = player.getEyePos();
        BlockPos best = null;
        double bestDistance = range * range;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos pos = origin.add(dx, dy, dz);
                    double distance = Vec3d.ofCenter(pos).squaredDistanceTo(eye);
                    if (distance >= bestDistance) continue;
                    BlockState state = client.world.getBlockState(pos);
                    if (state.isAir()) continue;
                    float hardness = state.getHardness(client.world, pos);
                    if (hardness < 0.0F) continue;
                    // Fluids report a huge hardness; skipping them keeps the block scan cheap.
                    if (skipUnbreakable && (state.isOf(Blocks.WATER) || state.isOf(Blocks.LAVA))) continue;
                    if (onlyOres && !isOre(state)) continue;
                    bestDistance = distance;
                    best = pos;
                }
            }
        }
        if (best == null) return;

        client.interactionManager.updateBlockBreakingProgress(best, net.minecraft.util.math.Direction.UP);
        player.swingHand(Hand.MAIN_HAND);
        nextNukeAt = now + Math.max(0L, Math.round(num(id, "delay", 1.0) * 50.0));
    }

    private static boolean isOre(BlockState state) {
        String path = state.getBlock().getTranslationKey();
        return path.contains("_ore") || path.contains("ancient_debris");
    }

    // ------------------------------------------------------------------ chest stealer

    private static void runChestStealer(MinecraftClient client, ClientPlayerEntity player) {
        String id = "chestStealer";
        if (!on(id)) return;
        if (!(client.currentScreen instanceof HandledScreen<?> screen)) return;
        if (!(screen.getScreenHandler() instanceof GenericContainerScreenHandler handler)) return;

        long now = System.currentTimeMillis();
        if (now < nextChestAt) return;

        boolean ignoreJunk = flag(id, "pageFiller", true);
        for (Slot slot : handler.slots) {
            if (slot.inventory == player.getInventory()) continue;
            ItemStack stack = slot.getStack();
            if (stack.isEmpty()) continue;
            if (ignoreJunk && JUNK.contains(stack.getItem())) continue;

            client.interactionManager.clickSlot(handler.syncId, slot.id, 0, SlotActionType.QUICK_MOVE, player);
            nextChestAt = now + Math.max(0L, Math.round(num(id, "delay", 1.0) * 50.0));
            return;
        }

        if (flag(id, "closeWhenEmpty", true)) client.setScreen(null);
    }

    // ------------------------------------------------------------------ auto armor

    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };
    /** PlayerInventory indexes of the four armour pieces (feet first). */
    private static final int[] ARMOR_INVENTORY_SLOTS = {39, 38, 37, 36};

    private static void runAutoArmor(MinecraftClient client, ClientPlayerEntity player) {
        String id = "autoArmor";
        if (!on(id)) return;
        if (client.currentScreen != null) return;

        long now = System.currentTimeMillis();
        if (now < nextArmorAt) return;

        boolean compareDurability = flag(id, "compareDurability", true);
        for (int i = 0; i < ARMOR_SLOTS.length; i++) {
            EquipmentSlot slot = ARMOR_SLOTS[i];
            ItemStack equipped = player.getEquippedStack(slot);
            int candidate = bestArmorSlot(player, slot, equipped, compareDurability);
            if (candidate < 0) continue;
            client.interactionManager.clickSlot(player.currentScreenHandler.syncId,
                    containerSlot(candidate), 0, SlotActionType.QUICK_MOVE, player);
            nextArmorAt = now + Math.max(50L, Math.round(num(id, "delay", 1.0) * 50.0));
            return;
        }
    }

    private static int bestArmorSlot(ClientPlayerEntity player, EquipmentSlot slot, ItemStack equipped, boolean compareDurability) {
        int bestSlot = -1;
        int bestRank = equipped.isEmpty() ? 0 : armorRank(equipped);
        int bestDurability = equipped.isEmpty() ? 0 : remainingDurability(equipped);

        for (int i = 0; i < 36; i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (stack.isEmpty() || !armorFits(stack, slot)) continue;
            int rank = armorRank(stack);
            int durability = remainingDurability(stack);
            boolean better = rank > bestRank || (compareDurability && rank == bestRank && durability > bestDurability);
            if (!better) continue;
            bestRank = rank;
            bestDurability = durability;
            bestSlot = i;
        }
        return bestSlot;
    }

    private static boolean armorFits(ItemStack stack, EquipmentSlot slot) {
        Item item = stack.getItem();
        return switch (slot) {
            case HEAD -> item == Items.LEATHER_HELMET || item == Items.CHAINMAIL_HELMET
                    || item == Items.IRON_HELMET || item == Items.GOLDEN_HELMET
                    || item == Items.DIAMOND_HELMET || item == Items.NETHERITE_HELMET
                    || item == Items.TURTLE_HELMET;
            case CHEST -> item == Items.LEATHER_CHESTPLATE || item == Items.CHAINMAIL_CHESTPLATE
                    || item == Items.IRON_CHESTPLATE || item == Items.GOLDEN_CHESTPLATE
                    || item == Items.DIAMOND_CHESTPLATE || item == Items.NETHERITE_CHESTPLATE;
            case LEGS -> item == Items.LEATHER_LEGGINGS || item == Items.CHAINMAIL_LEGGINGS
                    || item == Items.IRON_LEGGINGS || item == Items.GOLDEN_LEGGINGS
                    || item == Items.DIAMOND_LEGGINGS || item == Items.NETHERITE_LEGGINGS;
            case FEET -> item == Items.LEATHER_BOOTS || item == Items.CHAINMAIL_BOOTS
                    || item == Items.IRON_BOOTS || item == Items.GOLDEN_BOOTS
                    || item == Items.DIAMOND_BOOTS || item == Items.NETHERITE_BOOTS;
            default -> false;
        };
    }

    private static int armorRank(ItemStack stack) {
        Item item = stack.getItem();
        if (item == Items.NETHERITE_HELMET || item == Items.NETHERITE_CHESTPLATE
                || item == Items.NETHERITE_LEGGINGS || item == Items.NETHERITE_BOOTS) return 7;
        if (item == Items.DIAMOND_HELMET || item == Items.DIAMOND_CHESTPLATE
                || item == Items.DIAMOND_LEGGINGS || item == Items.DIAMOND_BOOTS) return 6;
        if (item == Items.TURTLE_HELMET) return 5;
        if (item == Items.IRON_HELMET || item == Items.IRON_CHESTPLATE
                || item == Items.IRON_LEGGINGS || item == Items.IRON_BOOTS) return 4;
        if (item == Items.CHAINMAIL_HELMET || item == Items.CHAINMAIL_CHESTPLATE
                || item == Items.CHAINMAIL_LEGGINGS || item == Items.CHAINMAIL_BOOTS) return 3;
        if (item == Items.GOLDEN_HELMET || item == Items.GOLDEN_CHESTPLATE
                || item == Items.GOLDEN_LEGGINGS || item == Items.GOLDEN_BOOTS) return 2;
        if (item == Items.LEATHER_HELMET || item == Items.LEATHER_CHESTPLATE
                || item == Items.LEATHER_LEGGINGS || item == Items.LEATHER_BOOTS) return 1;
        return 0;
    }

    private static int remainingDurability(ItemStack stack) {
        if (!stack.isDamageable()) return 0;
        return stack.getMaxDamage() - stack.getDamage();
    }

    /** Inventory index (0-35) to the slot id used by the player's own screen handler. */
    private static int containerSlot(int inventorySlot) {
        return inventorySlot < 9 ? 36 + inventorySlot : inventorySlot;
    }

    // ------------------------------------------------------------------ fly

    private static void runFly(MinecraftClient client, ClientPlayerEntity player) {
        String id = "fly";
        if (!on(id)) {
            resetFlight();
            return;
        }

        if (flightPlayer != player) {
            resetFlight();
            flightPlayer = player;
            flightApplied = true;
            savedFlying = player.getAbilities().flying;
            savedAllowFlying = player.getAbilities().allowFlying;
            savedFlySpeed = player.getAbilities().getFlySpeed();
            savedWalkSpeed = player.getAbilities().getWalkSpeed();
        }

        player.getAbilities().allowFlying = true;
        player.getAbilities().flying = true;
        double speed = MathHelper.clamp(num(id, "speed", 1.0), 0.5, 5.0);
        player.getAbilities().setFlySpeed(0.05F * (float) speed);
        player.getAbilities().setWalkSpeed(savedWalkSpeed);

        Vec3d velocity = player.getVelocity();
        double maxVertical = 0.45 * MathHelper.clamp(num(id, "verticalSpeed", 1.0), 0.5, 5.0);

        if (flag(id, "glide", false)
                && !client.options.jumpKey.isPressed() && !client.options.sneakKey.isPressed()) {
            player.setVelocity(velocity.x, Math.max(velocity.y, -0.08), velocity.z);
        } else if (flag(id, "antiKick", true)) {
            double capped = MathHelper.clamp(velocity.y, -maxVertical, maxVertical);
            if (capped != velocity.y) player.setVelocity(velocity.x, capped, velocity.z);
        }
        player.fallDistance = 0.0F;
    }

    private static void resetFlight() {
        if (!flightApplied) {
            flightPlayer = null;
            return;
        }
        flightApplied = false;
        if (flightPlayer != null) {
            flightPlayer.getAbilities().flying = savedFlying;
            flightPlayer.getAbilities().allowFlying = savedAllowFlying;
            flightPlayer.getAbilities().setFlySpeed(savedFlySpeed);
            flightPlayer.getAbilities().setWalkSpeed(savedWalkSpeed);
        }
        flightPlayer = null;
    }

    // ------------------------------------------------------------------ speed

    private static void runSpeed(MinecraftClient client, ClientPlayerEntity player) {
        String id = "speed";
        if (!on(id)) return;
        if (player.getAbilities().flying || player.hasVehicle() || player.isGliding()) return;
        if (player.isTouchingWater() || player.isSubmergedInWater()) return;
        if (!moving(client)) return;
        if (flag(id, "onlyOnGround", true) && !player.isOnGround()) return;

        double multiplier = MathHelper.clamp(num(id, "multiplier", 1.4), 1.1, 3.0);
        // Normal ground sprinting sits around this speed; the module holds the player at a
        // multiple of it instead of multiplying velocity every tick (which runs away).
        double target = 0.28 * multiplier;
        Vec3d velocity = player.getVelocity();
        double horizontal = Math.sqrt(velocity.x * velocity.x + velocity.z * velocity.z);
        if (horizontal < 1.0E-4 || horizontal >= target) return;
        double scale = target / horizontal;
        player.setVelocity(velocity.x * scale, velocity.y, velocity.z * scale);
        if (flag(id, "sprintBoost", true) && client.options.forwardKey.isPressed()) player.setSprinting(true);
    }

    // ------------------------------------------------------------------ jesus

    private static void runJesus(MinecraftClient client, ClientPlayerEntity player) {
        String id = "jesus";
        if (!on(id)) return;
        if (player.getAbilities().flying || player.hasVehicle()) return;

        boolean walkOnWater = flag(id, "walkOnWater", true);
        boolean lavaProof = flag(id, "lavaProof", false);
        BlockState feet = client.world.getBlockState(player.getBlockPos());
        boolean water = walkOnWater && feet.isOf(Blocks.WATER);
        boolean lava = lavaProof && feet.isOf(Blocks.LAVA);
        if (!water && !lava) return;

        double sink = MathHelper.clamp(num(id, "sinkSpeed", 0.2), 0.0, 1.0);
        Vec3d velocity = player.getVelocity();
        // Push up until the feet reach the top of the fluid, then hover just above it.
        double top = player.getBlockPos().getY() + 1.0;
        boolean atSurface = player.getY() >= top - 0.2;
        double lift = atSurface ? 0.01 : 0.10;
        double drag = lava ? 0.55 : 0.75;
        player.setVelocity(velocity.x / drag, lift - 0.02 * sink, velocity.z / drag);
        player.fallDistance = 0.0F;
    }
}
