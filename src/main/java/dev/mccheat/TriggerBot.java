package dev.mccheat;

import dev.mccheat.mixin.MinecraftClientAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/** Trigger Bot ported from the supplied implementation to this project's Fabric/Yarn APIs. */
public final class TriggerBot {
    private static final String ID = "triggerBot";
    private static final long TARGET_MEMORY_MS = 4_000L;

    public static boolean isTriggerbotAttacking;

    private static long lastTimePacketMs;
    private static float serverTps = 20.0F;
    private static Entity lastTarget;
    private static long lastAttackMs;
    private static long acquiredAt;
    private static long readyAt;
    private static Plan plan = Plan.NONE;
    private static float earlyNeed = 0.4F;
    private static long lateExtraMs;
    private static float cooldownRoll = 0.78F;
    private static int critWaitTicks;
    /** Ticks the smart critical logic may hold an attack while the jump arc is rising. */
    private static final int CRIT_HOLD_TICKS = 12;

    private enum Plan { NONE, EARLY, LATE, RANGE }

    private TriggerBot() { }

    public static void tick(MinecraftClient client) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) {
            resetEngagement();
            lastTarget = null;
            lastAttackMs = 0L;
            return;
        }
        if (client.player == null || client.world == null || client.interactionManager == null) return;

        long now = System.currentTimeMillis();
        PlayerEntity player = client.player;
        boolean down = client.options.attackKey.isPressed();

        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "pauseInGui", true) && client.currentScreen != null) {
            resetEngagement();
            return;
        }
        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "weaponOnly", true) && !weaponReady(player)) {
            resetEngagement();
            return;
        }
        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "requireLeftClick", false) && !down) {
            resetEngagement();
            return;
        }
        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "pauseOnMining", false) && down
                && client.crosshairTarget instanceof BlockHitResult) {
            resetEngagement();
            return;
        }
        if (!player.isAlive() || player.isSpectator()) {
            resetEngagement();
            return;
        }

        if (lastTarget != null && (!lastTarget.isAlive() || lastTarget.isRemoved()
                || now - lastAttackMs > TARGET_MEMORY_MS || player.squaredDistanceTo(lastTarget) > 64.0)) {
            lastTarget = null;
        }

        double missChance = MathHelper.clamp(AnticheatTestMod.CONFIG.getModuleSetting(ID, "missChance", 0.0), 0.0, 100.0);
        Entity target = null;
        boolean beyondReach = false;
        if (client.crosshairTarget instanceof EntityHitResult hit && isValidTarget(client, hit.getEntity())) {
            target = hit.getEntity();
        }
        if (target == null && missChance > 0.0 && acquiredAt != 0L && plan == Plan.RANGE) {
            target = extendedCandidate(client, player);
            beyondReach = target != null;
        }
        if (target != null && AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "stickyTarget", false)
                && lastTarget != null && target != lastTarget) {
            target = null;
        }
        if (target == null) {
            resetEngagement();
            return;
        }

        if (acquiredAt == 0L) {
            acquiredAt = now;
            rollPlan(missChance);
            rollCooldown();
        }

        double reach = player.getEntityInteractionRange();
        if (plan == Plan.RANGE) {
            double distance = Math.sqrt(player.squaredDistanceTo(target));
            boolean edge = beyondReach || distance >= reach - 0.35;
            if (!edge && now - acquiredAt < 450L) return;
        } else if (beyondReach) {
            resetEngagement();
            return;
        }

        float neededCooldown = plan == Plan.EARLY ? earlyNeed : requiredCooldown(client, player);
        if (player.getAttackCooldownProgress(0.5F) < neededCooldown) {
            readyAt = 0L;
            return;
        }
        if (!critAllows(player)) {
            readyAt = 0L;
            return;
        }
        if (readyAt == 0L) readyAt = now + randomDelay()
                + (plan == Plan.LATE ? lateExtraMs : 0L);
        if (now < readyAt) return;

        // Run the ordinary Minecraft attack path. The flag prevents ignore-first-click from
        // swallowing this module's own attack while it still blocks the user's initial click.
        isTriggerbotAttacking = true;
        try {
            ((MinecraftClientAccessor) client).mccheat$doAttack();
        } finally {
            isTriggerbotAttacking = false;
        }
        player.resetTicksSinceLastAttack();
        ClientFeatures.markAttackTick(client);
        lastAttackMs = now;
        lastTarget = target;
        resetEngagement();
    }

    private static void rollPlan(double chance) {
        plan = Plan.NONE;
        if (chance <= 0.0) return;
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        if (rng.nextDouble() * 100.0 >= chance) return;
        switch (rng.nextInt(3)) {
            case 0 -> {
                plan = Plan.EARLY;
                earlyNeed = 0.15F + rng.nextFloat() * 0.4F;
            }
            case 1 -> {
                plan = Plan.LATE;
                lateExtraMs = 150L + rng.nextLong(200L);
            }
            default -> plan = Plan.RANGE;
        }
    }

    private static void rollCooldown() {
        double low = AnticheatTestMod.CONFIG.getModuleSetting(ID, "cooldownMin", 78.0);
        double high = AnticheatTestMod.CONFIG.getModuleSetting(ID, "cooldownMax", 100.0);
        if (high < low) {
            double swap = low;
            low = high;
            high = swap;
        }
        double percent = high <= low ? low : low + ThreadLocalRandom.current().nextDouble() * (high - low);
        cooldownRoll = (float) percent / 100.0F;
    }

    /**
     * Smart criticals: vanilla only awards the bonus while genuinely falling, so the hit is held
     * while the jump arc is still rising and released on the descending half. States where a
     * critical can never happen no matter the timing (sprinting, water, ladders, riding, blind)
     * are not delayed, because there is nothing to wait for.
     */
    private static boolean critAllows(PlayerEntity player) {
        if (!"Smart".equals(choiceName("critTiming", "None"))) return true;

        if (player.isClimbing() || player.isTouchingWater() || player.hasVehicle()
                || player.isSprinting() || player.hasStatusEffect(StatusEffects.BLINDNESS)) {
            critWaitTicks = 0;
            return true;
        }

        // The critical window itself: airborne, already losing height. The on-ground check keeps
        // a stale fall distance from the landing tick from counting.
        boolean descending = !player.isOnGround() && player.fallDistance > 0.0F
                && player.getVelocity().y <= 0.0;
        if (descending) {
            critWaitTicks = 0;
            return true;
        }

        // Nothing to crit off yet: wait for the arc to turn over, but never stall a swing forever.
        if (++critWaitTicks > CRIT_HOLD_TICKS) {
            critWaitTicks = 0;
            return true;
        }
        return false;
    }

    private static long randomDelay() {
        double first = AnticheatTestMod.CONFIG.getModuleSetting(ID, "delayMin", 25.0);
        double second = AnticheatTestMod.CONFIG.getModuleSetting(ID, "delayMax", 75.0);
        int low = (int) Math.round(Math.max(0.0, Math.min(first, second)));
        int high = (int) Math.round(Math.max(0.0, Math.max(first, second)));
        return high <= low ? low : low + ThreadLocalRandom.current().nextInt(high - low + 1);
    }

    private static float requiredCooldown(MinecraftClient client, PlayerEntity player) {
        if (!AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "antiLag", false)) return cooldownRoll;
        float pingMs = 0.0F;
        if (client.getNetworkHandler() != null) {
            PlayerListEntry info = client.getNetworkHandler().getPlayerListEntry(player.getUuid());
            if (info != null) pingMs = info.getLatency();
        }
        float fullMs = Math.max(200.0F, 50.0F / player.getAttackCooldownProgressPerTick());
        float pingCredit = (pingMs * 0.5F) / fullMs;
        float tpsPenalty = serverTps < 19.5F ? (20.0F - serverTps) / 20.0F * 0.5F : 0.0F;
        return MathHelper.clamp(cooldownRoll - pingCredit + tpsPenalty, 0.3F, 1.0F);
    }

    public static void onUpdateTimePacket() {
        long now = System.currentTimeMillis();
        if (lastTimePacketMs != 0L) {
            long diff = now - lastTimePacketMs;
            if (diff > 0L) {
                float tps = (float) MathHelper.clamp(20_000.0 / diff, 1.0, 20.0);
                serverTps = serverTps * 0.9F + tps * 0.1F;
            }
        }
        lastTimePacketMs = now;
    }

    private static boolean weaponReady(PlayerEntity player) {
        ItemStack stack = player.getMainHandStack();
        if (stack.isEmpty()) return false;
        String path = Registries.ITEM.getId(stack.getItem()).getPath();
        return path.endsWith("_sword") || path.endsWith("_axe") || path.equals("mace")
                || path.equals("trident") || path.endsWith("_spear");
    }

    private static boolean isValidTarget(MinecraftClient client, Entity entity) {
        if (!(entity instanceof LivingEntity living) || entity instanceof ArmorStandEntity) return false;
        if (entity == client.player || !living.isAlive() || living.isSpectator()) return false;
        return entity instanceof PlayerEntity || entity instanceof Monster;
    }

    private static Entity extendedCandidate(MinecraftClient client, PlayerEntity player) {
        double reach = player.getEntityInteractionRange();
        Vec3d eye = player.getEyePos();
        Vec3d look = player.getRotationVector();
        Vec3d end = eye.add(look.multiply(reach + 1.2));
        Entity best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Entity candidate : client.world.getEntities()) {
            if (!isValidTarget(client, candidate)) continue;
            Box box = candidate.getBoundingBox().expand(candidate.getTargetingMargin());
            Optional<Vec3d> clip = box.raycast(eye, end);
            if (clip.isEmpty()) continue;
            double distance = eye.squaredDistanceTo(clip.get());
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        return best;
    }

    private static String choiceName(String key, String fallback) {
        ModuleCatalog.Module module = ModuleCatalog.find(ID);
        if (module != null) {
            for (ModuleCatalog.Setting setting : module.settings()) {
                if (setting.isChoice() && setting.key().equals(key)) {
                    return setting.optionName(AnticheatTestMod.CONFIG.getModuleSetting(ID, key, setting.initial()));
                }
            }
        }
        return fallback;
    }

    private static void resetEngagement() {
        acquiredAt = 0L;
        readyAt = 0L;
        plan = Plan.NONE;
        lateExtraMs = 0L;
        critWaitTicks = 0;
    }

    public static boolean shouldCancelManualAttack() {
        if (isTriggerbotAttacking || !AnticheatTestMod.CONFIG.moduleEnabled(ID)) return false;
        if (!AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "requireLeftClick", false)
                || !AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "ignoreFirstClick", true)) return false;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.world == null || client.currentScreen != null) return false;
        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "weaponOnly", true) && !weaponReady(client.player)) return false;
        return !(client.crosshairTarget instanceof BlockHitResult);
    }
}
