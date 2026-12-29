package com.NiceMan9018.AetherionCore.aetherion_core.world;

import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

/** Drives {@link WorldContextManager} from the client tick and frame. */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
public final class ContextEvents {
    private ContextEvents() {
    }

    @SubscribeEvent
    public static void onTickPre(ClientTickEvent.Pre event) {
        WorldContextManager manager = WorldContextManager.get();
        manager.syncPrimary(Minecraft.getInstance());
        manager.preTick();
    }

    @SubscribeEvent
    public static void onTickPost(ClientTickEvent.Post event) {
        WorldContextManager.get().postTick(Minecraft.getInstance());
    }

    @SubscribeEvent
    public static void onFrame(RenderFrameEvent.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        WorldContextManager manager = WorldContextManager.get();
        manager.syncPrimary(minecraft);
        manager.beginFrame(minecraft, event.getPartialTick().getGameTimeDeltaPartialTick(false));
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        WorldContextManager.get().closeAll();
    }
}
