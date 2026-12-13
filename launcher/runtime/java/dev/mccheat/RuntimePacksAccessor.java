package dev.mccheat;

import java.util.Set;
import net.minecraft.resource.ResourcePackManager;
import net.minecraft.resource.ResourcePackProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ResourcePackManager.class)
public interface RuntimePacksAccessor {
    @Accessor("providers")
    Set<ResourcePackProvider> providers();

    @Accessor("providers")
    void providers(Set<ResourcePackProvider> value);
}
