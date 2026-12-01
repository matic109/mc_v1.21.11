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
 * An x/z goal, ported from Baritone's {@code baritone.api.pathing.goals.GoalXZ}.
 */
public class GoalXZ implements Goal {

    private static final double SQRT_2 = Math.sqrt(2);

    private final int x;
    private final int z;

    public GoalXZ(int x, int z) {
        this.x = x;
        this.z = z;
    }

    @Override
    public boolean isInGoal(int x, int y, int z) {
        return x == this.x && z == this.z;
    }

    @Override
    public double heuristic(int x, int y, int z) {
        return calculate(x - this.x, z - this.z);
    }

    public static double calculate(double xDiff, double zDiff) {
        // A mix of pythagorean and manhattan: pathing can walk diagonally or forwards.
        // Walking forward 1 and right 2 is not sqrt(5), it is 1 + sqrt(2).
        double x = Math.abs(xDiff);
        double z = Math.abs(zDiff);
        double straight;
        double diagonal;
        if (x < z) {
            straight = z - x;
            diagonal = x;
        } else {
            straight = x - z;
            diagonal = z;
        }
        diagonal *= SQRT_2;
        // Baritone scales this by costHeuristic (3.563, its sprinting price); this miner walks,
        // so the exact walking price is used. Still admissible, and a much tighter estimate than
        // a raw block count, which is what keeps the node budget focused on the real route.
        return (diagonal + straight) * ActionCosts.WALK_ONE_BLOCK_COST;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        GoalXZ goal = (GoalXZ) o;
        return x == goal.x && z == goal.z;
    }

    @Override
    public int hashCode() {
        int hash = 1791873246;
        hash = hash * 222601791 + x;
        hash = hash * -1331679453 + z;
        return hash;
    }

    @Override
    public String toString() {
        return String.format("GoalXZ{x=%d,z=%d}", x, z);
    }

    public int getX() {
        return x;
    }

    public int getZ() {
        return z;
    }
}
