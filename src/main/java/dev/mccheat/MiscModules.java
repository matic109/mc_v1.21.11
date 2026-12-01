package dev.mccheat;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.BlockView;

import java.util.Set;

/** Misc checks used by mixins (X-Ray) and the per-tick module ticker. */
public final class MiscModules {
    /** Gamma value to put back when Fullbright is switched off again. */
    private static double savedGamma;
    private static boolean fullbrightApplied;
    /** True when the night vision effect currently on the player was added by this module. */
    private static boolean syntheticNightVision;
    private static PlayerEntity nightVisionPlayer;
    /** Last X-Ray state, so chunk meshes are rebuilt when the module or its settings change. */
    private static String lastXraySignature = "off";
    /** Snapshot of the X-Ray toggles, refreshed each tick so chunk meshing never builds config keys. */
    private static boolean showOres = true;
    private static boolean showContainers = true;
    private static boolean showSpawners = true;
    private static boolean showLiquids;
    private static boolean exposedOnly;

    /** Blocks X-Ray always keeps visible, as long as "Show Ores" is on. */
    private static final Set<Block> XRAY_ORES = Set.of(
            Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE,
            Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE,
            Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE,
            Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE,
            Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE,
            Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE,
            Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE,
            Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE,
            Blocks.NETHER_GOLD_ORE, Blocks.NETHER_QUARTZ_ORE,
            Blocks.ANCIENT_DEBRIS);

    /** Storage blocks controlled by "Show Chests". */
    private static final Set<Block> XRAY_CONTAINERS = Set.of(
            Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.ENDER_CHEST, Blocks.BARREL);

    /**
     * Set while an exposure check walks the neighbours. The render mixins must then report vanilla
     * values, otherwise hidden stone would count as transparent and every ore would look exposed.
     */
    private static final ThreadLocal<Boolean> XRAY_CHECKING_EXPOSED = ThreadLocal.withInitial(() -> false);

    private MiscModules() { }

    public static void tick(MinecraftClient client) {
        FakeLag.tick(client);
        Freecam.tick(client);
        tickFullbright(client);
        tickXray(client);
    }

    /**
     * Fullbright: raises the gamma option and gives the local player a client-side night vision
     * effect. The effect is real for the client (so hasStatusEffect/getStatusEffect always agree),
     * it just never leaves this client - nothing is sent to the server.
     */
    private static void tickFullbright(MinecraftClient client) {
        if (!AnticheatTestMod.CONFIG.moduleEnabled("fullbright")) {
            if (fullbrightApplied) {
                fullbrightApplied = false;
                client.options.getGamma().setValue(savedGamma);
            }
            if (syntheticNightVision) {
                if (nightVisionPlayer != null && nightVisionPlayer.getStatusEffect(StatusEffects.NIGHT_VISION) != null) {
                    nightVisionPlayer.removeStatusEffect(StatusEffects.NIGHT_VISION);
                }
                syntheticNightVision = false;
                nightVisionPlayer = null;
            }
            return;
        }

        if (!fullbrightApplied) {
            fullbrightApplied = true;
            savedGamma = client.options.getGamma().getValue();
        }
        // Gamma Level runs 1..15, vanilla gamma tops out at 1.0.
        double level = AnticheatTestMod.CONFIG.getModuleSetting("fullbright", "brightness", 15.0);
        double target = MathHelper.clamp(level / 15.0, 0.0, 1.0);
        if (Math.abs(client.options.getGamma().getValue() - target) > 1.0E-4) {
            client.options.getGamma().setValue(target);
        }

        if (!AnticheatTestMod.CONFIG.moduleBoolSetting("fullbright", "nightVision", true)) {
            if (syntheticNightVision && nightVisionPlayer != null) {
                nightVisionPlayer.removeStatusEffect(StatusEffects.NIGHT_VISION);
            }
            syntheticNightVision = false;
            nightVisionPlayer = null;
            return;
        }

        PlayerEntity player = client.player;
        if (player == null) return;
        if (player != nightVisionPlayer) {
            nightVisionPlayer = player;
            syntheticNightVision = false;
        }
        if (player.getStatusEffect(StatusEffects.NIGHT_VISION) == null) {
            // Infinite + ambient + no particles/icon: no timer, no HUD entry, no sound.
            player.addStatusEffect(new StatusEffectInstance(
                    StatusEffects.NIGHT_VISION, StatusEffectInstance.INFINITE, 0, true, false, false));
            syntheticNightVision = true;
        }
    }

    /** Rebuilds chunk meshes whenever X-Ray is toggled or one of its filters changes. */
    private static void tickXray(MinecraftClient client) {
        showOres = xraySetting("ores", true);
        showContainers = xraySetting("containers", true);
        showSpawners = xraySetting("spawners", true);
        showLiquids = xraySetting("liquids", false);
        exposedOnly = xraySetting("exposedOnly", false);
        String signature = xrayEnabled()
                ? showOres + "|" + showContainers + "|" + showSpawners + "|" + showLiquids + "|" + exposedOnly
                : "off";
        if (signature.equals(lastXraySignature)) return;
        lastXraySignature = signature;
        client.worldRenderer.reload();
    }

    public static boolean xrayEnabled() {
        return AnticheatTestMod.CONFIG.moduleEnabled("xray");
    }

    /** True while an exposure check is running; render mixins must return vanilla values then. */
    public static boolean xrayCheckingExposed() {
        return XRAY_CHECKING_EXPOSED.get();
    }

    private static boolean xraySetting(String key, boolean fallback) {
        return AnticheatTestMod.CONFIG.moduleBoolSetting("xray", key, fallback);
    }

    /** True when X-Ray should leave this block visible. Everything else is skipped when drawing. */
    public static boolean xrayVisible(BlockState state) {
        if (state.isAir()) return false;
        Block block = state.getBlock();
        if (block == Blocks.WATER || block == Blocks.LAVA) return showLiquids;
        if (XRAY_ORES.contains(block)) return showOres;
        if (XRAY_CONTAINERS.contains(block) || block instanceof ShulkerBoxBlock) return showContainers;
        if (block == Blocks.SPAWNER) return showSpawners;
        return false;
    }

    /** True when this block must not be drawn by X-Ray, ignoring the position-based exposure filter. */
    public static boolean xrayHidden(BlockState state) {
        if (!xrayEnabled() || XRAY_CHECKING_EXPOSED.get()) return false;
        return !xrayVisible(state);
    }

    /** True when the block at this position must not be drawn, including the Exposed Only filter. */
    public static boolean xrayHiddenAt(BlockState state, BlockView world, BlockPos pos) {
        if (!xrayEnabled() || XRAY_CHECKING_EXPOSED.get()) return false;
        if (!xrayVisible(state)) return true;
        return exposedOnly && !xrayExposed(world, pos);
    }

    /** True when fluid meshes should be skipped; X-Ray hides water and lava unless told to show them. */
    public static boolean xrayHideFluids() {
        if (!xrayEnabled() || XRAY_CHECKING_EXPOSED.get()) return false;
        return !showLiquids;
    }

    /** A block counts as exposed when at least one neighbour is air or not a full opaque cube. */
    public static boolean xrayExposed(BlockView world, BlockPos pos) {
        boolean previous = XRAY_CHECKING_EXPOSED.get();
        XRAY_CHECKING_EXPOSED.set(true);
        try {
            for (Direction direction : Direction.values()) {
                BlockState neighbor = world.getBlockState(pos.offset(direction));
                if (neighbor.isAir() || !neighbor.isOpaqueFullCube()) return true;
            }
            return false;
        } catch (RuntimeException ignored) {
            // Outside the render region: leave the block visible rather than hiding it by accident.
            return true;
        } finally {
            XRAY_CHECKING_EXPOSED.set(previous);
        }
    }
}
