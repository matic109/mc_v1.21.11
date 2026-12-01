package dev.mccheat;

import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * InstaCart: one-shot macro that places a rail, drops a TNT minecart on it and fires a drawn bow
 * into the cart. Placement uses explicit block hits and the aim is only sent to the server, so the
 * camera never moves.
 */
public final class InstaCart {
    private static final String ID = "instaCart";
    private static final double PLACE_REACH = 4.5;
    private static final double TARGET_SPOT_REACH = 4.0;

    private enum Stage { AIM, RAIL, PLACE, DRAW }

    private static boolean active;
    private static Stage stage = Stage.AIM;
    private static BlockPos spot;
    private static int originalSlot = -1;
    private static int ticks;
    private static boolean drawing;

    private InstaCart() { }

    public static void tick(MinecraftClient client) {
        boolean enabled = AnticheatTestMod.CONFIG.moduleEnabled(ID);
        if (!enabled) {
            if (active) cleanup(client);
            return;
        }
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null) {
            cleanup(client);
            return;
        }

        if (!active) {
            start(client, player);
            return;
        }
        if (spot == null) {
            finish(client);
            return;
        }

        switch (stage) {
            case AIM -> {
                sendAim(client, player, railAim());
                stage = Stage.RAIL;
            }
            case RAIL -> {
                sendAim(client, player, railAim());
                if (!placeRail(client, player)) {
                    finish(client);
                    return;
                }
                stage = Stage.PLACE;
            }
            case PLACE -> {
                sendAim(client, player, railAim());
                if (!placeCart(client, player)) {
                    finish(client);
                    return;
                }
                int bow = findHotbar(player, Items.BOW);
                boolean shoot = AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "shoot", true);
                if (!shoot || bow == -1 || !hasArrows(player)) {
                    finish(client);
                    return;
                }
                select(player, bow);
                sendAim(client, player, cartAim());
                client.interactionManager.interactItem(player, Hand.MAIN_HAND);
                drawing = true;
                ticks = 0;
                stage = Stage.DRAW;
            }
            case DRAW -> {
                sendAim(client, player, cartAim());
                int drawTicks = Math.max(1, (int) Math.round(
                        AnticheatTestMod.CONFIG.getModuleSetting(ID, "drawTicks", 5.0)));
                if (++ticks >= drawTicks) {
                    client.interactionManager.stopUsingItem(player);
                    drawing = false;
                    finish(client);
                }
            }
        }
    }

    private static void start(MinecraftClient client, ClientPlayerEntity player) {
        if (findHotbar(player, Items.RAIL) == -1 || findHotbar(player, Items.TNT_MINECART) == -1) {
            finish(client);
            return;
        }
        spot = findSpot(client, player);
        if (spot == null) {
            finish(client);
            return;
        }
        originalSlot = player.getInventory().getSelectedSlot();
        active = true;
        stage = Stage.AIM;
        ticks = 0;
        drawing = false;
        sendAim(client, player, railAim());
    }

    private static BlockPos findSpot(MinecraftClient client, ClientPlayerEntity player) {
        String mode = choiceName();
        if (!"Target".equals(mode)) {
            BlockPos crosshair = crosshairSpot(client, player);
            if (crosshair != null) return crosshair;
            if ("Crosshair".equals(mode)) return null;
        }

        // Target mode (and Auto's fallback): a spot next to the nearest player in range.
        double range = AnticheatTestMod.CONFIG.getModuleSetting(ID, "targetRange", 6.0);
        PlayerEntity target = null;
        double best = range * range;
        for (PlayerEntity candidate : client.world.getPlayers()) {
            if (candidate == player || !candidate.isAlive()) continue;
            double dist = player.squaredDistanceTo(candidate);
            if (dist < best) {
                best = dist;
                target = candidate;
            }
        }
        if (target != null) {
            BlockPos nearTarget = spotNear(client, player, target.getBlockPos(), TARGET_SPOT_REACH);
            if (nearTarget != null) return nearTarget;
        }
        return spotNear(client, player, player.getBlockPos(), PLACE_REACH - 1.0);
    }

    /** Spot under the crosshair, when the block below it can carry a rail. */
    private static BlockPos crosshairSpot(MinecraftClient client, ClientPlayerEntity player) {
        if (!(client.crosshairTarget instanceof BlockHitResult hit)) return null;
        if (hit.getSide() != Direction.UP) return null;
        BlockPos pos = hit.getBlockPos().up();
        return isValidSpot(client, player, pos) ? pos : null;
    }

    /** Nearest block in a small shell around {@code origin} that can hold a rail. */
    private static BlockPos spotNear(MinecraftClient client, ClientPlayerEntity player, BlockPos origin, double reach) {
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -2; dy <= 1; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    BlockPos pos = origin.add(dx, dy, dz);
                    if (pos.getSquaredDistance(player.getEyePos()) > reach * reach) continue;
                    if (!isValidSpot(client, player, pos)) continue;
                    double dist = pos.getSquaredDistance(player.getBlockPos());
                    if (dist < bestDist) {
                        bestDist = dist;
                        best = pos;
                    }
                }
            }
        }
        return best;
    }

    private static boolean isValidSpot(MinecraftClient client, ClientPlayerEntity player, BlockPos pos) {
        BlockState support = client.world.getBlockState(pos.down());
        if (!support.isSolid() || support.isAir()) return false;
        if (!client.world.getBlockState(pos).isAir()) return false;
        return Vec3d.ofCenter(pos).squaredDistanceTo(player.getEyePos()) <= PLACE_REACH * PLACE_REACH;
    }

    private static boolean placeRail(MinecraftClient client, ClientPlayerEntity player) {
        int rail = findHotbar(player, Items.RAIL);
        if (rail == -1) return false;
        select(player, rail);
        client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hitAt(spot));
        player.swingHand(Hand.MAIN_HAND);
        return true;
    }

    private static boolean placeCart(MinecraftClient client, ClientPlayerEntity player) {
        int cart = findHotbar(player, Items.TNT_MINECART);
        if (cart == -1) return false;
        select(player, cart);
        client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hitAt(spot));
        player.swingHand(Hand.MAIN_HAND);
        return true;
    }

    private static BlockHitResult hitAt(BlockPos pos) {
        return new BlockHitResult(Vec3d.ofCenter(pos), Direction.UP, pos, false);
    }

    private static Vec3d railAim() {
        return Vec3d.ofCenter(spot);
    }

    /** Slightly above the rail, where the minecart sits and where the arrow has to land. */
    private static Vec3d cartAim() {
        return new Vec3d(spot.getX() + 0.5, spot.getY() + 0.35, spot.getZ() + 0.5);
    }

    /** Sends the look rotation to the server only; the local camera is untouched. */
    private static void sendAim(MinecraftClient client, ClientPlayerEntity player, Vec3d point) {
        if (client.getNetworkHandler() == null) return;
        Vec3d eyes = player.getEyePos();
        double dx = point.x - eyes.x;
        double dy = point.y - eyes.y;
        double dz = point.z - eyes.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
        float gcd = mouseGcd(client);
        yaw = Math.round(MathHelper.wrapDegrees(yaw) / gcd) * gcd;
        pitch = MathHelper.clamp(Math.round(pitch / gcd) * gcd, -90.0F, 90.0F);
        client.getNetworkHandler().sendPacket(new PlayerMoveC2SPacket.LookAndOnGround(
                yaw, pitch, player.isOnGround(), player.horizontalCollision));
    }

    private static float mouseGcd(MinecraftClient client) {
        float sensitivity = client.options.getMouseSensitivity().getValue().floatValue();
        float step = sensitivity * 0.6F + 0.2F;
        float gcd = step * step * step * 1.2F;
        return gcd < 0.001F ? 0.15F : gcd;
    }

    private static boolean hasArrows(ClientPlayerEntity player) {
        if (player.getAbilities().creativeMode) return true;
        for (int i = 0; i < player.getInventory().size(); i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (stack.isIn(ItemTags.ARROWS)) return true;
        }
        return false;
    }

    private static int findHotbar(ClientPlayerEntity player, net.minecraft.item.Item item) {
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isOf(item)) return i;
        }
        return -1;
    }

    private static void select(ClientPlayerEntity player, int slot) {
        if (slot >= 0 && slot < 9 && player.getInventory().getSelectedSlot() != slot) {
            player.getInventory().setSelectedSlot(slot);
        }
    }

    private static String choiceName() {
        ModuleCatalog.Module module = ModuleCatalog.find(ID);
        if (module != null) {
            for (ModuleCatalog.Setting setting : module.settings()) {
                if (setting.isChoice() && setting.key().equals("spot")) {
                    return setting.optionName(AnticheatTestMod.CONFIG.getModuleSetting(ID, "spot", 0.0));
                }
            }
        }
        return "Auto";
    }

    /** Ends the macro and switches the module back off, like the reference does. */
    private static void finish(MinecraftClient client) {
        cleanup(client);
        if (AnticheatTestMod.CONFIG.moduleEnabled(ID)) {
            AnticheatTestMod.CONFIG.setModuleEnabled(ID, false);
            AnticheatTestMod.CONFIG.save();
        }
    }

    private static void cleanup(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player != null && client.interactionManager != null && drawing) {
            client.interactionManager.stopUsingItem(player);
        }
        drawing = false;
        if (player != null && originalSlot >= 0
                && AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "swapBack", true)) {
            select(player, originalSlot);
        }
        originalSlot = -1;
        spot = null;
        active = false;
        stage = Stage.AIM;
        ticks = 0;
    }
}
