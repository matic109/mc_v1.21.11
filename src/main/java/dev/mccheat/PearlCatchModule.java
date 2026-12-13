package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;

/**
 * Pearl Catch: aims an ender pearl and a following wind charge along the same line.
 * Projectile collision and teleport behavior are controlled by the server. The module toggle
 * triggers one sequence and switches itself back off after the interactions.
 */
public final class PearlCatchModule {
    private static final String ID = "pearlCatch";

    private enum Stage { AIM, THROW_PEARL, WAIT_CHARGE, RESTORE }

    /** These are client interaction outcomes; projectile creation remains server-authoritative. */
    public enum Outcome { IDLE, RUNNING, THROWS_ACCEPTED, UNAVAILABLE, CANCELLED, PEARL_FAILED, CHARGE_FAILED }

    private static Stage stage;
    private static Outcome outcome = Outcome.IDLE;
    private static ClientPlayerEntity owner;
    private static ClientWorld world;
    private static ClientPlayerEntity actionOwner;
    private static ClientWorld actionWorld;
    private static int actionAge;
    private static int wait;
    private static int chargeDelay;
    private static int originalSlot = -1;
    private static float yaw;
    private static float pitch;
    private static float originalYaw;
    private static float originalPitch;
    private static boolean blockUseUntilRelease;
    private static ClientPlayerEntity tickOwner;
    private static ClientWorld tickWorld;
    private static int tickAge;

    private PearlCatchModule() { }

    public static Outcome lastOutcome() { return outcome; }

    /** Include the cleanup tick, so restoring the hand cannot overlap another automated action. */
    public static boolean ownsActions(MinecraftClient client) {
        if (client.player == null || client.world == null) return false;
        return AnticheatTestMod.CONFIG.moduleEnabled(ID)
                || (owner == client.player && world == client.world && stage != null)
                || (actionOwner == client.player && actionWorld == client.world
                    && client.player.age >= actionAge && client.player.age - actionAge <= 1);
    }

    /** Vanilla must not throw a second item alongside this sequence or its held trigger. */
    public static boolean consumesUse(MinecraftClient client) {
        if (client.player == null || client.world == null) return false;
        return ownsActions(client)
                || (blockUseUntilRelease && client.options.useKey.isPressed());
    }

    public static void tick(MinecraftClient client) {
        boolean enabled = AnticheatTestMod.CONFIG.moduleEnabled(ID);
        if (client.player == null || client.world == null || !client.options.useKey.isPressed()) {
            blockUseUntilRelease = false;
        } else if (enabled || stage != null) {
            // Completion restores the original hand, which can still hold a throwable. Keep the
            // same press consumed after disabling, until vanilla observes a release.
            blockUseUntilRelease = true;
        }
        if (client.player == null || client.world == null) {
            tickOwner = null;
            tickWorld = null;
        } else if (tickOwner == client.player && tickWorld == client.world && tickAge == client.player.age) {
            // A repeated callback must not advance a delay, restore the hand after a use,
            // or release shared ownership before vanilla closes the current tick.
            if (stage != null && outcome == Outcome.RUNNING && !enabled) {
                outcome = Outcome.CANCELLED;
                stage = Stage.RESTORE;
            }
            return;
        }
        if (enabled || stage != null) {
            tickOwner = client.player;
            tickWorld = client.world;
            tickAge = tickOwner == null ? 0 : tickOwner.age;
        }
        actionOwner = enabled || stage != null ? client.player : null;
        actionWorld = actionOwner == null ? null : client.world;
        actionAge = actionOwner == null ? 0 : actionOwner.age;
        if (!enabled) {
            if (outcome == Outcome.RUNNING) outcome = Outcome.CANCELLED;
            if (stage != null) finish(client);
            return;
        }
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null) {
            outcome = Outcome.CANCELLED;
            finish(client);
            return;
        }
        if (stage != null && (owner != player || world != client.world)) {
            // A reconnect, respawn or dimension change must never inherit another player's state.
            outcome = Outcome.CANCELLED;
            finish(client);
            blockUseUntilRelease = false;
            return;
        }
        if (client.currentScreen != null || !player.isAlive() || player.isSpectator() || player.isUsingItem()) {
            if (outcome == Outcome.RUNNING || stage == null) outcome = Outcome.CANCELLED;
            finish(client);
            return;
        }
        if (client.isPaused()) return;
        if (stage == null) {
            outcome = Outcome.UNAVAILABLE;
            if (!begin(client, player)) finish(client);
            return;
        }
        if (stage == Stage.RESTORE) {
            finish(client);
            return;
        }

        // Keep both item interactions and the ordinary movement look on the saved throw angle.
        player.setYaw(yaw);
        player.setPitch(pitch);

        switch (stage) {
            case AIM -> stage = Stage.THROW_PEARL;
            case THROW_PEARL -> {
                if (!throwItem(client, player, Items.ENDER_PEARL)) {
                    complete(Outcome.PEARL_FAILED);
                    return;
                }
                // Vanilla synchronizes the held slot before item use, then ends the tick.
                // A second hotbar throw here would send USE -> SLOT -> USE in one tick.
                wait = chargeDelay;
                stage = Stage.WAIT_CHARGE;
            }
            case WAIT_CHARGE -> {
                if (--wait > 0) return;
                complete(throwItem(client, player, Items.WIND_CHARGE)
                        ? Outcome.THROWS_ACCEPTED : Outcome.CHARGE_FAILED);
            }
            case RESTORE -> finish(client);
        }
    }

    private static boolean begin(MinecraftClient client, ClientPlayerEntity player) {
        if (!canThrow(player, Items.ENDER_PEARL) || !canThrow(player, Items.WIND_CHARGE)) return false;
        if (!Float.isFinite(player.getYaw()) || !Float.isFinite(player.getPitch())) return false;

        owner = player;
        world = client.world;
        originalSlot = player.getInventory().getSelectedSlot();
        originalYaw = player.getYaw();
        originalPitch = player.getPitch();
        // Retain old profiles containing zero, but schedule their charge on the next tick.
        // Freeze the delay per activation so changing settings cannot restart the sequence.
        chargeDelay = Math.max(1, (int) Math.round(setting("chargeDelay", 1.0, 0.0, 6.0)));
        yaw = originalYaw;
        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "straightUp", false)) {
            pitch = -90.0F;
        } else {
            double minPitch = setting("minPitch", 45.0, 0.0, 90.0);
            pitch = MathHelper.clamp(Math.min(originalPitch, -(float) minPitch), -90.0F, 90.0F);
        }
        stage = Stage.AIM;
        outcome = Outcome.RUNNING;
        return true;
    }

    private static boolean throwItem(MinecraftClient client, ClientPlayerEntity player, Item item) {
        // Recheck the actual stack: it may have moved or acquired a cooldown since the pearl.
        if (!canThrow(player, item)) return false;
        Hand hand;
        if (player.getOffHandStack().isOf(item)) {
            hand = Hand.OFF_HAND;
        } else {
            int slot = hotbarSlot(player, item);
            if (slot == -1) return false;
            player.getInventory().setSelectedSlot(slot);
            hand = Hand.MAIN_HAND;
        }
        ActionResult result = client.interactionManager.interactItem(player, hand);
        if (result instanceof ActionResult.Success success
                && success.swingSource() == ActionResult.SwingSource.CLIENT) {
            player.swingHand(hand);
        }
        return result.isAccepted();
    }

    private static boolean canThrow(ClientPlayerEntity player, Item item) {
        ItemStack stack = player.getOffHandStack();
        if (!stack.isOf(item)) {
            int slot = hotbarSlot(player, item);
            if (slot == -1) return false;
            stack = player.getInventory().getStack(slot);
        }
        return !stack.isEmpty() && !player.getItemCooldownManager().isCoolingDown(stack);
    }

    private static int hotbarSlot(ClientPlayerEntity player, Item item) {
        int selected = player.getInventory().getSelectedSlot();
        if (player.getInventory().getStack(selected).isOf(item)) return selected;
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (stack.isOf(item)) return i;
        }
        return -1;
    }

    private static void finish(MinecraftClient client) {
        if (owner != null && client.player == owner && client.world == world) {
            if (originalSlot >= 0 && originalSlot < 9) client.player.getInventory().setSelectedSlot(originalSlot);
            // Put the view back where it was before the throw aimed up.
            client.player.setYaw(originalYaw);
            client.player.setPitch(originalPitch);
        }
        originalSlot = -1;
        owner = null;
        world = null;
        wait = 0;
        chargeDelay = 0;
        stage = null;
        disable();
    }

    private static void complete(Outcome result) {
        // Keep the last throw's hand and angle through this tick's vanilla movement/slot sync.
        // Restoring inside interactItem's tick sends a different look alongside the use packet.
        stage = Stage.RESTORE;
        outcome = result;
        disable();
    }

    private static void disable() {
        if (AnticheatTestMod.CONFIG.moduleEnabled(ID)) {
            AnticheatTestMod.CONFIG.setModuleEnabled(ID, false);
            // One-shot activation is transient. Profile snapshots always store it disabled;
            // no filesystem work belongs between an item use and vanilla's tick boundary.
        }
    }

    private static double setting(String key, double fallback, double min, double max) {
        double value = AnticheatTestMod.CONFIG.getModuleSetting(ID, key, fallback);
        return Double.isFinite(value) ? MathHelper.clamp(value, min, max) : fallback;
    }
}
