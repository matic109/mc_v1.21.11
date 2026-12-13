package dev.mccheat.live;

import org.bukkit.entity.Player;
import java.util.function.BiConsumer;

/** Built by Olivia — https://discord.gg/TuYdwURgMH
 * Loaded only when the official NCP plugin is present. Never suppress a violation.
 */
public final class NcpObserver {
    private NcpObserver() { }

    public static void install(BiConsumer<Player, String> record) {
        fr.neatmonster.nocheatplus.hooks.NCPHookManager.addHook(fr.neatmonster.nocheatplus.checks.CheckType.ALL,
                new Observer(record));
    }

    public static String movement(Player player) {
        var playerData = fr.neatmonster.nocheatplus.players.DataManager.getPlayerData(player);
        var data = playerData.getGenericInstance(fr.neatmonster.nocheatplus.checks.moving.MovingData.class);
        var move = data.playerMoves.getFirstPastMove();
        var queued = new StringBuilder();
        data.getVerticalVelocityTracker().addQueued(queued);
        return "client_version=" + playerData.getClientVersion() + ",actual_y=" + move.yDistance
                + ",predicted_y=" + move.yAllowedDistance + ",pre_collision_y=" + move.yDistanceBeforeCollide
                + ",from_ground=" + move.from.onGround + ",to_ground=" + move.to.onGround
                + ",gravity=" + data.lastGravity + ",friction_y=" + data.lastFrictionVertical
                + ",velocity_used=" + move.verVelUsed + ",active_velocity=" + move.activeVelocityDebug
                + ",queued_velocity=" + queued;
    }

    /** IStats sorts before enforcement hooks and cannot cancel violation processing. */
    private static final class Observer implements fr.neatmonster.nocheatplus.hooks.NCPHook,
            fr.neatmonster.nocheatplus.hooks.IStats, fr.neatmonster.nocheatplus.hooks.IFirst {
        private final BiConsumer<Player, String> record;
        private Observer(BiConsumer<Player, String> record) { this.record = record; }
        public String getHookName() { return "MaceReceiptObserver"; }
        public String getHookVersion() { return "2"; }
        public boolean onCheckFailure(fr.neatmonster.nocheatplus.checks.CheckType check, Player player,
                                      fr.neatmonster.nocheatplus.checks.access.IViolationInfo info) {
            var playerData = fr.neatmonster.nocheatplus.players.DataManager.getPlayerData(player);
            var data = playerData.getGenericInstance(fr.neatmonster.nocheatplus.checks.moving.MovingData.class);
            var move = data.playerMoves.getCurrentMove();
            var queued = new StringBuilder();
            data.getVerticalVelocityTracker().addQueued(queued);
            record.accept(player, "check=" + check + ",added=" + info.getAddedVl()
                    + ",total=" + info.getTotalVl() + ",will_cancel=" + info.willCancel()
                    + ",tags=" + info.getParameter(fr.neatmonster.nocheatplus.actions.ParameterName.TAGS)
                    + ",from=" + info.getParameter(fr.neatmonster.nocheatplus.actions.ParameterName.LOCATION_FROM)
                    + ",to=" + info.getParameter(fr.neatmonster.nocheatplus.actions.ParameterName.LOCATION_TO)
                    + ",pose=" + player.getLocation() + ",velocity=" + player.getVelocity()
                    + ",ground=" + player.isOnGround() + ",client_version=" + playerData.getClientVersion() + ",actual_y=" + move.yDistance
                    + ",predicted_y=" + move.yAllowedDistance + ",pre_collision_y=" + move.yDistanceBeforeCollide
                    + ",gravity=" + data.lastGravity + ",friction_y=" + data.lastFrictionVertical + ",velocity_used=" + move.verVelUsed
                    + ",active_velocity=" + move.activeVelocityDebug + ",queued_velocity=" + queued);
            return false;
        }
    }
}
