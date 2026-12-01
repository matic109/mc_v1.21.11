/*
 * Based on Baritone's MovementHelper / CalculationContext (LGPL-3.0).
 *
 * The terrain rules are the ones Baritone plans with, trimmed to what a single-player ore
 * walk needs: no block placing, no swimming, no ladders, no parkour. Every rule that matters
 * for not dying is kept: no fluid cells, no cutting a block within one block of water or lava,
 * and no drop deeper than the safe fall length. Cutting is priced above walking on purpose, so
 * the search follows an open corridor instead of boring a parallel tunnel through stone.
 */
package dev.mccheat.baritone;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.BlockView;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Read-only world access with the movement rules the search uses. A fresh instance is made per
 * plan, so it caches the best hotbar tool speed per block and nothing goes stale.
 */
public final class CalcContext {

    public static final int MIN_Y = -64;
    public static final int MAX_Y = 319;

    private final BlockView world;
    private final ClientPlayerEntity player;
    private final int maxFall;
    private final int minY;
    private final Predicate<BlockPos> noBreak;
    private final Predicate<BlockPos> blocked;

    /** Extra price in ticks for every block that has to be cut, so detours through air win. */
    public static final double BREAK_PENALTY = 20.0;

    private final Map<Block, Double> speedCache = new HashMap<>();

    /**
     * @param minY    lowest cell a route may use; the search never plans below it, so a caller can
     *                keep the walker above a floor (the miner's Y -52) without touching the world
     *                bound below
     * @param noBreak cells the executor refuses to cut; a move through one is impossible
     * @param blocked cells the executor has already refused to enter; no move may end or pass
     *                through one, so the search routes around it instead of planning the same
     *                refused step on every re-plan
     */
    public CalcContext(BlockView world, ClientPlayerEntity player, int maxFall, int minY,
                       Predicate<BlockPos> noBreak, Predicate<BlockPos> blocked) {
        this.world = world;
        this.player = player;
        this.maxFall = Math.max(1, maxFall);
        this.minY = Math.max(MIN_Y, minY);
        this.noBreak = noBreak;
        this.blocked = blocked;
    }

    public int minY() {
        return minY;
    }

    public int maxY() {
        return MAX_Y;
    }

    /** Deepest drop this plan may take, in blocks. */
    public int maxFall() {
        return maxFall;
    }

    public BlockState get(int x, int y, int z) {
        return world.getBlockState(new BlockPos(x, y, z));
    }

    /**
     * A cell the walker has already given up on. Breaking it is still allowed - the blacklist is
     * about standing there - but no move may end in it, or the search hands back the same refused
     * step on the next tick and the miner re-plans without ever moving.
     */
    public boolean isBlocked(int x, int y, int z) {
        return blocked.test(new BlockPos(x, y, z));
    }

    /** Air, plants, torches and the like: a cell a player's body fits through. */
    public boolean canWalkThrough(int x, int y, int z) {
        return canWalkThrough(x, y, z, get(x, y, z));
    }

    public boolean canWalkThrough(int x, int y, int z, BlockState state) {
        if (!state.getFluidState().isEmpty()) return false; // this miner never swims
        if (isHurtful(state)) return false;
        return state.getCollisionShape(world, new BlockPos(x, y, z)).isEmpty();
    }

    /** A surface that holds the player up. Slabs and stairs count; carpets and snow layers do not. */
    public boolean canWalkOn(int x, int y, int z) {
        return canWalkOn(x, y, z, get(x, y, z));
    }

    public boolean canWalkOn(int x, int y, int z, BlockState state) {
        if (!state.getFluidState().isEmpty()) return false;
        if (isHurtful(state)) return false;
        VoxelShape shape = state.getCollisionShape(world, new BlockPos(x, y, z));
        return !shape.isEmpty() && shape.getMax(Direction.Axis.Y) >= 0.5;
    }

    private static boolean isHurtful(BlockState state) {
        return state.isOf(Blocks.FIRE) || state.isOf(Blocks.SOUL_FIRE)
                || state.isOf(Blocks.POWDER_SNOW) || state.isOf(Blocks.COBWEB)
                || state.isOf(Blocks.SWEET_BERRY_BUSH) || state.isOf(Blocks.CACTUS)
                || state.isOf(Blocks.MAGMA_BLOCK);
    }

    public boolean isLava(int x, int y, int z) {
        return get(x, y, z).isOf(Blocks.LAVA);
    }

    /**
     * Cost in ticks of clearing a cell so the body fits, or COST_INF when it must not be
     * touched. Empty cells are free, which is what MovementHelper.getMiningDurationTicks does.
     */
    public double breakCost(int x, int y, int z) {
        return breakCost(x, y, z, get(x, y, z));
    }

    public double breakCost(int x, int y, int z, BlockState state) {
        if (canWalkThrough(x, y, z, state)) return 0;
        if (!state.getFluidState().isEmpty()) return ActionCosts.COST_INF;
        BlockPos pos = new BlockPos(x, y, z);
        if (noBreak.test(pos)) return ActionCosts.COST_INF;
        float hardness = state.getHardness(world, pos);
        if (hardness < 0.0F) return ActionCosts.COST_INF; // bedrock and friends
        if (fluidNear(pos)) return ActionCosts.COST_INF;
        if (hardness == 0.0F) return 0.5; // tall grass, torches and the like come off instantly
        double ticks = hardness * 20.0 / bestSpeed(state);
        return Math.max(0.5, ticks) + BREAK_PENALTY;
    }

    /**
     * True when water or lava sits on one of this block's six faces. That is exactly the set of
     * blocks whose removal lets fluid into the tunnel - lava kills, water floods the shaft - so it
     * is never mined. Everything else stays mineable: forbidding the whole 3x3x3 cube around a
     * pool made most of a cave unplannable and left the miner standing still.
     */
    private boolean fluidNear(BlockPos pos) {
        for (Direction direction : Direction.values()) {
            BlockState state = world.getBlockState(pos.offset(direction));
            if (state.isOf(Blocks.WATER) || state.isOf(Blocks.LAVA)) return true;
        }
        return false;
    }

    /** Fastest hotbar tool against this state, cached per block: what an AutoTool user has. */
    private double bestSpeed(BlockState state) {
        Block block = state.getBlock();
        Double cached = speedCache.get(block);
        if (cached != null) return cached;
        double best = 1.0;
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = player.getInventory().getStack(slot);
            if (stack.isEmpty()) continue;
            best = Math.max(best, stack.getMiningSpeedMultiplier(state));
        }
        speedCache.put(block, best);
        return best;
    }
}
