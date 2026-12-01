package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.BowItem;
import net.minecraft.item.CrossbowItem;
import net.minecraft.item.EggItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.SnowballItem;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * Bow Aimbot: leads the best target and aims a bow, crossbow, snowball or egg at it, either on the
 * camera or only in the rotation the server sees, with optional auto release once fully charged.
 */
public final class BowAimbot {
    private static final String ID = "bowAimbot";
    private static final float BOW_FULL_SPEED = 3.0F;
    private static final float CROSSBOW_SPEED = 3.15F;
    private static final float THROWABLE_SPEED = 1.5F;
    private static final float GRAVITY = 0.05F;
    private static final float THROWABLE_GRAVITY = 0.03F;

    private static Entity target;
    private static int hotbarSwapTicks;
    private static int lastSlot = -1;
    private static float aimProgress;
    private static float startYaw;
    private static float startPitch;
    /** Rotation last written to the server, so silent smoothing starts from it. */
    private static float serverYaw;
    private static float serverPitch;
    private static boolean spoofed;
    private static float lastVelocity;

    private BowAimbot() { }

    public static void tick(MinecraftClient client) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) {
            release(client);
            return;
        }
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null) {
            reset();
            return;
        }

        int slot = player.getInventory().getSelectedSlot();
        if (slot != lastSlot) {
            lastSlot = slot;
            hotbarSwapTicks = 2;
        }
        if (hotbarSwapTicks > 0) {
            hotbarSwapTicks--;
            target = null;
            return;
        }

        ItemStack held = player.getMainHandStack();
        Item item = held.getItem();
        boolean bow = item instanceof BowItem;
        boolean crossbow = item instanceof CrossbowItem;
        boolean throwable = item instanceof SnowballItem || item instanceof EggItem;
        if (!bow && !crossbow && !throwable) {
            release(client);
            return;
        }
        if (bow && !client.options.useKey.isPressed() && !player.isUsingItem()) {
            release(client);
            return;
        }
        if (crossbow && !CrossbowItem.isCharged(held)) {
            release(client);
            return;
        }

        target = pickTarget(client, player);
        if (target == null) {
            aimProgress = 0.0F;
            release(client);
            return;
        }

        float velocity;
        float gravity;
        if (throwable) {
            velocity = THROWABLE_SPEED;
            gravity = THROWABLE_GRAVITY;
        } else if (crossbow) {
            velocity = CROSSBOW_SPEED;
            gravity = GRAVITY;
        } else {
            float charge = (72000 - player.getItemUseTimeLeft()) / 20.0F;
            charge = (charge * charge + charge * 2.0F) / 3.0F;
            velocity = Math.min(1.0F, charge) * BOW_FULL_SPEED;
            gravity = GRAVITY;
        }
        lastVelocity = velocity;

        boolean silent = AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "silent", true);
        boolean predict = AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "predict", true);
        double strength = AnticheatTestMod.CONFIG.getModuleSetting(ID, "predictStrength", 1.0);

        double lead = 0.0;
        if (predict && velocity > 0.1F) {
            lead = player.distanceTo(target) / velocity * strength;
        }
        double targetX = target.getX() + (target.getX() - target.lastX) * lead;
        double targetY = target.getY() + (target.getY() - target.lastY) * lead + target.getHeight() * 0.5;
        double targetZ = target.getZ() + (target.getZ() - target.lastZ) * lead;

        double dx = targetX - player.getX();
        double dy = targetY - player.getEyePos().y;
        double dz = targetZ - player.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        float neededYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float neededPitch = ballisticPitch(horizontal, dy, velocity, gravity);
        if (Float.isNaN(neededPitch)) {
            neededPitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
        }

        // Restart the sweep from whatever rotation the server currently has.
        if (aimProgress == 0.0F) {
            startYaw = silent && spoofed ? serverYaw : player.getYaw();
            startPitch = silent && spoofed ? serverPitch : player.getPitch();
        }

        float gcd = mouseGcd(client);
        double smoothTicks = Math.max(1.0, AnticheatTestMod.CONFIG.getModuleSetting(ID, "smoothTicks", 8.0));
        aimProgress = Math.min(1.0F, aimProgress + (float) (1.0 / smoothTicks));
        float t = aimProgress * aimProgress * (3.0F - 2.0F * aimProgress);

        float wantedYaw = startYaw + MathHelper.wrapDegrees(neededYaw - startYaw) * t;
        float wantedPitch = startPitch + (neededPitch - startPitch) * t;

        float yawSteps = Math.round(MathHelper.wrapDegrees(wantedYaw - startYaw) / gcd);
        float pitchSteps = Math.round((wantedPitch - startPitch) / gcd);
        float aimYaw = startYaw + yawSteps * gcd;
        float aimPitch = MathHelper.clamp(startPitch + pitchSteps * gcd, -90.0F, 90.0F);

        if (silent) {
            sendRotation(client, player, aimYaw, aimPitch);
            serverYaw = aimYaw;
            serverPitch = aimPitch;
            spoofed = true;
        } else {
            player.setYaw(aimYaw);
            player.setPitch(aimPitch);
        }

        if (!AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "autoFire", false)) return;
        float yawError = Math.abs(MathHelper.wrapDegrees(neededYaw - aimYaw));
        float pitchError = Math.abs(neededPitch - aimPitch);
        if (yawError > 3.0F || pitchError > 3.0F) return;

        if (bow) {
            if (velocity >= BOW_FULL_SPEED) client.interactionManager.stopUsingItem(player);
        } else {
            client.interactionManager.interactItem(player, Hand.MAIN_HAND);
            player.swingHand(Hand.MAIN_HAND);
        }
    }

    /** Draws the small charge / lock indicator under the crosshair. */
    public static void render(DrawContext ctx, MinecraftClient client) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID) || target == null || client.player == null) return;
        String message;
        if (lastVelocity < BOW_FULL_SPEED && client.player.getMainHandStack().getItem() instanceof BowItem) {
            message = "Charging: " + Math.round(lastVelocity / BOW_FULL_SPEED * 100.0F) + "%";
        } else {
            message = "Target Locked";
        }
        int width = client.textRenderer.getWidth(message);
        int x = ctx.getScaledWindowWidth() / 2 - width / 2;
        int y = ctx.getScaledWindowHeight() / 2 + 12;
        ctx.fill(x - 2, y - 1, x + width + 2, y + 9, 0x80000000);
        ctx.drawTextWithShadow(client.textRenderer, Text.literal(message), x, y, 0xFFFFFFFF);
    }

    private static Entity pickTarget(MinecraftClient client, ClientPlayerEntity player) {
        String priority = choiceName("priority", "Angle+Dist");
        double range = Math.max(1.0, AnticheatTestMod.CONFIG.getModuleSetting(ID, "range", 40.0));

        Entity best = null;
        double bestValue = Double.MAX_VALUE;
        for (Entity entity : client.world.getEntities()) {
            if (!isValidTarget(player, entity, range)) continue;
            double value = switch (priority) {
                case "Distance" -> player.distanceTo(entity);
                case "Angle" -> angleTo(player, entity);
                case "Health" -> entity instanceof LivingEntity living ? living.getHealth() : Double.MAX_VALUE;
                default -> {
                    double angle = angleTo(player, entity);
                    yield angle * angle + player.squaredDistanceTo(entity);
                }
            };
            if (value < bestValue) {
                bestValue = value;
                best = entity;
            }
        }
        return best;
    }

    private static double angleTo(ClientPlayerEntity player, Entity entity) {
        Vec3d center = entity.getEntityPos().add(0.0, entity.getHeight() * 0.5, 0.0);
        Vec3d diff = center.subtract(player.getEyePos());
        if (diff.lengthSquared() < 1.0E-6) return 0.0;
        double dot = MathHelper.clamp(player.getRotationVector().dotProduct(diff.normalize()), -1.0, 1.0);
        return Math.toDegrees(Math.acos(dot));
    }

    private static boolean isValidTarget(ClientPlayerEntity player, Entity entity, double range) {
        if (!(entity instanceof LivingEntity living) || entity == player || !living.isAlive()) return false;
        if (living.isSpectator() || player.distanceTo(living) > range) return false;
        if (entity instanceof PlayerEntity) return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "players", true);
        if (entity instanceof Monster) return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "hostileMobs", true);
        return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "passiveMobs", false);
    }

    /** Low arc that lands on the target, or NaN when it is simply out of range. */
    private static float ballisticPitch(double horizontal, double dy, float velocity, float gravity) {
        double v2 = velocity * velocity;
        double root = v2 * v2 - gravity * (gravity * horizontal * horizontal + 2.0 * dy * v2);
        if (root < 0.0) return Float.NaN;
        double angle = Math.atan((v2 - Math.sqrt(root)) / (gravity * horizontal));
        return (float) -Math.toDegrees(angle);
    }

    private static void sendRotation(MinecraftClient client, ClientPlayerEntity player, float yaw, float pitch) {
        if (client.getNetworkHandler() == null) return;
        client.getNetworkHandler().sendPacket(new PlayerMoveC2SPacket.LookAndOnGround(
                yaw, pitch, player.isOnGround(), player.horizontalCollision));
    }

    private static float mouseGcd(MinecraftClient client) {
        float sensitivity = client.options.getMouseSensitivity().getValue().floatValue();
        float step = sensitivity * 0.6F + 0.2F;
        float gcd = step * step * step * 1.2F;
        return gcd < 0.001F ? 0.15F : gcd;
    }

    /** Puts the server back on the player's real rotation when the aim lets go. */
    private static void release(MinecraftClient client) {
        aimProgress = 0.0F;
        target = null;
        if (!spoofed) return;
        spoofed = false;
        ClientPlayerEntity player = client.player;
        if (player != null) sendRotation(client, player, player.getYaw(), player.getPitch());
    }

    private static String choiceName(String key, String fallback) {
        ModuleCatalog.Module module = ModuleCatalog.find(ID);
        if (module != null) {
            for (ModuleCatalog.Setting setting : module.settings()) {
                if (setting.isChoice() && setting.key().equals(key)) {
                    return setting.optionName(AnticheatTestMod.CONFIG.getModuleSetting(ID, key, setting.initial()));
                }
            }
        }
        return fallback;
    }

    private static void reset() {
        target = null;
        aimProgress = 0.0F;
        spoofed = false;
        hotbarSwapTicks = 0;
        lastSlot = -1;
    }
}
