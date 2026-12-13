package dev.mccheat.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Lets modules run the vanilla item-use path and clear the right-click delay. */
@Mixin(MinecraftClient.class)
public interface MinecraftClientAccessor {
    @Invoker("doItemUse")
    void mccheat$doItemUse();

    @Invoker("doAttack")
    boolean mccheat$doAttack();

    @Accessor("itemUseCooldown")
    int mccheat$getItemUseCooldown();

    @Accessor("itemUseCooldown")
    void mccheat$setItemUseCooldown(int cooldown);

    @Accessor("attackCooldown")
    void mccheat$setAttackCooldown(int cooldown);
}
