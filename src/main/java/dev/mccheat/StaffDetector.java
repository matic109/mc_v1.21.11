package dev.mccheat;

import com.mojang.authlib.GameProfile;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.world.GameMode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Donut Staff Detector: flags players the server itself exposes as staff.
 *
 * <p>The reference client keeps a hand-written staff list per server and binds each name to a UUID
 * before it will report anything. This client has no text-entry settings (only toggles, sliders and
 * choices), so a roster cannot be entered. Instead this port watches every profile the server sends
 * and reports only the signals that are staff-specific on a survival server:</p>
 *
 * <ul>
 *   <li>the profile's game mode is reported as SPECTATOR (normal players cannot choose spectator),</li>
 *   <li>the profile is hidden from the tab list while still known to the client (possible vanish),</li>
 *   <li>an invisible player entity is close to you (vanished staff bodies are often still sent),</li>
 *   <li>optionally, a listed player's profile disappears entirely (logout or vanish).</li>
 * </ul>
 *
 * <p>None of these prove that someone is watching you, and a server that filters every signal
 * leaves hidden presence unknown; the HUD says so instead of guessing.</p>
 */
public final class StaffDetector {
    public static final String ID = "staffDetector";

    private enum Signal { SPECTATOR, TAB_HIDDEN, UNLISTED, INVISIBLE, LEFT }

    private static final class Target {
        final UUID id;
        String name = "";
        boolean online, listed, spectator, invisible, nearby, everListed, unlisted;
        double distance = Double.NaN;
        long spectatorAt, tabHiddenAt, unlistedAt, invisibleAt, leftAt, removedAt;
        final Map<Signal, Long> alerts = new EnumMap<>(Signal.class);

        Target(UUID id) {
            this.id = id;
        }

        boolean recent(long time, long window) {
            return time > 0 && System.currentTimeMillis() - time < window;
        }

        boolean spectatorHint(long window) {
            return spectator || recent(spectatorAt, window);
        }

        int priority(long window) {
            if (invisible && nearby && recent(unlistedAt, window)) return 5;
            if (invisible && nearby) return 4;
            if (spectatorHint(window)) return 3;
            if (recent(unlistedAt, window)) return 3;
            if (recent(tabHiddenAt, window)) return 2;
            if (recent(leftAt, window)) return 1;
            return nearby ? 1 : 0;
        }

        String label() {
            return name.isEmpty() ? "Unknown" : name;
        }

        String reason(long window) {
            List<String> parts = new ArrayList<>();
            if (invisible && nearby) {
                parts.add("Invisible " + Math.round(distance) + "m");
            } else if (nearby) {
                parts.add("Nearby " + Math.round(distance) + "m");
            }
            if (spectator) parts.add("Spectator mode");
            else if (recent(spectatorAt, window)) parts.add("Recent spectator report");
            if (recent(unlistedAt, window)) parts.add("Body not in tab");
            if (recent(tabHiddenAt, window)) parts.add("Hidden from tab");
            if (recent(leftAt, window)) parts.add("Left or vanished");
            if (parts.isEmpty()) parts.add("Presence unknown");
            return String.join(" | ", parts);
        }
    }

    private static final Map<UUID, Target> targets = new LinkedHashMap<>();
    private static ClientWorld lastWorld;
    private static long lastChatAt;
    /** Wall-clock time of the newest alert of any kind, so the miner can stay stopped briefly. */
    private static long lastAlertAt;
    private static final int MAX_TARGETS = 512;

    private StaffDetector() { }

    private static boolean on() {
        return AnticheatTestMod.CONFIG.moduleEnabled(ID);
    }

    private static boolean flag(String key, boolean fallback) {
        return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, key, fallback);
    }

    private static double number(String key, double fallback) {
        return AnticheatTestMod.CONFIG.getModuleSetting(ID, key, fallback);
    }

    private static long windowMs() {
        return Math.max(1L, Math.round(number("hint", 30.0))) * 1000L;
    }

    public static void tick(MinecraftClient client) {
        if (!on()) {
            reset();
            return;
        }
        if (client.player == null || client.world == null || client.getNetworkHandler() == null) {
            reset();
            return;
        }
        if (client.world != lastWorld) {
            reset();
            lastWorld = client.world;
        }

        long now = System.currentTimeMillis();
        ClientPlayNetworkHandler handler = client.getNetworkHandler();
        PlayerEntity self = client.player;

        Set<UUID> listed = new HashSet<>();
        for (PlayerListEntry entry : handler.getListedPlayerListEntries()) {
            GameProfile profile = entry.getProfile();
            if (profile != null) listed.add(profile.id());
        }

        // Profiles the server still sends, whether or not they are in the tab list.
        Set<UUID> present = new HashSet<>();
        for (PlayerListEntry entry : handler.getPlayerList()) {
            GameProfile profile = entry.getProfile();
            if (profile == null) continue;
            UUID id = profile.id();
            if (id.equals(self.getUuid())) continue;
            present.add(id);

            Target target = targets.computeIfAbsent(id, Target::new);
            if (profile.name() != null && !profile.name().isEmpty()) target.name = profile.name();

            boolean wasListed = target.listed;
            boolean isListed = listed.contains(id);
            target.online = true;
            target.listed = isListed;
            target.removedAt = 0;
            if (isListed) target.everListed = true;

            GameMode mode = entry.getGameMode();
            boolean spectator = mode == GameMode.SPECTATOR;
            if (spectator) target.spectatorAt = now;
            if (spectator && !target.spectator) {
                target.spectator = true;
                if (flag("spectator", true)) alert(target, Signal.SPECTATOR, "server reports spectator mode");
            } else if (!spectator) {
                target.spectator = false;
            }

            // A profile that WAS in tab and then vanished from it is the signature; a profile the
            // server never listed (a truncated tab list on a big server) is not staff evidence.
            if (!isListed && wasListed && flag("tabHidden", true)) {
                target.tabHiddenAt = now;
                alert(target, Signal.TAB_HIDDEN, "profile hidden from tab (possible vanish)");
            }
        }

        // Nearby bodies. A player entity the server sends but never lists in tab is the clearest
        // vanish signature there is, so that is checked first and independently of the toggles.
        double range = Math.max(1.0, number("range", 64.0));
        for (PlayerEntity player : client.world.getPlayers()) {
            if (player == self || player.isRemoved()) continue;
            UUID id = player.getUuid();
            if (id.equals(self.getUuid())) continue;
            double distance = Math.sqrt(player.squaredDistanceTo(self));
            boolean nearby = distance <= range;
            boolean hidden = !present.contains(id);
            boolean spectating = player.isSpectator();
            boolean invisible = nearby && (player.isInvisible() || spectating);

            Target target = targets.get(id);
            if (target == null) {
                if (!invisible && !(hidden && nearby)) continue;
                target = new Target(id);
                target.name = player.getName().getString();
                targets.put(id, target);
            }
            if (target.name.isEmpty()) target.name = player.getName().getString();

            // Only a body that is also invisible or spectating is vanish evidence; a visible body
            // missing from tab is usually just a server that does not list everyone.
            boolean vanishBody = hidden && (invisible || spectating);
            if (hidden) {
                if (!target.unlisted && nearby && vanishBody && flag("unlisted", true)) {
                    target.unlistedAt = now;
                    alert(target, Signal.UNLISTED, "body not in tab (possible vanish)");
                }
                target.unlisted = true;
            } else {
                target.unlisted = false;
            }

            boolean entered = invisible && !target.invisible;
            target.nearby = nearby;
            target.invisible = invisible;
            target.distance = nearby ? distance : Double.NaN;
            if (entered) {
                target.invisibleAt = now;
                // A vanish body is the only invisible player worth alerting on by default; any
                // potion-invisible player nearby is a false positive on a busy survival server.
                if (hidden && flag("invisible", true)) {
                    alert(target, Signal.INVISIBLE, "invisible " + Math.round(distance) + "m away");
                } else if (flag("invisibleAny", false)) {
                    alert(target, Signal.INVISIBLE, "invisible player " + Math.round(distance) + "m away");
                }
            }
        }

        // Profiles that disappeared; only after a short delay, as the tab list lags one tick.
        long removedAt = Math.max(1000L, windowMs() / 4);
        for (Target target : targets.values()) {
            if (target.online && !present.contains(target.id)) {
                target.online = false;
                target.listed = false;
                target.spectator = false;
                target.nearby = false;
                target.invisible = false;
                target.distance = Double.NaN;
                target.removedAt = now;
                continue;
            }
            if (!target.online && target.removedAt > 0 && now - target.removedAt >= removedAt) {
                target.removedAt = 0;
                if (target.everListed && flag("roster", false)) {
                    target.leftAt = now;
                    alert(target, Signal.LEFT, "left the tab list (logout or vanish)");
                }
            }
        }

        if (targets.size() > MAX_TARGETS) prune(now);
    }

    private static void prune(long now) {
        List<Target> stale = new ArrayList<>();
        long window = windowMs();
        for (Target target : targets.values()) {
            boolean flagged = target.nearby || target.spectatorHint(window)
                    || target.recent(target.unlistedAt, window) || target.recent(target.tabHiddenAt, window)
                    || target.recent(target.leftAt, window);
            if (!target.online && !flagged) stale.add(target);
        }
        stale.sort(Comparator.comparingLong(target -> target.removedAt));
        int excess = targets.size() - MAX_TARGETS;
        for (Target target : stale) {
            if (excess-- <= 0) break;
            targets.remove(target.id);
        }
    }

    private static void alert(Target target, Signal signal, String detail) {
        long now = System.currentTimeMillis();
        Long previous = target.alerts.get(signal);
        long cooldown = Math.max(5L, Math.round(number("cooldown", 30.0))) * 1000L;
        if (previous != null && now - previous < cooldown) return;
        target.alerts.put(signal, now);
        lastAlertAt = now;

        String name = target.label();
        Notifications.push("Staff Detector", name + " - " + detail, 0xFFF87171);
        if (!flag("chat", true) || now - lastChatAt < 2000L) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.inGameHud == null) return;
        lastChatAt = now;
        client.inGameHud.getChatHud().addMessage(Text.literal("[Staff] " + name + ": " + detail));
    }

    private static void reset() {
        targets.clear();
        lastChatAt = 0L;
        lastAlertAt = 0L;
    }

    /**
     * True while a staff signal is live: any real alert inside the hint window, or a target the
     * server itself reports as spectator or as a body without a tab entry. The Auto Ore Miner
     * uses this as its hard stop, so it deliberately ignores the plain "player nearby" state.
     */
    public static boolean alertActive() {
        if (!on()) return false;
        long now = System.currentTimeMillis();
        long window = windowMs();
        if (lastAlertAt > 0L && now - lastAlertAt < window) return true;
        for (Target target : targets.values()) {
            if (target.spectator || target.spectatorHint(window)) return true;
            if (target.recent(target.unlistedAt, window)) return true;
            if (target.recent(target.tabHiddenAt, window)) return true;
            if (target.recent(target.leftAt, window)) return true;
            if (target.invisible && target.nearby && (target.unlisted || target.spectatorHint(window))) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ HUD

    public static void render(DrawContext ctx, MinecraftClient client) {
        if (!on() || client.player == null || client.world == null) return;
        if (Bypass.hideVisuals()) return;
        if (!flag("showHud", true)) return;

        long window = windowMs();
        List<Target> flagged = new ArrayList<>();
        for (Target target : targets.values()) {
            if (target.priority(window) > 0) flagged.add(target);
        }
        flagged.sort(Comparator.comparingInt((Target target) -> target.priority(window)).reversed()
                .thenComparing(Target::label, String.CASE_INSENSITIVE_ORDER));

        int rows = (int) Math.max(1, Math.min(8, Math.round(number("rows", 4.0))));
        List<String> text = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();

        text.add("Staff Detector");
        colors.add(0xFFFFE0E0);
        text.add(flagged.isEmpty()
                ? "No staff signals | hidden presence unknown"
                : flagged.size() + " flagged | hidden presence unknown");
        colors.add(0xFFB3C3D3);

        int shown = 0;
        for (Target target : flagged) {
            if (shown++ >= rows) break;
            text.add(target.label() + " | " + target.reason(window));
            colors.add(target.invisible && target.nearby ? 0xFFFFB86B
                    : target.spectatorHint(window) ? 0xFFFF6B6B : 0xFFFFD166);
        }

        int width = 0;
        for (String line : text) width = Math.max(width, client.textRenderer.getWidth(line));
        width += 16;
        int height = text.size() * 11 + 10;
        int x = 8;
        int y = 8;
        ctx.fill(x, y, x + width, y + height, 0xC0141820);
        ctx.fill(x, y, x + width, y + 1, 0xFF4A2A2A);
        for (int i = 0; i < text.size(); i++) {
            ctx.drawTextWithShadow(client.textRenderer, Text.literal(text.get(i)), x + 8, y + 6 + i * 11, colors.get(i));
        }
    }
}
