package dev.mccheat.check;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import net.minecraft.client.MinecraftClient;
import net.minecraft.network.packet.c2s.play.HandSwingC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Passive outbound observation; the separately armed detection control changes one pitch. */
public final class PacketTrace extends ChannelOutboundHandlerAdapter {
    private final List<String> lines = new ArrayList<>();
    private final Channel channel;
    private volatile int tick;
    private boolean recording;
    private int ordinal;
    private int wireTick;
    private long wallAnchor;
    private long nanoAnchor;
    private boolean invalidPitchControl;
    private int controlInjections;

    public PacketTrace(MinecraftClient client) throws Exception {
        this(client, "pearl-check-trace");
    }

    public PacketTrace(MinecraftClient client, String name) throws Exception {
        var connection = client.getNetworkHandler().getConnection();
        Channel found = null;
        for (var field : connection.getClass().getDeclaredFields()) {
            if (field.getType() != Channel.class) continue;
            field.setAccessible(true);
            found = (Channel) field.get(connection);
        }
        if (found == null) throw new IllegalStateException("No outbound channel");
        channel = found;
        channel.eventLoop().submit(() -> channel.pipeline().addLast(name, this)).syncUninterruptibly();
    }

    public void tick() { tick++; }

    public void armInvalidPitchControl() {
        channel.eventLoop().submit(() -> invalidPitchControl = true).syncUninterruptibly();
    }

    public int controlInjections() {
        return channel.eventLoop().submit(() -> controlInjections).syncUninterruptibly().getNow();
    }

    public void begin() {
        channel.eventLoop().submit(() -> {
            lines.clear();
            lines.add("ordinal\tclient_tick\twire_tick\tnanoseconds\tpacket\tdetails");
            ordinal = 0;
            wireTick = 0;
            wallAnchor = System.currentTimeMillis();
            nanoAnchor = System.nanoTime();
            recording = true;
        }).syncUninterruptibly();
    }

    public record Summary(int uses, int conflictingSlots, int gap) { }

    public Summary save(Path file) throws Exception {
        var snapshot = channel.eventLoop().submit(() -> {
            recording = false;
            return List.copyOf(lines);
        }).syncUninterruptibly().getNow();
        Files.write(file, snapshot);
        Files.writeString(file.resolveSibling(file.getFileName() + ".clock.json"),
                "{\"wall_millis\":" + wallAnchor + ",\"nanoseconds\":" + nanoAnchor + "}\n");
        boolean used = false;
        int conflicts = 0;
        int uses = 0;
        int firstTick = -1;
        int lastTick = -1;
        int frame = 0;
        for (String line : snapshot.subList(1, snapshot.size())) {
            String[] columns = line.split("\t", -1);
            switch (columns[4]) {
                case "TICK_END" -> { used = false; frame++; }
                case "SLOT" -> { if (used) conflicts++; }
                case "USE" -> {
                    used = true;
                    uses++;
                    if (firstTick < 0) firstTick = frame;
                    lastTick = frame;
                }
                default -> { }
            }
        }
        return new Summary(uses, conflicts, uses >= 2 ? lastTick - firstTick : -1);
    }

    @Override public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) throws Exception {
        if (invalidPitchControl && message instanceof PlayerMoveC2SPacket move && move.changesLook()) {
            // Mutate one existing vanilla look after its client-side pitch clamp. Preserve
            // position, collision, ordering and tick count; no extra movement is inserted.
            message = move.changesPosition()
                    ? new PlayerMoveC2SPacket.Full(move.getX(0), move.getY(0), move.getZ(0),
                            move.getYaw(0), 100.0F, move.isOnGround(), move.horizontalCollision())
                    : new PlayerMoveC2SPacket.LookAndOnGround(move.getYaw(0), 100.0F,
                            move.isOnGround(), move.horizontalCollision());
            invalidPitchControl = false;
            controlInjections++;
        }
        if (recording) {
            String type = null;
            String details = "";
            if (message instanceof UpdateSelectedSlotC2SPacket slot) {
                type = "SLOT";
                details = "slot=" + slot.getSelectedSlot();
            } else if (message instanceof PlayerInteractItemC2SPacket use) {
                type = "USE";
                details = "hand=" + use.getHand() + ",sequence=" + use.getSequence()
                        + ",yaw=" + use.getYaw() + ",pitch=" + use.getPitch();
            } else if (message instanceof PlayerMoveC2SPacket move) {
                type = "MOVE";
                details = String.format(Locale.ROOT, "yaw=%s,pitch=%s,position=%s,look=%s,x=%s,y=%s,z=%s,ground=%s",
                        move.getYaw(Float.NaN), move.getPitch(Float.NaN), move.changesPosition(), move.changesLook(),
                        move.getX(Double.NaN), move.getY(Double.NaN), move.getZ(Double.NaN), move.isOnGround());
            } else if (message instanceof HandSwingC2SPacket swing) {
                type = "SWING";
                details = "hand=" + swing.getHand();
            } else if (message instanceof net.minecraft.network.packet.c2s.play.ClientTickEndC2SPacket) {
                type = "TICK_END";
            } else if (message instanceof net.minecraft.network.packet.c2s.common.CommonPongC2SPacket pong) {
                type = "PONG";
                details = "id=" + pong.getParameter();
            } else {
                type = message.getClass().getSimpleName();
            }
            if (type != null) {
                lines.add(++ordinal + "\t" + tick + "\t" + wireTick + "\t" + System.nanoTime() + "\t" + type + "\t" + details);
                if (type.equals("TICK_END")) wireTick++;
            }
        }
        context.write(message, promise);
    }

    @Override public void flush(ChannelHandlerContext context) throws Exception {
        if (recording) lines.add(++ordinal + "\t" + tick + "\t" + wireTick + "\t" + System.nanoTime() + "\tFLUSH\t");
        context.flush();
    }
}
