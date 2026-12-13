package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.Map;

public final class ClientFeatures {
    private static final Map<String, Boolean> keyWasDown = new HashMap<>();
    private static long nextClickAt;
    /** Last target that was hit; sticky mode refuses to engage anything else. */
    /** When the current engagement started; 0 means no target has been engaged yet. */
    /** Wall-clock time the next attack is allowed; 0 means it has to be scheduled again. */
    /** Time of the last attack, so a stale lock expires. */
    /** What the miss-chance roll picked for this engagement. */
    /** Cooldown percentage the early plan attacks at. */
    /** Extra wait the late plan adds before attacking. */
    /** Random cooldown threshold (0.01–1.0) selected for this attack cycle. */
    /** Ticks spent waiting for a critical fall before giving up. */
    /** Last server world time used to estimate the server tick rate. */
    /** Smoothed server tick rate, used to relax the cooldown while the server runs slow. */
    /** How long a locked target survives without being hit before it is dropped. */

    private static long lastAttackTick = Long.MIN_VALUE;
    /** Target the aim point is locked to; switching targets restarts the aim from rest. */
    private static Entity aimTarget;
    /** Smoothed world-space point on the target's head that the crosshair follows. */
    private static double aimPointX;
    private static double aimPointY;
    private static double aimPointZ;
    /** Per-tick motion of that aim point. */
    private static double aimPointVelX;
    private static double aimPointVelY;
    private static double aimPointVelZ;
    /** Ticks left in the current sweep onto the target; 0 means the crosshair is on the head. */
    private static double aimTicksLeft;

    private ClientFeatures() { }

    public static void tick(MinecraftClient client) {
        pollModuleKeybinds(client);
        if (PearlCatchModule.ownsActions(client)) AutoMaceModule.suspend(client);
        PearlCatchModule.tick(client);
        if (PearlCatchModule.ownsActions(client)) {
            SilentAim.tick(client);
            return;
        }
        FastPlace.tick(client);
        if (client.player == null || client.world == null || client.interactionManager == null) {
            AutoMaceModule.tick(client);
            return;
        }
        Blink.tick(client);
        BackTrack.tick(client);
        SprintTapModules.tick(client);
        runAimAssist(client);
        SilentAim.tick(client);
        HitFlick.tick(client);
        TriggerBot.tick(client);
        runAutoClicker(client);
        BowAimbot.tick(client);
        AutoWalk.tick(client);
        AutoTotem.tick(client);
        AutoTool.tick(client);
        AnchorMacro.tick(client);
        CombatModules.tick(client);
        CrystalOptimizer.tick(client);
        CrystalAuraModule.tick(client);
        AutoShieldBreaker.tick(client);
        InstaCart.tick(client);
        SpearMaceDTap.tick(client);
        AutoMaceModule.tick(client);
        DonutBlockEsp.tick(client);
        BaseFinder.tick(client);
        StaffDetector.tick(client);
        AutoOreMiner.tick(client);
        BreachSwapModule.tick(client);
        AttributeSwapModule.tick(client);
        AutoDHand.tick(client);
        Scaffold.tick(client);
        MiscModules.tick(client);
    }

    private static void runAimAssist(MinecraftClient client) {
        String id = "aimAssist";
        if (!AnticheatTestMod.CONFIG.moduleEnabled(id)
                || (AnticheatTestMod.CONFIG.moduleBoolSetting(id, "clickAim", false) && !client.options.attackKey.isPressed())) {
            resetAimMotion();
            return;
        }

        PlayerEntity player = client.player;
        double range = AnticheatTestMod.CONFIG.getModuleSetting(id, "range", 4.5);
        double fov = AnticheatTestMod.CONFIG.getModuleSetting(id, "fov", 20.0);
        double strength = MathHelper.clamp(AnticheatTestMod.CONFIG.getModuleSetting(id, "strength", 1.0), 0.1, 3.0);
        double smooth = MathHelper.clamp(AnticheatTestMod.CONFIG.getModuleSetting(id, "smooth", 6.0), 1.0, 20.0);
        double aimHeight = MathHelper.clamp(AnticheatTestMod.CONFIG.getModuleSetting(id, "aimHeight", 100.0) / 100.0, 0.0, 1.0);
        double predictTicks = MathHelper.clamp(AnticheatTestMod.CONFIG.getModuleSetting(id, "predictTicks", 1.0), 0.0, 5.0);
        boolean predict = AnticheatTestMod.CONFIG.moduleBoolSetting(id, "predict", true) && predictTicks > 0.0;
        boolean ignoreWalls = AnticheatTestMod.CONFIG.moduleBoolSetting(id, "ignoreWalls", false);
        boolean sortDistance = AnticheatTestMod.CONFIG.moduleBoolSetting(id, "sortDistance", true);
        boolean horizontalOnly = AnticheatTestMod.CONFIG.moduleBoolSetting(id, "horizontalOnly", false);

        // Target selection mirrors the reference AimAssist: everything inside Range and the FOV
        // cone, measured to the chosen aim point rather than to the feet, then sorted by distance
        // or by smallest angle.
        PlayerEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (PlayerEntity target : client.world.getPlayers()) {
            if (target == player || !target.isAlive() || player.distanceTo(target) > range) continue;
            if (!ignoreWalls && !player.canSee(target)) continue;
            float[] rotations = rotationsTo(player, target.getX(), aimHeightOf(target, aimHeight), target.getZ());
            double yawDelta = Math.abs(MathHelper.wrapDegrees(rotations[0] - player.getYaw()));
            double pitchDelta = horizontalOnly ? 0.0 : Math.abs(rotations[1] - player.getPitch());
            double angle = Math.hypot(yawDelta, pitchDelta);
            if (angle > fov * 0.5) continue;
            double score = sortDistance ? player.distanceTo(target) : angle;
            if (score < bestScore) {
                bestScore = score;
                best = target;
            }
        }
        if (best == null) {
            resetAimMotion();
            return;
        }
        double smoothNorm = MathHelper.clamp((smooth - 1.0) / 19.0, 0.0, 1.0);
        double grip = MathHelper.clamp(strength, 0.1, 3.0);
        if (best != aimTarget) {
            aimTarget = best;
            aimPointX = best.getX();
            aimPointY = aimHeightOf(best, aimHeight);
            aimPointZ = best.getZ();
            aimPointVelX = 0.0;
            aimPointVelY = 0.0;
            aimPointVelZ = 0.0;
            // One planned sweep onto the new target: the whole gap is spread over a few ticks
            // instead of a burst of impulses, so the crosshair travels in a single smooth track
            // and lands exactly on the head. Smoothness only chooses how long that sweep takes,
            // so the lock stays about as fast as raw aim at any setting.
            aimTicksLeft = Math.max(1.0, (1.0 + 6.0 * smoothNorm) / grip);
        }

        // Follow the head through a smoothed world-space point. For a steadily moving target this
        // is the exact head position (the velocity lead cancels the filtering lag), while the
        // tick-to-tick noise of a jumping or strafing target never reaches the camera.
        double track = 1.0 - 0.55 * smoothNorm;
        double lead = (1.0 - track) / track;
        double baseX = best.getX();
        double baseY = aimHeightOf(best, aimHeight);
        double baseZ = best.getZ();
        if (predict) {
            // Relative velocity times the configured lead, so a strafing or falling opponent is
            // met on the head instead of trailed by however long the sweep takes.
            Vec3d prediction = best.getVelocity().subtract(player.getVelocity()).multiply(predictTicks);
            baseX += prediction.x;
            baseY += prediction.y;
            baseZ += prediction.z;
        }
        double goalX = baseX + aimPointVelX * lead;
        double goalY = baseY + aimPointVelY * lead;
        double goalZ = baseZ + aimPointVelZ * lead;
        double newX = aimPointX + (goalX - aimPointX) * track;
        double newY = aimPointY + (goalY - aimPointY) * track;
        double newZ = aimPointZ + (goalZ - aimPointZ) * track;
        aimPointVelX = newX - aimPointX;
        aimPointVelY = newY - aimPointY;
        aimPointVelZ = newZ - aimPointZ;
        aimPointX = newX;
        aimPointY = newY;
        aimPointZ = newZ;

        double dx = aimPointX - player.getX();
        double dy = aimPointY - player.getEyeY();
        double dz = aimPointZ - player.getZ();
        float wantYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float wantPitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        float yawDelta = MathHelper.wrapDegrees(wantYaw - player.getYaw());
        float pitchDelta = wantPitch - player.getPitch();

        // Divide the remaining rotation evenly over the ticks left in the sweep: one straight path
        // at a steady speed that arrives on the head, instead of ever smaller corrections. Once
        // the sweep is done this is simply "go to the head" every tick, so the camera rides a
        // jump or a strafe frame for frame with no lag, no catch-up and no vertical bobbing.
        double denom = aimTicksLeft > 0.0 ? aimTicksLeft : 1.0;
        if (grip < 1.0) denom = Math.max(denom, 1.0 / grip);
        if (aimTicksLeft > 0.0) aimTicksLeft -= 1.0;

        double stepYaw = yawDelta / denom;
        double stepPitch = horizontalOnly ? 0.0 : pitchDelta / denom;
        // Ignore corrections too small to move a pixel, so a centred head cannot twitch.
        if (Math.abs(stepYaw) < 0.0005) stepYaw = 0.0;
        if (Math.abs(stepPitch) < 0.0005) stepPitch = 0.0;

        // Applied as an exact float delta: no whole-pixel rounding between ticks, which is what
        // made the rotation stair-step and read as jitter.
        player.setYaw(player.getYaw() + (float) stepYaw);
        player.setPitch(MathHelper.clamp(player.getPitch() + (float) stepPitch, -90.0F, 90.0F));
    }

    /** Clears the lock so a fresh target starts a new sweep. */
    private static void resetAimMotion() {
        aimTarget = null;
        aimPointVelX = 0.0;
        aimPointVelY = 0.0;
        aimPointVelZ = 0.0;
        aimTicksLeft = 0.0;
    }

    /** Aim point on the target: 100% is the eyes, 0% the feet. */
    private static double aimHeightOf(Entity target, double fraction) {
        return target.getY() + (target.getEyeY() - target.getY()) * fraction;
    }

    private static float[] rotationsTo(PlayerEntity player, double targetX, double targetY, double targetZ) {
        double dx = targetX - player.getX();
        double dy = targetY - player.getEyeY();
        double dz = targetZ - player.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        return new float[] {
                (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0),
                (float) -Math.toDegrees(Math.atan2(dy, horizontal))
        };
    }

    private static void runAutoClicker(MinecraftClient client) {
        String id = "autoClicker";
        if (!AnticheatTestMod.CONFIG.moduleEnabled(id)) return;
        if (AnticheatTestMod.CONFIG.moduleBoolSetting(id, "holdMode", true) && !client.options.attackKey.isPressed()) return;
        long now = System.currentTimeMillis();
        if (now < nextClickAt) return;
        Entity target = crosshairEntity(client);
        if (!(target instanceof LivingEntity living) || !living.isAlive()) return;
        if (AnticheatTestMod.CONFIG.moduleBoolSetting(id, "cooldownSync", true)
                && client.player.getAttackCooldownProgress(0.0F) < 1.0F) return;
        if (!attack(client, target)) return;
        double cps = Math.max(1.0, AnticheatTestMod.CONFIG.getModuleSetting(id, "cps", 14.0));
        nextClickAt = now + Math.max(50L, Math.round(1000.0 / cps));
    }

    /**
     * Attacks once the crosshair target is in reach and the attack cooldown reaches a threshold
     * that is re-rolled for every attack cycle. The miss-chance setting turns a share of the
     * cycles into an early hit, an extra delay or a deliberately out-of-reach swing.
     */
    private static Entity crosshairEntity(MinecraftClient client) {
        if (client.crosshairTarget instanceof EntityHitResult hit) {
            Entity entity = hit.getEntity();
            if (entity != client.player && entity.isAlive()) return entity;
        }
        return null;
    }

    private static boolean attack(MinecraftClient client, Entity target) {
        long tick = client.world.getTime();
        if (tick == lastAttackTick) return false;
        lastAttackTick = tick;
        client.interactionManager.attackEntity(client.player, target);
        client.player.swingHand(Hand.MAIN_HAND);
        return true;
    }

    static void markAttackTick(MinecraftClient client) {
        if (client.world != null) lastAttackTick = client.world.getTime();
    }

    private static void pollModuleKeybinds(MinecraftClient client) {
        for (ModuleCatalog.Module module : ModuleCatalog.ALL) {
            int keyCode = AnticheatTestMod.CONFIG.moduleKeybind(module.id());
            if (keyCode <= 0) continue;
            // Keybinds are mouse buttons (left/right); keyboard codes never arrive here.
            boolean down = ModScreen.isMouseBind(keyCode)
                    ? GLFW.glfwGetMouseButton(client.getWindow().getHandle(),
                            keyCode - ModScreen.MOUSE_BIND_BASE) == GLFW.GLFW_PRESS
                    : InputUtil.isKeyPressed(client.getWindow(), keyCode);
            boolean wasDown = keyWasDown.getOrDefault(module.id(), false);
            if (down && !wasDown) {
                boolean enabled = !AnticheatTestMod.CONFIG.moduleEnabled(module.id());
                AnticheatTestMod.CONFIG.setModuleEnabled(module.id(), enabled);
                if (!module.id().equals("pearlCatch")) AnticheatTestMod.CONFIG.save();
                AttributeSwapModule.onModuleToggled(module.id(), enabled);
                Notifications.moduleToggled(module.name(), enabled);
            }
            keyWasDown.put(module.id(), down);
        }
    }

    /** Returns only a living player currently under the normal crosshair target. */
    public static PlayerEntity getHudTarget(MinecraftClient client) {
        if (client.player == null || client.world == null || !(client.crosshairTarget instanceof EntityHitResult hit)) {
            return null;
        }
        Entity entity = hit.getEntity();
        if (!(entity instanceof PlayerEntity target) || target == client.player || !target.isAlive()) return null;
        if (client.player.distanceTo(target) > client.player.getEntityInteractionRange()) return null;
        return target;
    }
}
