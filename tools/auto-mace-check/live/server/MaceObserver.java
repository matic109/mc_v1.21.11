package dev.mccheat.live;

import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.io.BufferedWriter;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import com.google.gson.Gson;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Built by Olivia — https://discord.gg/TuYdwURgMH
 * Test-only receipt/event observer. It never changes packets, damage or checks.
 */
public final class MaceObserver extends JavaPlugin implements Listener {
    private ObservationWriter log;
    private final AtomicLong ordinal = new AtomicLong();
    private long tick;
    private volatile String window = "setup";
    private long previousTick;
    private Path commandFile;
    private long commandOffset;
    private Method ncpMovement;
    private String armedInterruption;
    private String armedWindow;

    @Override public void onEnable() {
        try {
            Files.createDirectories(getDataFolder().toPath());
            commandFile = getDataFolder().toPath().resolve("commands.txt");
            if (Files.exists(commandFile)) commandOffset = Files.size(commandFile);
            log = new ObservationWriter(getDataFolder().toPath(), "observations-" + System.currentTimeMillis() + ".tsv");
        } catch (IOException failure) { throw new IllegalStateException(failure); }
        Bukkit.getPluginManager().registerEvents(this, this);
        if (Bukkit.getPluginManager().getPlugin("GrimAC") != null) {
            try {
                Class.forName("dev.mccheat.live.GrimObserver", true, getClassLoader())
                        .getMethod("install", org.bukkit.plugin.Plugin.class, java.util.function.BiConsumer.class)
                        .invoke(null, this, (java.util.function.BiConsumer<String, String>)
                                (player, details) -> record(player, "GRIM_FLAG", details));
                record("server", "GRIM_OBSERVER_READY", "passive=true,changes_cancellation=false");
            } catch (ReflectiveOperationException failure) { throw new IllegalStateException("Grim observer unavailable", failure); }
        }
        if (Bukkit.getPluginManager().getPlugin("NoCheatPlus") != null) {
            try {
                // Keep optional NCP types out of this plugin's load-time dependencies.
                Class.forName("dev.mccheat.live.NcpObserver", true, getClassLoader())
                        .getMethod("install", java.util.function.BiConsumer.class)
                        .invoke(null, (java.util.function.BiConsumer<Player, String>)
                                (player, details) -> record(player.getName(), "NCP_FLAG", details));
                ncpMovement = Class.forName("dev.mccheat.live.NcpObserver", true, getClassLoader())
                        .getMethod("movement", Player.class);
                record("server", "NCP_OBSERVER_READY", "passive=true,changes_cancellation=false");
            } catch (ReflectiveOperationException failure) { throw new IllegalStateException("NCP observer unavailable", failure); }
        }
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            long now = System.nanoTime();
            record("server", "TICK", "gap_ms=" + (previousTick == 0 ? 0 : (now - previousTick) / 1e6));
            previousTick = now;
            tick++;
            try {
                if (Files.exists(commandFile) && Files.size(commandFile) > commandOffset) {
                    byte[] bytes = Files.readAllBytes(commandFile);
                    String text = new String(bytes, (int) commandOffset, bytes.length - (int) commandOffset, StandardCharsets.UTF_8);
                    int last = text.lastIndexOf('\n');
                    if (last >= 0) {
                        commandOffset += text.substring(0, last + 1).getBytes(StandardCharsets.UTF_8).length;
                        for (String command : text.substring(0, last).split("\n")) {
                            if (!command.isBlank()) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command.strip());
                        }
                    }
                }
            } catch (IOException failure) { getLogger().severe(failure.toString()); }
        }, 1L, 1L);
        getLogger().info("MCHECK OBSERVER READY");
    }

    @Override public void onDisable() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            try {
                Object handle = player.getClass().getMethod("getHandle").invoke(player);
                Channel channel = (Channel) fieldValue(fieldValue(fieldValue(handle, "ServerGamePacketListenerImpl"), "Connection"), "Channel");
                channel.eventLoop().submit(() -> {
                    if (channel.pipeline().get("mace-observer") != null) channel.pipeline().remove("mace-observer");
                }).syncUninterruptibly();
            } catch (Exception ignored) { }
        }
        try { if (log != null) log.close(); } catch (IOException failure) { getLogger().severe(failure.toString()); }
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        connectionSnapshot(player, true);
        record(player.getName(), "JOIN", "op=" + player.isOp() + ",mode=" + player.getGameMode()
                + ",grim_exempt=" + player.hasPermission("grim.exempt")
                + ",ncp_exempt=" + player.hasPermission("nocheatplus.checks"));
        Bukkit.getScheduler().runTaskLater(this, () -> install(player), 20L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event) {
        record(event.getPlayer().getName(), "QUIT", "connection_closed=true");
        connectionSnapshot(event.getPlayer(), false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void movement(PlayerMoveEvent event) {
        String details = "from=" + event.getFrom() + ",to=" + event.getTo() + ",cancelled=" + event.isCancelled();
        if (ncpMovement != null) {
            try { details += ",ncp=" + ncpMovement.invoke(null, event.getPlayer()); }
            catch (ReflectiveOperationException failure) { record(event.getPlayer().getName(), "OBSERVER_ERROR", failure.toString()); }
        }
        record(event.getPlayer().getName(), "MOVEMENT_RESULT", details);
    }

    private void connectionSnapshot(Player player, boolean connected) {
        snapshot("connection-" + player.getName() + ".json", Map.of(
                "player", player.getName(), "connected", connected, "tick", tick, "nanos", System.nanoTime()));
    }

    private void install(Player player) {
        try {
            Object handle = player.getClass().getMethod("getHandle").invoke(player);
            Object listener = fieldValue(handle, "ServerGamePacketListenerImpl");
            Object connection = fieldValue(listener, "Connection");
            Channel channel = (Channel) fieldValue(connection, "Channel");
            channel.eventLoop().submit(() -> channel.pipeline().addBefore("packet_handler", "mace-observer", new ChannelDuplexHandler() {
                double x = player.getX(), y = player.getY(), z = player.getZ();
                float yaw = player.getYaw(), pitch = player.getPitch();
                long wireTick;

                @Override public void channelRead(ChannelHandlerContext context, Object packet) throws Exception {
                    String name = packet.getClass().getSimpleName();
                    String details = "";
                    if (name.contains("ServerboundMovePlayerPacket") || packet.getClass().getSuperclass().getSimpleName().equals("ServerboundMovePlayerPacket")) {
                        x = number(packet, "getX", double.class, x).doubleValue();
                        y = number(packet, "getY", double.class, y).doubleValue();
                        z = number(packet, "getZ", double.class, z).doubleValue();
                        yaw = number(packet, "getYRot", float.class, yaw).floatValue();
                        pitch = number(packet, "getXRot", float.class, pitch).floatValue();
                        details = "x=" + x + ",y=" + y + ",z=" + z + ",yaw=" + yaw + ",pitch=" + pitch
                                + ",ground=" + packet.getClass().getMethod("isOnGround").invoke(packet);
                    } else if (name.equals("ServerboundInteractPacket")) {
                        int entityId = -1;
                        String action = "unknown";
                        for (Field field : packet.getClass().getDeclaredFields()) {
                            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
                            field.setAccessible(true);
                            if (field.getType() == int.class) entityId = field.getInt(packet);
                            if (field.getType().getSimpleName().equals("Action")) {
                                Object value = field.get(packet);
                                for (Method method : field.getType().getDeclaredMethods()) {
                                    if (method.getName().equals("getType") && method.getParameterCount() == 0) {
                                        method.setAccessible(true);
                                        action = String.valueOf(method.invoke(value));
                                    }
                                }
                            }
                        }
                        details = "entity=" + entityId + ",action=" + action + ",x=" + x + ",y=" + y + ",z=" + z + ",yaw=" + yaw + ",pitch=" + pitch;
                        final String received = details;
                        final double rx = x, ry = y, rz = z;
                        final float rYaw = yaw, rPitch = pitch;
                        final int targetId = entityId;
                        final String receiptWindow = window;
                        Bukkit.getScheduler().runTask(MaceObserver.this, () -> {
                            Player target = Bukkit.getOnlinePlayers().stream().filter(p -> p.getEntityId() == targetId).findFirst().orElse(null);
                            if (target == null) { record(player.getName(), "ATTACK_OBSERVATION", "receipt_window=" + receiptWindow + "," + received + ",target=missing"); return; }
                            Location eye = new Location(player.getWorld(), rx, ry + player.getEyeHeight(), rz, rYaw, rPitch);
                            var box = target.getBoundingBox();
                            var intersection = box.rayTrace(eye.toVector(), eye.getDirection(), 3.0);
                            boolean aligned = box.contains(eye.toVector()) || intersection != null;
                            boolean visible = intersection != null && player.getWorld().rayTraceBlocks(eye, eye.getDirection(),
                                    eye.toVector().distance(intersection.getHitPosition())) == null;
                            record(player.getName(), "ATTACK_OBSERVATION", "receipt_window=" + receiptWindow + "," + received
                                    + ",aligned=" + aligned + ",visible=" + visible + ",target_box=" + box
                                    + ",server_pose=" + player.getLocation() + ",weapon=" + player.getInventory().getItemInMainHand().getType());
                        });
                    } else if (name.equals("ServerboundSetCarriedItemPacket")) {
                        details = "slot=" + packet.getClass().getMethod("getSlot").invoke(packet);
                    } else if (name.equals("ServerboundClientTickEndPacket")) {
                        wireTick++;
                    }
                    record(player.getName(), "RECEIVE_" + name, "wire_tick=" + wireTick + "," + details);
                    super.channelRead(context, packet);
                }

                @Override public void write(ChannelHandlerContext context, Object packet, ChannelPromise promise) throws Exception {
                    String name = packet.getClass().getSimpleName();
                    String parent = packet.getClass().getSuperclass().getSimpleName();
                    if (name.contains("Position") || name.contains("Teleport") || name.contains("MoveEntity")
                            || parent.contains("MoveEntity") || name.contains("RotateHead") || name.contains("Motion")) {
                        String details = packet.toString();
                        if (parent.contains("MoveEntity")) {
                            StringBuilder decoded = new StringBuilder("type=" + packet.getClass().getName() + ",");
                            for (Field field : packet.getClass().getSuperclass().getDeclaredFields()) {
                                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers()) && field.getType() == int.class) {
                                    field.setAccessible(true);
                                    decoded.append("entity=").append(field.getInt(packet)).append(',');
                                }
                            }
                            for (Method method : packet.getClass().getMethods()) {
                                if (method.getParameterCount() == 0 && List.of("getXa", "getYa", "getZa", "getyRot", "getxRot",
                                        "hasPosition", "hasRotation", "isOnGround").contains(method.getName()))
                                    decoded.append(method.getName()).append('=').append(method.invoke(packet)).append(',');
                            }
                            details = decoded.toString();
                        }
                        if (name.equals("ClientboundSetEntityMotionPacket")) {
                            StringBuilder decoded = new StringBuilder();
                            for (Method method : packet.getClass().getMethods()) {
                                if (method.getParameterCount() == 0 && List.of("getId", "getXa", "getYa", "getZa", "getMovement").contains(method.getName()))
                                    decoded.append(method.getName()).append('=').append(method.invoke(packet)).append(',');
                            }
                            details = decoded.toString();
                        }
                        record(player.getName(), "SEND_" + name, details);
                    }
                    super.write(context, packet, promise);
                }
            })).syncUninterruptibly();
            record(player.getName(), "OBSERVER_ACTIVE", channel.pipeline().names().toString());
        } catch (Throwable failure) {
            record(player.getName(), "OBSERVER_ERROR", failure.toString());
            failure.printStackTrace();
        }
    }

    private static Number number(Object packet, String name, Class<?> type, Number fallback) throws Exception {
        return (Number) packet.getClass().getMethod(name, type).invoke(packet, fallback);
    }

    private static Object fieldValue(Object instance, String simpleType) throws Exception {
        for (Class<?> type = instance.getClass(); type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (!field.getType().getSimpleName().equals(simpleType)) continue;
                field.setAccessible(true);
                Object value = field.get(instance);
                if (value != null) return value;
            }
        }
        throw new IllegalStateException("Missing " + simpleType + " on " + instance.getClass());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void beforeAttack(io.papermc.paper.event.player.PrePlayerAttackEntityEvent event) {
        Player player = event.getPlayer();
        Location eye = player.getEyeLocation();
        var box = event.getAttacked().getBoundingBox();
        var intersection = box.rayTrace(eye.toVector(), eye.getDirection(), 3.0);
        boolean aligned = box.contains(eye.toVector()) || intersection != null;
        boolean visible = intersection != null && player.getWorld().rayTraceBlocks(eye, eye.getDirection(),
                eye.toVector().distance(intersection.getHitPosition())) == null;
        record(player.getName(), "PRE_ATTACK", "entity=" + event.getAttacked().getEntityId()
                + ",cancelled=" + event.isCancelled() + ",will_attack=" + event.willAttack()
                + ",eye=" + eye + ",aligned=" + aligned + ",visible=" + visible + ",target_box=" + box
                + ",weapon=" + player.getInventory().getItemInMainHand().getType()
                + ",slot=" + player.getInventory().getHeldItemSlot() + ",fall=" + player.getFallDistance()
                + ",cooldown=" + player.getAttackCooldown()
                + ",target_blocking=" + (event.getAttacked() instanceof Player target && target.isBlocking())
                + ",target_shield_cooldown=" + (event.getAttacked() instanceof Player target ? target.getCooldown(org.bukkit.Material.SHIELD) : -1));
        snapshot("attack.json", Map.of("window", window, "player", player.getName(),
                "weapon", player.getInventory().getItemInMainHand().getType().name(),
                "tick", tick, "nanos", System.nanoTime()));
        if (armedInterruption != null && window.equals(armedWindow) && player.getName().equals("Maceattacker")
                && player.getInventory().getItemInMainHand().getType() == org.bukkit.Material.DIAMOND_AXE) {
            String action = armedInterruption;
            String actionWindow = window;
            long opener = System.nanoTime();
            armedInterruption = null;
            Bukkit.getScheduler().runTask(this, () -> {
                long requested = System.nanoTime();
                Player subject = Bukkit.getPlayerExact(action.equals("correction") ? "Maceattacker" : "Macetarget");
                if (subject == null) throw new IllegalStateException("Interruption client disappeared");
                Location destination = action.equals("correction")
                        ? new Location(subject.getWorld(), .5, -59, .5, subject.getYaw(), subject.getPitch())
                        : new Location(subject.getWorld(), 8, -60, 8, subject.getYaw(), subject.getPitch());
                boolean applied = subject.teleport(destination);
                record(subject.getName(), "INTERRUPTION", "action=" + action + ",applied=" + applied + ",opener_nanos=" + opener);
                snapshot("interruption.json", Map.of("window", actionWindow, "action", action,
                        "opener_nanos", opener, "requested_nanos", requested, "applied", applied));
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void damage(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player player)) return;
        record(player.getName(), "DAMAGE", "target=" + event.getEntity().getEntityId() + ",cancelled=" + event.isCancelled()
                + ",damage=" + event.getDamage() + ",final=" + event.getFinalDamage()
                + ",weapon=" + player.getInventory().getItemInMainHand().getType() + ",slot=" + player.getInventory().getHeldItemSlot()
                + ",cooldown=" + player.getAttackCooldown() + ",fall=" + player.getFallDistance()
                + ",eye=" + player.getEyeLocation() + ",target_box=" + event.getEntity().getBoundingBox()
                + ",blocking=" + (event.getEntity() instanceof Player target && target.isBlocking()));
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof org.bukkit.command.ConsoleCommandSender) || args.length == 0) return false;
        if (args[0].equals("window")) {
            window = String.join("_", java.util.Arrays.copyOfRange(args, 1, args.length));
            record("server", "WINDOW", window);
            getLogger().info("MCHECK WINDOW " + window);
            snapshot("window.json", Map.of("window", window, "tick", tick, "nanos", System.nanoTime()));
        } else if (args[0].equals("barrier") && args.length == 2) {
            snapshot("barrier.json", Map.of("barrier", args[1], "tick", tick, "nanos", System.nanoTime()));
        } else if (args[0].equals("arm-interruption") && args.length == 3
                && List.of("interrupt", "correction").contains(args[1])) {
            armedInterruption = args[1];
            armedWindow = args[2];
        } else if (args[0].equals("disarm-interruption")) {
            armedInterruption = null;
            armedWindow = null;
        } else if (args[0].equals("fixture")) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                player.setGameMode(org.bukkit.GameMode.SURVIVAL);
                player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(1024);
                player.setHealth(1024);
                player.setFoodLevel(20);
                player.setSaturation(0);
            }
        } else if (args[0].equals("status")) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                record(player.getName(), "STATUS", "health=" + player.getHealth() + ",pose=" + player.getLocation()
                        + ",blocking=" + player.isBlocking() + ",cooldown=" + player.getAttackCooldown()
                        + ",permissions=" + player.getEffectivePermissions().stream().filter(p -> p.getValue()).map(p -> p.getPermission()).sorted().toList());
            }
        }
        return true;
    }

    private void snapshot(String filename, Map<String, Object> data) {
        if (log != null) log.submit(filename, new Gson().toJson(data));
    }

    private synchronized void record(String player, String event, String details) {
        if (log == null) return;
        log.submit(null, String.format(Locale.ROOT, "%d\t%d\t%d\t%s\t%s\t%s\t%s%n", ordinal.incrementAndGet(),
                System.nanoTime(), tick, window, player, event, details.replace('\n', ' ').replace('\t', ' ')));
    }

    /** Observation failure must invalidate evidence without interrupting check enforcement. */
    private static final class ObservationWriter implements AutoCloseable {
        private record Entry(String snapshot, String text) { }
        private final ArrayBlockingQueue<Entry> queue = new ArrayBlockingQueue<>(8192);
        private final Path root;
        private final String filename;
        private final Thread worker;
        private volatile boolean closing;
        private volatile Throwable failure;
        private long submitted;
        private long written;
        private int highWater;

        ObservationWriter(Path root, String filename) {
            this.root = root;
            this.filename = filename;
            worker = new Thread(this::run, "mace-server-observations");
            worker.setDaemon(true);
            worker.start();
        }

        synchronized void submit(String snapshot, String text) {
            submitted++;
            if (closing || !queue.offer(new Entry(snapshot, text))) {
                failure = new IOException(closing ? "Observation after close" : "Observation queue overflow");
                return;
            }
            highWater = Math.max(highWater, queue.size());
        }

        private void run() {
            try (BufferedWriter output = Files.newBufferedWriter(root.resolve(filename), StandardCharsets.UTF_8)) {
                output.write("ordinal\tnanos\tserver_tick\twindow\tplayer\tevent\tdetails\n");
                long lastFlush = System.nanoTime();
                while (!closing || !queue.isEmpty()) {
                    Entry entry = queue.poll(100, TimeUnit.MILLISECONDS);
                    if (entry != null) {
                        if (entry.snapshot == null) output.write(entry.text);
                        else {
                            Path temporary = root.resolve(entry.snapshot + ".tmp");
                            Files.writeString(temporary, entry.text, StandardCharsets.UTF_8);
                            for (int attempt = 0; ; attempt++) {
                                try {
                                    Files.move(temporary, root.resolve(entry.snapshot), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                                    break;
                                } catch (java.nio.file.AccessDeniedException lockedByReader) {
                                    if (attempt == 4) throw lockedByReader;
                                    Thread.sleep(2);
                                }
                            }
                        }
                        written++;
                    }
                    if (System.nanoTime() - lastFlush >= 100_000_000L) {
                        output.flush();
                        lastFlush = System.nanoTime();
                    }
                }
            } catch (Throwable problem) { failure = problem; }
        }

        @Override public void close() throws IOException {
            synchronized (this) { closing = true; }
            try { worker.join(10_000); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IOException(interrupted); }
            boolean complete = !worker.isAlive() && failure == null && submitted == written;
            Files.writeString(root.resolve("server-passive-log.json"), new Gson().toJson(Map.of(
                    "submitted", submitted, "written", written, "queue_high_water", highWater,
                    "complete", complete, "error", failure == null ? "" : failure.toString(), "observations", filename)));
            if (!complete) throw new IOException("Server observation log did not drain completely", failure);
        }
    }
}
