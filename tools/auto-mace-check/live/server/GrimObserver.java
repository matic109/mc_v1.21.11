package dev.mccheat.live;

import ac.grim.grimac.api.GrimAPIProvider;
import ac.grim.grimac.api.event.events.FlagEvent;
import org.bukkit.plugin.Plugin;
import java.util.function.BiConsumer;

/** Built by Olivia — https://discord.gg/TuYdwURgMH
 * Observe every API flag, including events below console reporting thresholds.
 */
public final class GrimObserver {
    private GrimObserver() { }

    public static void install(Plugin plugin, BiConsumer<String, String> record) {
        GrimAPIProvider.get().getEventBus().get(FlagEvent.class).onFlag(plugin,
                (user, check, verbose, cancelled) -> {
                    record.accept(user.getName(), "check=" + check.getCheckName()
                            + ",violations=" + check.getViolations() + ",cancelled=" + cancelled
                            + ",verbose=" + verbose);
                    // Returning the incoming value preserves other listeners and enforcement.
                    return cancelled;
                }, Integer.MAX_VALUE, false);
    }
}
