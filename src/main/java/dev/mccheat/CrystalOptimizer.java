package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Crystal Optimizer: on the attack key it quietly uses the right item for what the crosshair is
 * pointing at — a crystal on top of obsidian or bedrock, obsidian on anything else — then puts the
 * hotbar slot back, so no manual switching is needed.
 */
public final class CrystalOptimizer {
    private static final String ID = "crystalOptimizer";

    private enum Held { EMPTY, WEAPON, CRYSTAL, OBSIDIAN, TOTEM, GLOWSTONE, ANCHOR, OTHER }

    private static boolean wasDown;
    private static long lastPlaceTime;
    private static double nextDelayMs;

    private CrystalOptimizer() { }

    public static void tick(MinecraftClient client) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID)) {
            wasDown = false;
            return;
        }
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null || client.interactionManager == null
                || client.getNetworkHandler() == null) {
            wasDown = false;
            return;
        }

        boolean down = client.options.attackKey.isPressed() && client.currentScreen == null;
        boolean hold = AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "holdTrigger", false);
        boolean trigger = hold ? down : (down && !wasDown);
        wasDown = down;
        if (!trigger) return;

        long now = System.currentTimeMillis();
        if (now - lastPlaceTime < nextDelayMs) return;
        if (!filterAllows(heldKind(player))) return;
        if (!(client.crosshairTarget instanceof BlockHitResult hit)) return;
        if (hit.getSide() == null) return;

        if (placeFor(client, player, hit)) rearm(now);
    }

    private static void rearm(long now) {
        lastPlaceTime = now;
        double base = Math.max(0.0, AnticheatTestMod.CONFIG.getModuleSetting(ID, "cooldown", 200.0));
        // Spread the cooldown so the placements never land on a fixed rhythm.
        nextDelayMs = base * (0.85 + 0.3 * ThreadLocalRandom.current().nextDouble());
    }

    private static boolean placeFor(MinecraftClient client, ClientPlayerEntity player, BlockHitResult hit) {
        BlockPos pos = hit.getBlockPos();
        boolean obsidian = client.world.getBlockState(pos).isOf(net.minecraft.block.Blocks.OBSIDIAN);
        boolean bedrock = client.world.getBlockState(pos).isOf(net.minecraft.block.Blocks.BEDROCK);
        boolean crystallable = obsidian
                || (bedrock && !AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "excludeBedrock", false));
        return crystallable ? placeCrystal(client, player, hit) : placeObsidian(client, player, hit);
    }

    private static boolean placeCrystal(MinecraftClient client, ClientPlayerEntity player, BlockHitResult hit) {
        if (!AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "onCrystal", true)) return false;
        if (hit.getSide() != Direction.UP) return false;
        BlockPos base = hit.getBlockPos();
        if (!client.world.isAir(base.up()) || !client.world.isAir(base.up(2))) return false;

        int slot = findHotbar(player, Items.END_CRYSTAL);
        if (slot == -1) return false;
        useFromSlot(client, player, slot, hit);
        return true;
    }

    private static boolean placeObsidian(MinecraftClient client, ClientPlayerEntity player, BlockHitResult hit) {
        if (!AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "onObsidian", true)) return false;
        BlockPos target = hit.getBlockPos().offset(hit.getSide());
        if (!isReplaceable(client, target)) return false;

        int slot = findHotbar(player, Items.OBSIDIAN);
        if (slot == -1) return false;
        useFromSlot(client, player, slot, hit);
        return true;
    }

    /** Space the block can be placed into: air, or a shape without collision (grass, snow...). */
    private static boolean isReplaceable(MinecraftClient client, BlockPos pos) {
        if (client.world.isAir(pos)) return true;
        return client.world.getBlockState(pos).getCollisionShape(client.world, pos).isEmpty();
    }

    /**
     * Switches to the item for the packet the server reads, uses it on the hit block, and puts the
     * original slot back right after, so the hotbar ends up where the player left it.
     */
    private static void useFromSlot(MinecraftClient client, ClientPlayerEntity player, int slot, BlockHitResult hit) {
        int previous = player.getInventory().getSelectedSlot();
        if (previous != slot) {
            player.getInventory().setSelectedSlot(slot);
            client.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(slot));
        }
        client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit);
        player.swingHand(Hand.MAIN_HAND);
        if (previous != slot) {
            player.getInventory().setSelectedSlot(previous);
            client.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(previous));
        }
    }

    private static int findHotbar(ClientPlayerEntity player, net.minecraft.item.Item item) {
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isOf(item)) return i;
        }
        return -1;
    }

    private static Held heldKind(ClientPlayerEntity player) {
        ItemStack held = player.getMainHandStack();
        if (held.isEmpty()) return Held.EMPTY;
        if (held.isIn(ItemTags.SWORDS) || held.isIn(ItemTags.AXES)) return Held.WEAPON;
        if (held.isOf(Items.END_CRYSTAL)) return Held.CRYSTAL;
        if (held.isOf(Items.OBSIDIAN)) return Held.OBSIDIAN;
        if (held.isOf(Items.TOTEM_OF_UNDYING)) return Held.TOTEM;
        if (held.isOf(Items.GLOWSTONE)) return Held.GLOWSTONE;
        if (held.isOf(Items.RESPAWN_ANCHOR)) return Held.ANCHOR;
        return Held.OTHER;
    }

    private static boolean filterAllows(Held held) {
        if (!AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "onlySelected", true)) return true;
        if (AnticheatTestMod.CONFIG.moduleBoolSetting(ID, "onAny", false)) return true;
        return switch (held) {
            case EMPTY -> flag("onEmpty", true);
            case WEAPON -> flag("onSword", true);
            case CRYSTAL -> flag("onCrystalItem", true);
            case OBSIDIAN -> flag("onObsidianItem", true);
            case TOTEM -> flag("onTotem", true);
            case GLOWSTONE -> flag("onGlowstone", true);
            case ANCHOR -> flag("onAnchor", true);
            case OTHER -> false;
        };
    }

    private static boolean flag(String key, boolean fallback) {
        return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, key, fallback);
    }
}
