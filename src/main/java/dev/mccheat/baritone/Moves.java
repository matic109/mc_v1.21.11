/*
 * This file is part of Baritone.
 *
 * Baritone is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Baritone is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>.
 */
package dev.mccheat.baritone;

import net.minecraft.block.BlockState;

/**
 * The movement set the search expands, ported from Baritone's {@code Moves} and the cost
 * functions of {@code MovementTraverse}, {@code MovementAscend}, {@code MovementDescend} and
 * {@code MovementDownward}.
 *
 * <p>Baritone also has parkour and pillar moves; this miner walks with a pickaxe instead of
 * placing blocks, so only the moves its executor can perform are here: flat walk, step up,
 * step/fall down and the four flat diagonals (plus their one-block step up and drop variants).</p>
 *
 * <p>Every move also refuses a destination the walker has already blacklisted
 * ({@link CalcContext#isBlocked}). Without that the search kept choosing a cell the executor would
 * not enter, the walker refused it, and the next search produced exactly the same step: a
 * re-planning loop that never moved the bot.</p>
 */
public enum Moves {

    TRAVERSE_NORTH(0, 0, -1),
    TRAVERSE_SOUTH(0, 0, 1),
    TRAVERSE_EAST(1, 0, 0),
    TRAVERSE_WEST(-1, 0, 0),
    ASCEND_NORTH(0, 1, -1),
    ASCEND_SOUTH(0, 1, 1),
    ASCEND_EAST(1, 1, 0),
    ASCEND_WEST(-1, 1, 0),
    DESCEND_NORTH(0, -1, -1),
    DESCEND_SOUTH(0, -1, 1),
    DESCEND_EAST(1, -1, 0),
    DESCEND_WEST(-1, -1, 0),
    DIAGONAL_NORTHEAST(1, 0, -1),
    DIAGONAL_NORTHWEST(-1, 0, -1),
    DIAGONAL_SOUTHEAST(1, 0, 1),
    DIAGONAL_SOUTHWEST(-1, 0, 1);

    private static final double SQRT_2 = Math.sqrt(2);

    public final int xOffset;
    public final int yOffset;
    public final int zOffset;

    Moves(int x, int y, int z) {
        this.xOffset = x;
        this.yOffset = y;
        this.zOffset = z;
    }

    /** Writes the destination cell and its cost into {@code res}, or leaves COST_INF there. */
    public void apply(CalcContext context, int x, int y, int z, MutableMoveResult res) {
        res.reset();
        switch (this) {
            case TRAVERSE_NORTH -> traverse(context, x, y, z, x, z - 1, res);
            case TRAVERSE_SOUTH -> traverse(context, x, y, z, x, z + 1, res);
            case TRAVERSE_EAST -> traverse(context, x, y, z, x + 1, z, res);
            case TRAVERSE_WEST -> traverse(context, x, y, z, x - 1, z, res);
            case ASCEND_NORTH -> ascend(context, x, y, z, x, z - 1, res);
            case ASCEND_SOUTH -> ascend(context, x, y, z, x, z + 1, res);
            case ASCEND_EAST -> ascend(context, x, y, z, x + 1, z, res);
            case ASCEND_WEST -> ascend(context, x, y, z, x - 1, z, res);
            case DESCEND_NORTH -> descend(context, x, y, z, x, z - 1, res);
            case DESCEND_SOUTH -> descend(context, x, y, z, x, z + 1, res);
            case DESCEND_EAST -> descend(context, x, y, z, x + 1, z, res);
            case DESCEND_WEST -> descend(context, x, y, z, x - 1, z, res);
            case DIAGONAL_NORTHEAST -> diagonal(context, x, y, z, x + 1, z - 1, res);
            case DIAGONAL_NORTHWEST -> diagonal(context, x, y, z, x - 1, z - 1, res);
            case DIAGONAL_SOUTHEAST -> diagonal(context, x, y, z, x + 1, z + 1, res);
            case DIAGONAL_SOUTHWEST -> diagonal(context, x, y, z, x - 1, z + 1, res);
        }
    }

    /** MovementTraverse: walk to the same level, clearing feet and head. No bridging. */
    private static void traverse(CalcContext context, int x, int y, int z,
                                 int destX, int destZ, MutableMoveResult res) {
        double breakHead = context.breakCost(destX, y + 1, destZ);
        if (breakHead >= ActionCosts.COST_INF) return;
        double breakFeet = context.breakCost(destX, y, destZ);
        if (breakFeet >= ActionCosts.COST_INF) return;
        if (!context.canWalkOn(destX, y - 1, destZ)) return; // no block placing: floor must exist
        if (context.isBlocked(destX, y, destZ) || context.isBlocked(destX, y + 1, destZ)) return;
        res.x = destX;
        res.y = y;
        res.z = destZ;
        res.cost = ActionCosts.WALK_ONE_BLOCK_COST + breakFeet + breakHead;
    }

    /** MovementAscend: jump onto the block at destY, clearing the way above it. */
    private static void ascend(CalcContext context, int x, int y, int z,
                               int destX, int destZ, MutableMoveResult res) {
        if (!context.canWalkOn(destX, y, destZ)) return; // the step we jump onto must be solid
        double breakFeet = context.breakCost(destX, y + 1, destZ);
        if (breakFeet >= ActionCosts.COST_INF) return;
        double breakHead = context.breakCost(destX, y + 2, destZ);
        if (breakHead >= ActionCosts.COST_INF) return;
        double breakSrcHead = context.breakCost(x, y + 2, z);
        if (breakSrcHead >= ActionCosts.COST_INF) return;
        if (context.isBlocked(destX, y + 1, destZ) || context.isBlocked(destX, y + 2, destZ)) return;
        res.x = destX;
        res.y = y + 1;
        res.z = destZ;
        res.cost = Math.max(ActionCosts.JUMP_ONE_BLOCK_COST, ActionCosts.WALK_ONE_BLOCK_COST)
                + breakFeet + breakHead + breakSrcHead;
    }

    /**
     * MovementDiagonal, reduced to what this executor can perform: a flat diagonal, a diagonal
     * step up or a one-block diagonal drop. Both blocks the body cuts across must already be
     * passable: diagonals never dig, because a diagonal shortcut is not worth two extra blocks.
     */
    private static void diagonal(CalcContext context, int x, int y, int z,
                                 int destX, int destZ, MutableMoveResult res) {
        if (!context.canWalkThrough(destX, y + 1, destZ)) return;
        BlockState destInto = context.get(destX, y, destZ);
        int destY = y;
        double extra = 0;
        if (!context.canWalkThrough(destX, y, destZ, destInto)) {
            // a diagonal step up onto the block
            if (!context.canWalkOn(destX, y, destZ, destInto)) return;
            if (!context.canWalkThrough(x, y + 2, z)) return;
            if (!context.canWalkThrough(destX, y + 2, destZ)) return;
            destY = y + 1;
            extra = ActionCosts.JUMP_ONE_BLOCK_COST;
        } else if (!context.canWalkOn(destX, y - 1, destZ)) {
            // a one block diagonal drop
            if (!context.canWalkOn(destX, y - 2, destZ)) return;
            if (!context.canWalkThrough(destX, y - 1, destZ)) return;
            destY = y - 1;
            extra = Math.max(ActionCosts.FALL_N_BLOCKS_COST[1], ActionCosts.CENTER_AFTER_FALL_COST);
        }
        if (context.isBlocked(destX, destY, destZ) || context.isBlocked(destX, destY + 1, destZ)) return;
        double sideA = context.breakCost(x, y, destZ) + context.breakCost(x, y + 1, destZ);
        if (sideA >= ActionCosts.COST_INF) return;
        double sideB = context.breakCost(destX, y, z) + context.breakCost(destX, y + 1, z);
        if (sideB >= ActionCosts.COST_INF) return;
        // A corner is never cut. Digging both cells beside a step costs two extra blocks and leaves
        // a jagged tunnel for a shortcut worth a third of a block of walking, so a blocked corner
        // simply makes the search take cardinal steps instead.
        if (sideA > 0 || sideB > 0) return;
        res.x = destX;
        res.y = destY;
        res.z = destZ;
        res.cost = ActionCosts.WALK_ONE_BLOCK_COST * SQRT_2 + extra;
    }

    /** MovementDescend + MovementFall: step or drop down onto the first safe floor. */
    private static void descend(CalcContext context, int x, int y, int z,
                                int destX, int destZ, MutableMoveResult res) {
        int feetY = y - 1;
        if (feetY < context.minY()) return;
        double breakFeet = context.breakCost(destX, feetY, destZ);
        if (breakFeet >= ActionCosts.COST_INF) return;
        double breakHead = context.breakCost(destX, y, destZ);
        if (breakHead >= ActionCosts.COST_INF) return;
        // The body walks into the destination column sideways, so its head passes through the cell
        // above the step-off cell as well. That cut is priced here because the walker will make it
        // (on the way in, or when it presses against it).
        double breakAbove = context.breakCost(destX, y + 1, destZ);
        if (breakAbove >= ActionCosts.COST_INF) return;
        int fall = 1;
        while (true) {
            if (context.canWalkOn(destX, feetY - 1, destZ)) break;
            if (!context.canWalkThrough(destX, feetY - 1, destZ)) return; // cannot fall through it
            if (fall >= context.maxFall()) return; // deeper than a safe drop
            feetY--;
            fall++;
            if (feetY - 1 < context.minY()) return;
            double extra = context.breakCost(destX, feetY, destZ);
            if (extra >= ActionCosts.COST_INF) return;
            breakFeet += extra;
        }
        if (feetY < y - 1 && !context.canWalkThrough(destX, y - 1, destZ)) {
            // The body steps sideways into the cell in front of the feet before it drops. A column
            // that is open below but blocked right at the feet is a step, not a fall; Baritone's
            // MovementFall refuses it, and planning it made this walker re-plan the same
            // impossible drop on every attempt.
            return;
        }
        if (context.isBlocked(destX, feetY, destZ) || context.isBlocked(destX, feetY + 1, destZ)) return;
        res.x = destX;
        res.y = feetY;
        res.z = destZ;
        res.cost = ActionCosts.WALK_OFF_BLOCK_COST
                + ActionCosts.FALL_N_BLOCKS_COST[Math.min(fall, ActionCosts.FALL_N_BLOCKS_COST.length - 1)]
                + breakFeet + breakHead + breakAbove;
    }
}
