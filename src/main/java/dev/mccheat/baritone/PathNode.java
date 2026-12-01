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

/**
 * A node in the path, containing the cost and steps to get to it. Ported from Baritone's
 * {@code baritone.pathing.calc.PathNode}.
 */
public final class PathNode {

    public final int x;
    public final int y;
    public final int z;

    /** Cached, should always be equal to goal.heuristic(pos) */
    public final double estimatedCostToGoal;

    /** Total cost of getting from start to here. Mutable, changed by the path finder. */
    public double cost;

    /** Should always be estimatedCostToGoal + cost. Mutable, changed by the path finder. */
    public double combinedCost;

    /** In the graph search, the previous node that contributed to the cost. */
    public PathNode previous;

    /** Where this node is in the heap array. Needed for decrease-key operations. */
    public int heapPosition;

    public PathNode(int x, int y, int z, Goal goal) {
        this.previous = null;
        this.cost = ActionCosts.COST_INF;
        this.estimatedCostToGoal = goal.heuristic(x, y, z);
        if (Double.isNaN(estimatedCostToGoal)) {
            throw new IllegalStateException("Goal " + goal + " calculated NaN heuristic at "
                    + x + " " + y + " " + z);
        }
        this.heapPosition = -1;
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public boolean isOpen() {
        return heapPosition != -1;
    }

    @Override
    public int hashCode() {
        return (x * 31 + z) * 31 + y;
    }

    @Override
    public boolean equals(Object obj) {
        final PathNode other = (PathNode) obj;
        return x == other.x && y == other.y && z == other.z;
    }
}
