package dev.mccheat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.entity.player.PlayerEntity;

import java.awt.Color;
import java.util.List;

/**
 * Chams: decides which entities carry the glow outline and in what colour. Colours follow the
 * selected colour mode, with a fixed palette per entity kind for the Custom mode.
 */
public final class Chams {
    private static final String ID = "chams";

    private static final int PLAYER_COLOR = 0x00EBD7;
    private static final int SELF_COLOR = 0xA78BFA;
    private static final int MOB_COLOR = 0xFBBF24;
    private static final int CRYSTAL_COLOR = 0xF472B6;
    private static final int VISIBLE_COLOR = 0x34D399;
    private static final int OCCLUDED_COLOR = 0xFB7185;

    private Chams() { }

    public static List<String> colorModes() {
        return List.of("Custom", "Theme", "Health", "Distance", "Rainbow");
    }

    /** True when this entity should be outlined: enabled, in range and one of the shown kinds. */
    public static boolean shouldGlow(Entity entity) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled(ID) || entity == null) return false;
        if (Bypass.hideVisuals()) return false;
        MinecraftClient client = MinecraftClient.getInstance();
        PlayerEntity local = client.player;
        if (local == null || client.world == null || entity.getEntityWorld() != client.world) return false;
        if (local.distanceTo(entity) > maxDistance()) return false;

        if (entity == local) return flag("showSelf", true);
        if (entity instanceof PlayerEntity) return flag("showPlayers", true);
        if (entity instanceof EndCrystalEntity) return flag("showCrystals", true);
        if (entity instanceof ItemEntity) return flag("showItems", false);
        return entity instanceof LivingEntity && flag("showMobs", true);
    }

    /** Outline colour for an entity, honouring the wallhack colours and the colour mode. */
    public static int getGlowColor(Entity entity) {
        if (entity == null) return 0xFFFFFF;
        MinecraftClient client = MinecraftClient.getInstance();
        PlayerEntity local = client.player;

        if (flag("wallhack", false) && local != null && entity != local) {
            return local.canSee(entity) ? VISIBLE_COLOR : OCCLUDED_COLOR;
        }

        return switch (choiceName("colorMode", "Custom")) {
            case "Theme" -> ModScreen.currentTheme().accent() & 0xFFFFFF;
            case "Health" -> entity instanceof LivingEntity living
                    ? healthColor(living.getHealth() / Math.max(1.0F, living.getMaxHealth()))
                    : VISIBLE_COLOR;
            case "Distance" -> distanceColor(local, entity);
            case "Rainbow" -> rainbowColor(entity);
            default -> customColor(entity, local);
        };
    }

    /** Colour of the local player, used for the GUI preview card. */
    public static int rgb() {
        MinecraftClient client = MinecraftClient.getInstance();
        return getGlowColor(client.player);
    }

    private static int customColor(Entity entity, PlayerEntity local) {
        if (entity == local) return SELF_COLOR;
        if (entity instanceof PlayerEntity) return PLAYER_COLOR;
        if (entity instanceof EndCrystalEntity) return CRYSTAL_COLOR;
        return MOB_COLOR;
    }

    /** Full health is green, empty health is red. */
    private static int healthColor(float percent) {
        float clamped = Math.max(0.0F, Math.min(1.0F, percent));
        return Color.getHSBColor(clamped * 0.33F, 0.85F, 1.0F).getRGB() & 0xFFFFFF;
    }

    /** Close is warm, far is cool. */
    private static int distanceColor(PlayerEntity local, Entity entity) {
        if (local == null) return 0x38BDF8;
        double percent = Math.min(1.0, local.distanceTo(entity) / Math.max(1.0, maxDistance()));
        return Color.getHSBColor((float) ((1.0 - percent) * 0.33), 0.9F, 1.0F).getRGB() & 0xFFFFFF;
    }

    private static int rainbowColor(Entity entity) {
        float hue = ((System.currentTimeMillis() + entity.getId() * 120L) % 4000L) / 4000.0F;
        return Color.getHSBColor(hue, 0.85F, 1.0F).getRGB() & 0xFFFFFF;
    }

    private static double maxDistance() {
        return Math.max(1.0, AnticheatTestMod.CONFIG.getModuleSetting(ID, "maxDistance", 128.0));
    }

    private static boolean flag(String key, boolean fallback) {
        return AnticheatTestMod.CONFIG.moduleBoolSetting(ID, key, fallback);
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
}
