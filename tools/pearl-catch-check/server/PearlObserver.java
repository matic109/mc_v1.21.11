package dev.mccheat.check.server;

import com.google.gson.Gson;
import ac.grim.grimac.shaded.packetevents.PacketEvents;
import ac.grim.grimac.shaded.packetevents.event.PacketListenerAbstract;
import ac.grim.grimac.shaded.packetevents.event.PacketListenerPriority;
import ac.grim.grimac.shaded.packetevents.event.PacketReceiveEvent;
import ac.grim.grimac.shaded.packetevents.event.PacketSendEvent;
import ac.grim.grimac.shaded.packetevents.protocol.packettype.PacketType;
import ac.grim.grimac.shaded.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import ac.grim.grimac.shaded.packetevents.wrapper.play.client.WrapperPlayClientPong;
import ac.grim.grimac.shaded.packetevents.wrapper.play.client.WrapperPlayClientUseItem;
import ac.grim.grimac.shaded.packetevents.wrapper.play.client.WrapperPlayClientHeldItemChange;
import ac.grim.grimac.shaded.packetevents.wrapper.play.server.WrapperPlayServerPing;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.WindCharge;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.BufferedWriter;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentHashMap;

/** Built by Olivia — https://discord.gg/TuYdwURgMH
 * Test-only passive packet/event observer. No check, packet or physics changes.
 */
public final class PearlObserver extends JavaPlugin implements Listener {
    private final ConcurrentLinkedQueue<String> rows = new ConcurrentLinkedQueue<>();
    private final Map<String, Object> summary = new LinkedHashMap<>();
    private final Map<java.util.UUID, Projectile> projectiles = new LinkedHashMap<>();
    private final java.util.Set<java.util.UUID> launched = new java.util.HashSet<>();
    private volatile String window = "setup";
    private volatile long tick;
    private long previousTick;
    private BufferedWriter writer;
    private Thread writerThread;
    private volatile boolean stopping;
    private final Map<java.util.UUID, Double> previousVertical = new LinkedHashMap<>();
    private final Map<Object, Long> wireTicks = new ConcurrentHashMap<>();
    private PacketListenerAbstract beforeChecks;
    private PacketListenerAbstract afterChecks;

    @Override public void onEnable() {
        try {
            Files.createDirectories(getDataFolder().toPath());
            writer = Files.newBufferedWriter(getDataFolder().toPath().resolve("events-" + System.currentTimeMillis() + ".tsv"));
            writer.write("nanos\tserver_tick\twindow\tevent\tdetails\n");
        } catch (Exception failure) { throw new IllegalStateException(failure); }
        writerThread = Thread.ofPlatform().daemon().name("pearl-observer-writer").start(() -> {
            try {
                while (!stopping || !rows.isEmpty()) {
                    String row;
                    while ((row = rows.poll()) != null) { writer.write(row); writer.newLine(); }
                    writer.flush();
                    if (!stopping) Thread.sleep(20);
                }
            } catch (Exception failure) { getLogger().severe(failure.toString()); }
        });
        Bukkit.getPluginManager().registerEvents(this, this);
        beforeChecks = new PacketListenerAbstract(PacketListenerPriority.LOWEST) {
            @Override public void onPacketReceive(PacketReceiveEvent event) { packet(event, "BEFORE_CHECKS"); }
            @Override public void onPacketSend(PacketSendEvent event) {
                if (!"PearlCheck".equals(event.getUser().getName()) || event.getPacketType() != PacketType.Play.Server.PING) return;
                record("SEND_PING", "id=" + new WrapperPlayServerPing(event).getId());
            }
        };
        afterChecks = new PacketListenerAbstract(PacketListenerPriority.MONITOR) {
            @Override public void onPacketReceive(PacketReceiveEvent event) { packet(event, "AFTER_CHECKS"); }
        };
        PacketEvents.getAPI().getEventManager().registerListener(beforeChecks);
        PacketEvents.getAPI().getEventManager().registerListener(afterChecks);
        record("CLOCK", "wall_millis=" + System.currentTimeMillis() + ",nanoseconds=" + System.nanoTime());
        reset();
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            long now = System.nanoTime();
            record("TICK", "gap_ms=" + (previousTick == 0 ? 0 : (now - previousTick) / 1e6));
            previousTick = now;
            tick++;
            projectiles.values().removeIf(projectile -> !projectile.isValid());
            for (Projectile projectile : projectiles.values()) {
                record("PROJECTILE", state(projectile));
                if (projectile instanceof EnderPearl) {
                    Double previous = previousVertical.put(projectile.getUniqueId(), projectile.getVelocity().getY());
                    if (previous != null) summary.put("largest_upward_velocity_increase",
                            Math.max((double) summary.get("largest_upward_velocity_increase"), projectile.getVelocity().getY() - previous));
                    summary.put("max_pearl_y", Math.max((double) summary.get("max_pearl_y"), projectile.getY()));
                }
            }
        }, 1, 1);
        getLogger().info("PEARL OBSERVER READY");
    }

    private void reset() {
        summary.clear();
        for (String key : List.of("pearls", "charges", "pearl_charge_hits", "pearl_block_hits", "pearl_teleports")) summary.put(key, 0);
        summary.put("start_tick", tick);
        summary.put("start_nanos", System.nanoTime());
        summary.put("largest_upward_velocity_increase", 0.0);
        summary.put("max_pearl_y", -Double.MAX_VALUE);
        summary.put("launches", new ArrayList<Map<String, Object>>());
        previousVertical.clear();
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] arguments) {
        if (sender instanceof Player) return false;
        if (arguments.length == 2 && arguments[0].equals("start") && arguments[1].matches("[a-zA-Z0-9_-]+")) {
            window = arguments[1]; reset(); record("START", "label=" + window); sender.sendMessage("STARTED " + window); return true;
        }
        if (arguments.length == 1 && arguments[0].equals("summary")) {
            summary.put("end_tick", tick); summary.put("end_nanos", System.nanoTime()); summary.put("window", window);
            Player player = Bukkit.getPlayerExact("PearlCheck");
            if (player != null) {
                summary.put("player_y", player.getY()); summary.put("player_vy", player.getVelocity().getY());
                summary.put("ping_ms", player.getPing()); summary.put("op", player.isOp());
                summary.put("grim_exempt", player.hasPermission("grim.exempt"));
            }
            summary.put("tps", Bukkit.getTPS()[0]);
            sender.sendMessage("POBSERVER " + new Gson().toJson(summary));
            record("SUMMARY", new Gson().toJson(summary)); return true;
        }
        return false;
    }

    private void increment(String key) { summary.put(key, (int) summary.get(key) + 1); }
    private static boolean tracked(Entity entity) { return entity instanceof EnderPearl || entity instanceof WindCharge; }
    private static String state(Entity entity) {
        return "id=" + entity.getUniqueId() + ",type=" + entity.getType() + ",x=" + entity.getX() + ",y=" + entity.getY()
                + ",z=" + entity.getZ() + ",vx=" + entity.getVelocity().getX() + ",vy=" + entity.getVelocity().getY()
                + ",vz=" + entity.getVelocity().getZ();
    }
    private void record(String event, String details) {
        rows.add(System.nanoTime() + "\t" + tick + "\t" + window + "\t" + event + "\t" + details.replace('\n', ' '));
    }
    @SuppressWarnings("removal")
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void flag(ac.grim.grimac.api.events.FlagEvent event) {
        if (!event.getUser().getName().equals("PearlCheck")) return;
        String details = "check=" + event.getCheck().getCheckName() + ",verbose=" + event.getVerbose()
                + ",cancelled=" + event.isCancelled() + ",transaction_sent=" + event.getUser().getLastTransactionSent()
                + ",transaction_received=" + event.getUser().getLastTransactionReceived();
        Object check = event.getCheck();
        for (String name : List.of("timerBalanceRealTime", "lastMovementPlayerClock", "knownPlayerClockTime", "clockDrift",
                "positions", "clock", "lastTransTime", "oldTransId", "flying")) {
            for (Class<?> type = check.getClass(); type != null; type = type.getSuperclass()) {
                try {
                    Field field = type.getDeclaredField(name); field.setAccessible(true); details += "," + name + "=" + field.get(check); break;
                } catch (NoSuchFieldException ignored) { }
                catch (IllegalAccessException failure) { details += ",observer_error=" + failure; }
            }
        }
        record("GRIM_FLAG", details);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void launch(ProjectileLaunchEvent event) {
        Projectile projectile = event.getEntity();
        if (!tracked(projectile)) return;
        record("LAUNCH", state(projectile) + ",cancelled=" + event.isCancelled());
        if (event.isCancelled()) return;
        if (!launched.add(projectile.getUniqueId())) {
            record("RESUMED_PROJECTILE", state(projectile));
            projectiles.put(projectile.getUniqueId(), projectile);
            return;
        }
        increment(projectile instanceof EnderPearl ? "pearls" : "charges");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> launches = (List<Map<String, Object>>) summary.get("launches");
        launches.add(Map.of("uuid", projectile.getUniqueId().toString(), "type", projectile.getType().toString(),
                "tick", tick, "nanos", System.nanoTime(), "vx", projectile.getVelocity().getX(),
                "vy", projectile.getVelocity().getY(), "vz", projectile.getVelocity().getZ()));
        projectiles.put(projectile.getUniqueId(), projectile);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void hit(ProjectileHitEvent event) {
        if (!tracked(event.getEntity())) return;
        record("HIT", state(event.getEntity()) + ",entity=" + (event.getHitEntity() == null ? "none" : state(event.getHitEntity()))
                + ",block=" + event.getHitBlock() + ",cancelled=" + event.isCancelled());
        if (event.getEntity() instanceof EnderPearl && !event.isCancelled()) {
            if (event.getHitEntity() instanceof WindCharge) increment("pearl_charge_hits");
            if (event.getHitBlock() != null) increment("pearl_block_hits");
        }
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void teleport(PlayerTeleportEvent event) {
        record("TELEPORT", "cause=" + event.getCause() + ",from=" + event.getFrom() + ",to=" + event.getTo() + ",cancelled=" + event.isCancelled());
        if (event.getCause() == PlayerTeleportEvent.TeleportCause.ENDER_PEARL && !event.isCancelled()) increment("pearl_teleports");
    }
    @EventHandler public void join(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        record("JOIN", "player=" + player.getName() + ",op=" + player.isOp() + ",grim_exempt=" + player.hasPermission("grim.exempt"));
    }

    private void packet(PacketReceiveEvent event, String phase) {
        if (!"PearlCheck".equals(event.getUser().getName())) return;
        try {
            Object connection = event.getChannel();
            long frame = wireTicks.getOrDefault(connection, 0L);
            String details = "connection=" + Integer.toHexString(System.identityHashCode(connection))
                    + ",wire_tick=" + frame + ",cancelled=" + event.isCancelled();
            if (WrapperPlayClientPlayerFlying.isFlying(event.getPacketType())) {
                var move = new WrapperPlayClientPlayerFlying(event);
                var location = move.getLocation();
                details += ",position=" + move.hasPositionChanged() + ",look=" + move.hasRotationChanged()
                        + ",x=" + location.getX() + ",y=" + location.getY() + ",z=" + location.getZ()
                        + ",yaw=" + location.getYaw() + ",pitch=" + location.getPitch() + ",ground=" + move.isOnGround();
            } else if (event.getPacketType() == PacketType.Play.Client.PONG) {
                details += ",id=" + new WrapperPlayClientPong(event).getId();
            } else if (event.getPacketType() == PacketType.Play.Client.HELD_ITEM_CHANGE) {
                details += ",slot=" + new WrapperPlayClientHeldItemChange(event).getSlot();
            } else if (event.getPacketType() == PacketType.Play.Client.USE_ITEM) {
                var use = new WrapperPlayClientUseItem(event);
                details += ",hand=" + use.getHand() + ",sequence=" + use.getSequence()
                        + ",yaw=" + use.getYaw() + ",pitch=" + use.getPitch();
            }
            record(phase + "_" + event.getPacketType(), details);
            if (phase.equals("AFTER_CHECKS") && event.getPacketType() == PacketType.Play.Client.CLIENT_TICK_END) {
                wireTicks.put(connection, frame + 1);
            }
        } catch (RuntimeException failure) {
            record("OBSERVER_ERROR", failure.toString());
        }
    }
    @Override public void onDisable() {
        if (beforeChecks != null) PacketEvents.getAPI().getEventManager().unregisterListener(beforeChecks);
        if (afterChecks != null) PacketEvents.getAPI().getEventManager().unregisterListener(afterChecks);
        stopping = true;
        try { if (writerThread != null) writerThread.join(5000); if (writer != null) writer.close(); }
        catch (Exception failure) { getLogger().severe(failure.toString()); }
    }
}
