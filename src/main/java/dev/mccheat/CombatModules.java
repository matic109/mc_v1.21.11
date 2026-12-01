package dev.mccheat;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import dev.mccheat.mixin.MinecraftClientAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** Combat modules other than AimAssist / Auto Clicker / Trigger Bot (those live in ClientFeatures). */
public final class CombatModules {
    private static long nextPearlAt;
    private static long nextXpAt;
    private static long nextInventoryTotemAt;
    private static long nextHotbarAt;
    private static long nextCrystalAt;
    private static long nextBreakAt;
    /** World age at which Auto Hit Crystal last attacked, so placing waits one tick behind it. */
    private static int crystalLastHitTick = -1;
    private static long nextJumpAt;

    private static float xpRestorePitch = Float.NaN;
    private static boolean jumpReleased = true;

    private CombatModules() { }

    public static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null) return;

        runJumpReset(client, player);
        runAutoInventoryTotem(client, player);
        runAutoHotbar(client, player);
        runAutoXp(client, player);
        runAggroPearl(client, player);
        runAutoHitCrystal(client, player);
        runAutoCrystal(client, player);
        releaseJump(client);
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

    private static void lookAt(ClientPlayerEntity player, Vec3d target) {
        double dx = target.x - player.getX();
        double dy = target.y - player.getEyeY();
        double dz = target.z - player.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        player.setYaw((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0));
        player.setPitch(MathHelper.clamp((float) -Math.toDegrees(Math.atan2(dy, horizontal)), -90.0F, 90.0F));
    }

    private static int findHotbar(PlayerEntity player, Item item) {
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isOf(item)) return i;
        }
        return -1;
    }

    private static int findInventory(PlayerEntity player, Item item) {
        for (int i = 0; i < 36; i++) {
            if (player.getInventory().getStack(i).isOf(item)) return i;
        }
        return -1;
    }

    /** Inventory index (0-35) to the slot id used by the player's own screen handler. */
    private static int containerSlot(int inventorySlot) {
        return inventorySlot < 9 ? 36 + inventorySlot : inventorySlot;
    }

    private static void select(PlayerEntity player, int hotbarSlot) {
        if (hotbarSlot >= 0 && hotbarSlot < 9) player.getInventory().setSelectedSlot(hotbarSlot);
    }

    private static void click(MinecraftClient client, int slotId, int button, SlotActionType type) {
        client.interactionManager.clickSlot(client.player.currentScreenHandler.syncId, slotId, button, type, client.player);
    }

    private static boolean swapToOffhand(MinecraftClient client, int inventorySlot) {
        if (inventorySlot < 0) return false;
        click(client, containerSlot(inventorySlot), 40, SlotActionType.SWAP);
        return true;
    }

    private static PlayerEntity nearestPlayer(MinecraftClient client, double range) {
        PlayerEntity best = null;
        double bestDist = range * range;
        for (PlayerEntity target : client.world.getPlayers()) {
            if (target == client.player || !target.isAlive()) continue;
            double dist = client.player.squaredDistanceTo(target);
            if (dist < bestDist) {
                bestDist = dist;
                best = target;
            }
        }
        return best;
    }

    private static List<EndCrystalEntity> crystals(MinecraftClient client, double range) {
        Box box = client.player.getBoundingBox().expand(range);
        return client.world.getEntitiesByClass(EndCrystalEntity.class, box,
                crystal -> crystal.isAlive() && client.player.distanceTo(crystal) <= range);
    }

    private static boolean attackEntity(MinecraftClient client, Entity target) {
        if (client.player.getAttackCooldownProgress(0.0F) < 0.92F) return false;
        client.interactionManager.attackEntity(client.player, target);
        client.player.swingHand(Hand.MAIN_HAND);
        return true;
    }

    private static BlockHitResult hit(BlockPos pos, Direction side) {
        return new BlockHitResult(Vec3d.ofCenter(pos).add(side.getOffsetX() * 0.5, side.getOffsetY() * 0.5, side.getOffsetZ() * 0.5), side, pos, false);
    }

    private static int leftDurabilityPercent(ItemStack stack) {
        if (!stack.isDamageable() || stack.getMaxDamage() <= 0) return 100;
        return (int) Math.round(100.0 * (stack.getMaxDamage() - stack.getDamage()) / stack.getMaxDamage());
    }

    // ------------------------------------------------------------------ jump reset

    private static void runJumpReset(MinecraftClient client, ClientPlayerEntity player) {
        String id = "autoJumpReset";
        if (!on(id)) return;
        if (player.hurtTime <= 0 || player.hurtTime < 6) return;
        if (!player.isOnGround() || player.isTouchingWater()) return;
        long now = System.currentTimeMillis();
        if (now < nextJumpAt) return;
        if (ThreadLocalRandom.current().nextDouble() * 100.0 > num(id, "chance", 95.0)) return;
        client.options.jumpKey.setPressed(true);
        jumpReleased = false;
        if (flag(id, "sprintReset", true) && player.isSprinting()) player.setSprinting(false);
        nextJumpAt = now + 350;
    }

    private static void releaseJump(MinecraftClient client) {
        if (!jumpReleased) {
            client.options.jumpKey.setPressed(false);
            jumpReleased = true;
        }
    }

    // ------------------------------------------------------------------ totems

    private static void runAutoInventoryTotem(MinecraftClient client, ClientPlayerEntity player) {
        String id = "autoInventoryTotem";
        if (!on(id)) return;
        // Only real inventory screens: the client's own menu must never be swapped out of.
        if (!(client.currentScreen instanceof HandledScreen<?>)) return;
        if (!player.getOffHandStack().isEmpty()) return;
        long now = System.currentTimeMillis();
        if (now < nextInventoryTotemAt) return;
        int slot = findInventory(player, Items.TOTEM_OF_UNDYING);
        if (slot < 0) return;
        double min = num(id, "minReaction", 77);
        double max = Math.max(min, num(id, "maxReaction", 200));
        double wait = flag(id, "humanize", true)
                ? min + ThreadLocalRandom.current().nextDouble() * (max - min)
                : min;
        nextInventoryTotemAt = now + (long) wait;
        swapToOffhand(client, slot);
        if (flag(id, "closeAfterSwap", true) && !player.getOffHandStack().isEmpty()) {
            client.setScreen(null);
        }
    }

    // ------------------------------------------------------------------ hotbar

    private static void runAutoHotbar(MinecraftClient client, ClientPlayerEntity player) {
        String id = "autoHotbar";
        if (!on(id)) return;
        long now = System.currentTimeMillis();
        if (now < nextHotbarAt) return;
        if (!flag(id, "autoSword", true)) return;

        int selected = player.getInventory().getSelectedSlot();
        ItemStack held = player.getInventory().getStack(selected);
        if (isWeapon(held)) return;
        int sword = findInventory(player, Items.NETHERITE_SWORD);
        if (sword < 0) sword = findInventory(player, Items.DIAMOND_SWORD);
        if (sword < 0) sword = findInventory(player, Items.IRON_SWORD);
        if (sword < 0) sword = findInventory(player, Items.STONE_SWORD);
        if (sword < 0) sword = findInventory(player, Items.WOODEN_SWORD);
        if (sword < 0) return;

        nextHotbarAt = now + (long) Math.max(100, num(id, "swapDelay", 1.0) * 50);
        click(client, containerSlot(sword), selected, SlotActionType.SWAP);
    }

    private static boolean isWeapon(ItemStack stack) {
        return stack.isOf(Items.NETHERITE_SWORD) || stack.isOf(Items.DIAMOND_SWORD)
                || stack.isOf(Items.IRON_SWORD) || stack.isOf(Items.STONE_SWORD)
                || stack.isOf(Items.WOODEN_SWORD) || stack.isOf(Items.NETHERITE_AXE)
                || stack.isOf(Items.DIAMOND_AXE) || stack.isOf(Items.IRON_AXE);
    }

    // ------------------------------------------------------------------ auto xp

    private static void runAutoXp(MinecraftClient client, ClientPlayerEntity player) {
        String id = "autoXp";
        if (!on(id)) return;
        long now = System.currentTimeMillis();
        if (!Float.isNaN(xpRestorePitch) && now >= nextXpAt) {
            player.setPitch(xpRestorePitch);
            xpRestorePitch = Float.NaN;
        }
        if (now < nextXpAt) return;

        double threshold = num(id, "durability", 45.0);
        boolean needsRepair = false;
        for (EquipmentSlot slot : new EquipmentSlot[] {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack armor = player.getEquippedStack(slot);
            if (armor.isDamageable() && leftDurabilityPercent(armor) < threshold) needsRepair = true;
        }
        if (!needsRepair) return;
        int bottle = findHotbar(player, Items.EXPERIENCE_BOTTLE);
        if (bottle < 0) return;

        int previous = player.getInventory().getSelectedSlot();
        select(player, bottle);
        if (flag(id, "lookDown", true)) {
            xpRestorePitch = player.getPitch();
            player.setPitch(78.0F);
        }
        client.interactionManager.interactItem(player, Hand.MAIN_HAND);
        player.swingHand(Hand.MAIN_HAND);
        select(player, previous);
        nextXpAt = now + (long) Math.max(60, num(id, "speed", 2.0) * 50);
    }

    // ------------------------------------------------------------------ aggro pearl

    private static void runAggroPearl(MinecraftClient client, ClientPlayerEntity player) {
        String id = "autoAggroPearl";
        if (!on(id)) return;
        long now = System.currentTimeMillis();
        if (now < nextPearlAt) return;
        double range = num(id, "range", 24.0);

        // Only react to a pearl somebody else has actually thrown: aim at that pearl instead of at
        // the player holding it, so the two pearls meet in the air.
        Box search = player.getBoundingBox().expand(range);
        EnderPearlEntity enemyPearl = null;
        double best = range * range;
        for (EnderPearlEntity throwing : client.world.getEntitiesByClass(EnderPearlEntity.class, search, pearl -> !pearl.isRemoved())) {
            if (throwing.getOwner() == player) continue;
            double squared = throwing.squaredDistanceTo(player);
            if (squared < best) {
                best = squared;
                enemyPearl = throwing;
            }
        }
        if (enemyPearl == null) return;

        int pearl = findHotbar(player, Items.ENDER_PEARL);
        if (pearl < 0) return;

        double lead = num(id, "leadTime", 3.0) * 0.05;
        Vec3d aim = enemyPearl.getEntityPos();
        if (flag(id, "predict", true)) aim = aim.add(enemyPearl.getVelocity().multiply(lead));

        int previous = player.getInventory().getSelectedSlot();
        float yaw = player.getYaw();
        float pitch = player.getPitch();
        lookAt(player, aim);
        select(player, pearl);
        client.interactionManager.interactItem(player, Hand.MAIN_HAND);
        player.swingHand(Hand.MAIN_HAND);
        if (flag(id, "swapBack", true)) {
            select(player, previous);
            player.setYaw(yaw);
            player.setPitch(pitch);
        }
        nextPearlAt = now + 600;
    }

    // ------------------------------------------------------------------ auto crystal

    // ------------------------------------------------------------------ auto hit crystal

    private static void runAutoHitCrystal(MinecraftClient client, ClientPlayerEntity player) {
        String id = "autoHitCrystal";
        if (!on(id)) return;
        if (client.currentScreen != null) return;
        if (flag(id, "onlyOnRightClick", true) && !client.options.useKey.isPressed()) return;
        if (flag(id, "requireHoldingCrystal", false) && !player.isHolding(Items.END_CRYSTAL)) return;
        if (flag(id, "requireHoldingWeapon", false) && !isWeapon(player.getMainHandStack())) return;

        // While another usable item is held, crystals are only hit when they are already under the
        // crosshair, so the use action is never stolen from a block, pearl or charge.
        if (holdsOtherUsable(player) && !(client.crosshairTarget instanceof EntityHitResult ehr
                && ehr.getEntity() instanceof EndCrystalEntity)) {
            return;
        }

        EndCrystalEntity crystal = findCrystalToBreak(client, player, id);
        if (crystal == null || !crystal.isAlive()) return;

        // Attack through the vanilla pipeline with the target forced onto the crosshair and the
        // miss timeout cleared, so the hit is a normal attack instead of a second action packet.
        MinecraftClientAccessor accessor = (MinecraftClientAccessor) client;
        accessor.mccheat$setAttackCooldown(0);
        client.crosshairTarget = new EntityHitResult(crystal);
        client.targetedEntity = crystal;
        accessor.mccheat$doAttack();
        crystalLastHitTick = player.age;
        if (client.crosshairTarget instanceof EntityHitResult) accessor.mccheat$setItemUseCooldown(1);
    }

    /** Whether Auto Hit Crystal currently has a crystal it would attack; used to gate placing. */
    private static boolean crystalTargetAvailable(MinecraftClient client, ClientPlayerEntity player) {
        if (!on("autoHitCrystal")) return false;
        return findCrystalToBreak(client, player, "autoHitCrystal") != null;
    }

    private static EndCrystalEntity findCrystalToBreak(MinecraftClient client, ClientPlayerEntity player, String id) {
        double range = num(id, "range", 4.5);
        boolean closest = Math.round(num(id, "targetMode", 0.0)) == 1;

        if (!closest) {
            if (client.crosshairTarget instanceof EntityHitResult ehr
                    && ehr.getEntity() instanceof EndCrystalEntity crystal
                    && crystal.isAlive()
                    && player.distanceTo(crystal) <= range) {
                return crystal;
            }
            return null;
        }

        EndCrystalEntity best = null;
        double bestDist = range * range;
        for (EndCrystalEntity crystal : crystals(client, range)) {
            if (!player.canSee(crystal)) continue;
            double dist = player.squaredDistanceTo(crystal);
            if (dist <= bestDist) {
                bestDist = dist;
                best = crystal;
            }
        }
        return best;
    }

    private static boolean holdsOtherUsable(ClientPlayerEntity player) {
        ItemStack main = player.getMainHandStack();
        if (main.isEmpty() || main.isOf(Items.END_CRYSTAL)) return false;
        if (isWeapon(main)) return false;
        return main.getItem() instanceof BlockItem
                || main.getMaxUseTime(player) > 0
                || main.isOf(Items.ENDER_PEARL) || main.isOf(Items.WIND_CHARGE) || main.isOf(Items.FLINT_AND_STEEL);
    }

    // ------------------------------------------------------------------ auto crystal

    private static void runAutoCrystal(MinecraftClient client, ClientPlayerEntity player) {
        String id = "autoCrystal";
        if (!on(id)) return;
        if (client.currentScreen != null) return;
        if (flag(id, "onlyOnRightClick", true) && !client.options.useKey.isPressed()) return;
        if (flag(id, "requireHoldingCrystal", false) && !player.isHolding(Items.END_CRYSTAL)) return;
        if (flag(id, "requireHoldingWeapon", false) && !isWeapon(player.getMainHandStack())) return;
        if (flag(id, "pauseOnBlocks", true) && holdsOtherUsable(player)) return;

        // Never place on the same tick the hit module attacks: the client sends one action per tick.
        if (crystalTargetAvailable(client, player) || crystalLastHitTick == player.age) return;

        long now = System.currentTimeMillis();
        if (now < nextCrystalAt) return;

        boolean offhandCrystal = flag(id, "preferOffhand", true) && player.getOffHandStack().isOf(Items.END_CRYSTAL);
        int crystalSlot = -1;
        if (!offhandCrystal) {
            crystalSlot = findHotbar(player, Items.END_CRYSTAL);
            if (crystalSlot < 0 && !player.getMainHandStack().isOf(Items.END_CRYSTAL)) return;
        }

        if (!(client.crosshairTarget instanceof BlockHitResult bhr)) return;
        BlockPos base = bhr.getBlockPos();
        if (!isUpperFace(bhr, num(id, "minSideHeight", 0.5))) return;

        BlockState state = client.world.getBlockState(base);
        boolean allowBedrock = !flag(id, "excludeBedrock", false);
        if (!(state.isOf(Blocks.OBSIDIAN) || (allowBedrock && state.isOf(Blocks.BEDROCK)))) return;

        BlockPos above = base.up();
        if (!client.world.isAir(above)) return;
        Box free = new Box(above.getX(), above.getY(), above.getZ(),
                above.getX() + 1, above.getY() + 2, above.getZ() + 1);
        if (!client.world.getOtherEntities(null, free).isEmpty()) return;

        double range = num(id, "range", 4.5);
        if (player.squaredDistanceTo(base.getX() + 0.5, base.getY() + 1.0, base.getZ() + 0.5) > range * range) return;

        if (!offhandCrystal && flag(id, "autoSwap", true) && crystalSlot != -1
                && player.getInventory().getSelectedSlot() != crystalSlot) {
            select(player, crystalSlot);
        }
        // Place through the vanilla use pipeline with the right-click delay cleared, so the
        // placement is a single normal use action instead of an extra interaction packet.
        MinecraftClientAccessor accessor = (MinecraftClientAccessor) client;
        accessor.mccheat$setItemUseCooldown(0);
        if (!client.options.useKey.isPressed()) accessor.mccheat$doItemUse();
        nextCrystalAt = now + 90;
    }

    private static boolean isUpperFace(BlockHitResult bhr, double minSideHeight) {
        Direction face = bhr.getSide();
        if (face == Direction.UP) return true;
        if (face == Direction.DOWN) return false;
        return bhr.getPos().y - bhr.getBlockPos().getY() >= minSideHeight;
    }

    /** Solid base (obsidian/bedrock) next to the target with room above for a crystal or anchor. */
    private static BlockPos findBase(MinecraftClient client, ClientPlayerEntity player, PlayerEntity target, double range, boolean crystal) {
        BlockPos feet = target.getBlockPos();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 0; dy >= -3; dy--) {
                    BlockPos base = feet.add(dx, dy, dz);
                    BlockState state = client.world.getBlockState(base);
                    boolean valid = state.isOf(Blocks.OBSIDIAN) || state.isOf(Blocks.BEDROCK)
                            || (!crystal && (state.isOf(Blocks.NETHERRACK) || state.isOf(Blocks.SOUL_SAND)
                            || state.isOf(Blocks.SOUL_SOIL) || state.isOf(Blocks.GLOWSTONE)));
                    if (!valid) continue;
                    if (!client.world.getBlockState(base.up()).isAir()) continue;
                    if (!client.world.getBlockState(base.up(2)).isAir()) continue;
                    if (player.getEyePos().distanceTo(Vec3d.ofCenter(base.up())) > range + 1.5) continue;
                    double dist = player.squaredDistanceTo(Vec3d.ofCenter(base.up()));
                    if (dist < bestDist) {
                        bestDist = dist;
                        best = base;
                    }
                }
            }
        }
        return best;
    }

}
