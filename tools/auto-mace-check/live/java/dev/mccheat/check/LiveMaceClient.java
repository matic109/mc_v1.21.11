package dev.mccheat.check;

import com.google.gson.Gson;
import dev.mccheat.AnticheatTestMod;
import dev.mccheat.AutoMaceModule;
import dev.mccheat.ModuleCatalog;
import dev.mccheat.attach.HookCallback;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.PlayerInteractEntityC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/** Built by Olivia — https://discord.gg/TuYdwURgMH
 * Test-only driver after actual vanilla ticks; all module calls use the EXE payload.
 */
public final class LiveMaceClient {
    private static LiveMaceClient instance;
    private final Path root;
    private final Path output;
    private final String role;
    private final Gson gson = new Gson();
    private Properties command = new Properties();
    private String revision = "";
    private int ticks;
    private long lastTick;
    private final LiveMaceLog log;
    private final Path timing;
    private final Path states;
    private CheckInputIsolation isolation;
    private Object tracedPlayer;
    private boolean baselineClicked;
    private boolean ready;
    private boolean strafeLeft = true;
    private final Path opportunities;
    private final Map<String, java.lang.reflect.Field> maceFields = new java.util.HashMap<>();
    private final Map<String, java.lang.reflect.Method> maceMethods = new java.util.HashMap<>();
    private volatile long latencyUpdateReceivedNanos;
    private boolean productionHooksRemoved;
    private int tapReleaseTick = -1;
    private long groundTapReleasedNanos;
    private final ScriptedVanillaAim scriptedAim = new ScriptedVanillaAim();
    private boolean baselineRayReady;
    private Channel tracedChannel;
    private boolean pearlTriggerArmed;
    private long pearlTriggerNanos;
    private int pearlTriggerAge = -1;
    private volatile boolean invalidPitchArmed;
    private volatile String invalidMovementArmed;

    private LiveMaceClient(Path root, Path output) throws Exception {
        this.root = root;
        this.output = output;
        role = output.getFileName().toString();
        Files.createDirectories(output);
        log = new LiveMaceLog(output);
        timing = output.resolve("ticks.tsv");
        states = output.resolve("states.jsonl");
        opportunities = output.resolve("opportunities.jsonl");
        log.append(timing, "tick\tnanos\tgap_ms\trevision\n");
        for (var field : AutoMaceModule.class.getDeclaredFields()) {
            field.setAccessible(true);
            maceFields.put(field.getName(), field);
        }
        for (var method : AutoMaceModule.class.getDeclaredMethods()) {
            method.setAccessible(true);
            maceMethods.putIfAbsent(method.getName(), method);
        }
        for (var module : ModuleCatalog.ALL) {
            AnticheatTestMod.CONFIG.setModuleEnabled(module.id(), false);
            AnticheatTestMod.CONFIG.setModuleKeybind(module.id(), 0);
        }
        log.append(output.resolve("runtime.txt"), "pid=" + ProcessHandle.current().pid()
                + "\nnamespace=" + System.getProperty("matictf.runtime.namespace")
                + "\nhooks=" + System.getProperty("matictf.runtime.hooks")
                + "\njava=" + System.getProperty("java.version") + "\nvendor=" + System.getProperty("java.vendor")
                + "\nos=" + System.getProperty("os.name") + "\nmaxHeap=" + Runtime.getRuntime().maxMemory() + "\n");
    }

    public static void start(String root, String output) throws Exception {
        instance = new LiveMaceClient(Path.of(root), Path.of(output));
    }

    public static void endTick(HookCallback callback) {
        if (instance == null) return;
        try { instance.tick(MinecraftClient.getInstance()); }
        catch (Throwable failure) {
            failure.printStackTrace();
            instance.recordFailure("error.txt", failure);
            instance = null;
        }
    }

    /** Observe the actual decision point without replacing or changing any predicate. */
    public static void opportunity(HookCallback callback) {
        if (instance == null || !instance.role.equals("attacker")) return;
        try { instance.recordOpportunity(MinecraftClient.getInstance()); }
        catch (Throwable failure) {
            instance.recordFailure("diagnostic-error.txt", failure);
            // A failed observer must not alter the production hook dispatcher or combat.
        }
    }

    private void recordFailure(String name, Throwable failure) {
        // Failure evidence also stays off the thread being measured, including
        // the rare case where the ordinary bounded writer has already failed.
        Thread reporter = new Thread(() -> {
            try { Files.writeString(output.resolve(name), failure.toString()); }
            catch (Exception ignored) { }
        }, "mace-observation-failure");
        reporter.setDaemon(true);
        reporter.start();
    }

    /** Run on the game thread before the production action-owner check. */
    public static void beforeActions(HookCallback callback) {
        LiveMaceClient driver = instance;
        if (driver == null || !driver.pearlTriggerArmed) return;
        MinecraftClient client = MinecraftClient.getInstance();
        var player = client.player;
        if (player == null || client.world == null || player.isOnGround()
                || player.getVelocity().y >= -.1 || player.fallDistance < .5) return;
        driver.pearlTriggerArmed = false;
        driver.pearlTriggerNanos = System.nanoTime();
        driver.pearlTriggerAge = player.age;
        AnticheatTestMod.CONFIG.setModuleEnabled("pearlCatch", true);
    }

    private Object maceField(String name) throws Exception { return maceFields.get(name).get(null); }
    private Object maceCall(String name, Object... arguments) throws Exception {
        return maceMethods.get(name).invoke(null, arguments);
    }

    private void recordOpportunity(MinecraftClient client) throws Exception {
        var player = client.player;
        if (player == null || client.world == null) return;
        if (maceMethods.containsKey("aimedTarget")) {
            var manual = new LinkedHashMap<String, Object>();
            manual.put("nanos", System.nanoTime()); manual.put("tick", ticks); manual.put("revision", revision);
            manual.put("age", player.age); manual.put("position", player.getEntityPos().toString());
            manual.put("cameraYaw", player.getYaw()); manual.put("cameraPitch", player.getPitch());
            manual.put("fall", player.fallDistance); manual.put("canSmash", maceCall("canSmash", player));
            Entity target = (Entity) maceCall("aimedTarget", client, player);
            manual.put("targetId", target == null ? -1 : target.getId());
            manual.put("canHit", maceCall("canHit", client, player, target));
            manual.put("manualAimFixture", Boolean.parseBoolean(command.getProperty("manualAim", "false")));
            for (String name : new String[]{"falling", "maceHit", "slamExecuted", "lastAttackTick",
                    "nextAttackAtNanos", "pendingStunTargetId", "pendingStunWaitTicks", "pendingStunAge"}) {
                manual.put(name, maceField(name));
            }
            log.append(opportunities, gson.toJson(manual) + "\n");
            return;
        }
        var row = new LinkedHashMap<String, Object>();
        row.put("nanos", System.nanoTime()); row.put("tick", ticks); row.put("revision", revision);
        row.put("age", player.age); row.put("position", player.getEntityPos().toString());
        row.put("velocity", player.getVelocity().toString()); row.put("ground", player.isOnGround());
        row.put("fall", player.fallDistance); row.put("trackedFall", maceCall("currentFallDistance", player));
        row.put("canSmash", maceCall("canSmash", player));
        for (String name : new String[]{"falling", "maceHit", "slamExecuted", "lastAttackTick", "nextAttackAtNanos",
                "pendingStunTargetId", "pendingStunWaitTicks", "pendingStunAge", "lastTargetMoveTick",
                "hasViewRotation", "viewYaw", "viewPitch", "aimTurnSpeed"}) row.put(name, maceField(name));
        for (String name : new String[]{"lastTargetMoveNanos", "lastAimTickNanos", "targetWasMoving", "targetMotionUncertain"}) {
            if (maceFields.containsKey(name)) row.put(name, maceField(name));
        }
        row.put("cooldown", player.getAttackCooldownProgress(0.5f));
        row.put("using", player.isUsingItem()); row.put("pearlOwnsActions", dev.mccheat.PearlCatchModule.ownsActions(client));
        row.put("slot", player.getInventory().getSelectedSlot());
        row.put("targetMotion", maceField("targetMotion").toString());
        row.put("projection", maceCall("targetLead", player).toString());
        row.put("latencyTicks", maceCall("targetLatencyTicks", player));
        Object sent = maceField("sentPose");
        var pose = new LinkedHashMap<String, Object>();
        if (sent != null) {
            for (var component : sent.getClass().getRecordComponents()) {
                var accessor = component.getAccessor(); accessor.setAccessible(true);
                Object value = accessor.invoke(sent);
                pose.put(component.getName(), value instanceof net.minecraft.util.math.Vec3d ? value.toString()
                        : component.getName().equals("player") ? value == player : value);
            }
        }
        row.put("sentPose", pose);
        Entity target = (Entity) maceField("aimTarget");
        if (target == null && client.crosshairTarget instanceof net.minecraft.util.hit.EntityHitResult hit) target = hit.getEntity();
        row.put("targetId", target == null ? -1 : target.getId());
        row.put("validTarget", maceCall("isValidTarget", target));
        row.put("canHit", maceCall("canHit", client, player, target));
        if (maceFields.containsKey("lastDecision")) {
            row.put("previousDecision", String.valueOf(maceField("lastDecision")));
            row.put("geometryDecision", String.valueOf(maceCall("hitDecision", client, player, target)));
            row.put("decision", String.valueOf(maceCall(maceMethods.containsKey("attackDecision")
                    ? "attackDecision" : "hitDecision", client, player, target)));
        }
        if (maceFields.containsKey("targetSnapshot")) {
            Object snapshot = maceField("targetSnapshot");
            var captured = new LinkedHashMap<String, Object>();
            if (snapshot != null) for (var component : snapshot.getClass().getRecordComponents()) {
                var accessor = component.getAccessor(); accessor.setAccessible(true);
                Object value = accessor.invoke(snapshot);
                captured.put(component.getName(), value instanceof Number || value instanceof Boolean ? value : String.valueOf(value));
            }
            row.put("targetSnapshot", captured);
        }
        if (target != null) {
            var box = (net.minecraft.util.math.Box) maceCall("targetBox", target);
            var inner = box.contract(box.getLengthX() * .1, Math.min(.05, box.getLengthY() * .1), box.getLengthZ() * .1);
            row.put("receivedPosition", maceCall("targetPosition", target).toString());
            row.put("receivedBox", box.toString()); row.put("innerBox", inner.toString());
            var lead = (net.minecraft.util.math.Vec3d) maceCall("targetLead", player);
            row.put("projectedBox", inner.offset(lead).toString());
            if (!pose.isEmpty()) {
                var posAccessor = sent.getClass().getDeclaredMethod("position"); posAccessor.setAccessible(true);
                var position = (net.minecraft.util.math.Vec3d) posAccessor.invoke(sent);
                var eye = position.add(0, player.getEyePos().y - player.getY(), 0);
                var end = eye.add(player.getRotationVector(((Number) pose.get("pitch")).floatValue(),
                        ((Number) pose.get("yaw")).floatValue()).multiply((double) maceCall("attackReach", player)));
                var receivedHit = inner.raycast(eye, end);
                row.put("sentPositionMatches", position.squaredDistanceTo(player.getEntityPos()) <= 1e-6);
                row.put("eye", eye.toString()); row.put("rayEnd", end.toString());
                row.put("receivedRay", receivedHit.isPresent());
                row.put("projectedRay", inner.offset(lead).raycast(eye, end).isPresent());
                row.put("clearLine", receivedHit.isPresent() && (boolean) maceCall("clearLine", client, player, receivedHit.get()));
                if (Boolean.TRUE.equals(row.get("canSmash")) && !Boolean.TRUE.equals(row.get("maceHit"))) {
                    row.put("commonRayFeasible", dev.mccheat.SharedAimRay.find(eye, inner, inner.offset(lead),
                            (double) maceCall("attackReach", player)) != null);
                    row.put("receivedWithinReach", eye.squaredDistanceTo(new net.minecraft.util.math.Vec3d(
                            net.minecraft.util.math.MathHelper.clamp(eye.x, inner.minX, inner.maxX),
                            net.minecraft.util.math.MathHelper.clamp(eye.y, inner.minY, inner.maxY),
                            net.minecraft.util.math.MathHelper.clamp(eye.z, inner.minZ, inner.maxZ)))
                            <= Math.pow((double) maceCall("attackReach", player), 2));
                }
            }
        }
        log.append(opportunities, gson.toJson(row) + "\n");
    }

    private void tick(MinecraftClient client) throws Exception {
        long now = System.nanoTime();
        log.append(timing, ++ticks + "\t" + now + "\t" + (lastTick == 0 ? 0 : (now - lastTick) / 1e6) + "\t" + revision + "\n");
        lastTick = now;
        if (!ready) {
            if (client.getOverlay() != null || client.currentScreen == null) return;
            client.options.pauseOnLostFocus = false;
            client.options.getViewDistance().setValue(2);
            client.options.getMaxFps().setValue(30);
            client.options.write();
            Files.copy(client.runDirectory.toPath().resolve("options.txt"), output.resolve("options.txt"), StandardCopyOption.REPLACE_EXISTING);
            isolation = new CheckInputIsolation(client);
            ready = true;
        }
        if (client.mouse.isCursorLocked()) client.mouse.unlockCursor();
        Path file = output.resolve("control.properties");
        if (Files.exists(file)) {
            Properties next = new Properties();
            try (var input = Files.newInputStream(file)) { next.load(input); }
            if (!next.getProperty("revision", "").equals(revision)) {
                command = next;
                revision = next.getProperty("revision");
                apply(client);
                if (command.containsKey("stop")) return;
            }
        }
        if (client.player != null && client.world != null) {
            if (tapReleaseTick >= 0 && ticks >= tapReleaseTick) {
                client.options.leftKey.setPressed(false);
                tapReleaseTick = -1;
                groundTapReleasedNanos = System.nanoTime();
            }
            if (tracedPlayer != client.player) {
                tracedPlayer = client.player;
                installTrace(client);
            }
            if (Boolean.parseBoolean(command.getProperty("strafe", "false"))) {
                if (client.player.getX() < -0.8) strafeLeft = false;
                if (client.player.getX() > 1.8) strafeLeft = true;
                client.options.leftKey.setPressed(strafeLeft);
                client.options.rightKey.setPressed(!strafeLeft);
            }
            if (Boolean.parseBoolean(command.getProperty("manualAim", "false"))) scriptedAim.track(client);
            boolean tracking = Boolean.parseBoolean(command.getProperty("baselineTrack", "false"));
            baselineRayReady = !tracking || scriptedAim.ready(client);
            if (tracking && !baselineClicked) {
                if (baselineRayReady && client.player.fallDistance > 3) {
                    // The click precedes the next movement. Keep the look that
                    // already crossed the wire instead of replacing it with
                    // another look intended for the following movement.
                    scriptedAim.holdDispatchedLook(client.player);
                    client.gameRenderer.updateCrosshairTarget(1.0f);
                } else scriptedAim.track(client);
            }
            if (command.getProperty("baseline", "false").equals("true") && !baselineClicked
                    && client.player.fallDistance > 3 && baselineRayReady
                    && client.crosshairTarget instanceof net.minecraft.util.hit.EntityHitResult) {
                KeyBinding.onKeyPressed(InputUtil.Type.MOUSE.createFromCode(GLFW.GLFW_MOUSE_BUTTON_LEFT));
                baselineClicked = true;
            }
        }
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("tick", ticks);
        state.put("nanos", now);
        state.put("revision", revision);
        state.put("skippedStateWrites", log.skippedSnapshots());
        state.put("screen", client.currentScreen == null ? "none" : client.currentScreen.getClass().getSimpleName());
        state.put("connected", client.player != null && client.world != null);
        state.put("productionHooksRemoved", productionHooksRemoved);
        state.put("groundTapReleasedNanos", groundTapReleasedNanos);
        state.put("pearlTriggerArmed", pearlTriggerArmed);
        state.put("pearlTriggerNanos", pearlTriggerNanos);
        state.put("pearlTriggerAge", pearlTriggerAge);
        state.put("invalidPitchArmed", invalidPitchArmed);
        state.put("invalidMovementArmed", invalidMovementArmed);
        if (client.player != null && client.world != null) {
            var player = client.player;
            state.put("x", player.getX()); state.put("y", player.getY()); state.put("z", player.getZ());
            state.put("yaw", player.getYaw()); state.put("pitch", player.getPitch());
            state.put("age", player.age); state.put("fall", player.fallDistance);
            state.put("vx", player.getVelocity().x); state.put("vy", player.getVelocity().y); state.put("vz", player.getVelocity().z);
            state.put("ground", player.isOnGround()); state.put("health", player.getHealth());
            state.put("slot", player.getInventory().getSelectedSlot()); state.put("cooldown", player.getAttackCooldownProgress(0.5f));
            var localEntry = client.getNetworkHandler().getPlayerListEntry(player.getUuid());
            state.put("latencyMs", localEntry == null ? -1 : localEntry.getLatency());
            state.put("latencyUpdateReceivedNanos", latencyUpdateReceivedNanos);
            state.put("blocking", player.isBlocking()); state.put("using", player.isUsingItem());
            state.put("mace", player.getInventory().getStack(0).isOf(Items.MACE));
            state.put("autoMace", AnticheatTestMod.CONFIG.moduleEnabled("autoMace"));
            state.put("silentAim", AnticheatTestMod.CONFIG.moduleEnabled("silentAim"));
            state.put("pearlCatch", AnticheatTestMod.CONFIG.moduleEnabled("pearlCatch"));
            state.put("pearlOwnsActions", dev.mccheat.PearlCatchModule.ownsActions(client));
            state.put("ownsRotation", AutoMaceModule.ownsRotation());
            state.put("baselineClicked", baselineClicked);
            state.put("baselineRayReady", baselineRayReady);
            state.put("baselineReason", scriptedAim.reason());
            state.put("shieldCoolingDown", player.getItemCooldownManager().isCoolingDown(player.getOffHandStack()));
            var targets = new java.util.ArrayList<Map<String,Object>>();
            for (var other : client.world.getPlayers()) {
                if (other == player) continue;
                Map<String,Object> target = new LinkedHashMap<>();
                target.put("id", other.getId()); target.put("name", other.getName().getString());
                target.put("x", other.getX()); target.put("y", other.getY()); target.put("z", other.getZ());
                var position = other.getInterpolator() == null ? other.getEntityPos() : other.getInterpolator().getLerpedPos();
                target.put("received", position.toString()); target.put("blocking", other.isBlocking());
                target.put("receivedX", position.x); target.put("receivedY", position.y); target.put("receivedZ", position.z);
                target.put("vx", other.getVelocity().x); target.put("vy", other.getVelocity().y); target.put("vz", other.getVelocity().z);
                targets.add(target);
            }
            state.put("targets", targets);
        }
        String observation = gson.toJson(state);
        log.append(states, observation + "\n");
        log.snapshot(observation);
    }

    private void apply(MinecraftClient client) throws Exception {
        if (command.containsKey("pearlOnDescent")) {
            pearlTriggerArmed = Boolean.parseBoolean(command.getProperty("pearlOnDescent"));
            pearlTriggerNanos = 0;
            pearlTriggerAge = -1;
        } else {
            pearlTriggerArmed = false;
        }
        if (Boolean.parseBoolean(command.getProperty("removeProductionHooks", "false"))) {
            int count = Integer.parseInt(System.getProperty("matictf.runtime.hooks"));
            for (int group = 1; group <= count; group++) dev.mccheat.attach.HookDispatch.unregister(group);
            productionHooksRemoved = true;
            log.append(output.resolve("production-hooks-removed.txt"), "nanos=" + System.nanoTime() + "\ncount=" + count + "\n");
        }
        if (command.containsKey("stop")) {
            if (tracedChannel != null && tracedChannel.isOpen()) {
                tracedChannel.eventLoop().submit(() -> {
                    if (tracedChannel.pipeline().get("live-mace-trace") != null)
                        tracedChannel.pipeline().remove("live-mace-trace");
                }).syncUninterruptibly();
            }
            if (isolation != null) isolation.close();
            instance = null;
            Thread drain = new Thread(() -> {
                try {
                    log.close();
                    Files.writeString(output.resolve("driver-complete.txt"), "PASS\n");
                } catch (Exception failure) { recordFailure("error.txt", failure); }
                finally { client.execute(client::scheduleStop); }
            }, "mace-observation-drain");
            drain.start();
            return;
        }
        if (command.containsKey("connect")) {
            int port = Integer.parseInt(command.getProperty("connect"));
            if (port != 25619 && port != 25629 && port != 25639) throw new IllegalArgumentException("Unexpected loopback test port");
            ConnectScreen.connect(new TitleScreen(), client, ServerAddress.parse("127.0.0.1:" + port),
                    new ServerInfo("Isolated AutoMace", "127.0.0.1", ServerInfo.ServerType.OTHER), false, null);
        }
        if (command.containsKey("disconnect")) {
            // Unloading the world alone can leave the old TCP session occupying a server slot.
            if (client.getNetworkHandler() != null) {
                client.getNetworkHandler().getConnection().disconnect(Text.literal("Local verification reconnect"));
            }
            client.disconnect(new TitleScreen(), false);
            tracedPlayer = null;
        }
        for (String module : new String[]{"autoMace", "silentAim", "pearlCatch"}) {
            if (command.containsKey(module)) AnticheatTestMod.CONFIG.setModuleEnabled(module, Boolean.parseBoolean(command.getProperty(module)));
        }
        if (client.player == null) return;
        if (command.containsKey("defaults")) {
            for (var setting : ModuleCatalog.find("autoMace").settings()) AnticheatTestMod.CONFIG.setModuleSetting("autoMace", setting.key(), setting.initial());
            AnticheatTestMod.CONFIG.setModuleBoolSetting("autoMace", "targetPlayers", true);
            AnticheatTestMod.CONFIG.setModuleBoolSetting("autoMace", "targetMobs", false);
        }
        for (String key : command.stringPropertyNames()) {
            if (key.startsWith("setting.")) AnticheatTestMod.CONFIG.setModuleSetting("autoMace", key.substring(8), Double.parseDouble(command.getProperty(key)));
        }
        if (command.containsKey("pearlDelay")) AnticheatTestMod.CONFIG.setModuleSetting("pearlCatch", "chargeDelay",
                Double.parseDouble(command.getProperty("pearlDelay")));
        if (command.containsKey("saveSettings")) {
            var settings = new Properties();
            for (var module : ModuleCatalog.ALL) {
                settings.setProperty("enabled." + module.id(), Boolean.toString(AnticheatTestMod.CONFIG.moduleEnabled(module.id())));
                for (var setting : module.settings()) settings.setProperty(module.id() + "." + setting.key(),
                        Double.toString(AnticheatTestMod.CONFIG.getModuleSetting(module.id(), setting.key(), setting.initial())));
            }
            var text = new java.io.StringWriter();
            settings.store(text, "Built by Olivia — https://discord.gg/TuYdwURgMH");
            log.append(output.resolve("settings-" + revision + ".properties"), text.toString());
        }
        if (command.containsKey("slot")) client.player.getInventory().setSelectedSlot(Integer.parseInt(command.getProperty("slot")));
        if (command.containsKey("yaw")) client.player.setYaw(Float.parseFloat(command.getProperty("yaw")));
        if (command.containsKey("pitch")) client.player.setPitch(Float.parseFloat(command.getProperty("pitch")));
        for (var entry : Map.of("left", client.options.leftKey, "right", client.options.rightKey, "forward", client.options.forwardKey,
                "back", client.options.backKey, "jump", client.options.jumpKey, "shield", client.options.useKey).entrySet()) {
            entry.getValue().setPressed(Boolean.parseBoolean(command.getProperty(entry.getKey(), "false")));
        }
        if (Boolean.parseBoolean(command.getProperty("groundTap", "false"))) {
            client.options.leftKey.setPressed(true);
            tapReleaseTick = ticks + 1;
        }
        if (Boolean.parseBoolean(command.getProperty("shield", "false"))) KeyBinding.onKeyPressed(InputUtil.Type.MOUSE.createFromCode(GLFW.GLFW_MOUSE_BUTTON_RIGHT));
        if (command.containsKey("baseline")) { baselineClicked = false; scriptedAim.reset(); }
        if (command.containsKey("invalidPitch")) {
            // Mutate one ordinary look below instead of adding a second movement to a tick.
            invalidPitchArmed = true;
            client.player.setYaw(client.player.getYaw() + 1.0f);
        }
        if (command.containsKey("invalidMovement")) {
            String axis = command.getProperty("invalidMovement");
            if (!axis.equals("vertical") && !axis.equals("horizontal")) throw new IllegalArgumentException("Unknown movement control");
            invalidMovementArmed = axis;
        }
        if (command.containsKey("stallMs")) Thread.sleep(Math.min(500, Math.max(0, Long.parseLong(command.getProperty("stallMs")))));
    }

    private void installTrace(MinecraftClient client) throws Exception {
        var connection = client.getNetworkHandler().getConnection();
        Channel channel = null;
        for (var field : connection.getClass().getDeclaredFields()) {
            if (field.getType() != Channel.class) continue;
            field.setAccessible(true); channel = (Channel) field.get(connection);
        }
        if (channel == null) throw new IllegalStateException("No live TCP channel");
        tracedChannel = channel;
        var packetLog = output.resolve("packets-" + System.currentTimeMillis() + ".tsv");
        log.append(packetLog, "ordinal\tnanos\tclient_tick\trevision\tdirection\tpacket\tdetails\n");
        final Channel actual = channel;
        actual.eventLoop().submit(() -> actual.pipeline().addBefore("packet_handler", "live-mace-trace", new ChannelDuplexHandler() {
            long ordinal;
            private void record(Object packet, String direction) throws Exception {
                String details = packet.toString();
                String type = packet instanceof net.minecraft.network.packet.Packet<?> decoded
                        ? decoded.getPacketType().toString() : packet.getClass().getSimpleName();
                if (packet instanceof PlayerMoveC2SPacket) type = "MOVE";
                else if (packet instanceof UpdateSelectedSlotC2SPacket) type = "SLOT";
                else if (packet instanceof PlayerInteractEntityC2SPacket) type = "INTERACT_ENTITY";
                else if (packet instanceof net.minecraft.network.packet.c2s.play.HandSwingC2SPacket) type = "SWING";
                else if (packet instanceof net.minecraft.network.packet.c2s.play.ClientTickEndC2SPacket) type = "TICK_END";
                else if (packet instanceof net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket) type = "USE";
                else if (packet instanceof net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket) type = "CORRECTION";
                if (packet instanceof PlayerMoveC2SPacket move) details = "x=" + move.getX(Double.NaN) + ",y=" + move.getY(Double.NaN) + ",z=" + move.getZ(Double.NaN)
                        + ",yaw=" + move.getYaw(Float.NaN) + ",pitch=" + move.getPitch(Float.NaN) + ",ground=" + move.isOnGround();
                if (packet instanceof PlayerMoveC2SPacket move && direction.equals("out") && client.player != null)
                    scriptedAim.recordMovement(client.player, move);
                if (packet instanceof UpdateSelectedSlotC2SPacket slot) details = "slot=" + slot.getSelectedSlot();
                if (packet instanceof net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket motion)
                    details = "entity=" + motion.getEntityId() + ",velocity=" + motion.getVelocity();
                if (packet instanceof net.minecraft.network.packet.s2c.play.PlayerListS2CPacket info
                        && info.getActions().contains(net.minecraft.network.packet.s2c.play.PlayerListS2CPacket.Action.UPDATE_LATENCY)
                        && client.player != null && info.getEntries().stream().anyMatch(entry -> entry.profileId().equals(client.player.getUuid())))
                    latencyUpdateReceivedNanos = System.nanoTime();
                if (packet instanceof PlayerInteractEntityC2SPacket interact) {
                    var action = new StringBuilder();
                    // A proxy implements the target JVM's already-remapped method names.
                    // Named anonymous overrides are not payload members in this test loader.
                    var handler = (PlayerInteractEntityC2SPacket.Handler) java.lang.reflect.Proxy.newProxyInstance(
                            PlayerInteractEntityC2SPacket.Handler.class.getClassLoader(),
                            new Class<?>[]{PlayerInteractEntityC2SPacket.Handler.class}, (proxy, method, arguments) -> {
                                action.append(switch (method.getParameterCount()) {
                                    case 0 -> "attack";
                                    case 1 -> "interact";
                                    default -> "interactAt";
                                });
                                return null;
                            });
                    interact.handle(handler);
                    details = "action=" + action;
                }
                log.append(packetLog, ++ordinal + "\t" + System.nanoTime() + "\t" + ticks + "\t" + revision + "\t" + direction + "\t"
                        + type + "\t" + details.replace('\n', ' ') + "\n");
            }
            @Override public void write(ChannelHandlerContext context, Object packet, ChannelPromise promise) throws Exception {
                if (invalidMovementArmed != null && packet instanceof PlayerMoveC2SPacket move && move.changesPosition()) {
                    String axis = invalidMovementArmed;
                    packet = new PlayerMoveC2SPacket.Full(move.getX(0) + (axis.equals("horizontal") ? 1.0 : 0),
                            move.getY(0) + (axis.equals("vertical") ? .8 : 0), move.getZ(0),
                            move.getYaw(client.player.getYaw()), move.getPitch(client.player.getPitch()),
                            move.isOnGround(), move.horizontalCollision());
                    invalidMovementArmed = null;
                }
                if (invalidPitchArmed && packet instanceof PlayerMoveC2SPacket move && move.changesLook()) {
                    packet = move.changesPosition()
                            ? new PlayerMoveC2SPacket.Full(move.getX(0), move.getY(0), move.getZ(0),
                                    move.getYaw(0), 100, move.isOnGround(), move.horizontalCollision())
                            : new PlayerMoveC2SPacket.LookAndOnGround(move.getYaw(0), 100,
                                    move.isOnGround(), move.horizontalCollision());
                    invalidPitchArmed = false;
                }
                try { record(packet, "out"); }
                catch (Exception observationFailure) { observationFailure.printStackTrace(); }
                super.write(context, packet, promise);
            }
            @Override public void channelRead(ChannelHandlerContext context, Object packet) throws Exception {
                try { record(packet, "in"); }
                catch (Exception observationFailure) { observationFailure.printStackTrace(); }
                super.channelRead(context, packet);
            }
        })).syncUninterruptibly();
    }
}
