/**
 * Donut Auto Ore Miner: follows the ores BlockESP reports and keeps looking for more when there
 * are none.
 *
 * <p>Everything here reads the same chunk cache BlockESP already fills, so no second scan runs.
 * The bot only knows what the server sent - an ore hidden in packet data is invisible to both. The
 * behaviour is therefore a loop of four small decisions taken every tick:</p>
 *
 * <ul>
 *   <li>an ore the miner selected is within reach: aim at it and break it,</li>
 *   <li>it is close but out of reach: walk to it, breaking or stepping over whatever is in the way,</li>
 *   <li>above the configured mining level: cut a safe shaft down, stepping aside for lava, water,
 *       bedrock or a cave underneath,</li>
 *   <li>otherwise: tunnel forward on a heading that is periodically re-rolled, so a dry stretch
 *       becomes a wide search instead of one endless straight line.</li>
 * </ul>
 *
 * <p>Hazards are treated as terrain, not as a reason to quit. Lava and water are scored out of
 * every heading the bot considers, so it tunnels and staircases around them and keeps working
 * instead of backing off; only standing in lava is answered immediately, by cutting the way out.
 * Any damage is read as a hint - a fall switches the bot to no-drop staircasing for a while, a
 * hit makes it step back and pick a new line - and low air is answered by digging up. Only a
 * Staff Detector alert, a player, low health or an open menu stop the pickaxe. Mining itself is
 * paced with randomized breaks, eased rotation and a per-leg camera tilt, so the server sees a
 * player who mines unevenly rather than a 20 Hz metronome.</p>
 */
package dev.mccheat;

import dev.mccheat.baritone.AStarPathFinder;
import dev.mccheat.baritone.CalcContext;
import dev.mccheat.baritone.GoalGetToBlock;
import dev.mccheat.baritone.Path;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.component.type.FoodComponent;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

public final class AutoOreMiner {
    private static final String ID = "autoOreMiner";
    /**
     * Ceiling for the miner's own reach. Vanilla allows 4.5, but breaking anything at the very
     * edge of reach is what reach checks are written for, and nothing here needs it: ores are mined
     * from three blocks and route blocks are adjacent.
     */
    private static final double MAX_REACH = 4.0;
    /** Ores are mined from this close, not from the edge of reach: a far aim clips the terrain. */
    private static final double CLOSE_ENOUGH = 3.0;
    /** A straight tunnel leg survives this many blocks before it is re-rolled (randomized). */
    private static final int MIN_SEGMENT = 40;
    private static final int MAX_SEGMENT = 80;
    /** Blocks this soft before bare hands are still acceptable (dirt, gravel, netherrack). */
    private static final float HAND_HARDNESS = 0.6F;
    /** Harder than this is not worth a detour: obsidian, reinforced deepslate and the like. */
    private static final float MAX_HARDNESS = 40.0F;
    private static final int DESCEND_GIVE_UP = 80;
    /** Hunger at or below this stops the miner to eat; 20 is full, so a meal leaves a buffer. */
    private static final int EAT_AT = 17;
    private static final Random RANDOM = new Random();

    private static boolean active;
    /** Latched by a Staff Detector alert; only a fresh module toggle (or Auto Resume) clears it. */
    private static boolean staffLock;
    private static long staffLockAt;
    private static BlockPos target;
    private static BlockPos digPos;
    private static long nextStartAt;
    /** True while this module is the one holding the attack key. */
    private static boolean attackHeld;
    /** True when the player was already holding attack, so the module never steals that click. */
    private static boolean attackWasUserHeld;
    /** Block vanilla is actually breaking under the crosshair. */
    private static BlockPos watchBlock;
    /** Swings landed on each block since its last attempt; keyed per block, so re-aiming is not a reset. */
    private static final Map<Long, Integer> swingTicks = new HashMap<>();
    /** Ticks spent with nothing breakable under the crosshair; a stall there needs a new plan. */
    private static int idleTicks;
    /** Aim offset inside the block, re-rolled for every block so no two breaks use the same point. */
    private static double aimOffX;
    private static double aimOffY;
    private static double aimOffZ;
    /** Slow wander of the aim point inside the block, so it never sits on one exact pixel. */
    private static double aimDriftX;
    private static double aimDriftY;
    private static double aimDriftZ;
    /** Next planned pause in the clicking, and how long that pause lasts. */
    private static long handPauseAt;
    private static long handPauseUntil;
    /** Blocks that refused to break recently; skipped so the bot never stares at one forever. */
    private static final Map<Long, Long> skippedUntil = new HashMap<>();
    /** Full attempts each block has survived; after three the route has to go another way. */
    private static final Map<Long, Integer> breakAttempts = new HashMap<>();
    /** Full attempts one block gets before the miner gives up on it and finds another way. */
    private static final int MAX_BREAK_ATTEMPTS = 4;
    private static Direction heading;
    private static int segmentBlocks;
    private static int segmentTarget = 56;
    private static int descendTicks;
    private static float aimYaw;
    private static float aimPitch;
    private static boolean forwardHeld;
    private static boolean jumpHeld;
    private static int chosenSlot = -1;
    private static int previousSlot = -1;
    private static String status = "Idle";
    private static int statusColor = 0xFFB3C3D3;
    /** Set by anything that moves or cuts; a tick without it must not be allowed to idle. */
    private static boolean acted;
    /** Health last tick, so the first drop is noticed and answered. */
    private static int lastHealth = -1;
    /** Set after a hurt, so the next ticks back out of whatever did it. */
    private static long retreatUntil;
    private static Direction retreatDir;
    /** While the clock is below this every ledge is treated as unsafe (no drops at all). */
    private static long cautiousUntil;
    private static boolean wasAirborne;
    /** Camera tilt of the current tunnel leg, so the view is not perfectly level forever. */
    private static float legPitch;
    /** Jump key hold time: a hop is a tap, never a held bunny hop. */
    private static long jumpUntil;
    /** Cached walk route to the current ore. */
    private static List<BlockPos> path;
    private static BlockPos pathGoal;
    /** Fresh plans the walker could not even take a first step on, and the goal they were for. */
    private static BlockPos planRejectGoal;
    private static int planRejects;
    /** Cell of the cached route being walked to; it only ever moves forward. */
    private static int pathIndex;
    /** Ticks spent trying to centre on a cell the body cannot centre on, and which cell that is. */
    private static BlockPos alignCell;
    private static int alignTicks;
    /** When the search last actually ran, so refusals cannot turn into one A* per tick. */
    private static long planAt;
    /** Consecutive executor refusals per route cell; three and that cell is treated as blocked. */
    private static final Map<Long, Integer> routeFailures = new HashMap<>();

    /** Progress watchdog: what the distance is measured to, the best so far, and when it improved. */
    private static BlockPos progressAim;
    private static double progressBest;
    private static long progressAt;
    /** Ticks spent walking into something solid, so the obstacle is cut instead of waited out. */
    private static int walkBlockedTicks;
    /** Ticks spent pressing at the same cell without the feet moving; a step that never arrives. */
    private static BlockPos stepAim;
    private static BlockPos stepAimFrom;
    private static int stepAimTicks;
    /** Set when the cached route can no longer be trusted, so the next step replans at once. */
    private static boolean pathDirty;
    /** Set when a plan is due but not allowed yet, so the walker waits instead of tunnelling. */
    private static boolean routePending;
    /** Ore drop being walked to, cached so the entity scan does not run every tick. */
    private static ItemEntity dropTarget;
    private static long dropScanAt;
    /** Hotbar slot a meal is being eaten from, -1 when not eating. */
    private static int foodSlot = -1;
    /** Hotbar slot to hand back after the meal. */
    private static int foodWasSlot = -1;
    private static long eatStartedAt;
    /** When the low hunger was noticed, so the meal starts after a human reaction time. */
    private static long foodWantedAt;
    /** Ticks spent on the current block; a block that refuses to break is given up. */
    private static int digTicks;
    /** Chase bookkeeping: an ore that cannot be closed in on is left alone for a while. */
    private static BlockPos chaseTarget;
    private static long chaseAt;
    private static double chaseDistance;
    /** Stuck watchdog: no step and no break for a while means the plan is wrong. */
    private static BlockPos lastFeet;
    private static long lastMoveAt;
    private static long lastBreakAt;
    /** Rate limit on heading re-rolls, so a blocked tunnel cannot turn every tick. */
    private static long turnGuardUntil;
    private static final Direction[] HORIZONTAL = {
            Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST
    };

    private AutoOreMiner() { }

    // ------------------------------------------------------------------ settings

    private static boolean on() {
        return AnticheatTestMod.CONFIG.moduleEnabled(ID);
    }

    private static boolean flag(String key, boolean fallback) {
        return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, key, fallback);
    }

    private static double num(String key, double fallback) {
        return AnticheatTestMod.CONFIG.getModuleSetting(ID, key, fallback);
    }

    /**
     * Deepest level the miner will work. Nothing sets this: the bot digs down on its own until
     * ore comes up, and once it is at this level it only tunnels sideways - never lower.
     */
    static final int FLOOR_Y = -52;

    /** The floor for the current world: the nether's ore sits far above the overworld's floor. */
    private static int floorY(MinecraftClient client) {
        boolean nether = client.world != null && client.world.getRegistryKey() == World.NETHER;
        return nether ? 15 : FLOOR_Y;
    }

    static double scanRange() {
        return Math.max(8.0, Math.min(128.0, num("range", 48.0)));
    }

    private static double chaseRange() {
        return Math.min(scanRange(), 32.0);
    }

    private static long resumeDelayMs() {
        return Math.max(1L, Math.round(num("resumeDelay", 20.0))) * 1000L;
    }

    /** True while BlockESP should keep its chunk cache warm for the miner even if ESP is off. */
    static boolean needsScan() {
        return on();
    }

    /** Whether the miner wants this ore kind; also drives BlockESP's mining feed. */
    static boolean mines(DonutBlockEsp.Kind kind) {
        if (!on()) return false;
        return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, kind.key, defaultOre(kind));
    }

    private static boolean defaultOre(DonutBlockEsp.Kind kind) {
        return kind == DonutBlockEsp.Kind.EMERALD || kind == DonutBlockEsp.Kind.DIAMOND
                || kind == DonutBlockEsp.Kind.GOLD;
    }

    // ------------------------------------------------------------------ tick

    public static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (!on() || player == null || client.world == null || client.interactionManager == null
                || client.options == null) {
            halt(client, player);
            reset();
            return;
        }
        if (!active) {
            active = true;
            staffLock = false;
            staffLockAt = 0L;
            target = null;
            heading = null;
            segmentBlocks = 0;
            descendTicks = 0;
            lastBreakAt = System.currentTimeMillis();
            progressAt = lastBreakAt;
            progressAim = null;
            status = "Starting";
            statusColor = 0xFFB3C3D3;
        }
        long now = System.currentTimeMillis();
        // Progress is a break, a step, or genuinely getting closer to what we drive at. A plan
        // that keeps a slow walk alive for ten seconds without any of those is a bad plan.
        BlockPos aim = target != null ? target
                : (path == null || path.isEmpty() ? null : path.get(path.size() - 1));
        if (aim != null && !aim.equals(progressAim)) {
            progressAim = aim;
            progressBest = Double.MAX_VALUE;
            progressAt = now;
        }
        if (aim != null) {
            double remaining = player.getEyePos().distanceTo(aim.toCenterPos());
            if (remaining < progressBest - 0.5) {
                progressBest = remaining;
                progressAt = now;
            }
        }
        // A hop is a short tap; holding the key would turn every wall into a bunny hop.
        if (jumpHeld && jumpUntil > 0L && now >= jumpUntil) {
            jump(client, false);
            jumpUntil = 0L;
        }

        if (client.currentScreen != null) {
            halt(client, player);
            setStatus("Menu open", 0xFFB3C3D3);
            return;
        }
        if (!client.mouse.isCursorLocked()) {
            // With the cursor loose the game does not break blocks at all; nothing to drive.
            halt(client, player);
            setStatus("Click the game to focus", 0xFFFFD166);
            return;
        }
        if (player.isSpectator() || player.hasVehicle()) {
            halt(client, player);
            setStatus("Not on foot in survival", 0xFFFFD166);
            return;
        }
        boolean landed = wasAirborne && player.isOnGround();
        wasAirborne = !player.isOnGround();

        // ---------------------------------------------------------- staff gate
        if (flag("requireStaffDetector", true) && !AnticheatTestMod.CONFIG.moduleEnabled(StaffDetector.ID)) {
            halt(client, player);
            setStatus("Staff Detector is off", 0xFFFFD166);
            return;
        }
        if (StaffDetector.alertActive()) {
            staffLockAt = now;
            if (!staffLock) {
                staffLock = true;
                Notifications.push("Auto Ore Miner", "Staff alert - mining stopped", 0xFFF87171);
            }
            halt(client, player);
            setStatus("STAFF ALERT - stopped", 0xFFFF6B6B);
            return;
        }
        if (staffLock) {
            halt(client, player);
            if (now - staffLockAt < resumeDelayMs()) {
                setStatus("Staff alert cleared - waiting", 0xFFFFD166);
                return;
            }
            if (!flag("autoResume", false)) {
                setStatus("Staff alert cleared - re-toggle to resume", 0xFFFFD166);
                return;
            }
            staffLock = false;
            Notifications.push("Auto Ore Miner", "Staff alert cleared - resuming", 0xFF4ADE80);
        }

        // ---------------------------------------------------------- damage and hazards
        if (handleDamage(client, player, now, landed)) return;

        double minHealth = num("minHealth", 8.0);
        // A meal in progress is not interrupted by the low-health pause: eating is what restores
        // the health that pause is waiting for.
        if (minHealth > 0.0 && player.getHealth() <= minHealth && foodSlot < 0) {
            halt(client, player);
            setStatus("Low health (" + Math.round(player.getHealth()) + ")", 0xFFF87171);
            return;
        }
        // Eating comes before anything else: without food there is no health regeneration, and a
        // fall in a deep mine at 6 HP is the end of the run. It is checked before the use-item
        // pause below, which would otherwise cancel the meal it is holding.
        if (handleFood(client, player, now)) return;
        if (player.isUsingItem()) {
            halt(client, player);
            setStatus("Using an item", 0xFFB3C3D3);
            return;
        }
        if (flag("pauseNearPlayers", true) && playerNear(client, player)) {
            halt(client, player);
            setStatus("Player nearby - waiting", 0xFFFFD166);
            return;
        }
        if (retreating(now)) {
            // Just got hurt: step out of it and cut a new line, then carry on mining.
            backOff(client, player, now);
            return;
        }

        // ---------------------------------------------------------- stuck watchdog
        BlockPos feetNow = player.getBlockPos();
        if (lastFeet == null || !lastFeet.equals(feetNow)) {
            lastFeet = feetNow.toImmutable();
            lastMoveAt = now;
        } else if (now - lastMoveAt > 2500L && now - lastBreakAt > 4000L) {
            // Seconds without a step or a broken block: drop the plan instead of grinding on it.
            lastMoveAt = now;
            if (!cutFree(client, player, now)) {
                path = null;
                dropTarget = null;
                target = null;
                digPos = null;
                heading = null;
                turnGuardUntil = 0L;
                // The blacklist is the only thing that stops a refused cell or an unreachable ore
                // from being planned again straight away; clearing it here put the miner back in
                // exactly the loop this watchdog is supposed to break.
                setStatus("Stuck - taking a new line", 0xFFFFD166);
            }
        }
        if (now - lastBreakAt > 10_000L && now - progressAt > 10_000L) {
            // Ten seconds with no break and no ground gained: this plan is not working. Drop it
            // so the next tick plans afresh instead of grinding the same route forever.
            lastBreakAt = now;
            progressAt = now;
            progressAim = null;
            path = null;
            dropTarget = null;
            target = null;
            digPos = null;
            heading = null;
            turnGuardUntil = 0L;
            setStatus("Not mining - new plan", 0xFFFFD166);
        }

        // ---------------------------------------------------------- body check
        acted = false;
        if (escapeBlockedBody(client, player, now)) return;

        // ---------------------------------------------------------- what to mine
        if (!collect(client, player, now)) {
            // Keep the ore that is already being walked to. Re-picking the closest one every tick
            // is what made the miner throw its route away for another ore, replan to it, see the
            // first ore become the closest again and loop between the two without ever mining.
            if (!stillMining(client, player)) {
                target = pickOre(client, player);
                chaseTarget = null; // a fresh pick starts its own progress clock
            }
            if (target != null) {
                mineOre(client, player, now);
            } else {
                explore(client, player, now);
            }
        }
        // A tick that neither stepped nor cut anything is a bug: open a way instead of idling.
        if (!acted) fallbackAction(client, player, now);
    }

    private static void reset() {
        active = false;
        staffLock = false;
        staffLockAt = 0L;
        target = null;
        digPos = null;
        attackHeld = false;
        attackWasUserHeld = false;
        watchBlock = null;
        swingTicks.clear();
        idleTicks = 0;
        heading = null;
        segmentBlocks = 0;
        descendTicks = 0;
        nextStartAt = 0L;
        skippedUntil.clear();
        breakAttempts.clear();
        status = "Idle";
        statusColor = 0xFFB3C3D3;
        chosenSlot = -1;
        previousSlot = -1;
        forwardHeld = false;
        jumpHeld = false;
        lastHealth = -1;
        retreatUntil = 0L;
        retreatDir = null;
        cautiousUntil = 0L;
        wasAirborne = false;
        legPitch = 0.0F;
        jumpUntil = 0L;
        path = null;
        pathGoal = null;
        planRejectGoal = null;
        planRejects = 0;
        pathIndex = 0;
        routePending = false;
        alignCell = null;
        alignTicks = 0;
        stepAim = null;
        stepAimFrom = null;
        stepAimTicks = 0;
        planAt = 0L;
        routeFailures.clear();
        dropTarget = null;
        dropScanAt = 0L;
        foodSlot = -1;
        foodWasSlot = -1;
        eatStartedAt = 0L;
        foodWantedAt = 0L;
        handPauseAt = 0L;
        handPauseUntil = 0L;
        digTicks = 0;
        acted = false;
        chaseTarget = null;
        chaseAt = 0L;
        chaseDistance = 0.0;
        lastFeet = null;
        lastMoveAt = 0L;
        lastBreakAt = 0L;
        turnGuardUntil = 0L;
        progressAim = null;
        progressBest = 0.0;
        progressAt = 0L;
        walkBlockedTicks = 0;
    }

    private static void setStatus(String text, int color) {
        status = text;
        statusColor = color;
    }

    /** Drops any movement this module was holding, leaving the attack key alone. */
    private static void releaseMovement(MinecraftClient client) {
        if (client.options == null) return;
        if (forwardHeld) {
            client.options.forwardKey.setPressed(false);
            forwardHeld = false;
        }
        if (jumpHeld) {
            client.options.jumpKey.setPressed(false);
            jumpHeld = false;
        }
    }

    /** Releases every key this module pressed and drops the current break. */
    private static void halt(MinecraftClient client, ClientPlayerEntity player) {
        releaseMovement(client);
        releaseAttack(client);
        if (foodSlot >= 0) releaseFood(client, player);
        watchBlock = null;
        swingTicks.clear();
        digPos = null;
        walkBlockedTicks = 0;
        // A deliberate pause must not look like the bot being stuck when it resumes.
        lastFeet = null;
        restoreSlot(client, player);
    }

    // ------------------------------------------------------------------ ore choice

    /**
     * True while the ore in {@code target} is still worth walking to: it is a kind the miner mines,
     * it has not been mined away, it is not blacklisted, it has no fluid against it, and it is
     * still within chase range. The route is kept for exactly as long as this is true.
     */
    private static boolean stillMining(MinecraftClient client, ClientPlayerEntity player) {
        if (target == null) return false;
        DonutBlockEsp.Kind kind = DonutBlockEsp.kindOf(client.world.getBlockState(target));
        if (kind == null || !mines(kind)) return false;
        if (isSkipped(target)) return false;
        if (fluidAround(client, target)) return false;
        // A margin over chase range: a route that swings a couple of blocks wide of the limit must
        // not make the miner throw the half-walked route away and start exploring instead.
        double limit = chaseRange() + 8.0;
        return Math.sqrt(target.toCenterPos().squaredDistanceTo(player.getEyePos())) <= limit;
    }

    /**
     * The closest selected ore, asked for only when there is no target to keep. The only reason to
     * walk past one is lava right against it, which would pour into the tunnel. The half-block
     * bonus breaks a tie in favour of a target that is kept, so two equally far ores cannot make
     * the miner swing the view round every tick.
     */
    private static BlockPos pickOre(MinecraftClient client, ClientPlayerEntity player) {
        double chase = chaseRange();
        Vec3d eye = player.getEyePos();
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (DonutBlockEsp.Marker marker : DonutBlockEsp.feed()) {
            if (!mines(marker.kind())) continue;
            BlockPos pos = marker.pos();
            if (DonutBlockEsp.kindOf(client.world.getBlockState(pos)) != marker.kind()) continue;
            double distance = Math.sqrt(pos.toCenterPos().squaredDistanceTo(eye));
            if (distance > chase || isSkipped(pos)) continue;
            if (fluidAround(client, pos)) continue; // never open a pool to reach an ore
            double score = distance;
            if (pos.equals(target)) score -= 0.5;
            if (score < bestScore) {
                bestScore = score;
                best = pos;
            }
        }
        return best;
    }

    /** Nearest selected ore anywhere in scan range, used to point the tunnel at it. */
    private static BlockPos scanFar(MinecraftClient client, ClientPlayerEntity player) {
        double range = scanRange();
        Vec3d eye = player.getEyePos();
        BlockPos best = null;
        double bestDistance = range * range;
        for (DonutBlockEsp.Marker marker : DonutBlockEsp.feed()) {
            if (!mines(marker.kind())) continue;
            BlockPos pos = marker.pos();
            if (DonutBlockEsp.kindOf(client.world.getBlockState(pos)) != marker.kind()) continue;
            if (isSkipped(pos)) continue; // already given up on: do not tunnel at it again
            double distance = pos.toCenterPos().squaredDistanceTo(eye);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = pos;
            }
        }
        return best;
    }

    /**
     * Nothing known to walk to: keep going down until ore turns up, then keep a straight branch
     * going along the floor level. There is no level to configure - every step above
     * {@link #FLOOR_Y} is a descent, so the bot digs its own way down and only stops going lower at
     * the floor. Exploration used to route to a rolling waypoint, which wandered through caves; a
     * straight line of tunnel at one level cuts far fewer blocks for the same ground covered, and
     * that is what finds ores.
     */
    private static void explore(MinecraftClient client, ClientPlayerEntity player, long now) {
        BlockPos far = scanFar(client, player);
        if (player.getBlockPos().getY() > floorY(client)) {
            descend(client, player, now, far);
            return;
        }
        if (heading == null) heading = preferred(client, player, far);
        tunnel(client, player, now, far);
    }

    // ------------------------------------------------------------------ mining behaviour

    private static void mineOre(MinecraftClient client, ClientPlayerEntity player, long now) {
        BlockPos pos = target;
        double distance = Math.sqrt(pos.toCenterPos().squaredDistanceTo(player.getEyePos()));
        String label = labelOf(client.world.getBlockState(pos));
        if (!pos.equals(chaseTarget)) {
            chaseTarget = pos;
            chaseAt = now;
            chaseDistance = distance;
        } else if (now - chaseAt > 15_000L && distance > chaseDistance - 1.5) {
            // Twelve seconds and not a block closer: this ore is walled off, so walk away from it.
            skipBlock(pos, 30_000L);
            chaseTarget = null;
            target = null;
            setStatus("Ore unreachable - leaving it", 0xFFFFD166);
            return;
        }
        if (distance <= CLOSE_ENOUGH) {
            // Right next to it: break the block ourselves, the router is only for the walk. Mining
            // from the edge of reach grazed the surrounding stone and half the breaks never landed,
            // so the ore is walked up to instead of swung at from three blocks out.
            dig(client, player, pos, now);
            setStatus("Mining " + label + " " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ(), 0xFF8BE9C0);
            return;
        }
        setStatus("Walking to " + label + " (" + Math.round(distance) + "m)", 0xFFB3C3D3);
        approach(client, player, pos, now);
    }

    /** Ore drops known by item name; these are the only items worth a detour. */
    private static final String[] ORE_DROPS = {
            "diamond", "emerald", "gold", "coal", "iron", "redstone",
            "lapis", "copper", "quartz", "debris", "netherite"
    };

    /**
     * Walks over freshly mined ore drops before looking at any ore. This reads the item entities
     * themselves instead of guessing from a broken block, which is why drops are no longer left
     * behind. The entity scan is cached, so this costs nothing on the ticks in between.
     */
    private static boolean collect(MinecraftClient client, ClientPlayerEntity player, long now) {
        if (dropTarget != null
                && (dropTarget.isRemoved() || dropTarget.squaredDistanceTo(player) <= 2.25)) {
            dropTarget = null;
        }
        if (dropTarget == null) {
            if (now < dropScanAt) return false;
            dropScanAt = now + 250L;
            dropTarget = nearestDrop(client, player);
            if (dropTarget == null) return false;
        }
        BlockPos next = routeNext(client, player, dropTarget.getBlockPos(), now);
        if (next == null) {
            if (routePending) {
                // The route to the drop is being rebuilt: one still tick beats giving the drop up.
                walkForward(client, false);
                releaseAttack(client);
                acted = true;
                setStatus("Replanning the route", 0xFFB3C3D3);
                return true;
            }
            // The drop sits somewhere unreachable (a hole, lava): leave it. Its cell is blacklisted
            // too, or the next scan picks the same drop up again two seconds later and the miner
            // re-targets and re-plans it forever without ever reaching it.
            skipBlock(dropTarget.getBlockPos(), 15_000L);
            dropTarget = null;
            dropScanAt = now + 2000L;
            return false;
        }
        stepTo(client, player, next, now);
        setStatus("Picking up the drop", 0xFF8BE9C0);
        return true;
    }

    /** Nearest ore drop within reach of a short walk. */
    private static ItemEntity nearestDrop(MinecraftClient client, ClientPlayerEntity player) {
        ItemEntity best = null;
        double bestDistance = 8.0 * 8.0;
        for (ItemEntity item : client.world.getEntitiesByClass(ItemEntity.class,
                player.getBoundingBox().expand(8.0),
                e -> !e.isRemoved() && isOreDrop(e.getStack()) && !isSkipped(e.getBlockPos()))) {
            double distance = item.squaredDistanceTo(player);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = item;
            }
        }
        return best;
    }

    private static boolean isOreDrop(ItemStack stack) {
        if (stack.isEmpty()) return false;
        String key = stack.getItem().getTranslationKey();
        for (String ore : ORE_DROPS) {
            if (key.contains(ore)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ eating

    /**
     * Eats when the hunger bar is low, before any moving or mining. The click is a real held right
     * click, so vanilla runs the eating animation and adds the hunger itself; the meal ends when
     * the bar is full, the stack runs out, or the bite does not land in time. The slot change is
     * synced and the meal starts after a reaction delay, because a slot that only exists on the
     * client makes the server refuse the bite, and a bite on the exact tick hunger drops is not a
     * human hand.
     */
    private static boolean handleFood(MinecraftClient client, ClientPlayerEntity player, long now) {
        if (client.options == null || !flag("autoEat", true)) return false;
        int food = player.getHungerManager().getFoodLevel();
        if (foodSlot >= 0) {
            if (food >= 20 || !isFood(player.getMainHandStack()) || now - eatStartedAt > 6000L) {
                releaseFood(client, player);
                return false;
            }
            client.options.useKey.setPressed(true);
            walkForward(client, false);
            jump(client, false);
            releaseAttack(client);
            // A hand on the mouse does not hold a perfect line through a meal.
            if (RANDOM.nextFloat() < 0.30F) {
                player.setYaw(player.getYaw() + (RANDOM.nextFloat() - 0.5F) * 4.0F);
                player.setPitch(MathHelper.clamp(
                        player.getPitch() + (RANDOM.nextFloat() - 0.5F) * 2.0F, -89.0F, 89.0F));
            }
            acted = true;
            setStatus("Eating (" + food + "/20)", 0xFFFBBF24);
            return true;
        }
        if (food > EAT_AT) {
            foodWantedAt = 0L;
            return false;
        }
        if (foodWantedAt == 0L) {
            // Noticed the hunger just now; nobody starts chewing on the same tick.
            foodWantedAt = now + 150L + RANDOM.nextInt(350);
            return false;
        }
        if (now < foodWantedAt) return false;
        int slot = findFoodSlot(player);
        if (slot < 0) return false;
        foodWasSlot = player.getInventory().getSelectedSlot();
        foodSlot = slot;
        eatStartedAt = now;
        selectSlot(client, player, slot);
        setStatus("Eating (" + food + "/20)", 0xFFFBBF24);
        return true;
    }

    /** Ends a meal: lets go of the click and hands the hotbar back to the slot it came from. */
    private static void releaseFood(MinecraftClient client, ClientPlayerEntity player) {
        if (client != null && client.options != null) client.options.useKey.setPressed(false);
        if (player != null && foodWasSlot >= 0 && foodWasSlot < 9
                && player.getInventory().getSelectedSlot() == foodSlot) {
            selectSlot(client, player, foodWasSlot);
        }
        foodSlot = -1;
        foodWasSlot = -1;
        eatStartedAt = 0L;
    }

    /**
     * Moves the hotbar the way the game does: change the slot, then send the slot update, so the
     * server knows which item is in hand. Vanilla's own sync is private to the interaction manager,
     * so a slot changed by a mod stayed client-side only - and a server that still thinks another
     * item is held refuses the break or the bite that looks fine locally. That is why mining and
     * eating can both silently do nothing on a real server.
     */
    private static void selectSlot(MinecraftClient client, ClientPlayerEntity player, int slot) {
        if (slot < 0 || slot > 8) return;
        player.getInventory().setSelectedSlot(slot);
        // Always announced, even when the client slot already matched: if something else changed
        // the slot client-side, this packet is what puts the server back on the item in hand.
        if (client != null && client.getNetworkHandler() != null) {
            client.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(slot));
        }
    }

    /** True when the stack is something the player can actually eat. */
    private static boolean isFood(ItemStack stack) {
        return !stack.isEmpty() && stack.contains(DataComponentTypes.FOOD);
    }

    /** Hotbar slot with the most hunger in it, or -1 when there is nothing edible down there. */
    private static int findFoodSlot(ClientPlayerEntity player) {
        int best = -1;
        int bestNutrition = 0;
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = player.getInventory().getStack(slot);
            if (!isFood(stack)) continue;
            FoodComponent food = stack.get(DataComponentTypes.FOOD);
            int nutrition = food == null ? 1 : food.nutrition();
            if (nutrition > bestNutrition) {
                bestNutrition = nutrition;
                best = slot;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ path

    /** Hard node and time caps, so a tricky spot never becomes a long frame. */
    private static final int PATH_NODES = 8000;
    private static final long PATH_TIMEOUT_MS = 40L;
    /** How close to a cell's centre counts as standing in it; without this every corner is cut. */
    private static final double ALIGNED = 0.25;
    /** How soon an off-path body may re-plan; short, because the drawn line has to match the walk. */
    private static final long OFF_PATH_REPLAN_MS = 150L;
    /** A forced replan may not run the search more often than this, whatever asked for it. */
    private static final long PLAN_MIN_GAP_MS = 250L;
    /**
     * A search that found nothing is retried this often. Digging opens the world up, so the same
     * goal often becomes reachable a few blocks later; retrying every tick would be a stall per
     * tick, and never retrying would leave the miner tunnelling past a route it could now walk.
     */
    private static final long NO_ROUTE_RETRY_MS = 2000L;

    /**
     * Follows a short local route to an ore that is out of reach. Only cells the player can stand
     * in are used, fluid and hurtful drops are refused, and blocks on the way are cut deliberately
     * instead of the bot shouldering into them. While walking the camera looks down the route at a
     * level pitch - it never locks onto a distant ore, and it never jump-spams against a wall.
     */
    private static void approach(MinecraftClient client, ClientPlayerEntity player, BlockPos goal, long now) {
        BlockPos next = routeNext(client, player, goal, now);
        if (next != null) {
            stepTo(client, player, next, now);
            return;
        }
        if (routePending) {
            // The route is being rebuilt (a refused cell, a step off the plan). Standing still for
            // the tick or two that takes is better than cutting a tunnel that fights the new route.
            walkForward(client, false);
            releaseAttack(client);
            acted = true;
            setStatus("Replanning the route", 0xFFB3C3D3);
            return;
        }
        // The route probe ran out: commit to one line toward the target and cut that, rather than
        // re-rolling the heading every tick (which is what made the bot wander in circles).
        BlockPos feet = player.getBlockPos();
        Direction toward = cardinalToward(feet, goal);
        if (heading == null || (toward != null && heading != toward)) {
            heading = toward != null ? toward : facing(player);
            segmentTarget = MIN_SEGMENT + RANDOM.nextInt(MAX_SEGMENT - MIN_SEGMENT + 1);
            segmentBlocks = 0;
            legPitch = randomLegPitch();
        }
        setStatus("Tunnelling toward the target", 0xFFB3C3D3);
        tunnel(client, player, now, goal);
    }

    /**
     * One tick of movement toward a route cell. Anything in the way is cut first, one block per
     * tick, and only when the whole step is clear does the bot walk - aimed at the centre of the
     * cell, the way Baritone's moveTowards aims, so it does not drift into a corner. A step up
     * jumps only once the bot is close enough to land on it.
     */
    private static void stepTo(MinecraftClient client, ClientPlayerEntity player, BlockPos next, long now) {
        BlockPos feet = player.getBlockPos();
        // A break in progress owns the pickaxe. Route re-planning can pick a different first cell
        // every few ticks, and switching with it released the attack before the block ever fell.
        if (digPos != null && digTicks <= 400 && !client.world.getBlockState(digPos).isAir()
                && diggable(client, digPos, false) && !fluidAround(client, digPos)
                && withinReach(player, digPos) && onRoute(digPos)) {
            dig(client, player, digPos, now);
            return;
        }
        int dy = next.getY() - feet.getY();
        boolean diagonal = Math.abs(next.getX() - feet.getX()) == 1
                && Math.abs(next.getZ() - feet.getZ()) == 1;
        BlockPos digAt = diagonal ? null : routeDig(client, next);
        if (digAt == null && !diagonal && dy < 0) {
            // A fall deeper than one block is entered sideways: the body steps into the cell at its
            // own feet height and then drops. The plan prices cutting that cell and the one over
            // it, so cut them here - calling the drop blocked instead made the search offer the
            // same fall again on the very next re-plan.
            BlockPos stepOff = new BlockPos(next.getX(), feet.getY(), next.getZ());
            if (!passable(client.world, stepOff)
                    && diggable(client, stepOff, false) && !fluidAround(client, stepOff)) {
                digAt = stepOff;
            } else if (!passable(client.world, stepOff.up())
                    && diggable(client, stepOff.up(), false) && !fluidAround(client, stepOff.up())) {
                digAt = stepOff.up();
            }
        }
        if (digAt != null) {
            walkForward(client, false);
            dig(client, player, digAt, now);
            setStatus("Clearing the route", 0xFFB3C3D3);
            return;
        }
        if (dy > 0 && !passable(client.world, feet.up(2))) {
            // The step up was priced with the block over the head cut, so cut it instead of calling
            // the step blocked (which threw the route away and drew a different line on screen).
            BlockPos overhead = feet.up(2);
            if (diggable(client, overhead, false) && !fluidAround(client, overhead)) {
                walkForward(client, false);
                dig(client, player, overhead, now);
                setStatus("Clearing the route", 0xFFB3C3D3);
                return;
            }
        }
        boolean clear;
        if (dy > 0) {
            clear = solidGround(client.world, next.down()) && stepClear(client, next)
                    && passable(client.world, feet.up(2));
            if (diagonal) clear = clear && diagonalSidesClear(client, feet, next);
        } else {
            // A one-block step down only needs the cell itself open; a deeper fall is the planned
            // drop, so it is clear exactly when that drop is legal. Requiring air under the feet
            // here refused every planned fall from solid ground while the search kept offering it.
            clear = dy < -1 ? dropStep(client, feet, next) : stepClear(client, next);
            if (diagonal) clear = clear && diagonalSidesClear(client, feet, next);
        }
        if (!clear) {
            if (diagonal) {
                // Diagonals only cross corners that are already open; cutting them costs two extra
                // blocks per step. Replan and the search will take cardinal steps instead.
                noteRouteBlocked(next);
                setStatus("Corner blocked - going around", 0xFFFFD166);
                return;
            }
            // A blocked step is only blacklisted after it has failed three times. Skipping it on
            // every tick filled the skip map until no route could be planned anywhere, which is
            // what kept the miner frozen next to a pool.
            noteRouteBlocked(next);
            setStatus("Route blocked - going around", 0xFFFFD166);
            return;
        }
        // Stall guard: two seconds of pressing at the same cell without the feet moving means the
        // step is not walkable in practice (a lip, a jump that never lands, a body wedged in a
        // corner). Refuse the cell so the route goes around it instead of leaning on it forever.
        if (next.equals(stepAim) && feet.equals(stepAimFrom)) {
            stepAimTicks++;
        } else {
            stepAim = next;
            stepAimFrom = feet;
            stepAimTicks = 0;
        }
        if (stepAimTicks > 40) {
            stepAim = null;
            stepAimFrom = null;
            stepAimTicks = 0;
            walkForward(client, false);
            noteRouteBlocked(next);
            setStatus("Step not walkable - going around", 0xFFFFD166);
            return;
        }
        faceToward(player, next);
        if (Math.abs(MathHelper.wrapDegrees(aimYaw - player.getYaw())) > 20.0F) {
            // Pressing forward while the camera is still swinging round walks the body in an arc,
            // which is what carried it off the drawn line at every corner and stair step: turn in
            // place for the tick or two it takes, then walk straight at the cell centre.
            walkForward(client, false);
            acted = true;
            setStatus("Turning onto the route", 0xFFB3C3D3);
            return;
        }
        if (dy < 0 && !player.isOnGround()) {
            // Already falling: holding forward carries the body past the cell it is landing in.
            walkForward(client, false);
            acted = true;
        } else {
            walkForward(client, true);
        }
        releaseAttack(client);
        if (dy > 0 && centerDistance(player, next) < 1.15) jumpPulse(client, now);
        // Pressed against something the plan thought was clear (a fence lip, a slab edge, a door):
        // cut it now instead of waiting seconds for the stuck watchdog to notice.
        if (player.horizontalCollision && player.isOnGround()) {
            if (++walkBlockedTicks > 3) {
                walkBlockedTicks = 0;
                if (clearStepObstruction(client, player, next, now)) return;
                // Nothing on the way to the cell can be cut: the plan is wrong about this spot,
                // not the body, so refuse the cell instead of leaning on it for another tick.
                walkForward(client, false);
                noteRouteBlocked(next);
                setStatus("Blocked - re-planning", 0xFFFFD166);
                return;
            }
        } else {
            walkBlockedTicks = 0;
        }
        setStatus("Following the path", 0xFFB3C3D3);
    }

    /** Feet and head of a cell both passable: a body fits. */
    private static boolean stepClear(MinecraftClient client, BlockPos cell) {
        return passable(client.world, cell) && passable(client.world, cell.up());
    }

    /** The two cells a diagonal step cuts across have to fit the body too. */
    private static boolean diagonalSidesClear(MinecraftClient client, BlockPos feet, BlockPos next) {
        BlockPos sideA = new BlockPos(feet.getX(), feet.getY(), next.getZ());
        BlockPos sideB = new BlockPos(next.getX(), feet.getY(), feet.getZ());
        return stepClear(client, sideA) && stepClear(client, sideB);
    }

    /**
     * Cuts whatever the body is really pressed against on the way to a route cell. The candidates
     * are the cells of the step itself, then the cells in front of the feet at both heights, then
     * the lip under and the block over the target - all of them on the planned side of the bot, so
     * anything cut here can never drag the walk off the drawn line.
     */
    private static boolean clearStepObstruction(MinecraftClient client, ClientPlayerEntity player,
                                                BlockPos next, long now) {
        BlockPos feet = player.getBlockPos();
        Direction toward = cardinalToward(feet, next);
        if (toward == null) toward = facing(player);
        BlockPos front = feet.offset(toward);
        // Never the cell under the target or in front: that is the ledge being jumped onto or the
        // floor being landed on, and cutting it would break the step the route needs.
        BlockPos[] candidates = {next.up(2), front.up(2), next, next.up(), front, front.up()};
        for (BlockPos cell : candidates) {
            if (cell.equals(feet) || cell.equals(feet.up())) continue;
            if (passable(client.world, cell)) continue;
            if (!diggable(client, cell, false) || fluidAround(client, cell)) continue;
            if (!withinReach(player, cell)) continue;
            aimYaw = yawFor(toward);
            aimPitch = 0.0F;
            dig(client, player, cell, now);
            setStatus("Cutting through to the path", 0xFFB3C3D3);
            return true;
        }
        return false;
    }

    /**
     * True when a cell belongs to the route being walked (a planned cell, or the head above one),
     * so a break in progress is only continued while it is still part of the way forward.
     */
    private static boolean onRoute(BlockPos pos) {
        if (path == null) return false;
        for (BlockPos cell : path) {
            if (cell.equals(pos) || cell.up().equals(pos)) return true;
        }
        return false;
    }

    /** Looks at the centre of the next cell, Baritone's moveTowards, so the walk stays aligned. */
    private static void faceToward(ClientPlayerEntity player, BlockPos cell) {
        Vec3d eye = player.getEyePos();
        double dx = cell.getX() + 0.5 - eye.x;
        double dz = cell.getZ() + 0.5 - eye.z;
        if (Math.abs(dx) < 1.0E-4 && Math.abs(dz) < 1.0E-4) {
            // Dead centre of the cell: no direction to turn to, and a stale aim would make the
            // walk gate below refuse to move. Keep the current heading.
            aimYaw = player.getYaw();
            aimPitch = legPitch;
            return;
        }
        // A small random bias on every aim: walking exactly down a block axis leaves the camera at
        // exactly 90.0 degrees, tick after tick, with a rotation delta of exactly zero.
        aimYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0 + (RANDOM.nextDouble() - 0.5) * 0.9);
        aimPitch = legPitch;
        rotate(player);
    }

    /** How far the body is from the centre of a cell, horizontally. */
    private static double centerDistance(ClientPlayerEntity player, BlockPos cell) {
        double dx = player.getX() - (cell.getX() + 0.5);
        double dz = player.getZ() - (cell.getZ() + 0.5);
        return Math.sqrt(dx * dx + dz * dz);
    }

    /**
     * The next cell of the drawn route, and the check that the body is still on it. The walked index
     * only ever moves forward, one planned cell at a time, and nothing is ever skipped: the cell
     * handed to the walker is always cell {@code pathIndex} of the very list the overlay draws. If
     * that cell is not one move away, the body is off the drawn line, and the caller re-plans from
     * where the body actually is so the line on screen and the walked cells stay the same route.
     */
    private static BlockPos routeNext(MinecraftClient client, ClientPlayerEntity player, BlockPos goal, long now) {
        boolean sameGoal = goal.equals(pathGoal);
        routePending = false;
        if (!player.isOnGround() && path != null && !pathDirty) {
            // A jump or a fall is in progress. A plan from mid-air has no floor under it, so every
            // move fails and the route would be dropped exactly while a drop is being performed.
            // Keep the line already in hand until the body has landed.
            BlockPos inAir = sameGoal ? routeStep(client, player) : null;
            if (inAir != null) return inAir;
            routePending = true;
            return null;
        }
        if (sameGoal && !pathDirty) {
            // The route stays good until something invalidates it. A cell the bot has already
            // opened cannot close again by itself, so rebuilding the same plan on a timer only
            // threw the walked prefix away and re-ran the search while the bot stood still - the
            // "planning and re-planning instead of mining" loop.
            if (path == null) {
                // Nothing to walk to from here. Give the tunnel a couple of seconds to open the
                // world up before searching again; a null result is not cached forever.
                if (now - planAt < NO_ROUTE_RETRY_MS) return null;
                pathDirty = true;
            } else {
                BlockPos cached = routeStep(client, player);
                if (cached != null) return cached;
                // Off the plan (pushed, cut free, landed somewhere else) or at its end: plan from
                // where the body really is instead of walking a route that starts somewhere else.
                pathDirty = true;
            }
        }
        boolean offPath = pathDirty;
        if (now - planAt < (offPath ? OFF_PATH_REPLAN_MS : PLAN_MIN_GAP_MS)) {
            // Something refuses the route every tick near fluids; searching again that often is a
            // 40 ms stall per tick and spins the bot in place. Use what the last search produced.
            if (sameGoal && path != null && !pathDirty) return routeStep(client, player);
            routePending = true;
            setStatus("Off the drawn path - re-planning", 0xFFFFD166);
            return null;
        }
        planAt = now;
        path = findPath(client, player, goal);
        pathGoal = goal;
        pathDirty = false;
        pathIndex = 0;
        alignCell = null;
        alignTicks = 0;
        BlockPos first = path == null ? null : routeStep(client, player);
        if (path != null && first == null) {
            // The search starts from the body's own cell, so the first cell of a fresh route must
            // be one move away. When it is not, the walker refuses the plan and the search produces
            // the very same plan again on the next attempt: re-planning forever without moving.
            notePlanRejected(goal);
            path = null;
            pathDirty = true;
        } else if (first != null) {
            planRejectGoal = null;
            planRejects = 0;
        }
        return first;
    }

    /**
     * Counts fresh plans whose first step the walker would not take. Three in a row for the same
     * goal means the body cannot execute any route the search finds to it right now, so the goal is
     * blacklisted for a while and the miner moves on instead of planning it again and again.
     */
    private static void notePlanRejected(BlockPos goal) {
        if (!goal.equals(planRejectGoal)) {
            planRejectGoal = goal;
            planRejects = 0;
        }
        if (++planRejects < 3) {
            setStatus("Route refused - re-planning", 0xFFFFD166);
            return;
        }
        planRejectGoal = null;
        planRejects = 0;
        // The executor and the search disagree about this spot no matter how it is approached, so
        // leave it alone rather than re-planning the same refused step every few hundred ms.
        skipBlock(goal, 30_000L);
        if (goal.equals(target)) target = null;
        if (dropTarget != null && goal.equals(dropTarget.getBlockPos())) dropTarget = null;
        setStatus("Ore unreachable - leaving it", 0xFFFFD166);
    }

    /**
     * The route cell to step into from here: exactly cell {@code pathIndex} of the drawn list, and
     * nothing else. A cell counts as walked only once the body is at its centre, so the bot turns
     * at every cell of the line instead of cutting across the corner to the following one. A cell
     * that is not a single move away means the body is off the line: this returns null and the
     * caller re-plans from the real position, rather than stepping somewhere the line does not go.
     */
    private static BlockPos routeStep(MinecraftClient client, ClientPlayerEntity player) {
        if (path == null) return null;
        BlockPos feet = player.getBlockPos();
        while (pathIndex < path.size()) {
            BlockPos cell = path.get(pathIndex);
            if (!cell.equals(feet)) break;
            if (centerDistance(player, cell) > ALIGNED) {
                // Standing in the cell but not on its centre: keep aiming at it, and give up on
                // the last few centimetres after a second and a half. A lip or a slab edge can
                // make the centre unreachable, and waiting there forever is a freeze.
                if (!cell.equals(alignCell)) {
                    alignCell = cell;
                    alignTicks = 0;
                } else if (++alignTicks > 30) {
                    pathIndex++;
                    alignCell = null;
                    alignTicks = 0;
                    continue;
                }
                break;
            }
            pathIndex++;
            alignCell = null;
            alignTicks = 0;
        }
        if (pathIndex >= path.size()) return null;
        BlockPos cell = path.get(pathIndex);
        if (cell.equals(feet)) return cell; // inside the cell but off its centre: finish centring
        if (oneStep(feet, cell) || dropStep(client, feet, cell)) return cell;
        // Off the drawn line: no cell is skipped to paper over the gap, the caller re-plans from the
        // body's real position so the drawn route is always the route that is being walked.
        return null;
    }

    /** Read-only version of {@link #routeStep} for the overlay: drawing never moves the walk on. */
    private static BlockPos routePreview(MinecraftClient client, ClientPlayerEntity player) {
        int savedIndex = pathIndex;
        int savedTicks = alignTicks;
        BlockPos savedCell = alignCell;
        BlockPos cell = routeStep(client, player);
        pathIndex = savedIndex;
        alignTicks = savedTicks;
        alignCell = savedCell;
        return cell;
    }

    /**
     * True when the two cells are one executor move apart: sideways (+/- one up or down), diagonal
     * (+/- one up or down), or straight up or down one. Anything further is not a single step.
     */
    private static boolean oneStep(BlockPos feet, BlockPos cell) {
        int dx = Math.abs(cell.getX() - feet.getX());
        int dz = Math.abs(cell.getZ() - feet.getZ());
        int dy = Math.abs(cell.getY() - feet.getY());
        if (dx + dz == 1 || (dx == 1 && dz == 1)) return dy <= 1;
        return dx == 0 && dz == 0 && dy == 1;
    }

    /**
     * A drop onto a cell further below is a single move for the plan (MovementDescend falls onto the
     * first safe floor), so it has to be one for the walker too: walk off the edge and land. The
     * column under the feet has to be open all the way down, or this is not a fall.
     */
    private static boolean dropStep(MinecraftClient client, BlockPos feet, BlockPos cell) {
        if (cell.getY() >= feet.getY()) return false;
        if (Math.abs(cell.getX() - feet.getX()) + Math.abs(cell.getZ() - feet.getZ()) > 1) return false;
        // The column the body falls through is the landing one: stepping one block across and
        // letting go drops it straight down into that cell. Testing the column under the feet
        // instead refused every fall taken from the edge of a block, because the ground the bot
        // stands on is what is under its feet.
        //
        // The body does not teleport down: it walks sideways into the cell at its own feet height
        // first, then falls. A solid block there is cut before the step (the plan prices it), so it
        // is not a reason to refuse the drop. Requiring air *under* the feet instead - which is
        // what the walker used to do - refused every planned drop from solid ground, i.e. all of
        // them, and the search then offered the same drop again on the next re-plan.
        for (int y = feet.getY() - 1; y >= cell.getY(); y--) {
            if (!passable(client.world, new BlockPos(cell.getX(), y, cell.getZ()))) return false;
        }
        return true;
    }

    /** The block that must be cut before stepping onto this cell, or null when it is open. */
    private static BlockPos routeDig(MinecraftClient client, BlockPos cell) {
        if (!passable(client.world, cell) && diggable(client, cell, false) && !fluidAround(client, cell)) {
            return cell;
        }
        if (!passable(client.world, cell.up()) && diggable(client, cell.up(), false)
                && !fluidAround(client, cell.up())) {
            return cell.up();
        }
        return null;
    }

    /**
     * Best route to the target, planned by the ported Baritone A* in {@code dev.mccheat.baritone}.
     * Every move is priced in ticks with Baritone's own costs, breaking blocks included, so the
     * route is the one Baritone would pick: cheap walks preferred, hard blocks routed around,
     * drops limited to what does not hurt, and lava never cut open. A partial route is returned
     * when the goal cannot be reached yet, so the miner still makes progress and re-plans from
     * wherever it ends up instead of standing still.
     */
    private static List<BlockPos> findPath(MinecraftClient client, ClientPlayerEntity player, BlockPos goal) {
        // The floor is a hard bound on the search as well: no route may plan a cell below it, so
        // the walker can never take the bot lower than the floor to reach an ore.
        // The search may only price blocks the pickaxe will actually be allowed to cut: containers
        // and blocks past the hardness limit are refused by the executor, and a route planned
        // through one of them turns into a bot standing against a wall re-planning at it forever.
        // It also may not end a move in a cell the walker has already refused, or the search hands
        // back the same refused step every time.
        CalcContext context = new CalcContext(client.world, player, maxFall(), floorY(client) - 1,
                pos -> !diggable(client, pos, false), AutoOreMiner::isSkipped);
        AStarPathFinder finder = new AStarPathFinder(context);
        Path route = finder.calculate(player.getBlockPos(), new GoalGetToBlock(goal),
                PATH_NODES, PATH_TIMEOUT_MS);
        if (route == null || route.length() == 0) return null;
        return route.positions();
    }

    private static boolean adjacentTo(BlockPos cell, BlockPos goal) {
        return Math.abs(cell.getX() - goal.getX()) + Math.abs(cell.getY() - goal.getY())
                + Math.abs(cell.getZ() - goal.getZ()) <= 1;
    }

    /**
     * Cuts straight down toward the working floor; a fall drops it the last block. There is no
     * level to aim at any more - every tick above the floor is a descent, so the bot keeps digging
     * down until ore is close enough to walk to.
     */
    private static void descend(MinecraftClient client, ClientPlayerEntity player, long now, BlockPos hint) {
        BlockPos below = player.getBlockPos().down();
        if (passable(client.world, below)) {
            // The shaft is already open under the feet: gravity finishes the step, so wait for it
            // instead of looking for a staircase next to a hole that is already there.
            if (player.isOnGround()) {
                staircase(client, player, now, hint);
                return;
            }
            acted = true;
            walkForward(client, false);
            jump(client, false);
            releaseAttack(client);
            setStatus("Descending (at Y " + player.getBlockPos().getY() + ")", 0xFFB3C3D3);
            return;
        }
        if (!safeToDigDown(client, below) || descendTicks > DESCEND_GIVE_UP) {
            descendTicks = descendTicks > DESCEND_GIVE_UP ? 0 : descendTicks + 1;
            setStatus("No safe shaft - staircasing", 0xFFFFD166);
            staircase(client, player, now, hint);
            return;
        }
        descendTicks = 0;
        walkForward(client, false);
        jump(client, false);
        dig(client, player, below, now);
        setStatus("Descending (at Y " + player.getBlockPos().getY() + ")", 0xFFB3C3D3);
    }

    /**
     * One-block step down whenever a straight shaft is unsafe. Each side is tried in turn, so a
     * hole or a lava pocket on one side sends the staircase down the next workable side instead
     * of stopping the descent.
     */
    private static void staircase(MinecraftClient client, ClientPlayerEntity player, long now, BlockPos hint) {
        Direction current = heading != null ? heading : preferred(client, player, hint);
        for (Direction dir : rankedHeadings(client, player, current, hint)) {
            if (staircaseStep(client, player, now, dir)) {
                heading = dir;
                return;
            }
        }
        if (!cutFree(client, player, now)) setStatus("No stair down - turning", 0xFFFFD166);
    }

    /** One staircase move along a direction; false when this side cannot be worked. */
    private static boolean staircaseStep(MinecraftClient client, ClientPlayerEntity player, long now, Direction dir) {
        BlockPos step = player.getBlockPos().offset(dir);
        BlockPos drop = step.down();
        if (!passable(client.world, step)) {
            if (!diggable(client, step, false) || fluidAround(client, step)) return false;
            walkForward(client, false);
            dig(client, player, step, now);
            setStatus("Staircasing down", 0xFFB3C3D3);
            return true;
        }
        if (!passable(client.world, drop) && solidGround(client.world, drop.down())) {
            if (!diggable(client, drop, false) || fluidAround(client, drop)) return false;
            walkForward(client, false);
            dig(client, player, drop, now);
            setStatus("Staircasing down", 0xFFB3C3D3);
            return true;
        }
        if (solidGround(client.world, drop.down())) {
            releaseAttack(client);
            aimYaw = yawFor(dir);
            aimPitch = 0.0F;
            rotate(player);
            walkForward(client, true);
            jump(client, false);
            setStatus("Staircasing down", 0xFFB3C3D3);
            return true;
        }
        return false;
    }

    /**
     * Keeps a two-block tunnel going in a straight line. The current heading is tried first and is
     * only abandoned when it cannot be worked at all, so a leg runs its full length instead of
     * turning every time another direction scores marginally better. A hole, a lava pocket or an
     * unbreakable block still sends it to the next best heading on the same tick.
     */
    private static void tunnel(MinecraftClient client, ClientPlayerEntity player, long now, BlockPos hint) {
        Direction current = heading != null ? heading : preferred(client, player, hint);
        // Set before the step: the step itself may roll the leg over to a new heading.
        heading = current;
        if (tunnelStep(client, player, now, current, hint)) return;
        for (Direction dir : rankedHeadings(client, player, current, hint)) {
            if (dir == current) continue;
            if (!tunnelStep(client, player, now, dir, hint)) continue;
            heading = dir;
            segmentBlocks = 0;
            legPitch = randomLegPitch();
            return;
        }
        if (!cutFree(client, player, now)) setStatus("No way round - turning", 0xFFFFD166);
    }

    /** One tick along a heading; false when this heading has no workable step at all. */
    private static boolean tunnelStep(MinecraftClient client, ClientPlayerEntity player, long now,
                                      Direction dir, BlockPos hint) {
        BlockPos ahead = player.getBlockPos().offset(dir);
        BlockPos head = ahead.up();
        if (fluidAt(client, ahead) || fluidAt(client, head) || fluidAt(client, ahead.down())) return false;
        BlockPos digAt = null;
        if (!passable(client.world, ahead)) digAt = ahead;
        else if (!passable(client.world, head)) digAt = head;
        if (digAt != null) {
            if (!diggable(client, digAt, false) || fluidAround(client, digAt)) return false;
            walkForward(client, false);
            jump(client, false);
            aimYaw = yawFor(dir);
            dig(client, player, digAt, now);
            setStatus("Tunnelling " + dirName(dir), 0xFFB3C3D3);
            return true;
        }
        if (solidGround(client.world, ahead.down())
                || groundWithin(client, ahead.down(), fallAllowance())) {
            // Nothing to cut: walk the open tunnel with the camera on the heading, not on the
            // block that was mined last, or the held click would widen the tunnel sideways.
            releaseAttack(client);
            aimYaw = yawFor(dir);
            aimPitch = legPitch;
            rotate(player);
            walkForward(client, true);
            jump(client, false);
            if (++segmentBlocks > segmentTarget) {
                heading = nextHeading(client, player, dir, hint);
                segmentBlocks = 0;
            }
            setStatus("Tunnelling " + dirName(dir), 0xFFB3C3D3);
            return true;
        }
        // A hole ahead: cut a step down into it and keep the line instead of stopping at it - but
        // never below the floor, which is the one level the bot may not go under.
        if (player.getBlockPos().getY() > floorY(client) && safeToDigDown(client, ahead.down())) {
            walkForward(client, false);
            dig(client, player, ahead.down(), now);
            setStatus("Stepping down", 0xFFB3C3D3);
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ breaking

    /**
     * Vanilla owns the break. Holding the attack key while the crosshair sits on a block sends
     * exactly the packets a player sends - start, progress, finish, swing - and vanilla cancels
     * the break itself when the key is released, so this method must never call
     * updateBlockBreakingProgress directly: the cancel that follows would reset the server's
     * progress every tick and the block would never disappear. Aiming at an occluded ore mines
     * the block in front of it first, which is progress toward the ore rather than a stall.
     */
    private static void dig(MinecraftClient client, ClientPlayerEntity player, BlockPos pos, long now) {
        BlockState state = client.world.getBlockState(pos);
        // A hand stops clicking now and then - to look around, to think, to let the arm rest. Ten
        // minutes of perfectly unbroken clicking is not something a player does, so the miner takes
        // a short, irregular pause every few seconds.
        if (now < handPauseUntil && !player.isInLava() && player.getHealth() > 10.0F) {
            walkForward(client, false);
            jump(client, false);
            releaseAttack(client);
            acted = true;
            setStatus("Pausing the click", 0xFFB3C3D3);
            return;
        }
        if (digPos != null && now >= handPauseAt) {
            handPauseUntil = now + 120L + RANDOM.nextInt(220);
            handPauseAt = now + 8000L + RANDOM.nextInt(7000);
        }
        // Breaking needs a planted stance: holding forward while mining is what pushed the bot
        // into the block it was cutting and kept it from ever finishing the break.
        walkForward(client, false);
        jump(client, false);
        // A block that just finished breaking is exactly where a hand re-aims and clicks again.
        // This is checked first: the ore itself is already air on the tick it breaks.
        if (watchBlock != null && client.world.getBlockState(watchBlock).isAir()) {
            lastBreakAt = now;
            breakAttempts.remove(watchBlock.asLong()); // it broke, so the tries are forgotten
            swingTicks.remove(watchBlock.asLong());
            watchBlock = null;
            nextStartAt = Math.max(nextStartAt, now + breakGapMs());
        }
        if (state.isAir() || !state.getFluidState().isEmpty() || isSkipped(pos)) {
            digPos = null;
            releaseAttack(client);
            return;
        }
        if (fluidAround(client, pos)) {
            // Cut this and the pool comes in: leave the wall alone and let the search go round it.
            // Only the ore itself is worth blacklisting here - blacklisting route cells on every
            // tick filled the skip map until nothing could be planned at all, which is the freeze.
            pathDirty = true;
            digPos = null;
            releaseAttack(client);
            if (pos.equals(target)) {
                skipBlock(pos, 20_000L);
                target = null;
            }
            setStatus("Water/lava against it - going around", 0xFFFFD166);
            return;
        }
        acted = true;
        if (!pos.equals(digPos)) {
            digPos = pos;
            digTicks = 0;
            aimJitter();
            aimAtBlock(player, pos);
            selectTool(client, player, pos);
            nextStartAt = now + breakGapMs();
            releaseAttack(client);
        } else {
            digTicks++;
            if (digTicks > 400) {
                // Twenty seconds on the same target without it disappearing is one lost attempt no
                // matter what the swing counter saw: the check that cannot be fooled by a crosshair
                // jumping between two blocks.
                digTicks = 0;
                breakAttemptFailed(client, player, pos, pos, now);
                return;
            }
        }

        aimAtBlock(player, pos);
        rotate(player);
        if (now < nextStartAt) {
            releaseAttack(client);
            return;
        }
        if (!closeToAim(player, 10.0F)) {
            // Do not cut while the camera is still travelling, or blocks get half-broken on the way.
            releaseAttack(client);
            return;
        }
        if (!player.isOnGround() && player.getVelocity().y < -0.05) {
            releaseAttack(client);
            setStatus("Falling - holding still", 0xFFB3C3D3);
            return;
        }

        BlockPos crosshair = crosshairBlock(client);
        if (crosshair == null || !withinReach(player, crosshair)) {
            releaseAttack(client);
            if (++idleTicks == 20) {
                // The sideways-biased aim can miss behind a corner. Retry dead centre once.
                aimOffX = 0.0;
                aimOffY = 0.0;
                aimOffZ = 0.0;
                aimAtBlock(player, pos);
                return;
            }
            if (idleTicks > 80) {
                // Four seconds with nothing breakable in front: stop aiming at a ghost block.
                idleTicks = 0;
                digPos = null;
                target = null;
                heading = nextHeading(client, player, heading == null ? facing(player) : heading, null);
                setStatus("Nothing to mine - turning", 0xFFFFD166);
            }
            return;
        }
        idleTicks = 0;
        if (isSkipped(crosshair)) {
            // Given up on after three tries: stop swinging at it and let the route go around.
            releaseAttack(client);
            watchBlock = null;
            digPos = null;
            pathDirty = true;
            return;
        }
        watchBlock = crosshair;
        // The swings are counted per block in a map, not on the currently watched block alone.
        // Aiming between two blocks used to reset the count every tick, so a block that never
        // broke was never counted and the three-try rule almost never fired.
        long key = crosshair.asLong();
        if (swingTicks.size() > 64) swingTicks.clear();
        int swung = swingTicks.getOrDefault(key, 0) + 1;
        swingTicks.put(key, swung);
        if (swung > breakBudget(client, player, crosshair)) {
            // A whole break's worth of swinging and the block is still there. That is one try.
            swingTicks.remove(key);
            breakAttemptFailed(client, player, crosshair, pos, now);
            return;
        }
        if (!toolReady(client, player, state, pos)) {
            // Try the right hotbar tool first; only route around the block if there is none. Halting
            // the whole module here is what made it stand still with a wall in front of it.
            selectTool(client, player, pos);
            if (!toolReady(client, player, state, pos)) {
                // An ore is never blacklisted - it is the target - it is just dropped for now so
                // the bot mines something it can actually break.
                if (oreBlock(client, pos)) target = null;
                else skipBlock(pos, 10_000L);
                digPos = null;
                releaseAttack(client);
                pathDirty = true;
                setStatus("No pickaxe for " + labelOf(state), 0xFFF87171);
            }
            return;
        }
        holdAttack(client);
    }

    private static void holdAttack(MinecraftClient client) {
        if (client.options == null || attackHeld) return;
        attackWasUserHeld = client.options.attackKey.isPressed();
        client.options.attackKey.setPressed(true);
        attackHeld = true;
    }

    private static void releaseAttack(MinecraftClient client) {
        if (client.options == null || !attackHeld) return;
        attackHeld = false;
        // Only let go of a press this module made itself; a manual click stays the player's.
        if (!attackWasUserHeld) client.options.attackKey.setPressed(false);
        attackWasUserHeld = false;
    }

    private static BlockPos crosshairBlock(MinecraftClient client) {
        if (client.crosshairTarget instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            return hit.getBlockPos();
        }
        return null;
    }

    /**
     * One attempt gets the estimated break time plus slack for lag and a tool swap. Three attempts
     * that do not land mean the block is not going to break for this bot at all.
     */
    private static int breakBudget(MinecraftClient client, ClientPlayerEntity player, BlockPos pos) {
        long ticks = expectedBreakTicks(client, player, pos);
        // One and a half times the break the game itself expects, plus a little slack for lag, so a
        // "try" is a full attempt and not a bow to a slow server - but four of them still take
        // seconds, not half a minute.
        return (int) Math.max(40L, Math.min(240L, ticks * 3L / 2L + 30L));
    }

    /** Ticks the game itself expects this block to take with the tool in hand. */
    private static int expectedBreakTicks(MinecraftClient client, ClientPlayerEntity player, BlockPos pos) {
        BlockState state = client.world.getBlockState(pos);
        float delta = state.calcBlockBreakingDelta(player, client.world, pos);
        if (delta <= 0.0F) return 2;
        return (int) Math.min(320L, Math.max(2L, Math.ceil(1.0 / delta)));
    }

    /**
     * Counts one full attempt at a block that did not break. The first three earn another go; the
     * fourth marks the block unbreakable and throws the route away, so the search has to find
     * another way in. Terrain is dropped for a minute; an ore is the reason the bot came, so it is
     * only left alone for a while - long enough to go for another ore or come back from another
     * side, which is the other solution for a block that will not break.
     *
     * @return the attempts made so far, or 0 once the block has been given up on
     */
    private static int noteBreakFailure(MinecraftClient client, BlockPos pos) {
        long key = pos.asLong();
        int attempts = breakAttempts.getOrDefault(key, 0) + 1;
        if (attempts < MAX_BREAK_ATTEMPTS) {
            breakAttempts.put(key, attempts);
            return attempts;
        }
        breakAttempts.remove(key);
        skipBlock(pos, oreBlock(client, pos) ? 20_000L : 60_000L);
        path = null;
        pathDirty = true;
        if (pos.equals(target)) {
            target = null;
            chaseTarget = null;
        }
        return 0;
    }

    /**
     * One full break's worth of swings landed on a block that is still there. The attempt is
     * counted for every block, ores included: that is the hard limit of
     * {@link #MAX_BREAK_ATTEMPTS} attempts per block. Below it the click is let go and re-aimed,
     * which is what a player does when a block is not going; at it the block is dropped and the
     * route is planned again, so the miner looks for another way instead of swinging forever.
     */
    private static void breakAttemptFailed(MinecraftClient client, ClientPlayerEntity player,
                                           BlockPos swungAt, BlockPos aimAt, long now) {
        watchBlock = null;
        releaseAttack(client);
        int tries = noteBreakFailure(client, swungAt);
        if (tries > 0) {
            // Let go and swing again from scratch, like a player clicking a second time.
            aimJitter();
            aimAtBlock(player, aimAt);
            selectTool(client, player, aimAt);
            digTicks = 0;
            nextStartAt = now + 150L;
            setStatus("Block not breaking - try " + tries + "/" + MAX_BREAK_ATTEMPTS, 0xFFFFD166);
            return;
        }
        // The limit is used up: stop working at this block and go another way entirely.
        digPos = null;
        chaseTarget = null;
        heading = nextHeading(client, player, heading == null ? facing(player) : heading, null);
        setStatus(MAX_BREAK_ATTEMPTS + " tries failed - new route", 0xFFFFD166);
    }

    /** True when this block is one of the ores the miner is set to collect. */
    private static boolean oreBlock(MinecraftClient client, BlockPos pos) {
        if (pos == null) return false;
        if (pos.equals(target)) return true;
        DonutBlockEsp.Kind kind = DonutBlockEsp.kindOf(client.world.getBlockState(pos));
        return kind != null && mines(kind);
    }

    /**
     * Pause between one block and the next. A hand re-clicks in something like a tenth of a second
     * and sometimes stops to look; a fixed sub-tick gap between every single block is a machine.
     */
    private static int breakGapMs() {
        int gap = 70 + RANDOM.nextInt(91);
        if (RANDOM.nextDouble() < 0.12) gap += 300 + RANDOM.nextInt(500);
        return gap;
    }

    private static boolean closeToAim(ClientPlayerEntity player, float tolerance) {
        return Math.abs(MathHelper.wrapDegrees(aimYaw - player.getYaw())) <= tolerance
                && Math.abs(aimPitch - player.getPitch()) <= tolerance;
    }

    private static boolean isSkipped(BlockPos pos) {
        Long until = skippedUntil.get(pos.asLong());
        if (until == null) return false;
        if (System.currentTimeMillis() < until) return true;
        skippedUntil.remove(pos.asLong());
        return false;
    }

    /** Remembers an executor refusal; a cell is only blacklisted once it has failed three times. */
    private static void noteRouteBlocked(BlockPos cell) {
        if (routeFailures.size() > 128) routeFailures.clear();
        int fails = routeFailures.getOrDefault(cell.asLong(), 0) + 1;
        if (fails >= 3) {
            routeFailures.remove(cell.asLong());
            skipBlock(cell, 5000L);
        } else {
            routeFailures.put(cell.asLong(), fails);
        }
        path = null;
        pathDirty = true;
    }

    /** Remembers a block that is not worth trying; a later, shorter skip never shortens a ban. */
    private static void skipBlock(BlockPos pos, long millis) {
        if (skippedUntil.size() > 256) {
            long now = System.currentTimeMillis();
            skippedUntil.values().removeIf(until -> until < now);
        }
        long key = pos.asLong();
        long until = System.currentTimeMillis() + millis;
        Long existing = skippedUntil.get(key);
        skippedUntil.put(key, existing == null ? until : Math.max(existing, until));
    }

    private static double reachLimit(ClientPlayerEntity player) {
        double configured = MAX_REACH;
        double serverSide = player.getBlockInteractionRange();
        return Math.max(1.5, Math.min(configured, serverSide) - 0.15);
    }

    private static boolean withinReach(ClientPlayerEntity player, BlockPos pos) {
        return Math.sqrt(pos.toCenterPos().squaredDistanceTo(player.getEyePos())) <= reachLimit(player) + 0.3;
    }

    private static boolean toolReady(MinecraftClient client, ClientPlayerEntity player, BlockState state, BlockPos pos) {
        ItemStack stack = player.getMainHandStack();
        if (!stack.isEmpty() && stack.getMiningSpeedMultiplier(state) > 1.0F) return true;
        float hardness = state.getHardness(client.world, pos);
        return hardness <= HAND_HARDNESS;
    }

    /** Swaps to the fastest hotbar tool for the block and remembers the slot to hand back. */
    private static void selectTool(MinecraftClient client, ClientPlayerEntity player, BlockPos pos) {
        if (!flag("autoTool", true)) return;
        BlockState state = client.world.getBlockState(pos);
        int current = player.getInventory().getSelectedSlot();
        int best = -1;
        float bestSpeed = 1.0F;
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = player.getInventory().getStack(slot);
            if (stack.isEmpty()) continue;
            float speed = stack.getMiningSpeedMultiplier(state);
            if (speed > bestSpeed + 1.0E-4F) {
                bestSpeed = speed;
                best = slot;
            }
        }
        if (best < 0 || best == current) return;
        if (previousSlot < 0) previousSlot = current;
        chosenSlot = best;
        selectSlot(client, player, best);
    }

    private static void restoreSlot(MinecraftClient client, ClientPlayerEntity player) {
        if (player != null && previousSlot >= 0 && previousSlot < 9
                && player.getInventory().getSelectedSlot() == chosenSlot) {
            selectSlot(client, player, previousSlot);
        }
        previousSlot = -1;
        chosenSlot = -1;
    }

    // ------------------------------------------------------------------ movement and aim

    private static void walkForward(MinecraftClient client, boolean pressed) {
        if (client.options == null) return;
        if (pressed) acted = true;
        if (forwardHeld == pressed) return;
        client.options.forwardKey.setPressed(pressed);
        forwardHeld = pressed;
    }

    private static void jump(MinecraftClient client, boolean pressed) {
        if (client.options == null) return;
        if (jumpHeld == pressed) return;
        client.options.jumpKey.setPressed(pressed);
        jumpHeld = pressed;
    }

    /** One hop: the key goes down now and up on the first tick past the hold time. */
    private static void jumpPulse(MinecraftClient client, long now) {
        if (client.options == null || jumpHeld) return;
        acted = true;
        jumpUntil = now + 120L;
        client.options.jumpKey.setPressed(true);
        jumpHeld = true;
    }

    /** Looks down a walking heading at the leg's slight tilt - never at a distant ore. */
    private static void faceWalk(ClientPlayerEntity player, Direction dir) {
        aimYaw = yawFor(dir);
        aimPitch = legPitch;
        rotate(player);
    }

    /**
     * Cuts the block the player is physically pressed against. A diagonal stance can leave the
     * raycast on a corner while the body is blocked; digging the most forward neighbour is what
     * gets a stalled bot moving again.
     */
    /**
     * The body is inside terrain - gravel fell on it, a piston pushed it in, it was placed into a
     * gap. Every route assumes a two-block body, so nothing else can fix this: cut the block that
     * is inside the body, or step out through the first opening. A slab under the feet is not a
     * block inside the body, so the test compares each block's collision shape with the player's
     * own box instead of asking whether the cell is solid.
     */
    private static boolean escapeBlockedBody(MinecraftClient client, ClientPlayerEntity player, long now) {
        if (!player.isInsideWall()) return false;
        BlockPos feet = player.getBlockPos();
        BlockPos eyeCell = BlockPos.ofFloored(player.getEyePos());
        Box body = player.getBoundingBox().contract(0.02);
        for (int dy = 1; dy >= 0; dy--) { // head first: that is the one that suffocates
            BlockPos cell = feet.up(dy);
            BlockState state = client.world.getBlockState(cell);
            var shape = state.getCollisionShape(client.world, cell);
            if (shape.isEmpty()) continue;
            if (!shape.getBoundingBox().offset(cell.getX(), cell.getY(), cell.getZ()).intersects(body)) continue;
            if (cell.equals(eyeCell)) continue; // the ray starts inside it, so it cannot be aimed at
            if (!diggable(client, cell, false) || fluidAround(client, cell)) continue;
            path = null;
            pathDirty = true;
            digPos = null;
            walkForward(client, false);
            jump(client, false);
            aimAtBlock(player, cell);
            rotate(player);
            dig(client, player, cell, now);
            setStatus("Stuck in a block - digging out", 0xFFF8C471);
            return true;
        }
        // Nothing in the body can be cut (or the camera is inside it): walk out of the opening.
        for (Direction dir : HORIZONTAL) {
            BlockPos step = feet.offset(dir);
            if (!passable(client.world, step) || !passable(client.world, step.up())) continue;
            aimYaw = yawFor(dir);
            aimPitch = 0.0F;
            rotate(player);
            walkForward(client, true);
            if (player.horizontalCollision) jumpPulse(client, now);
            setStatus("Stuck in a block - moving out", 0xFFF8C471);
            return true;
        }
        return false;
    }

    private static boolean cutFree(MinecraftClient client, ClientPlayerEntity player, long now) {
        Vec3d look = player.getRotationVec(1.0F);
        BlockPos feet = player.getBlockPos();
        BlockPos best = null;
        double bestDot = -2.0;
        for (Direction dir : HORIZONTAL) {
            double dot = dir.getOffsetX() * look.x + dir.getOffsetZ() * look.z;
            for (int dy = 0; dy <= 1; dy++) {
                BlockPos cell = feet.offset(dir).up(dy);
                if (!diggable(client, cell, false) || fluidAround(client, cell)) continue;
                if (dot > bestDot) {
                    bestDot = dot;
                    best = cell;
                }
            }
        }
        if (best == null) return false;
        Direction dir = cardinalToward(feet, best);
        if (dir != null) faceWalk(player, dir);
        pathDirty = true;
        dig(client, player, best, now);
        setStatus("Cutting free", 0xFFFFD166);
        return true;
    }

    private static void aimAt(ClientPlayerEntity player, BlockPos pos) {
        aimAt(player, pos, 0.0, 0.0, 0.0);
    }

    /**
     * Aims inside the block but biased toward the side the player stands on. Aiming at the exact
     * centre of a corner block is what lets a neighbouring edge steal the raycast, which is how
     * a diagonal block ends up being "mined" without ever breaking.
     */
    private static void aimAtBlock(ClientPlayerEntity player, BlockPos pos) {
        Vec3d eye = player.getEyePos();
        // The aim point wanders across the block instead of being pinned to one spot: a hand does
        // not keep the crosshair on the same pixel for a whole break.
        aimDriftX = MathHelper.clamp(aimDriftX + (RANDOM.nextDouble() - 0.5) * 0.035, -0.13, 0.13);
        aimDriftY = MathHelper.clamp(aimDriftY + (RANDOM.nextDouble() - 0.5) * 0.035, -0.13, 0.13);
        aimDriftZ = MathHelper.clamp(aimDriftZ + (RANDOM.nextDouble() - 0.5) * 0.035, -0.13, 0.13);
        double ox = MathHelper.clamp(eye.x - (pos.getX() + 0.5), -0.5, 0.5) * 0.5 + aimOffX + aimDriftX;
        double oy = MathHelper.clamp(eye.y - (pos.getY() + 0.5), -0.5, 0.5) * 0.5 + aimOffY + aimDriftY;
        double oz = MathHelper.clamp(eye.z - (pos.getZ() + 0.5), -0.5, 0.5) * 0.5 + aimOffZ + aimDriftZ;
        // A little hand tremor on top of the drift: an identical aim vector, tick after tick, is a
        // perfect repeat that no mouse produces.
        double tremor = 0.03;
        aimAt(player, pos,
                MathHelper.clamp(ox + (RANDOM.nextDouble() - 0.5) * tremor, -0.45, 0.45),
                MathHelper.clamp(oy + (RANDOM.nextDouble() - 0.5) * tremor, -0.45, 0.45),
                MathHelper.clamp(oz + (RANDOM.nextDouble() - 0.5) * tremor, -0.45, 0.45));
    }

    private static void aimAt(ClientPlayerEntity player, BlockPos pos, double ox, double oy, double oz) {
        Vec3d eye = player.getEyePos();
        double dx = pos.getX() + 0.5 + ox - eye.x;
        double dy = pos.getY() + 0.5 + oy - eye.y;
        double dz = pos.getZ() + 0.5 + oz - eye.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        aimYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        aimPitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
    }

    private static void aimJitter() {
        aimOffX = (RANDOM.nextDouble() - 0.5) * 0.5;
        aimOffY = (RANDOM.nextDouble() - 0.5) * 0.5;
        aimOffZ = (RANDOM.nextDouble() - 0.5) * 0.5;
    }

    /** Eased, capped and slightly jittered rotation, so the camera does not snap onto the block. */
    private static void rotate(ClientPlayerEntity player) {
        // Speed and easing vary per tick like a real hand. The same cap and the same easing every
        // tick draws a perfectly regular rotation-delta curve, which is trivially machine-like.
        double maxStep = 16.0 + RANDOM.nextDouble() * 12.0;
        double ease = 0.45 + RANDOM.nextDouble() * 0.3;
        float yawDelta = MathHelper.wrapDegrees(aimYaw - player.getYaw());
        float pitchDelta = aimPitch - player.getPitch();
        double yawStep = MathHelper.clamp(yawDelta * ease, -maxStep, maxStep);
        double pitchStep = MathHelper.clamp(pitchDelta * ease, -maxStep, maxStep);
        if (Math.abs(yawStep) < 0.05) yawStep = 0.0;
        if (Math.abs(pitchStep) < 0.05) pitchStep = 0.0;
        if (yawStep == 0.0 && pitchStep == 0.0) {
            // Aimed and mining: a camera that does not move by a hundredth of a degree for tick
            // after tick is the clearest macro signature there is. Keep a hand tremor going, small
            // enough that the crosshair never leaves the block.
            if (digPos == null) return;
            yawStep = (RANDOM.nextDouble() - 0.5) * 1.1;
            pitchStep = (RANDOM.nextDouble() - 0.5) * 0.55;
        }
        double jitter = (RANDOM.nextDouble() - 0.5) * 0.35;
        player.setYaw(player.getYaw() + (float) (yawStep + jitter));
        player.setPitch(MathHelper.clamp(player.getPitch() + (float) pitchStep, -89.0F, 89.0F));
    }

    /**
     * Answers anything that is hurting the player. Lava is escaped right away, drowned air is
     * answered by cutting up, and every other hurt is taken as a hint to step back and pick a
     * different line. Nothing here parks the bot: the escape cuts its own way out.
     */
    private static boolean handleDamage(MinecraftClient client, ClientPlayerEntity player, long now, boolean landed) {
        int hp = (int) Math.ceil(player.getHealth());
        boolean hurt = lastHealth >= 0 && hp < lastHealth;
        lastHealth = hp;

        if (player.isInLava() || inLavaCell(client, player)) {
            detour(client, player, now, player.getBlockPos());
            setStatus("In lava - cutting out", 0xFFF87171);
            return true;
        }
        if (player.isSubmergedInWater() && player.getAir() <= 120) {
            surface(client, player, now);
            return true;
        }
        if (!hurt) return false;
        // A fall, a mob or something else landed: no drops for a while and a new line to cut.
        cautiousUntil = Math.max(cautiousUntil, now + (landed ? 9000L : 3500L));
        retreatDir = (heading == null ? facing(player) : heading).getOpposite();
        retreatUntil = now + 700L + RANDOM.nextInt(700);
        // Whatever hurt us changed the terrain around the route: plan again from where we land.
        path = null;
        pathDirty = true;
        setStatus(landed ? "Fall hurt - safer line" : "Took damage - backing out", 0xFFF8C471);
        return false;
    }

    private static boolean retreating(long now) {
        return now < retreatUntil;
    }

    /** Short step out of whatever just hurt the player; the tunnel it cuts is the way out. */
    private static void backOff(MinecraftClient client, ClientPlayerEntity player, long now) {
        Direction dir = retreatDir != null ? retreatDir : facing(player);
        BlockPos step = player.getBlockPos().offset(dir);
        aimYaw = yawFor(dir);
        aimPitch = 0.0F;
        rotate(player);
        if (!passable(client.world, step)) {
            if (passable(client.world, step.up()) && passable(client.world, step.up(2))
                    && solidGround(client.world, step)) {
                // A single block step: hop it instead of mining it and instead of bumping it.
                walkForward(client, true);
                jumpPulse(client, now);
            } else if (diggable(client, step, false) && !fluidAround(client, step)) {
                walkForward(client, false);
                dig(client, player, step, now);
                setStatus("Backing out - cutting a way", 0xFFF8C471);
                return;
            } else {
                retreatDir = nextHeading(client, player, dir, null);
            }
            setStatus("Backing out of damage", 0xFFF8C471);
            return;
        }
        walkForward(client, true);
        setStatus("Backing out of damage", 0xFFF8C471);
    }

    /** Swims or cuts straight up when the air runs out under water. */
    private static void surface(MinecraftClient client, ClientPlayerEntity player, long now) {
        BlockPos up = player.getBlockPos().up(2);
        if (diggable(client, up, false)) {
            walkForward(client, false);
            aimAt(player, up);
            rotate(player);
            dig(client, player, up, now);
        } else {
            jump(client, true);
        }
        setStatus("Low air - heading up", 0xFF7EC8F8);
    }

    /**
     * Picks the side that gets the player furthest from a hazard while still being a workable
     * direction, then walks or cuts that way. This is what turns lava into a detour, not a stop.
     */
    private static void detour(MinecraftClient client, ClientPlayerEntity player, long now, BlockPos hazard) {
        BlockPos feet = player.getBlockPos();
        double here = feet.getSquaredDistance(hazard);
        Direction best = null;
        double bestScore = -Double.MAX_VALUE;
        for (Direction dir : HORIZONTAL) {
            BlockPos step = feet.offset(dir);
            double score = (step.getSquaredDistance(hazard) - here) * 10.0
                    + routeScore(client, player, dir) * 0.4
                    + RANDOM.nextDouble();
            if (client.world.getBlockState(step).isOf(Blocks.LAVA)) score -= 60.0;
            if (client.world.getBlockState(step.up()).isOf(Blocks.LAVA)) score -= 60.0;
            if (score > bestScore) {
                bestScore = score;
                best = dir;
            }
        }
        if (best == null) return;
        BlockPos step = feet.offset(best);
        aimYaw = yawFor(best);
        aimPitch = 0.0F;
        rotate(player);
        if (!passable(client.world, step)) {
            if (diggable(client, step, false) && !fluidAround(client, step)) {
                walkForward(client, false);
                dig(client, player, step, now);
                setStatus("Lava close - cutting around", 0xFFF8C471);
                return;
            }
            if (player.isInLava() && (client.world.getBlockState(step).isOf(Blocks.LAVA)
                    || client.world.getBlockState(step.up()).isOf(Blocks.LAVA))) {
                // Swimming across one lava cell is the way out; treading in it is not.
                walkForward(client, true);
                jumpPulse(client, now);
                setStatus("In lava - swimming out", 0xFFF87171);
                return;
            }
            heading = nextHeading(client, player, best, null);
            return;
        }
        walkForward(client, true);
        if (player.horizontalCollision && player.isOnGround()) jumpPulse(client, now);
        setStatus("Lava close - stepping round", 0xFFF8C471);
    }

    // ------------------------------------------------------------------ world helpers

    private static boolean playerNear(MinecraftClient client, ClientPlayerEntity self) {
        double range = 32.0;
        for (var other : client.world.getPlayers()) {
            if (other == self || other.isRemoved()) continue;
            if (other.squaredDistanceTo(self) <= range * range) return true;
        }
        return false;
    }

    /** Lava inside the two blocks the player occupies, which has to be answered this very tick. */
    private static boolean inLavaCell(MinecraftClient client, ClientPlayerEntity player) {
        BlockPos feet = player.getBlockPos();
        return client.world.getBlockState(feet).isOf(Blocks.LAVA)
                || client.world.getBlockState(feet.up()).isOf(Blocks.LAVA);
    }

    /** Fluids, bedrock and the tall pile of work that never pays back all make a cell unusable. */
    private static boolean diggable(MinecraftClient client, BlockPos pos, boolean ore) {
        BlockState state = client.world.getBlockState(pos);
        if (state.isAir()) return false;
        if (!state.getFluidState().isEmpty()) return false;
        if (isSkipped(pos)) return false;
        float hardness = state.getHardness(client.world, pos);
        if (hardness < 0.0F || hardness > MAX_HARDNESS) return false;
        if (!ore) {
            String key = state.getBlock().getTranslationKey();
            if (key.contains("chest") || key.contains("barrel") || key.contains("shulker")
                    || key.contains("spawner") || key.contains("furnace") || key.contains("hopper")
                    || key.contains("sign") || key.contains("bed") || key.contains("beacon")
                    || key.contains("jukebox") || key.contains("enchanting") || key.contains("portal")) {
                return false;
            }
        }
        return true;
    }

    /**
     * Water or lava on one of this block's six faces. That set is exactly the blocks that hold a
     * pool back - fluid can only spread into a cell it shares a face with - so every block whose
     * removal would let fluid in is refused, and nothing else is. Checking the whole 3x3x3 cube
     * instead forbade half a cave near any pool, which stalled the pickaxe and the router.
     */
    private static boolean fluidAround(MinecraftClient client, BlockPos pos) {
        for (Direction direction : Direction.values()) {
            BlockState state = client.world.getBlockState(pos.offset(direction));
            if (state.isOf(Blocks.WATER) || state.isOf(Blocks.LAVA)) return true;
        }
        return false;
    }

    /** A shaft down is only safe when nothing flows under it and no cave is waiting below. */
    private static boolean safeToDigDown(MinecraftClient client, BlockPos below) {
        if (!diggable(client, below, false)) return false;
        if (fluidAround(client, below)) return false;
        int open = 0;
        for (int i = 1; i <= 5; i++) {
            BlockPos pos = below.down(i);
            if (!passable(client.world, pos)) break;
            BlockState state = client.world.getBlockState(pos);
            if (!state.getFluidState().isEmpty()) return false;
            open++;
        }
        return open <= fallAllowance();
    }

    /**
     * Deepest drop the miner will take: seven blocks. Falls past three hurt, and the module keeps
     * watching health - getting hurt backs it off and suspends drops for a few seconds - but
     * refusing anything deeper than three left it stranded on ledges it could simply have dropped
     * off. Seven is the limit; anything deeper is still walked around.
     */
    private static int maxFall() {
        return 7;
    }

    /** How many blocks may be dropped right now; zero for a few seconds after anything hurt. */
    private static int fallAllowance() {
        int safe = Math.max(0, maxFall() - 1);
        return System.currentTimeMillis() < cautiousUntil ? 0 : safe;
    }

    /** True when solid dry ground sits at most {@code depth} blocks below, so the drop is harmless. */
    private static boolean groundWithin(MinecraftClient client, BlockPos below, int depth) {
        for (int i = 0; i <= depth; i++) {
            BlockPos at = below.down(i);
            if (solidGround(client.world, at)) return true;
            if (!client.world.getBlockState(at).getFluidState().isEmpty()) return false;
        }
        return false;
    }

    private static float randomLegPitch() {
        return (float) (-10.0 + RANDOM.nextDouble() * 14.0);
    }

    /**
     * A surface that holds the player up, tested exactly the way the planner's
     * {@code CalcContext.canWalkOn} tests it. The executor used to ask for a full cube here, so a
     * planned step onto a slab or a stair was refused on every tick while the search kept offering
     * it again - one of the re-planning loops this module could fall into.
     */
    private static boolean solidGround(BlockView world, BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        if (!state.getFluidState().isEmpty()) return false;
        VoxelShape shape = state.getCollisionShape(world, pos);
        return !shape.isEmpty() && shape.getMax(Direction.Axis.Y) >= 0.5;
    }

    /**
     * A cell the body fits through, tested exactly the way the planner's
     * {@code CalcContext.canWalkThrough} tests it: no fluid and an empty collision shape. Asking
     * whether a block was "solid" let slabs and stairs through as if they were air, so the walker
     * pressed into blocks the search had priced as walls.
     */
    private static boolean passable(BlockView world, BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        if (!state.getFluidState().isEmpty()) return false;
        return state.getCollisionShape(world, pos).isEmpty();
    }

    /** The cardinal direction the player is currently looking along. */
    private static Direction facing(ClientPlayerEntity player) {
        double radians = Math.toRadians(player.getYaw());
        double dx = -Math.sin(radians);
        double dz = Math.cos(radians);
        if (Math.abs(dx) >= Math.abs(dz)) return dx >= 0.0 ? Direction.EAST : Direction.WEST;
        return dz >= 0.0 ? Direction.SOUTH : Direction.NORTH;
    }

    private static Direction cardinalToward(BlockPos from, BlockPos to) {
        int dx = to.getX() - from.getX();
        int dz = to.getZ() - from.getZ();
        if (Math.abs(dx) >= Math.abs(dz)) return dx == 0 ? null : (dx > 0 ? Direction.EAST : Direction.WEST);
        return dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    /**
     * Ranks all four headings by what the next few blocks look like and takes the best one. The
     * ore side gets a bonus, the current side keeps momentum, and a random term stops the pattern
     * from repeating. Ranking instead of "first free side" is exactly what makes the bot mine
     * around lava and water instead of grinding into them or abandoning the tunnel.
     */
    private static Direction nextHeading(MinecraftClient client, ClientPlayerEntity player, Direction current, BlockPos hint) {
        Direction[] ranked = rankedHeadings(client, player, current, hint);
        segmentTarget = MIN_SEGMENT + RANDOM.nextInt(MAX_SEGMENT - MIN_SEGMENT + 1);
        segmentBlocks = 0;
        legPitch = randomLegPitch();
        return ranked.length > 0 ? ranked[0] : current.getOpposite();
    }

    /** Where the bot would go with no preference: toward the ore hint, else where it is looking. */
    private static Direction preferred(MinecraftClient client, ClientPlayerEntity player, BlockPos hint) {
        Direction toward = hint == null ? null : cardinalToward(player.getBlockPos(), hint);
        return toward != null ? toward : facing(player);
    }

    /**
     * All four headings, best first. One that can actually be stepped or cut right now always
     * outranks one blocked by a hole, fluid or bedrock, so an obstacle is met with a different
     * direction on the same tick instead of a turn-in-place loop.
     */
    private static Direction[] rankedHeadings(MinecraftClient client, ClientPlayerEntity player,
                                              Direction current, BlockPos hint) {
        Direction toward = hint == null ? null : cardinalToward(player.getBlockPos(), hint);
        Direction[] all = HORIZONTAL.clone();
        double[] score = new double[all.length];
        boolean[] usable = new boolean[all.length];
        for (int i = 0; i < all.length; i++) {
            Direction dir = all[i];
            usable[i] = headingUsable(client, player, dir);
            double value = routeScore(client, player, dir);
            if (dir == toward) value += 9.0;
            if (dir == current) value += 4.0;
            else if (dir == current.getOpposite()) value -= 1.5;
            score[i] = value + RANDOM.nextDouble() * 1.5;
        }
        for (int i = 0; i < all.length; i++) {
            int pick = i;
            for (int j = i + 1; j < all.length; j++) {
                if (usable[j] != usable[pick] ? usable[j] : score[j] > score[pick]) pick = j;
            }
            if (pick == i) continue;
            Direction d = all[i]; all[i] = all[pick]; all[pick] = d;
            double s = score[i]; score[i] = score[pick]; score[pick] = s;
            boolean u = usable[i]; usable[i] = usable[pick]; usable[pick] = u;
        }
        return all;
    }

    /** True when this heading can produce a cut or a step this tick. */
    private static boolean headingUsable(MinecraftClient client, ClientPlayerEntity player, Direction dir) {
        BlockPos ahead = player.getBlockPos().offset(dir);
        if (fluidAt(client, ahead) || fluidAt(client, ahead.up()) || fluidAt(client, ahead.down())) return false;
        if (!passable(client.world, ahead) || !passable(client.world, ahead.up())) {
            return diggable(client, ahead, false) || diggable(client, ahead.up(), false);
        }
        return solidGround(client.world, ahead.down())
                || groundWithin(client, ahead.down(), fallAllowance())
                || safeToDigDown(client, ahead.down());
    }

    private static boolean fluidAt(MinecraftClient client, BlockPos pos) {
        return !client.world.getBlockState(pos).getFluidState().isEmpty();
    }

    /**
     * Last resort when a tick produced neither a step nor a cut: open a way rather than idle.
     * The stuck watchdog normally catches this, but this guarantees the bot never freezes.
     */
    private static void fallbackAction(MinecraftClient client, ClientPlayerEntity player, long now) {
        if (cutFree(client, player, now)) return;
        BlockPos up = player.getBlockPos().up(2);
        if (diggable(client, up, false) && !fluidAround(client, up)) {
            aimAt(player, up);
            rotate(player);
            dig(client, player, up, now);
            setStatus("Mining out upward", 0xFFFFD166);
            return;
        }
        setStatus("No way out here", 0xFFFFD166);
    }

    /**
     * How promising the next few blocks of a heading look. Fluid, lava, unbreakable blocks and a
     * drop that would hurt cost a lot; already-open cells and soft rock pay a little. This never
     * stops the miner, it only decides which way round an obstacle is cheapest.
     */
    private static double routeScore(MinecraftClient client, ClientPlayerEntity player, Direction dir) {
        boolean fluids = true;
        int look = 4;
        BlockPos base = player.getBlockPos();
        double score = 0.0;
        int open = 0;
        for (int i = 1; i <= look; i++) {
            BlockPos cell = base.offset(dir, i);
            if (fluids && !client.world.getBlockState(cell.down()).getFluidState().isEmpty()) return -120.0 + i;
            if (!solidGround(client.world, cell.down())
                    && !groundWithin(client, cell.down(), fallAllowance())) {
                return -90.0 + i;
            }
            for (int h = 0; h < 2; h++) {
                BlockPos at = cell.up(h);
                BlockState state = client.world.getBlockState(at);
                if (fluids && !state.getFluidState().isEmpty()) return -100.0 + i;
                if (fluids && fluidAround(client, at)) return -70.0 + i; // cannot be cut at all
                if (state.isAir()) {
                    score += 1.0;
                    open++;
                } else if (!diggable(client, at, false)) {
                    score -= 9.0;
                } else {
                    score += 2.4 - Math.min(2.0, state.getHardness(client.world, at) * 0.12);
                }
            }
        }
        return score + open * 0.6;
    }

    private static float yawFor(Direction dir) {
        return switch (dir) {
            case EAST -> -90.0F;
            case SOUTH -> 0.0F;
            case WEST -> 90.0F;
            case NORTH -> 180.0F;
            default -> 0.0F;
        };
    }

    private static String dirName(Direction dir) {
        return switch (dir) {
            case EAST -> "east";
            case WEST -> "west";
            case NORTH -> "north";
            case SOUTH -> "south";
            default -> "down";
        };
    }

    private static double horizontalDistance(BlockPos from, BlockPos to) {
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static String labelOf(BlockState state) {
        DonutBlockEsp.Kind kind = DonutBlockEsp.kindOf(state);
        if (kind != null) return kind.label;
        return state.getBlock().getName().getString();
    }

    // ------------------------------------------------------------------ path overlay

    /**
     * Shows the route the router is following: a line through the centre of every cell, a marker on
     * each cell, the next cell highlighted and the ore it leads to boxed. It draws the same cached
     * list the movement walks, so what is on screen is exactly what the bot will do.
     */
    private static void drawPath(DrawContext ctx, MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null) return;
        boolean hasRoute = path != null && !path.isEmpty();
        if (!hasRoute && target == null) return;

        if (hasRoute) {
            List<Vec3d> points = new ArrayList<>(path.size() + 1);
            points.add(new Vec3d(player.getX(), player.getY() + 1.2, player.getZ()));
            // Only the part still ahead is drawn, so the line always starts at the bot's feet.
            for (int i = Math.min(pathIndex, path.size()); i < path.size(); i++) {
                BlockPos cell = path.get(i);
                points.add(new Vec3d(cell.getX() + 0.5, cell.getY() + 0.5, cell.getZ() + 0.5));
            }
            Render2D.Projected prev = Render2D.project(client, points.get(0));
            for (int i = 1; i < points.size(); i++) {
                Render2D.Projected next = Render2D.project(client, points.get(i));
                if (prev != null && next != null) {
                    float fade = (float) MathHelper.clamp(1.0 - (next.depth() - 3.0) / 26.0, 0.3, 1.0);
                    Render2D.line(ctx, prev.x(), prev.y(), next.x(), next.y(),
                            Render2D.withAlpha(0xFF6FD3FF, (int) (fade * 210.0F)), 2);
                    int dotX = (int) Math.round(next.x());
                    int dotY = (int) Math.round(next.y());
                    ctx.fill(dotX - 1, dotY - 1, dotX + 2, dotY + 2,
                            Render2D.withAlpha(0xFFC7ECFF, (int) (fade * 200.0F)));
                }
                prev = next;
            }
            BlockPos nextCell = routePreview(client, player);
            if (nextCell != null) {
                double[] box = Render2D.projectBox(client, new Box(nextCell).expand(0.04));
                if (box != null) Render2D.outline(ctx, box, 0xFFFFD166, 2);
            }
        }

        if (target != null) {
            double[] box = Render2D.projectBox(client, new Box(target).expand(0.04));
            if (box != null) Render2D.outline(ctx, box, 0xFF7ED9A6, 1);
        }
    }

    // ------------------------------------------------------------------ HUD

    public static void render(DrawContext ctx, MinecraftClient client) {
        if (!on() || client.player == null || client.world == null) return;
        if (Bypass.hideVisuals()) return;
        if (flag("showPath", true)) drawPath(ctx, client);
        if (!flag("showHud", true)) return;

        List<String> text = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        text.add("Auto Ore Miner");
        colors.add(0xFFE5EFF9);
        text.add(status);
        colors.add(statusColor);

        int seen = 0;
        for (DonutBlockEsp.Marker marker : DonutBlockEsp.feed()) {
            if (mines(marker.kind())) seen++;
        }
        text.add(seen == 0 ? "No selected ores seen" : seen + " selected ores seen");
        colors.add(0xFFB3C3D3);
        text.add(path == null || path.isEmpty() ? "No route" : "Route " + path.size() + " blocks");
        colors.add(path == null || path.isEmpty() ? 0xFFB3C3D3 : 0xFF8FD9FF);

        boolean detectorOn = AnticheatTestMod.CONFIG.moduleEnabled(StaffDetector.ID);
        text.add(!detectorOn ? "Staff Detector off" : staffLock ? "Staff locked" : StaffDetector.alertActive() ? "Staff alert" : "Staff clear");
        colors.add(!detectorOn || staffLock || StaffDetector.alertActive() ? 0xFFFF8B8B : 0xFF7ED9A6);

        int width = 0;
        for (String line : text) width = Math.max(width, client.textRenderer.getWidth(line));
        width += 16;
        int height = text.size() * 11 + 10;
        int x = ctx.getScaledWindowWidth() - width - 8;
        int y = 8;
        ctx.fill(x, y, x + width, y + height, 0xC0141C27);
        ctx.fill(x, y, x + width, y + 1, 0xFF3A4150);
        for (int i = 0; i < text.size(); i++) {
            ctx.drawTextWithShadow(client.textRenderer, Text.literal(text.get(i)), x + 8, y + 6 + i * 11, colors.get(i));
        }
    }
}
