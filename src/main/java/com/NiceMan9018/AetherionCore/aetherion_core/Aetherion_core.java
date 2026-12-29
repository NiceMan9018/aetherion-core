package com.NiceMan9018.AetherionCore.aetherion_core;

import com.NiceMan9018.AetherionCore.aetherion_core.api.AetherionApi;
import com.NiceMan9018.AetherionCore.aetherion_core.compat.DriverProfile;
import com.NiceMan9018.AetherionCore.aetherion_core.compat.dh.DhCompat;
import com.NiceMan9018.AetherionCore.aetherion_core.world.ApiEngine;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.loading.FMLEnvironment;

/**
 * Mod entry point. Aetherion is a client-side renderer and registers no content; everything it
 * does is wired through client event subscribers and mixins.
 */
@Mod(Aetherion_core.MODID)
public final class Aetherion_core {
    public static final String MODID = "aetherion_core";

    public Aetherion_core(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.CLIENT, AetherionConfig.SPEC);
        if (FMLEnvironment.dist == Dist.CLIENT) {
            AetherionApi.connect(new ApiEngine());
            DriverProfile.init();
            DhCompat.init();
        }
    }
}
