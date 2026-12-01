package dev.mccheat.baritone;

/**
 * The result slot a movement writes its destination and cost into. Ported from Baritone's
 * {@code baritone.utils.pathing.MutableMoveResult}.
 */
public final class MutableMoveResult {

    public int x;
    public int y;
    public int z;
    public double cost;

    public MutableMoveResult() {
        this.cost = ActionCosts.COST_INF;
    }

    public void reset() {
        this.cost = ActionCosts.COST_INF;
    }
}
