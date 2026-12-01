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

import net.minecraft.util.math.BlockPos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

/**
 * The route a search produced, as the sequence of cells to step through. The node chain is the
 * same one Baritone's {@code Path} walks with {@code PathNode.previous}.
 */
public final class Path {

    private final List<BlockPos> positions;
    private final Goal goal;

    public Path(PathNode start, PathNode dest, Goal goal) {
        Deque<BlockPos> cells = new ArrayDeque<>();
        PathNode node = dest;
        while (node != null && node != start) {
            cells.addFirst(new BlockPos(node.x, node.y, node.z));
            node = node.previous;
        }
        List<BlockPos> list = new ArrayList<>(cells.size());
        list.addAll(cells);
        this.positions = Collections.unmodifiableList(list);
        this.goal = goal;
    }

    /** Every cell after the start, in walking order. */
    public List<BlockPos> positions() {
        return positions;
    }

    public BlockPos getDest() {
        return positions.isEmpty() ? null : positions.get(positions.size() - 1);
    }

    public int length() {
        return positions.size();
    }

    public Goal goal() {
        return goal;
    }
}
