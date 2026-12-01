package dev.mccheat.mixin;

import dev.mccheat.AnticheatTestMod;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Reach module: widens the client-side attack/interaction distance.
 * NoFall module: removes fall damage locally (singleplayer / integrated server).
 * NoSlow module: keeps full speed inside cobwebs and on soul sand.
 */
@Mixin(PlayerEntity.class)
public abstract class PlayerEntityMixin {
    @Inject(method = "getEntityInteractionRange", at = @At("RETURN"), cancellable = true)
    private void mccheat$reachEntity(CallbackInfoReturnable<Double> cir) {
        double reach = mccheat$reach();
        if (reach > 0 && cir.getReturnValue() < reach) cir.setReturnValue(reach);
    }

    @Inject(method = "getBlockInteractionRange", at = @At("RETURN"), cancellable = true)
    private void mccheat$reachBlock(CallbackInfoReturnable<Double> cir) {
        double reach = mccheat$reach();
        if (reach > 0 && cir.getReturnValue() < reach) cir.setReturnValue(reach);
    }

    @Inject(method = "handleFallDamage", at = @At("HEAD"), cancellable = true)
    private void mccheat$noFall(double fallDistance, float damageMultiplier, DamageSource source,
                                CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this != MinecraftClient.getInstance().player) return;
        if (!AnticheatTestMod.CONFIG.moduleEnabled("noFall")) return;
        if (fallDistance < AnticheatTestMod.CONFIG.getModuleSetting("noFall", "minHeight", 2.0)) return;
        cir.setReturnValue(false);
    }

    @Inject(method = "slowMovement", at = @At("HEAD"), cancellable = true)
    private void mccheat$noSlow(BlockState state, Vec3d velocityMultiplier, CallbackInfo ci) {
        if ((Object) this != MinecraftClient.getInstance().player) return;
        if (!AnticheatTestMod.CONFIG.moduleEnabled("noSlow")) return;
        if (state.isOf(Blocks.COBWEB)
                && AnticheatTestMod.CONFIG.moduleBoolSetting("noSlow", "webs", true)) {
            ci.cancel();
            return;
        }
        if ((state.isOf(Blocks.SOUL_SAND) || state.isOf(Blocks.SOUL_SOIL))
                && AnticheatTestMod.CONFIG.moduleBoolSetting("noSlow", "soulSand", true)) {
            ci.cancel();
        }
    }

    private double mccheat$reach() {
        if ((Object) this != MinecraftClient.getInstance().player) return 0;
        if (!AnticheatTestMod.CONFIG.moduleEnabled("reach")) return 0;
        PlayerEntity self = (PlayerEntity) (Object) this;
        if (AnticheatTestMod.CONFIG.moduleBoolSetting("reach", "sprintOnly", false) && !self.isSprinting()) return 0;
        return AnticheatTestMod.CONFIG.getModuleSetting("reach", "reach", 3.8);
    }
}
