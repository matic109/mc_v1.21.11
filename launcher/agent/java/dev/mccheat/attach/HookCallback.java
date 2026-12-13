package dev.mccheat.attach;

/** Kept outside Mixin's packages so an installed loader cannot replace it. */
public class HookCallback {
    private boolean cancelled;
    public final void cancel() { cancelled = true; }
    public final boolean isCancelled() { return cancelled; }
}
