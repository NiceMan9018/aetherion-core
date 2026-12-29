package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pbr.PbrPaths;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.renderer.texture.atlas.sources.DirectoryLister;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * IP.6: a resource pack's {@code stone_n.png} and {@code stone_s.png} next to {@code stone.png} are its
 * normal and specular maps, not sprites: in the atlas they would only take up room (up to three times
 * the size). Files of a mod's own jar stay, since mods also name sprites for north and south that way.
 */
@Mixin(DirectoryLister.class)
public abstract class DirectoryListerMixin {
    @ModifyExpressionValue(method = "run", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/resources/FileToIdConverter;listMatchingResources(Lnet/minecraft/server/packs/resources/ResourceManager;)Ljava/util/Map;"))
    private Map<ResourceLocation, Resource> aetherion$leaveOutMaps(Map<ResourceLocation, Resource> files) {
        Map<ResourceLocation, Resource> kept = new HashMap<>(files);
        kept.entrySet().removeIf(file -> {
            String base = PbrPaths.base(file.getKey().getPath());
            return base != null && files.containsKey(file.getKey().withPath(base))
                    && !file.getValue().sourcePackId().startsWith("mod/");
        });
        return kept;
    }
}
