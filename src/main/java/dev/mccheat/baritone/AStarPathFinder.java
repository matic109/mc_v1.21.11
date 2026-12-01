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

import java.util.HashMap;
import java.util.Map;

/**
 * The A* search itself, ported from Baritone's {@code AStarPathFinder} and
 * {@code AbstractNodeCostSearch}.
 *
 * <p>Kept from Baritone: the binary-heap open set with decrease-key, the node map keyed by
 * block position, the seven cost-coefficient fallback candidates, the minimum-improvement
 * threshold, and the partial-path fallback. Left out: favoring, world border and loaded-chunk
 * checks (the world around the player is loaded by definition) and Baritone's settings, because
 * every number here is fixed for this miner.</p>
 */
public final class AStarPathFinder {

    /** Cost coefficients Baritone tracks best-so-far nodes for, so a blocked goal still yields a route. */
    private static final double[] COEFFICIENTS = {1.5, 2, 2.5, 3, 4, 5, 10};

    /** A path shorter than this that does not reach the goal is not worth following. */
    private static final double MIN_DIST_PATH = 5;

    /** Ignore cost improvements smaller than this; floating point noise is not worth a heap update. */
    private static final double MIN_IMPROVEMENT = 0.01;

    private final CalcContext context;
    private final Map<Long, PathNode> map = new HashMap<>();

    public AStarPathFinder(CalcContext context) {
        this.context = context;
    }

    /**
     * Plans from {@code start} to {@code goal}.
     *
     * @param maxNodes  hard expansion cap, so one hard plan can never become a long frame
     * @param timeoutMs wall-clock cap for the same reason
     * @return the best route found, or null when nothing worth following came out of the search
     */
    public Path calculate(BlockPos start, Goal goal, int maxNodes, long timeoutMs) {
        long startTime = System.currentTimeMillis();
        PathNode startNode = nodeAt(start.getX(), start.getY(), start.getZ(), goal);
        startNode.cost = 0;
        startNode.combinedCost = startNode.estimatedCostToGoal;

        BinaryHeapOpenSet openSet = new BinaryHeapOpenSet();
        openSet.insert(startNode);

        double[] bestHeuristicSoFar = new double[COEFFICIENTS.length];
        PathNode[] bestSoFar = new PathNode[COEFFICIENTS.length];
        for (int i = 0; i < bestHeuristicSoFar.length; i++) {
            bestHeuristicSoFar[i] = startNode.estimatedCostToGoal;
            bestSoFar[i] = startNode;
        }

        Moves[] allMoves = Moves.values();
        MutableMoveResult result = new MutableMoveResult();
        int numNodes = 0;

        while (!openSet.isEmpty() && numNodes < maxNodes) {
            // Checking the clock every 64 nodes keeps System.currentTimeMillis out of the hot loop.
            if ((numNodes & 63) == 0 && System.currentTimeMillis() - startTime > timeoutMs) {
                break;
            }
            PathNode current = openSet.removeLowest();
            numNodes++;
            if (goal.isInGoal(current.x, current.y, current.z)) {
                return new Path(startNode, current, goal);
            }
            for (Moves move : allMoves) {
                move.apply(context, current.x, current.y, current.z, result);
                double actionCost = result.cost;
                if (actionCost >= ActionCosts.COST_INF || actionCost <= 0 || Double.isNaN(actionCost)) {
                    continue;
                }
                if (result.y <= context.minY() || result.y >= context.maxY()) {
                    continue;
                }
                PathNode neighbor = nodeAt(result.x, result.y, result.z, goal);
                double tentativeCost = current.cost + actionCost;
                if (neighbor.cost - tentativeCost > MIN_IMPROVEMENT) {
                    neighbor.previous = current;
                    neighbor.cost = tentativeCost;
                    neighbor.combinedCost = tentativeCost + neighbor.estimatedCostToGoal;
                    if (neighbor.isOpen()) {
                        openSet.update(neighbor);
                    } else {
                        openSet.insert(neighbor);
                    }
                    for (int i = 0; i < COEFFICIENTS.length; i++) {
                        double heuristic = neighbor.estimatedCostToGoal + neighbor.cost / COEFFICIENTS[i];
                        if (bestHeuristicSoFar[i] - heuristic > MIN_IMPROVEMENT) {
                            bestHeuristicSoFar[i] = heuristic;
                            bestSoFar[i] = neighbor;
                        }
                    }
                }
            }
        }

        // No complete route: hand back the furthest good partial one, like Baritone does.
        PathNode best = null;
        double bestDistSq = 0;
        for (PathNode candidate : bestSoFar) {
            if (candidate == null) continue;
            double dx = candidate.x - startNode.x;
            double dy = candidate.y - startNode.y;
            double dz = candidate.z - startNode.z;
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq > bestDistSq) {
                bestDistSq = distSq;
                best = candidate;
            }
        }
        if (best == null || bestDistSq <= MIN_DIST_PATH * MIN_DIST_PATH) return null;
        return new Path(startNode, best, goal);
    }

    private PathNode nodeAt(int x, int y, int z, Goal goal) {
        long key = longHash(x, y, z);
        PathNode node = map.get(key);
        if (node == null) {
            node = new PathNode(x, y, z, goal);
            map.put(key, node);
        }
        return node;
    }

    /** Baritone's BetterBlockPos.longHash: x, z and y packed into one long, no allocation. */
    private static long longHash(int x, int y, int z) {
        return ((long) x & 0x3FFFFFFL) << 38
                | ((long) z & 0x3FFFFFFL) << 12
                | ((long) y & 0xFFFL);
    }
}
