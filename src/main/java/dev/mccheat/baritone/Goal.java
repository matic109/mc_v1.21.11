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
 * A pathing goal, ported from Baritone's {@code baritone.api.pathing.goals.Goal}.
 */
public interface Goal {

    /** Whether the given position already satisfies this goal. */
    boolean isInGoal(int x, int y, int z);

    /**
     * Estimated cost from this position to the goal. Must never overestimate the real cost or
     * A* stops being optimal.
     */
    double heuristic(int x, int y, int z);
}
