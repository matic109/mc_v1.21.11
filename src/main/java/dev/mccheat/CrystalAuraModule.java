package dev.mccheat;

import net.minecraft.block.Blocks;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.Items;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.entity.projectile.ProjectileUtil;
import net.minecraft.world.RaycastContext;

/**
 * Crystal Aura: while the use key is held, repeats crystal interactions at the crosshair — breaks a
 * crystal the crosshair is on, or places one on the obsidian/bedrock under it. The vanilla use is
 * cancelled for the same tick (see the client mixin) so only the aura acts.
 */
public final class CrystalAuraModule {
    private static final String ID = "crystalAura";

    private static ClientPlayerEntity player;
    private static ClientWorld world;
    private static Placement placement;
    private static EndCrystalEntity lastAttacked;
    private static long retryBreakAt;
    private static long nextPlace;
    private static long nextBreak;

    private CrystalAuraModule() { }

    /** True when the aura is about to act on the crosshair, so the vanilla use must not run. */
    public static boolean consumesUse(MinecraftClient client) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) return false;
        ClientPlayerEntity local = client.player;
        if (local == null || client.world == null || client.interactionManager == null) return false;
        if (!canAct(client, local)) return false;
        Aim aim = aimedTarget(client);
        if (aim == null) return false;
        // Only swallow the use when the aura really has something to do with it.
        if (aim.crystal() != null) return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "break", true);
        return aim.hand() != null && AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "place", true);
    }

    public static void tick(MinecraftClient client) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) {
            reset();
            return;
        }
        ClientPlayerEntity local = client.player;
        ClientWorld level = client.world;
        if (local == null || level == null || client.interactionManager == null) {
            reset();
            return;
        }
        if (local != player || level != world) {
            reset();
            player = local;
            world = level;
        }

        boolean using = client.options.useKey.isPressed();
        if (!using) {
            // A depleted stack may still finish the placement it already sent.
            if (placement != null && placement.handIsEmpty(local)) placement = null;
            return;
        }

        long now = local.age;
        if (placement != null) {
            if (crystalAt(level, placement.base()) != null) placement = placement.confirmed();
            else if (now >= placement.retryAt()) placement = null;
        }

        Aim aim = aimedTarget(client);
        if (aim == null) return;
        if (aim.crystal() != null) breakCrystal(client, aim, now);
        else if (aim.hand() != null) placeCrystal(client, aim, now);
    }

    private static Aim aimedTarget(MinecraftClient client) {
        ClientPlayerEntity local = client.player;
        if (!canAct(client, local)) return null;
        Hand hand = crystalHand(local);
        if (hand == null && (placement == null || !client.options.useKey.isPressed() || !placement.handIsEmpty(local))) {
            return null;
        }
        if (client.crosshairTarget == null) return null;
        Aim aim;
        if (client.crosshairTarget instanceof EntityHitResult entity
                && entity.getEntity() instanceof EndCrystalEntity crystal && crystal.isAlive()) {
            aim = new Aim(null, crystal, hand);
        } else if (client.crosshairTarget instanceof BlockHitResult block
                && block.getType() == HitResult.Type.BLOCK
                && isCrystalBase(client.world.getBlockState(block.getBlockPos()))) {
            aim = new Aim(block, crystalAt(client.world, block.getBlockPos()), hand);
        } else {
            return null;
        }
        return hand != null || (placement != null && placement.base().equals(aim.base())) ? aim : null;
    }

    private static void placeCrystal(MinecraftClient client, Aim aim, long now) {
        if (!AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "place", true)) return;
        BlockHitResult block = aim.block();
        if (block == null) return;
        BlockPos base = block.getBlockPos();
        BlockPos above = base.up();
        ClientWorld level = client.world;
        if (now < nextPlace || (placement != null && now < placement.retryAt())
                || level.isOutOfHeightLimit(above) || !level.getWorldBorder().contains(base)
                || !level.isAir(above) || !level.getEntitiesByClass(EndCrystalEntity.class, crystalSpace(base),
                        EndCrystalEntity::isAlive).isEmpty()) {
            return;
        }

        ClientPlayerEntity local = client.player;
        ActionResult result = client.interactionManager.interactBlock(local, aim.hand(), block);
        if (result.isAccepted()) local.swingHand(aim.hand());

        nextPlace = now + placeDelay();
        long retryAt = now + confirmationTicks(client);
        if (result.isAccepted()) {
            placement = new Placement(base, aim.hand(), local.getInventory().getSelectedSlot(), retryAt);
        } else {
            nextPlace = Math.max(nextPlace, retryAt);
        }
    }

    private static void breakCrystal(MinecraftClient client, Aim aim, long now) {
        if (!AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "break", true)) return;
        EndCrystalEntity crystal = aim.crystal();
        ClientPlayerEntity local = client.player;
        if (now < nextBreak || (crystal == lastAttacked && now < retryBreakAt) || !canBreakWithMainHand(local)) return;
        // When the crosshair still hits the base, only break the crystal that base really exposes.
        if (aim.block() != null && !isCrystalVisible(client.world, local, crystal)) return;

        client.interactionManager.attackEntity(local, crystal);
        local.swingHand(Hand.MAIN_HAND);
        lastAttacked = crystal;
        retryBreakAt = now + confirmationTicks(client);
        nextBreak = now + breakDelay();
    }

    private static boolean canAct(MinecraftClient client, ClientPlayerEntity local) {
        return local != null && client.world != null && client.interactionManager != null
                && client.getCameraEntity() == local && client.currentScreen == null && !client.isPaused()
                && client.isWindowFocused() && local.isAlive() && !local.isSpectator() && !local.isUsingItem()
                && !client.interactionManager.isBreakingBlock() && !client.options.attackKey.isPressed()
                && !Freecam.active();
    }

    private static Hand crystalHand(ClientPlayerEntity local) {
        if (local.getMainHandStack().isOf(Items.END_CRYSTAL)) return Hand.MAIN_HAND;
        return local.getOffHandStack().isOf(Items.END_CRYSTAL) ? Hand.OFF_HAND : null;
    }

    private static EndCrystalEntity crystalAt(ClientWorld level, BlockPos base) {
        BlockPos above = base.up();
        var crystals = level.getEntitiesByClass(EndCrystalEntity.class, crystalSpace(base),
                crystal -> crystal.isAlive() && crystal.getBlockPos().equals(above));
        return crystals.isEmpty() ? null : crystals.getFirst();
    }

    private static boolean isCrystalBase(BlockState state) {
        return state.isOf(Blocks.OBSIDIAN) || state.isOf(Blocks.BEDROCK);
    }

    private static Box crystalSpace(BlockPos base) {
        BlockPos above = base.up();
        return new Box(above.getX(), above.getY(), above.getZ(),
                above.getX() + 1.0, above.getY() + 2.0, above.getZ() + 1.0);
    }

    /** Waits longer on a laggy connection so a placement is confirmed before the next is sent. */
    private static int confirmationTicks(MinecraftClient client) {
        var handler = client.getNetworkHandler();
        var entry = handler == null || client.player == null ? null
                : handler.getPlayerListEntry(client.player.getUuid());
        int latency = entry == null ? 0 : Math.max(0, entry.getLatency());
        return MathHelper.clamp(3 + latency / 50, 3, 20);
    }

    /** A weakness debuff can make the hit too weak to break a crystal at all. */
    private static boolean canBreakWithMainHand(ClientPlayerEntity local) {
        StatusEffectInstance weakness = local.getStatusEffect(StatusEffects.WEAKNESS);
        if (weakness == null || local.isCreative()) return true;
        double attack = local.getAttributeValue(EntityAttributes.ATTACK_DAMAGE);
        StatusEffectInstance strength = local.getStatusEffect(StatusEffects.STRENGTH);
        if (strength != null) attack += 3 * (strength.getAmplifier() + 1);
        return attack > 4 * (weakness.getAmplifier() + 1);
    }

    /**
     * The crystal center often sits behind the base block while an edge sticks out, so several
     * points on the crystal are tested for a clear line of sight before breaking it.
     */
    private static boolean isCrystalVisible(ClientWorld level, ClientPlayerEntity local, EndCrystalEntity crystal) {
        Vec3d eye = local.getEyePos();
        double reach = local.getEntityInteractionRange();
        Box box = crystal.getBoundingBox();
        Vec3d center = box.getCenter();
        if (center.squaredDistanceTo(eye) > reach * reach) return false;
        Vec3d[] samples = {
                center,
                new Vec3d(center.x, box.maxY - 0.15, center.z),
                new Vec3d(center.x, box.minY + 0.15, center.z),
                new Vec3d(box.minX + 0.15, center.y, center.z),
                new Vec3d(box.maxX - 0.15, center.y, center.z),
                new Vec3d(center.x, center.y, box.minZ + 0.15),
                new Vec3d(center.x, center.y, box.maxZ - 0.15)
        };
        for (Vec3d sample : samples) {
            Vec3d end = eye.add(sample.subtract(eye).normalize().multiply(reach));
            Vec3d visibleEnd = level.raycast(new RaycastContext(eye, end,
                    RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, local)).getPos();
            if (!box.contains(eye) && box.raycast(eye, visibleEnd).isEmpty()) continue;
            Box search = local.getBoundingBox().union(new Box(visibleEnd, visibleEnd)).expand(1.0);
            EntityHitResult hit = ProjectileUtil.getEntityCollision(level, local, eye, visibleEnd, search,
                    entity -> entity == crystal, (float) eye.squaredDistanceTo(visibleEnd));
            if (hit != null && hit.getEntity() == crystal) return true;
        }
        return false;
    }

    private static int placeDelay() {
        return Math.max(0, (int) Math.round(AnticheatTestMod.CONFIG.getModuleSetting(ID, "placeDelay", 2.0)));
    }

    private static int breakDelay() {
        return Math.max(0, (int) Math.round(AnticheatTestMod.CONFIG.getModuleSetting(ID, "breakDelay", 0.0)));
    }

    private static void reset() {
        player = null;
        world = null;
        placement = null;
        lastAttacked = null;
        retryBreakAt = 0;
        nextPlace = 0;
        nextBreak = 0;
    }

    private record Aim(BlockHitResult block, EndCrystalEntity crystal, Hand hand) {
        BlockPos base() {
            return block == null ? crystal.getBlockPos().down() : block.getBlockPos();
        }
    }

    private record Placement(BlockPos base, Hand hand, int slot, long retryAt) {
        Placement confirmed() {
            return retryAt == 0 ? this : new Placement(base, hand, slot, 0);
        }

        boolean handIsEmpty(ClientPlayerEntity local) {
            return local.getStackInHand(hand).isEmpty()
                    && (hand == Hand.OFF_HAND || local.getInventory().getSelectedSlot() == slot);
        }
    }
}
