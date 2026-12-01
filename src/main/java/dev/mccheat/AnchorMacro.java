package dev.mccheat;

import dev.mccheat.mixin.MinecraftClientAccessor;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.RespawnAnchorBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.ShieldItem;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.Vec3i;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;

/**
 * Anchor Macro: places, charges and detonates respawn anchors, either from the keys you press or
 * fully automatically through Anchor Aura, which aims with humanized silent rotations.
 */
public final class AnchorMacro {
    private static final String ID = "anchorMacro";
    private static final int OFFHAND_SLOT = 40;
    private static final Random RANDOM = new Random();

    private static int switchCounter;
    private static int glowstoneCounter;
    private static int explodeCounter;
    private static int switchBackCounter;
    private static int pauseCounter;
    private static int chargeTimeout;
    private static int currentDoubleAnchorCount;
    private static boolean chargedGlowstone;
    private static boolean exploded;
    private static boolean needsSwitchBack;
    private static boolean activateLatched;
    private static boolean activateWasDown;
    private static int latchWaitTicks;
    private static BlockPos placedAnchorPos;
    private static BlockPos fireBreakPending;
    private static int fireBreakTicks;
    private static int placeTimeout;
    private static int noAimTicks;
    private static final List<PlayerEntity> DEAD_PLAYERS = new ArrayList<>();

    private static BlockPos auraLockedPos;
    private static boolean auraWasRotating;
    private static int auraSavedSlot = -1;
    private static int auraAimTicks;
    private static int auraActionCooldown;
    private static double auraInitialAngDist = 22.0;
    private static double auraBaseSpeed = 40.0;
    private static double auraStartMult = 0.44;
    private static double auraMidMult = 1.12;
    private static double auraEndMult = 0.54;
    private static float auraArcSign = 1.0F;
    private static double auraFaceOffsetU;
    private static double auraFaceOffsetV;
    private static float auraJitterYaw;
    private static float auraJitterPitch;

    private static float serverYaw;
    private static float serverPitch;
    private static boolean rotating;

    private AnchorMacro() { }

    public static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID) || player == null || client.world == null
                || client.interactionManager == null || client.currentScreen != null) {
            releaseAuraAim(client);
            return;
        }

        if (auraActionCooldown > 0) auraActionCooldown--;
        if (pauseCounter > 0) {
            pauseCounter--;
            releaseAuraAim(client);
            return;
        }
        if (flag("pauseOnKill", true) && checkDeadPlayers(client, player)) {
            pauseCounter = (int) (num("pauseTime", 2.0) * 20);
            releaseAuraAim(client);
            return;
        }
        if (isEatingOrBlocking(client, player)) {
            releaseAuraAim(client);
            return;
        }
        if (needsSwitchBack && flag("switchBack", true)) {
            if (switchBackCounter < (int) num("switchBackDelay", 5.0)) {
                switchBackCounter++;
                return;
            }
            switchBackCounter = 0;
            if (auraSavedSlot >= 0 && auraSavedSlot < 9) {
                select(player, auraSavedSlot);
                auraSavedSlot = -1;
            } else {
                swapTo(player, Items.RESPAWN_ANCHOR);
            }
            needsSwitchBack = false;
            return;
        }

        boolean activateKeyDown = mouseDown(client, activateBinding());
        boolean placeHeld = mouseDown(client, placeBinding());
        boolean clickMode = "Click".equals(choiceName("activation", "Hold"));

        boolean activateHeld;
        if (clickMode) {
            if (activateKeyDown && !activateWasDown) {
                activateLatched = true;
                latchWaitTicks = 0;
            }
            activateHeld = activateLatched;
        } else {
            activateHeld = activateKeyDown;
        }
        activateWasDown = activateKeyDown;

        if (flag("anchorAura", false) && (flag("auraAutoExplode", true) || activateHeld)) {
            if (tickAnchorAura(client, player)) return;
        } else {
            releaseAuraAim(client);
        }

        if (!activateHeld && !placeHeld) {
            activateLatched = false;
            latchWaitTicks = 0;
            chargedGlowstone = false;
            exploded = false;
            needsSwitchBack = false;
            currentDoubleAnchorCount = 0;
            placedAnchorPos = null;
            placeTimeout = 0;
            return;
        }

        double switchDelay = num("switchDelay", 0.0);
        BlockPos targetPos;

        if (placeHeld && !activateHeld) {
            if (placedAnchorPos != null && exploded && currentDoubleAnchorCount == 0) {
                placedAnchorPos = null;
                placeTimeout = 0;
                chargedGlowstone = false;
                exploded = false;
            }

            if (placedAnchorPos == null) {
                BlockPos hitPos = crosshairBlock(client);
                if (hitPos == null) return;
                BlockState hitState = client.world.getBlockState(hitPos);
                if (hitState.isOf(Blocks.RESPAWN_ANCHOR)) {
                    placedAnchorPos = hitPos;
                    placeTimeout = 0;
                } else {
                    clearUseKey(client);
                    if (!player.getMainHandStack().isOf(Items.RESPAWN_ANCHOR)) {
                        if (switchCounter < (int) switchDelay) {
                            switchCounter++;
                            return;
                        }
                        switchCounter = 0;
                        swapTo(player, Items.RESPAWN_ANCHOR);
                    }
                    BlockPos expected = hitState.isReplaceable() ? hitPos : hitPos.offset(crosshairSide(client));
                    if (waitForFireClear(client, player, expected)) return;
                    startUseItem(client);
                    placedAnchorPos = expected;
                    placeTimeout = 0;
                    chargedGlowstone = false;
                    exploded = false;
                    return;
                }
            } else {
                if (!isAnchorAt(client, placedAnchorPos)) {
                    if (++placeTimeout > 10) {
                        placedAnchorPos = null;
                        placeTimeout = 0;
                    }
                    return;
                }
            }
            targetPos = placedAnchorPos;
        } else {
            BlockPos aimed = crosshairBlock(client);
            if (aimed != null && client.world.getBlockState(aimed).isOf(Blocks.RESPAWN_ANCHOR)) {
                placedAnchorPos = aimed;
                targetPos = aimed;
                latchWaitTicks = 0;
            } else if (placedAnchorPos != null && isAnchorAt(client, placedAnchorPos)) {
                targetPos = placedAnchorPos;
            } else if (exploded && placedAnchorPos != null) {
                if (clickMode) activateLatched = false;
                placedAnchorPos = null;
                placeTimeout = 0;
                chargedGlowstone = false;
                exploded = false;
                return;
            } else {
                if (placedAnchorPos != null) {
                    if (!exploded && ++placeTimeout > 10) {
                        placedAnchorPos = null;
                        placeTimeout = 0;
                    }
                    return;
                }
                if (clickMode && ++latchWaitTicks > 20) {
                    activateLatched = false;
                    latchWaitTicks = 0;
                }
                BlockPos hitPos = crosshairBlock(client);
                if (hitPos == null) return;
                BlockState hitState = client.world.getBlockState(hitPos);
                if (hitState.isOf(Blocks.RESPAWN_ANCHOR)) return;

                clearUseKey(client);
                if (!player.getMainHandStack().isOf(Items.RESPAWN_ANCHOR)) {
                    if (switchCounter < (int) switchDelay) {
                        switchCounter++;
                        return;
                    }
                    switchCounter = 0;
                    swapTo(player, Items.RESPAWN_ANCHOR);
                }
                BlockPos expected = hitState.isReplaceable() ? hitPos : hitPos.offset(crosshairSide(client));
                if (waitForFireClear(client, player, expected)) return;
                startUseItem(client);
                placedAnchorPos = expected;
                placeTimeout = 0;
                latchWaitTicks = 0;
                chargedGlowstone = false;
                exploded = false;
                return;
            }
        }

        if (targetPos == null || !isAnchorAt(client, targetPos)) return;
        clearUseKey(client);

        if (clickMode) {
            if (aimOnTarget(client, targetPos)) {
                noAimTicks = 0;
            } else if (++noAimTicks > 15) {
                activateLatched = false;
                latchWaitTicks = 0;
                chargedGlowstone = false;
                exploded = false;
                needsSwitchBack = false;
                currentDoubleAnchorCount = 0;
                placedAnchorPos = null;
                placeTimeout = 0;
                noAimTicks = 0;
                if (!player.getMainHandStack().isOf(Items.RESPAWN_ANCHOR)) swapTo(player, Items.RESPAWN_ANCHOR);
                return;
            }
        }

        BlockState anchorState = client.world.getBlockState(targetPos);
        int charges = anchorState.get(RespawnAnchorBlock.CHARGES);

        if (charges == 0) {
            exploded = false;
            if (!chargedGlowstone) {
                if (!player.getMainHandStack().isOf(Items.GLOWSTONE)) {
                    if (switchCounter < (int) switchDelay) {
                        switchCounter++;
                        return;
                    }
                    switchCounter = 0;
                    swapTo(player, Items.GLOWSTONE);
                }
                if (glowstoneCounter < (int) num("glowstoneDelay", 0.0)) {
                    glowstoneCounter++;
                    return;
                }
                glowstoneCounter = 0;
                if (aimOnTarget(client, targetPos)) {
                    startUseItem(client);
                    chargedGlowstone = true;
                    chargeTimeout = 0;
                }
            } else if (++chargeTimeout > 10) {
                chargedGlowstone = false;
                chargeTimeout = 0;
            }
        } else if (!exploded) {
            chargedGlowstone = false;
            chargeTimeout = 0;
            double explodeDelay = num("explodeDelay", 0.0);

            if (shouldDoubleAnchor(client, player)) {
                int targetMax = (int) num("doubleAnchorCount", 2.0);
                int nextCount = currentDoubleAnchorCount + 1;
                if (nextCount < targetMax) {
                    if (!player.getMainHandStack().isOf(Items.RESPAWN_ANCHOR)) {
                        if (switchCounter < (int) switchDelay) {
                            switchCounter++;
                            return;
                        }
                        switchCounter = 0;
                        swapTo(player, Items.RESPAWN_ANCHOR);
                    }
                    if (explodeCounter < (int) explodeDelay) {
                        explodeCounter++;
                        return;
                    }
                    explodeCounter = 0;
                    if (aimOnTarget(client, targetPos)) {
                        startUseItem(client);
                        startUseItem(client);
                    }
                    currentDoubleAnchorCount = nextCount;
                    exploded = true;
                } else {
                    detonate(client, player, targetPos, (int) explodeDelay);
                    exploded = true;
                    currentDoubleAnchorCount = 0;
                    markSwitchBack(player);
                }
            } else {
                detonate(client, player, targetPos, (int) explodeDelay);
                exploded = true;
                markSwitchBack(player);
            }
        }
    }

    private static void detonate(MinecraftClient client, ClientPlayerEntity player, BlockPos targetPos, int explodeDelay) {
        int slot = resolveSafeDetonateSlot(client, player);
        if (player.getInventory().getSelectedSlot() != slot) {
            if (switchCounter < (int) num("switchDelay", 0.0)) {
                switchCounter++;
                return;
            }
            switchCounter = 0;
            select(player, slot);
        }
        if (explodeCounter < explodeDelay) {
            explodeCounter++;
            return;
        }
        explodeCounter = 0;
        if (aimOnTarget(client, targetPos)) startUseItem(client);
    }

    private static void markSwitchBack(ClientPlayerEntity player) {
        if (flag("switchBack", true)) {
            needsSwitchBack = true;
            switchBackCounter = 0;
        }
    }

    // ------------------------------------------------------------------ aura

    private static boolean tickAnchorAura(MinecraftClient client, ClientPlayerEntity player) {
        double range = num("auraRange", 4.5);
        BlockPos best = findBestNearbyAnchor(client, player, range);
        if (best == null) {
            releaseAuraAim(client);
            return false;
        }

        BlockState state = client.world.getBlockState(best);
        int charges = state.get(RespawnAnchorBlock.CHARGES);
        if (charges == 0 && !hasGlowstoneAvailable(player)) {
            releaseAuraAim(client);
            return false;
        }

        Vec3d eye = player.getEyePos();
        Direction face = pickVisibleFace(best, eye);
        if (!best.equals(auraLockedPos)) {
            auraLockedPos = best;
            initAuraFlickProfile(client, player, best, face, eye);
        }

        updateAuraJitter();
        Vec3d hitVec = computeHumanizedFacePoint(best, face);
        float[] exact = rotationsTo(eye, hitVec);
        float goalYaw = MathHelper.wrapDegrees(exact[0] + auraJitterYaw);
        float goalPitch = MathHelper.clamp(exact[1] + auraJitterPitch, -90.0F, 90.0F);

        stepAuraSilentRotation(client, player, goalYaw, goalPitch);
        auraWasRotating = true;

        if (auraActionCooldown > 0 || !isServerAimOnAnchor(client, player, best, eye, range)) return true;

        if (charges == 0) {
            boolean offhandGlowstone = player.getOffHandStack().isOf(Items.GLOWSTONE);
            if (!offhandGlowstone && !player.getMainHandStack().isOf(Items.GLOWSTONE)) {
                if (switchCounter < (int) num("switchDelay", 0.0)) {
                    switchCounter++;
                    return true;
                }
                switchCounter = 0;
                if (auraSavedSlot == -1) auraSavedSlot = player.getInventory().getSelectedSlot();
                swapTo(player, Items.GLOWSTONE);
            }
            if (glowstoneCounter < (int) num("glowstoneDelay", 0.0)) {
                glowstoneCounter++;
                return true;
            }
            glowstoneCounter = 0;
            Hand hand = offhandGlowstone ? Hand.OFF_HAND : Hand.MAIN_HAND;
            BlockHitResult hit = new BlockHitResult(hitVec, face, best, false);
            client.interactionManager.interactBlock(player, hand, hit);
            player.swingHand(hand);
            auraActionCooldown = flag("fastMode", false) ? 0 : 1;
            return true;
        }

        int detSlot = resolveSafeDetonateSlot(client, player);
        if (player.getInventory().getSelectedSlot() != detSlot) {
            if (switchCounter < (int) num("switchDelay", 0.0)) {
                switchCounter++;
                return true;
            }
            switchCounter = 0;
            if (auraSavedSlot == -1) auraSavedSlot = player.getInventory().getSelectedSlot();
            select(player, detSlot);
        }
        if (explodeCounter < (int) num("explodeDelay", 0.0)) {
            explodeCounter++;
            return true;
        }
        explodeCounter = 0;

        client.interactionManager.interactBlock(player, Hand.MAIN_HAND, new BlockHitResult(hitVec, face, best, false));
        player.swingHand(Hand.MAIN_HAND);
        auraActionCooldown = 2;
        releaseAuraAim(client);
        if (flag("switchBack", true)) {
            needsSwitchBack = true;
            switchBackCounter = 0;
        } else {
            auraSavedSlot = -1;
        }
        return true;
    }

    private static BlockPos findBestNearbyAnchor(MinecraftClient client, ClientPlayerEntity player, double range) {
        Vec3d eye = player.getEyePos();
        double rangeSq = range * range;
        int radius = (int) Math.ceil(range);
        BlockPos center = BlockPos.ofFloored(eye);

        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos pos = center.add(dx, dy, dz);
                    Vec3d blockCenter = Vec3d.ofCenter(pos);
                    double distSq = eye.squaredDistanceTo(blockCenter);
                    if (distSq > rangeSq) continue;
                    BlockState state = client.world.getBlockState(pos);
                    if (!state.isOf(Blocks.RESPAWN_ANCHOR)) continue;
                    int charges = state.get(RespawnAnchorBlock.CHARGES);
                    if (charges == 0 && !hasGlowstoneAvailable(player)) continue;

                    double enemyBonus = nearestEnemyDistance(client, player, blockCenter) * 0.65;
                    double chargePriority = charges > 0 ? -4.0 : 0.0;
                    double score = Math.sqrt(distSq) + enemyBonus + chargePriority;
                    if (score < bestScore) {
                        bestScore = score;
                        best = pos.toImmutable();
                    }
                }
            }
        }
        return best;
    }

    private static double nearestEnemyDistance(MinecraftClient client, ClientPlayerEntity player, Vec3d anchorCenter) {
        double closest = 12.0;
        for (PlayerEntity other : client.world.getPlayers()) {
            if (other == player || !other.isAlive()) continue;
            double d = other.getEntityPos().distanceTo(anchorCenter);
            if (d < closest) closest = d;
        }
        return closest;
    }

    private static void initAuraFlickProfile(MinecraftClient client, ClientPlayerEntity player, BlockPos pos,
                                             Direction face, Vec3d eye) {
        auraFaceOffsetU = (RANDOM.nextDouble() - 0.5) * 0.22;
        auraFaceOffsetV = (RANDOM.nextDouble() - 0.5) * 0.22;
        float[] rot = rotationsTo(eye, computeHumanizedFacePoint(pos, face));
        float curYaw = rotating ? serverYaw : player.getYaw();
        float curPitch = rotating ? serverPitch : player.getPitch();
        auraInitialAngDist = Math.max(8.0, Math.hypot(
                MathHelper.wrapDegrees(rot[0] - curYaw), rot[1] - curPitch));
        auraAimTicks = 0;

        double base = num("auraTurnSpeed", 32.0);
        auraBaseSpeed = base * (0.85 + RANDOM.nextDouble() * 0.3);
        auraStartMult = 0.38 + RANDOM.nextDouble() * 0.24;
        auraMidMult = 0.98 + RANDOM.nextDouble() * 0.34;
        auraEndMult = 0.46 + RANDOM.nextDouble() * 0.24;
        auraArcSign = RANDOM.nextBoolean() ? 1.0F : -1.0F;
    }

    private static void updateAuraJitter() {
        double jitterDeg = num("auraJitter", 1.15);
        if (jitterDeg <= 0.001) {
            auraJitterYaw = 0.0F;
            auraJitterPitch = 0.0F;
            return;
        }
        float targetYaw = (float) ((RANDOM.nextDouble() - 0.5) * 2.0 * jitterDeg);
        float targetPitch = (float) ((RANDOM.nextDouble() - 0.5) * 1.6 * jitterDeg);
        auraJitterYaw = auraJitterYaw * 0.52F + targetYaw * 0.48F;
        auraJitterPitch = auraJitterPitch * 0.52F + targetPitch * 0.48F;
        auraFaceOffsetU = MathHelper.clamp(auraFaceOffsetU + (RANDOM.nextDouble() - 0.5) * 0.05, -0.18, 0.18);
        auraFaceOffsetV = MathHelper.clamp(auraFaceOffsetV + (RANDOM.nextDouble() - 0.5) * 0.05, -0.18, 0.18);
    }

    private static void stepAuraSilentRotation(MinecraftClient client, ClientPlayerEntity player,
                                               float goalYaw, float goalPitch) {
        auraAimTicks++;
        float curYaw = rotating ? serverYaw : player.getYaw();
        float curPitch = rotating ? serverPitch : player.getPitch();
        double angDist = Math.hypot(MathHelper.wrapDegrees(goalYaw - curYaw), goalPitch - curPitch);

        double distProgress = 1.0 - MathHelper.clamp(angDist / Math.max(8.0, auraInitialAngDist), 0.0, 1.0);
        double timeProgress = Math.min(auraAimTicks / 14.0, 1.0);
        double flickProgress = MathHelper.clamp(distProgress * 0.72 + timeProgress * 0.28, 0.0, 1.0);

        double arcPct = num("auraArc", 55.0) / 100.0;
        float arcPeak = (float) (MathHelper.clamp(auraInitialAngDist * 0.16, 1.2, 11.0) * arcPct);

        float step = humanizedTurnSpeed(flickProgress);
        float[] waypoint = curvedWaypoint(curYaw, curPitch, goalYaw, goalPitch, flickProgress, arcPeak, auraArcSign);
        keepRotated(client, player, waypoint[0], waypoint[1], step);
    }

    private static float humanizedTurnSpeed(double progress) {
        double t = MathHelper.clamp(progress, 0.0, 1.0);
        double mult = t < 0.5
                ? auraStartMult + (auraMidMult - auraStartMult) * (t / 0.5)
                : auraMidMult + (auraEndMult - auraMidMult) * ((t - 0.5) / 0.5);
        double jitter = 0.90 + RANDOM.nextDouble() * 0.20;
        return (float) Math.max(1.0, auraBaseSpeed * mult * jitter);
    }

    private static float[] curvedWaypoint(float fromYaw, float fromPitch, float toYaw, float toPitch,
                                          double progress, float arcPeak, float sign) {
        double p = MathHelper.clamp(progress, 0.0, 1.0);
        double bell = Math.sin(Math.PI * p);
        float dYaw = MathHelper.wrapDegrees(toYaw - fromYaw);
        float dPitch = toPitch - fromPitch;
        double len = Math.sqrt(dYaw * dYaw + dPitch * dPitch);
        if (len < 1.0E-4) return new float[] {toYaw, toPitch};
        float offYaw = (float) (-dPitch / len * arcPeak * bell * sign);
        float offPitch = (float) (dYaw / len * arcPeak * bell * sign);
        return new float[] {
                MathHelper.wrapDegrees(toYaw + offYaw),
                MathHelper.clamp(toPitch + offPitch, -90.0F, 90.0F)
        };
    }

    /** Steps the server-side rotation toward the goal by at most {@code step} degrees and sends it. */
    private static void keepRotated(MinecraftClient client, ClientPlayerEntity player,
                                    float goalYaw, float goalPitch, float step) {
        float curYaw = rotating ? serverYaw : player.getYaw();
        float curPitch = rotating ? serverPitch : player.getPitch();
        float dYaw = MathHelper.wrapDegrees(goalYaw - curYaw);
        float dPitch = goalPitch - curPitch;
        double dist = Math.hypot(dYaw, dPitch);

        float yaw;
        float pitch;
        if (dist <= step || dist < 1.0E-4) {
            yaw = goalYaw;
            pitch = goalPitch;
        } else {
            yaw = MathHelper.wrapDegrees(curYaw + (float) (dYaw / dist * step));
            pitch = MathHelper.clamp(curPitch + (float) (dPitch / dist * step), -90.0F, 90.0F);
        }
        sendRotation(client, player, yaw, pitch);
        serverYaw = yaw;
        serverPitch = pitch;
        rotating = true;
    }

    private static boolean isServerAimOnAnchor(MinecraftClient client, ClientPlayerEntity player,
                                               BlockPos pos, Vec3d eye, double range) {
        float yaw = rotating ? serverYaw : player.getYaw();
        float pitch = rotating ? serverPitch : player.getPitch();
        Vec3d dir = directionFromRotation(yaw, pitch);
        Vec3d end = eye.add(dir.multiply(range + 1.0));
        Box box = new Box(pos.getX(), pos.getY(), pos.getZ(),
                pos.getX() + 1.0, pos.getY() + 1.0, pos.getZ() + 1.0).expand(0.02);
        Optional<Vec3d> clip = box.raycast(eye, end);
        return clip.isPresent();
    }

    private static Vec3d directionFromRotation(float yaw, float pitch) {
        float yawRad = -yaw * (float) (Math.PI / 180.0) - (float) Math.PI;
        float pitchRad = -pitch * (float) (Math.PI / 180.0);
        float cosPitch = (float) Math.cos(pitchRad);
        return new Vec3d(MathHelper.sin(yawRad) * cosPitch, MathHelper.sin(pitchRad), MathHelper.cos(yawRad) * cosPitch);
    }

    private static Direction pickVisibleFace(BlockPos pos, Vec3d eye) {
        Vec3d delta = eye.subtract(Vec3d.ofCenter(pos));
        Direction best = Direction.UP;
        double bestDot = -Double.MAX_VALUE;
        for (Direction dir : Direction.values()) {
            Vec3i normal = dir.getVector();
            double dot = delta.x * normal.getX() + delta.y * normal.getY() + delta.z * normal.getZ();
            if (dot > bestDot) {
                bestDot = dot;
                best = dir;
            }
        }
        return best;
    }

    private static Vec3d computeHumanizedFacePoint(BlockPos pos, Direction face) {
        Vec3i n = face.getVector();
        double x = pos.getX() + 0.5 + n.getX() * 0.5;
        double y = pos.getY() + 0.5 + n.getY() * 0.5;
        double z = pos.getZ() + 0.5 + n.getZ() * 0.5;
        if (n.getY() != 0) {
            x += auraFaceOffsetU;
            z += auraFaceOffsetV;
        } else if (n.getX() != 0) {
            y += auraFaceOffsetU;
            z += auraFaceOffsetV;
        } else {
            x += auraFaceOffsetU;
            y += auraFaceOffsetV;
        }
        return new Vec3d(x, y, z);
    }

    private static float[] rotationsTo(Vec3d eye, Vec3d target) {
        Vec3d diff = target.subtract(eye);
        double horizontal = Math.sqrt(diff.x * diff.x + diff.z * diff.z);
        float yaw = (float) (Math.toDegrees(Math.atan2(diff.z, diff.x)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(diff.y, horizontal));
        return new float[] {yaw, pitch};
    }

    private static void releaseAuraAim(MinecraftClient client) {
        if (!auraWasRotating) return;
        auraWasRotating = false;
        auraLockedPos = null;
        if (!rotating) return;
        rotating = false;
        ClientPlayerEntity player = client.player;
        if (player != null) sendRotation(client, player, player.getYaw(), player.getPitch());
    }

    private static void sendRotation(MinecraftClient client, ClientPlayerEntity player, float yaw, float pitch) {
        if (client.getNetworkHandler() == null) return;
        client.getNetworkHandler().sendPacket(new PlayerMoveC2SPacket.LookAndOnGround(
                yaw, pitch, player.isOnGround(), player.horizontalCollision));
    }

    // ------------------------------------------------------------------ helpers

    private static boolean shouldDoubleAnchor(MinecraftClient client, ClientPlayerEntity player) {
        if (!flag("doubleAnchor", false)) return false;
        String condition = choiceName("doubleAnchorCondition", "Always");
        if ("Always".equals(condition)) return true;
        if ("Hold Slot".equals(condition)) {
            int anchorSlot = -1;
            for (int i = 0; i < 9; i++) {
                if (player.getInventory().getStack(i).isOf(Items.RESPAWN_ANCHOR)) {
                    anchorSlot = i;
                    break;
                }
            }
            return anchorSlot != -1 && client.options.hotbarKeys[anchorSlot].isPressed();
        }
        // "Key Bind" falls back to the activate bind, since this client has no key picker.
        return mouseDown(client, activateBinding());
    }

    private static boolean hasGlowstoneAvailable(ClientPlayerEntity player) {
        return player.getOffHandStack().isOf(Items.GLOWSTONE) || findHotbar(player, Items.GLOWSTONE) != -1;
    }

    private static int resolveSafeDetonateSlot(MinecraftClient client, ClientPlayerEntity player) {
        int preferred = MathHelper.clamp((int) num("totemSlot", 1.0) - 1, 0, 8);
        if (!player.getInventory().getStack(preferred).isOf(Items.GLOWSTONE)) return preferred;
        for (int i = 0; i < 9; i++) {
            if (!player.getInventory().getStack(i).isOf(Items.GLOWSTONE)) return i;
        }
        return preferred;
    }

    private static boolean isAnchorAt(MinecraftClient client, BlockPos pos) {
        return pos != null && client.world != null && client.world.getBlockState(pos).isOf(Blocks.RESPAWN_ANCHOR);
    }

    private static boolean checkDeadPlayers(MinecraftClient client, ClientPlayerEntity player) {
        for (PlayerEntity other : client.world.getPlayers()) {
            if (other != player && (other.isDead() || other.getHealth() <= 0) && !DEAD_PLAYERS.contains(other)) {
                DEAD_PLAYERS.add(other);
                return true;
            }
        }
        DEAD_PLAYERS.removeIf(other -> !other.isDead() && other.getHealth() > 0);
        return false;
    }

    private static boolean isEatingOrBlocking(MinecraftClient client, ClientPlayerEntity player) {
        boolean shield = player.getMainHandStack().getItem() instanceof ShieldItem
                || player.getOffHandStack().getItem() instanceof ShieldItem;
        boolean keyHeld = mouseDown(client, activateBinding()) || activateLatched || mouseDown(client, placeBinding());
        return shield && keyHeld;
    }

    private static void swapTo(ClientPlayerEntity player, Item item) {
        int slot = findHotbar(player, item);
        if (slot != -1) select(player, slot);
    }

    private static int findHotbar(ClientPlayerEntity player, Item item) {
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isOf(item)) return i;
        }
        return -1;
    }

    private static void select(ClientPlayerEntity player, int slot) {
        if (slot >= 0 && slot < 9) player.getInventory().setSelectedSlot(slot);
    }

    private static void startUseItem(MinecraftClient client) {
        ((MinecraftClientAccessor) client).mccheat$doItemUse();
    }

    private static void clearUseKey(MinecraftClient client) {
        client.options.useKey.setPressed(false);
    }

    private static boolean waitForFireClear(MinecraftClient client, ClientPlayerEntity player, BlockPos pos) {
        if (client.world == null || pos == null || client.interactionManager == null) return false;
        BlockState state = client.world.getBlockState(pos);
        if (!state.isOf(Blocks.FIRE) && !state.isOf(Blocks.SOUL_FIRE)) {
            fireBreakPending = null;
            fireBreakTicks = 0;
            return false;
        }
        if (!pos.equals(fireBreakPending)) {
            fireBreakPending = pos;
            fireBreakTicks = 0;
        }
        if (fireBreakTicks > 8) fireBreakTicks = 0;
        if (fireBreakTicks == 0) {
            client.interactionManager.updateBlockBreakingProgress(pos, Direction.UP);
            player.swingHand(Hand.MAIN_HAND);
        } else {
            client.interactionManager.updateBlockBreakingProgress(pos, Direction.UP);
        }
        fireBreakTicks++;
        return true;
    }

    private static boolean aimOnTarget(MinecraftClient client, BlockPos pos) {
        if (!isAnchorAt(client, pos)) return false;
        return client.crosshairTarget instanceof BlockHitResult hit && hit.getBlockPos().equals(pos);
    }

    private static BlockPos crosshairBlock(MinecraftClient client) {
        return client.crosshairTarget instanceof BlockHitResult hit ? hit.getBlockPos() : null;
    }

    private static Direction crosshairSide(MinecraftClient client) {
        return client.crosshairTarget instanceof BlockHitResult hit ? hit.getSide() : Direction.UP;
    }

    private static boolean mouseDown(MinecraftClient client, int button) {
        if (button < 0) return false;
        long handle = client.getWindow().getHandle();
        return GLFW.glfwGetMouseButton(handle, button) == GLFW.GLFW_PRESS;
    }

    private static int activateBinding() {
        return bindingButton(choiceName("activateKey", "Mouse Right"));
    }

    private static int placeBinding() {
        return bindingButton(choiceName("placeKey", "None"));
    }

    private static int bindingButton(String name) {
        return switch (name) {
            case "Mouse Left" -> GLFW.GLFW_MOUSE_BUTTON_LEFT;
            case "Mouse Right" -> GLFW.GLFW_MOUSE_BUTTON_RIGHT;
            case "Mouse Middle" -> GLFW.GLFW_MOUSE_BUTTON_MIDDLE;
            default -> -1;
        };
    }

    private static boolean flag(String key, boolean fallback) {
        return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, key, fallback);
    }

    private static double num(String key, double fallback) {
        return AnticheatTestMod.CONFIG.getModuleSetting(ID, key, fallback);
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
}
