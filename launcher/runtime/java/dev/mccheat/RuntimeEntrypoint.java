package dev.mccheat;

import net.minecraft.SharedConstants;
import net.minecraft.client.MinecraftClient;
import net.minecraft.resource.ResourcePackInfo;
import net.minecraft.resource.ResourcePackPosition;
import net.minecraft.resource.ResourcePackProfile;
import net.minecraft.resource.ResourcePackProvider;
import net.minecraft.resource.ResourcePackSource;
import net.minecraft.resource.ResourceType;
import net.minecraft.resource.ZipResourcePack;
import net.minecraft.text.Text;

import java.nio.file.Path;
import java.nio.file.Files;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** No Fabric initializer or mods directory participates in this entrypoint. */
public final class RuntimeEntrypoint {
    private RuntimeEntrypoint() { }

    public static String start(String payloadPath, String expectedBuild) throws Exception {
        return start(payloadPath, expectedBuild, "");
    }

    public static String start(String payloadPath, String expectedBuild, String permitPath) throws Exception {
        if (!SharedConstants.getGameVersion().id().equals("1.21.11"))
            throw new IllegalStateException("Requires Minecraft Java 1.21.11");
        MinecraftClient client = MinecraftClient.getInstance();
        CompletableFuture<String> ready = new CompletableFuture<>();
        AtomicBoolean cancelled = new AtomicBoolean();
        Path permit = permitPath.isEmpty() ? null : Path.of(permitPath);
        java.util.function.BooleanSupplier stopped = () -> cancelled.get()
                || (permit != null && !Files.isRegularFile(permit));
        client.execute(() -> {
            if (stopped.getAsBoolean()) {
                ready.completeExceptionally(new IllegalStateException("Client loading was cancelled"));
                return;
            }
            try {
                InjectionBridge.initialize(AnticheatTestMod.CONFIG::load);
                var manager = client.getResourcePackManager();
                RuntimePacksAccessor accessor = (RuntimePacksAccessor) manager;
                Set<ResourcePackProvider> previous = accessor.providers();
                Set<ResourcePackProvider> providers = new LinkedHashSet<>(previous);
                ResourcePackInfo info = new ResourcePackInfo("matictf-runtime", Text.literal("Matictf Client"),
                        ResourcePackSource.BUILTIN, Optional.empty());
                ResourcePackProfile profile = ResourcePackProfile.create(info,
                        new ZipResourcePack.ZipBackedFactory(Path.of(payloadPath)), ResourceType.CLIENT_RESOURCES,
                        new ResourcePackPosition(true, ResourcePackProfile.InsertionPosition.TOP, true));
                if (profile == null) throw new IllegalStateException("The embedded client assets could not be opened");
                providers.add(consumer -> consumer.accept(profile));
                accessor.providers(providers);
                manager.scanPacks();
                client.reloadResources().whenCompleteAsync((unused, failure) -> {
                    if (failure != null || stopped.getAsBoolean()) {
                        accessor.providers(previous);
                        manager.scanPacks();
                        ready.completeExceptionally(failure == null
                                ? new IllegalStateException("Client loading was cancelled or timed out") : failure);
                        return;
                    }
                    try { ready.complete(InjectionBridge.activateRuntime(expectedBuild)); }
                    catch (Throwable problem) { ready.completeExceptionally(problem); }
                }, client);
            } catch (Throwable failure) { ready.completeExceptionally(failure); }
        });
        try { return ready.get(30, TimeUnit.SECONDS); }
        catch (java.util.concurrent.TimeoutException failure) {
            cancelled.set(true);
            throw new IllegalStateException("Minecraft did not finish loading the client within 30 seconds", failure);
        }
    }
}
